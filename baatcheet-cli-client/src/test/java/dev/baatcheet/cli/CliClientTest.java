package dev.baatcheet.cli;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PipedReader;
import java.io.PipedWriter;
import java.io.PrintStream;
import java.io.Writer;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * T1.11 — the whole client against a scripted fake server: the test plays the server over a real
 * socket and types on a piped "keyboard".
 */
class CliClientTest {

  private final ServerSocket serverSocket;
  private final ByteArrayOutputStream screenBytes = new ByteArrayOutputStream();
  private final PrintStream screen = new PrintStream(screenBytes, true, StandardCharsets.UTF_8);
  private final PipedWriter typing = new PipedWriter();
  private final BufferedReader keyboard;

  CliClientTest() throws IOException {
    serverSocket = new ServerSocket(0, 10, InetAddress.getLoopbackAddress());
    keyboard = new BufferedReader(new PipedReader(typing));
  }

  @AfterEach
  void cleanUp() throws IOException {
    serverSocket.close();
  }

  /** The test's side of the connection. */
  private record FakeServer(Socket socket, BufferedReader in, Writer out) {
    void send(String line) throws IOException {
      out.write(line + "\n");
      out.flush();
    }

    String read() throws IOException {
      return in.readLine();
    }
  }

  private CompletableFuture<Integer> startClient(Optional<String> nick, Duration pingInterval) {
    ClientOptions options =
        new ClientOptions("127.0.0.1", serverSocket.getLocalPort(), nick, false, pingInterval);
    CliClient client =
        new CliClient(options, keyboard, screen, new Renderer(false, ZoneOffset.UTC));
    return CompletableFuture.supplyAsync(client::run);
  }

  private FakeServer accept() throws IOException {
    serverSocket.setSoTimeout(5_000);
    Socket s = serverSocket.accept();
    s.setSoTimeout(5_000);
    return new FakeServer(
        s,
        new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8)),
        new OutputStreamWriter(s.getOutputStream(), StandardCharsets.UTF_8));
  }

  private List<String> screenLines() {
    return screenBytes.toString(StandardCharsets.UTF_8).lines().toList();
  }

  private void type(String line) throws IOException {
    typing.write(line + "\n");
    typing.flush();
  }

  @Test
  @DisplayName("FR-118: --nick registers, typed lines are sent, output is rendered and sanitized")
  void fullSession() throws Exception {
    CompletableFuture<Integer> exit = startClient(Optional.of("alice"), Duration.ofMinutes(10));
    FakeServer server = accept();

    server.send("WELCOME baatcheet 1");
    assertThat(server.read()).isEqualTo("/nick alice");
    server.send("OK NICK alice");
    server.send("JOINED #general alice");

    type("नमस्ते 👋");
    assertThat(server.read()).isEqualTo("नमस्ते 👋");
    server.send("MSG #general alice 2026-11-29T10:15:30.123Z नमस्ते 👋 \u001B[2J");
    server.send("FUTURE something new"); // unknown line type: shown, never crashes

    typing.close(); // end of keyboard input -> /quit
    assertThat(server.read()).isEqualTo("/quit");
    server.send("BYE quit");

    assertThat(exit.get(5, TimeUnit.SECONDS)).isZero();
    assertThat(screenLines())
        .containsExactly(
            "* Connected to baatcheet (protocol 1). Type /nick <name> to start, /help for commands.",
            "* You are now known as alice",
            "--> alice joined #general",
            "[10:15] #general <alice> नमस्ते 👋 [2J",
            "? FUTURE something new",
            "* Disconnected: quit");
  }

  @Test
  @DisplayName("FR-114: automatic pings keep the connection alive; their PONGs are hidden")
  void autoPingRepliesAreHidden() throws Exception {
    CompletableFuture<Integer> exit = startClient(Optional.empty(), Duration.ofMillis(300));
    FakeServer server = accept();

    server.send("WELCOME baatcheet 1");
    server.send("PONG 2026-11-29T10:15:30.123Z"); // not asked for by an auto-ping: shown
    assertThat(server.read()).isEqualTo("/ping"); // the automatic ping
    server.send("PONG 2026-11-29T10:15:30.500Z"); // reply to it: hidden
    server.send("BYE quit");

    assertThat(exit.get(5, TimeUnit.SECONDS)).isZero();
    assertThat(screenLines())
        .containsExactly(
            "* Connected to baatcheet (protocol 1). Type /nick <name> to start, /help for commands.",
            "* pong",
            "* Disconnected: quit");
  }

  @Test
  @DisplayName("the client exits cleanly when the server closes without BYE")
  void serverClosesWithoutBye() throws Exception {
    CompletableFuture<Integer> exit = startClient(Optional.empty(), Duration.ofMinutes(10));
    FakeServer server = accept();
    server.send("WELCOME baatcheet 1");
    server.socket().close();

    assertThat(exit.get(5, TimeUnit.SECONDS)).isZero();
    assertThat(screenLines()).last().isEqualTo("* Connection closed by the server");
  }

  @Test
  @DisplayName("a byte order mark from the shell never hides a command (found in manual testing)")
  void byteOrderMarkIsStrippedFromInput() throws Exception {
    CompletableFuture<Integer> exit = startClient(Optional.empty(), Duration.ofMinutes(10));
    FakeServer server = accept();
    server.send("WELCOME baatcheet 1");

    type("﻿/nick alice");
    assertThat(server.read()).isEqualTo("/nick alice");
    server.send("BYE quit");
    assertThat(exit.get(5, TimeUnit.SECONDS)).isZero();
    assertThat(CliClient.stripByteOrderMark("plain")).isEqualTo("plain");
  }

  @Test
  @DisplayName("an unreachable server gives a clear error and exit code 1")
  void unreachableServer() throws Exception {
    int port = serverSocket.getLocalPort();
    serverSocket.close(); // nothing listens there any more

    ClientOptions options =
        new ClientOptions("127.0.0.1", port, Optional.empty(), false, Duration.ofMinutes(1));
    int exit = new CliClient(options, keyboard, screen, new Renderer(false, ZoneOffset.UTC)).run();

    assertThat(exit).isEqualTo(1);
    assertThat(screenLines())
        .singleElement()
        .asString()
        .startsWith("! Cannot connect to 127.0.0.1:" + port);
  }
}
