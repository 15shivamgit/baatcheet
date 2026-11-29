package dev.baatcheet.tcp;

import dev.baatcheet.core.error.ErrorCode;
import dev.baatcheet.core.event.ChatEvent;
import dev.baatcheet.core.event.MemberLeft;
import dev.baatcheet.core.port.SessionSink;
import dev.baatcheet.core.service.ChatService;
import dev.baatcheet.core.service.Session;
import dev.baatcheet.protocol.ServerLine;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

/**
 * One TCP client: a reader and a writer virtual thread around a bounded outbound queue (ADR-004,
 * ADR-005, docs/specs/02-architecture.md §4.2).
 *
 * <ul>
 *   <li><b>Reader</b>: reads bounded lines, hands them to the {@link CommandHandler}; on EOF, idle
 *       timeout or I/O error it ends the session.
 *   <li><b>Writer</b>: takes lines from the queue and writes them; flushes only when the queue is
 *       empty (natural batching); stops after writing {@code BYE} and closes the socket.
 *   <li><b>Outbound queue</b>: {@link #deliver} only {@code offer()}s, so a broadcaster never
 *       blocks on this client. A full queue means a slow consumer: the core disconnects it.
 * </ul>
 *
 * <p>Closing: whoever ends the session (reader, {@code /quit}, shutdown, or the core for a slow
 * consumer) goes through {@link ChatService#disconnect}, which calls {@link #close} exactly once.
 * {@code close} queues {@code BYE}; if the writer cannot finish within a short grace period (e.g.
 * the peer stopped reading), the socket is closed forcibly. Thread-safe.
 */
final class ClientConnection implements SessionSink, Responder {

  private static final Logger log = LoggerFactory.getLogger(ClientConnection.class);
  private static final String SERVER_NAME = "baatcheet";
  private static final int PROTOCOL_VERSION = 1;
  private static final Duration WRITER_GRACE = Duration.ofSeconds(2);
  private static final int WRITE_BUFFER_BYTES = 8192;
  private static final int WRITE_BATCH = 256;
  private static final Set<String> STANDARD_REASONS =
      Set.of(
          MemberLeft.LEFT,
          MemberLeft.QUIT,
          MemberLeft.CONNECTION_LOST,
          MemberLeft.IDLE_TIMEOUT,
          MemberLeft.SLOW_CONSUMER,
          MemberLeft.SHUTDOWN);

  private final Socket socket;
  private final ChatService chat;
  private final CommandHandler handler;
  private final ServerConfig config;
  private final Runnable onClosed;
  private final BlockingQueue<byte[]> outbound; // UTF-8 lines including the newline
  private volatile byte[] byeLine; // identity marks the last line the writer sends
  private final AtomicBoolean closing = new AtomicBoolean();
  private final AtomicBoolean socketClosed = new AtomicBoolean();
  private final CountDownLatch closedLatch = new CountDownLatch(1);
  private volatile Session session;
  private volatile Thread writer;

  /**
   * @param onClosed called exactly once after the socket is closed (releases connection limits)
   */
  ClientConnection(
      Socket socket,
      ChatService chat,
      CommandHandler handler,
      ServerConfig config,
      Runnable onClosed) {
    this.socket = socket;
    this.chat = chat;
    this.handler = handler;
    this.config = config;
    this.onClosed = onClosed;
    this.outbound = new ArrayBlockingQueue<>(config.outboundQueueCapacity());
  }

  /** Registers the session, sends {@code WELCOME} (FR-101) and starts both threads. */
  void start() {
    session = chat.connect(this);
    send(new ServerLine.Welcome(SERVER_NAME, PROTOCOL_VERSION));
    writer = Thread.ofVirtual().name("writer-" + session.id()).start(this::writeLoop);
    Thread.ofVirtual().name("reader-" + session.id()).start(this::readLoop);
    log.info("Session {} connected from {}", session.id(), socket.getRemoteSocketAddress());
  }

  Session session() {
    return session;
  }

  // ---- SessionSink (called by the core, from any thread, possibly under a room lock) ----

  @Override
  public boolean deliver(ChatEvent event) {
    if (closing.get()) {
      return true; // already going away: silently drop
    }
    return outbound.offer(EventLines.wire(event)); // encoded once per broadcast, shared
  }

  @Override
  public void close(String reason) {
    if (!closing.compareAndSet(false, true)) {
      return;
    }
    if (MemberLeft.SLOW_CONSUMER.equals(reason)) {
      outbound.clear(); // make room: the client could not keep up anyway
      outbound.offer(
          encode(new ServerLine.Err(ErrorCode.E_SLOW_CONSUMER.code(), "Too slow; disconnecting")));
    }
    byte[] bye = encode(new ServerLine.Bye(reason));
    byeLine = bye; // set before it is queued, so the writer always recognises it
    if (!outbound.offer(bye)) {
      outbound.clear();
      outbound.offer(bye);
    }
    // Safety net: if the writer is stuck (peer not reading), close the socket anyway.
    Thread.ofVirtual()
        .name("closer-" + session.id())
        .start(() -> {
          awaitWriter(WRITER_GRACE);
          closeSocket();
        });
    if (MemberLeft.SLOW_CONSUMER.equals(reason)) {
      log.warn("Session {} disconnected: outbound queue full (slow consumer)", session.id());
    } else {
      // NFR-07: a /quit message is user content, so only standard reasons are logged verbatim.
      log.info(
          "Session {} closing: {}",
          session.id(),
          STANDARD_REASONS.contains(reason) ? reason : "quit (custom message)");
    }
  }

