package dev.baatcheet.tcp;

import dev.baatcheet.core.error.ErrorCode;
import dev.baatcheet.core.service.ChatService;
import dev.baatcheet.protocol.ServerLine;
import dev.baatcheet.protocol.ServerLineCodec;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The Phase 1 TCP chat server (FR-101, FR-117, docs/specs/02-architecture.md §4).
 *
 * <p>One platform thread accepts sockets; each accepted client becomes a {@link ClientConnection}
 * with its own virtual threads. Connection limits (global and per IP) are enforced at accept time:
 * over the limit, the client receives {@code ERR E_SERVER_FULL} and {@code BYE server-full}. {@link
 * #stop()} notifies every client, waits up to the shutdown grace period, then force-closes.
 * Thread-safe.
 */
public final class TcpChatServer implements AutoCloseable {

  private static final Logger log = LoggerFactory.getLogger(TcpChatServer.class);
  private static final int ACCEPT_BACKLOG = 1024;

  private final ServerConfig config;
  private final ChatService chat;
  private final CommandHandler handler;
  private final Semaphore connectionPermits;
  private final ConcurrentMap<InetAddress, Integer> connectionsPerIp = new ConcurrentHashMap<>();
  private final Set<ClientConnection> connections = ConcurrentHashMap.newKeySet();
  private final AtomicBoolean running = new AtomicBoolean();
  private final ServerStats stats = new ServerStats(System::nanoTime);
  private volatile ServerSocket serverSocket;
  private volatile Thread acceptThread;

  public TcpChatServer(ServerConfig config, ChatService chat, Clock clock) {
    this.config = Objects.requireNonNull(config, "config");
    this.chat = Objects.requireNonNull(chat, "chat");
    this.connectionPermits = new Semaphore(config.maxConnections());
    this.handler = new CommandHandler(chat, clock, stats);
  }

  /** Binds the port and starts accepting; returns immediately. */
  public void start() throws IOException {
    if (!running.compareAndSet(false, true)) {
      throw new IllegalStateException("already started");
    }
    ServerSocket socket = new ServerSocket();
    socket.setReuseAddress(true);
    // The default accept backlog (50) refuses connections during bursts; the OS may cap this value.
    socket.bind(new InetSocketAddress(config.host(), config.port()), ACCEPT_BACKLOG);
    serverSocket = socket;
    acceptThread = Thread.ofPlatform().name("accept").start(this::acceptLoop);
    log.info("Baatcheet listening on {}:{}", config.host(), port());
  }

  /** The bound port (useful when configured with port 0). */
  public int port() {
    return serverSocket.getLocalPort();
  }

  /** Number of open client connections. */
  public int connectionCount() {
    return connections.size();
  }

  /** Blocks until the accept loop ends (after {@link #stop()}). */
  public void awaitTermination() throws InterruptedException {
    Thread t = acceptThread;
    if (t != null) {
      t.join();
    }
  }

  /** Graceful shutdown (FR-117). Idempotent. */
  public void stop() {
    if (!running.compareAndSet(true, false)) {
      return;
    }
    log.info("Shutting down; notifying {} clients", connections.size());
    closeQuietly(serverSocket); // the accept loop ends
    List<ClientConnection> open = List.copyOf(connections);
    open.forEach(ClientConnection::shutdown);

    long deadline = System.nanoTime() + config.shutdownGrace().toNanos();
    for (ClientConnection connection : open) {
      try {
        long remaining = Math.max(0, deadline - System.nanoTime());
        if (!connection.awaitClosed(Duration.ofNanos(remaining))) {
          connection.forceClose();
        }
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        connection.forceClose();
      }
    }
    ServerStats.Snapshot s = stats.snapshot();
    log.info(
        "Shutdown complete: uptime={} connections={} rejected={} messages={}",
        s.uptime(),
        s.totalConnections(),
        s.rejectedConnections(),
        s.messages());
  }

  @Override
  public void close() {
    stop();
  }

  /**
   * Only accepts. Everything else (limits, session setup, logging) runs on a virtual thread per
   * socket, so the OS accept queue is drained as fast as possible. Found by the T1.14 stress test:
   * doing the setup here stalled this loop for ~230 ms under load, and Windows (client editions cap
   * the backlog at 200) then refused new connections.
   */
  private void acceptLoop() {
    while (running.get()) {
      Socket socket;
      try {
        socket = serverSocket.accept();
      } catch (IOException e) {
        if (running.get()) {
          log.warn("accept failed: {}", e.toString());
          continue;
        }
        return; // server socket closed by stop()
      }
      Thread.ofVirtual().name("admit").start(() -> admitSafely(socket));
    }
  }

  private void admitSafely(Socket socket) {
    try {
      if (!running.get()) {
        closeQuietly(socket); // accepted just before stop()
        return;
      }
      admit(socket);
    } catch (RuntimeException | IOException e) {
      log.error("Could not set up connection from {}", socket.getRemoteSocketAddress(), e);
      closeQuietly(socket);
    }
  }

  private void admit(Socket socket) throws IOException {
    socket.setTcpNoDelay(true);
    InetAddress ip = socket.getInetAddress();

    if (!connectionPermits.tryAcquire()) {
      stats.connectionRejected();
      reject(socket, "Server is full; try again later");
      return;
    }
    int fromThisIp = connectionsPerIp.merge(ip, 1, Integer::sum);
    if (fromThisIp > config.maxConnectionsPerIp()) {
      releaseIp(ip);
      connectionPermits.release();
      stats.connectionRejected();
      reject(socket, "Too many connections from your address");
      return;
    }

    AtomicBoolean released = new AtomicBoolean();
    ClientConnection[] holder = new ClientConnection[1];
    Runnable onClosed =
        () -> {
          if (released.compareAndSet(false, true)) {
            connections.remove(holder[0]);
            releaseIp(ip);
            connectionPermits.release();
            stats.connectionClosed();
          }
        };
    stats.connectionOpened();
    ClientConnection connection = new ClientConnection(socket, chat, handler, config, onClosed);
    holder[0] = connection;
    connections.add(connection);
    connection.start();
  }

  private void releaseIp(InetAddress ip) {
    connectionsPerIp.computeIfPresent(ip, (key, count) -> count <= 1 ? null : count - 1);
  }

  /** Tells an over-limit client why, without blocking the accept loop. */
  private static void reject(Socket socket, String message) {
    Thread.ofVirtual()
        .start(() -> {
          try (OutputStream out = socket.getOutputStream()) { // closing it closes the socket
            String lines =
                ServerLineCodec.encode(new ServerLine.Err(ErrorCode.E_SERVER_FULL.code(), message))
                    + "\n"
                    + ServerLineCodec.encode(new ServerLine.Bye("server-full"))
                    + "\n";
            out.write(lines.getBytes(StandardCharsets.UTF_8));
            out.flush();
          } catch (IOException ignored) {
            // the client is being turned away anyway
          }
        });
    log.warn("Rejected connection from {}: {}", socket.getRemoteSocketAddress(), message);
  }

  private static void closeQuietly(AutoCloseable closeable) {
    if (closeable == null) {
      return;
    }
    try {
      closeable.close();
    } catch (Exception ignored) {
      // best effort
    }
  }
}
