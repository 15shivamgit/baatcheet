package dev.baatcheet.cli;

import dev.baatcheet.protocol.ServerLine;
import dev.baatcheet.protocol.ServerLineCodec;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.Console;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintStream;
import java.io.Writer;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.ZoneId;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Terminal client for the Baatcheet Text Protocol (FR-118).
 *
 * <p>Three virtual threads: <b>input</b> (keyboard → socket), <b>receiver</b> (socket → {@link
 * Renderer} → screen) and <b>pinger</b> (an automatic {@code /ping} every 60 s so the server's idle
 * timeout never fires, FR-114; its {@code PONG} replies are not shown). The main thread waits until
 * the server sends {@code BYE} or closes the connection. End of keyboard input (Ctrl+Z / Ctrl+D)
 * sends {@code /quit}.
 */
public final class CliClient {

  private static final int CONNECT_TIMEOUT_MILLIS = 5_000;

  private final ClientOptions options;
  private final BufferedReader keyboard;
  private final PrintStream screen;
  private final Renderer renderer;
  private final CountDownLatch finished = new CountDownLatch(1);
  private final AtomicInteger pendingAutoPings = new AtomicInteger();
  private Writer toServer;

  CliClient(ClientOptions options, BufferedReader keyboard, PrintStream screen, Renderer renderer) {
    this.options = Objects.requireNonNull(options, "options");
    this.keyboard = Objects.requireNonNull(keyboard, "keyboard");
    this.screen = Objects.requireNonNull(screen, "screen");
    this.renderer = Objects.requireNonNull(renderer, "renderer");
  }

  public static void main(String[] args) {
    if (ClientOptions.wantsHelp(args)) {
      System.out.print(ClientOptions.USAGE);
      return;
    }
    Console console = System.console();
    boolean terminal = console != null && console.isTerminal();
    ClientOptions options;
    try {
      options = ClientOptions.parse(args, terminal);
    } catch (IllegalArgumentException e) {
      System.err.println(e.getMessage());
      System.err.print(ClientOptions.USAGE);
      System.exit(2);
      return;
    }
    Charset inputCharset = console != null ? console.charset() : Charset.defaultCharset();
    BufferedReader keyboard = new BufferedReader(new InputStreamReader(System.in, inputCharset));
    Renderer renderer = new Renderer(options.color(), ZoneId.systemDefault());
    System.exit(new CliClient(options, keyboard, System.out, renderer).run());
  }

  /**
   * Connects and runs until the session ends.
   *
   * @return process exit code: 0 after a normal session, 1 if the server cannot be reached
   */
  int run() {
    Socket socket = new Socket();
    try {
      socket.connect(new InetSocketAddress(options.host(), options.port()), CONNECT_TIMEOUT_MILLIS);
    } catch (IOException e) {
      closeQuietly(socket);
      print(
          renderer.error(
              "Cannot connect to %s:%d (%s)"
                  .formatted(options.host(), options.port(), e.getMessage())));
      return 1;
    }
    try (socket) {
      toServer =
          new BufferedWriter(
              new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8));
      BufferedReader fromServer =
          new BufferedReader(
              new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
      options.nick().ifPresent(nick -> send("/nick " + nick));

      Thread.ofVirtual().name("receiver").start(() -> receiveLoop(fromServer));
      Thread.ofVirtual().name("input").start(this::inputLoop);
      Thread pinger = Thread.ofVirtual().name("pinger").start(this::pingLoop);
      finished.await();
      pinger.interrupt();
      return 0;
    } catch (IOException e) {
      print(renderer.error("Connection failed: " + e.getMessage()));
      return 1;
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return 1;
    }
  }

  private void receiveLoop(BufferedReader fromServer) {
    boolean bye = false;
    try {
      String raw;
      while (!bye && (raw = fromServer.readLine()) != null) {
        Optional<ServerLine> decoded = ServerLineCodec.decode(raw);
        if (decoded.isEmpty()) {
          print(renderer.unknown(raw));
          continue;
        }
        ServerLine line = decoded.get();
        if (line instanceof ServerLine.Pong && isReplyToAutoPing()) {
          continue;
        }
        renderer.render(line).ifPresent(this::print);
        bye = line instanceof ServerLine.Bye;
      }
      if (!bye) {
        print(renderer.notice("Connection closed by the server"));
      }
    } catch (IOException e) {
      print(renderer.notice("Connection lost: " + e.getMessage()));
    } finally {
      finished.countDown();
    }
  }

  private boolean isReplyToAutoPing() {
    return pendingAutoPings.getAndUpdate(n -> Math.max(0, n - 1)) > 0;
  }

  private void inputLoop() {
    try {
      String line;
      while ((line = keyboard.readLine()) != null) {
        if (finished.getCount() == 0) {
          return;
        }
        send(stripByteOrderMark(line));
      }
    } catch (IOException e) {
      // keyboard gone: fall through to /quit
    }
    send("/quit");
  }

  /**
   * Some shells (e.g. Windows PowerShell 5.1 when piping) put an invisible byte order mark (U+FEFF)
   * before the first line; it would turn {@code /join} into plain text.
   */
  static String stripByteOrderMark(String line) {
    return line.startsWith("﻿") ? line.substring(1) : line;
  }

  private void pingLoop() {
    try {
      while (true) {
        Thread.sleep(options.pingInterval());
        pendingAutoPings.incrementAndGet();
        send("/ping");
      }
    } catch (InterruptedException e) {
      // session over
    }
  }

  /** Sends one line; called by the input and pinger threads, hence synchronized. */
  private synchronized void send(String line) {
    try {
      toServer.write(line);
      toServer.write('\n');
      toServer.flush();
    } catch (IOException e) {
      // the receiver notices the broken connection and ends the session
    }
  }

  private synchronized void print(String text) {
    screen.println(text);
    screen.flush();
  }

  private static void closeQuietly(Socket socket) {
    try {
      socket.close();
    } catch (IOException ignored) {
      // nothing useful to do
    }
  }
}