  // ---- Responder (called by the CommandHandler on the reader thread) ----

  @Override
  public void send(ServerLine line) {
    if (closing.get()) {
      return;
    }
    if (!outbound.offer(encode(line))) {
      end(MemberLeft.SLOW_CONSUMER); // own reader thread, no locks held: safe to disconnect
    }
  }

  @Override
  public void quit(String reason) {
    end(reason);
  }

  // ---- lifecycle ----

  /** Ends the session from the transport side (EOF, idle, quit, shutdown). Idempotent. */
  void end(String reason) {
    chat.disconnect(session, reason); // the core calls close(reason) once
  }

  /** Server shutdown (FR-117): notice, then BYE shutdown. */
  void shutdown() {
    send(new ServerLine.Sys("Server is shutting down"));
    end(MemberLeft.SHUTDOWN);
  }

  /** Waits until the socket is closed. */
  boolean awaitClosed(Duration timeout) throws InterruptedException {
    return closedLatch.await(timeout.toMillis(), TimeUnit.MILLISECONDS);
  }

  /** Closes the socket immediately (end of shutdown grace period). */
  void forceClose() {
    closeSocket();
  }

  private void readLoop() {
    MDC.put("session", Long.toString(session.id()));
    String reason = MemberLeft.CONNECTION_LOST;
    try {
      socket.setSoTimeout((int) Math.min(Integer.MAX_VALUE, config.idleTimeout().toMillis()));
      BoundedLineReader lines =
          new BoundedLineReader(socket.getInputStream(), config.maxLineBytes());
      while (!closing.get()) {
        switch (lines.readLine()) {
          case BoundedLineReader.Result.Line(var text) -> handleLine(text);
          case BoundedLineReader.Result.TooLong() ->
              send(
                  new ServerLine.Err(
                      ErrorCode.E_LINE_TOO_LONG.code(),
                      "Line too long (max %d bytes)".formatted(config.maxLineBytes())));
          case BoundedLineReader.Result.EndOfStream() -> {
            return; // finally: connection-lost
          }
        }
      }
    } catch (SocketTimeoutException e) {
      send(new ServerLine.Err(ErrorCode.E_IDLE_TIMEOUT.code(), "Idle for too long"));
      reason = MemberLeft.IDLE_TIMEOUT;
    } catch (IOException e) {
      log.debug("Session {} read failed: {}", session.id(), e.toString());
    } finally {
      end(reason); // no-op if already closing
      MDC.clear();
    }
  }

  private void handleLine(String text) {
    session.nickname().ifPresent(n -> MDC.put("user", n.value()));
    try {
      handler.handle(session, text, this);
    } catch (IllegalStateException closedMeanwhile) {
      if (!session.isClosed()) {
        throw closedMeanwhile;
      }
    } catch (RuntimeException e) {
      log.error("Session {}: unexpected error handling a command", session.id(), e);
      send(new ServerLine.Err(ErrorCode.E_INTERNAL.code(), ErrorCode.E_INTERNAL.defaultMessage()));
    }
  }

  /**
   * Takes every line that is already waiting (not just one), writes them as bytes and flushes once
   * when the queue is empty: fewer wake-ups and system calls per line under load (T1.14 profile).
   */
  private void writeLoop() {
    MDC.put("session", Long.toString(session.id())); // MDC is per thread: set it here too
    try {
      OutputStream out = new BufferedOutputStream(socket.getOutputStream(), WRITE_BUFFER_BYTES);
      List<byte[]> batch = new ArrayList<>(WRITE_BATCH);
      while (true) {
        batch.add(outbound.take());
        outbound.drainTo(batch, WRITE_BATCH - 1);
        for (byte[] line : batch) {
          out.write(line);
          if (line == byeLine) {
            out.flush();
            return; // BYE is always the last line
          }
        }
        batch.clear();
        if (outbound.isEmpty()) {
          out.flush();
        }
      }
    } catch (IOException e) {
      log.debug("Session {} write failed: {}", session.id(), e.toString());
      end(MemberLeft.CONNECTION_LOST);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    } finally {
      closeSocket();
    }
  }

  private void awaitWriter(Duration timeout) {
    Thread w = writer;
    if (w == null) {
      return;
    }
    try {
      w.join(timeout);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  private void closeSocket() {
    if (!socketClosed.compareAndSet(false, true)) {
      return;
    }
    try {
      socket.close();
    } catch (IOException e) {
      log.debug("Session {} close failed: {}", session.id(), e.toString());
    }
    Thread w = writer;
    if (w != null) {
      w.interrupt(); // in case it is waiting on an empty queue
    }
    closedLatch.countDown();
    onClosed.run();
    log.info("Session {} disconnected", session.id());
  }

  private static byte[] encode(ServerLine line) {
    return EventLines.wire(line);
  }
}
