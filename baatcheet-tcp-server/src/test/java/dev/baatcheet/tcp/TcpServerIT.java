package dev.baatcheet.tcp;

import static org.assertj.core.api.Assertions.assertThat;

import dev.baatcheet.core.ratelimit.RateLimit;
import dev.baatcheet.core.service.DefaultChatService;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * T1.06–T1.09 end to end over real sockets: every Phase 1 Gherkin scenario from
 * docs/specs/01-requirements.md §2, plus limits, timeouts, slow consumers and shutdown.
 */
class TcpServerIT {

  private TcpChatServer server;

  private static ServerConfig config(int maxConnections, int perIp, Duration idle, int queue) {
    return new ServerConfig(
        "127.0.0.1",
        0, // any free port
        maxConnections,
        perIp,
        4096,
        idle,
        queue,
        RateLimit.UNLIMITED,
        Duration.ofSeconds(2));
  }

  private int start(ServerConfig config) throws IOException {
    Clock clock = Clock.systemUTC();
    server =
        new TcpChatServer(
            config, new DefaultChatService(clock, config.rateLimit(), System::nanoTime), clock);
    server.start();
    return server.port();
  }

  private int start() throws IOException {
    return start(config(100, 100, Duration.ofSeconds(30), 1000));
  }

  @AfterEach
  void stopServer() {
    if (server != null) {
      server.stop();
    }
  }

  private static void await(String what, BooleanSupplier condition) throws InterruptedException {
    long deadline = System.nanoTime() + TestClient.TIMEOUT.toNanos();
    while (!condition.getAsBoolean()) {
      if (System.nanoTime() > deadline) {
        throw new AssertionError("Timed out waiting for: " + what);
      }
      Thread.sleep(10);
    }
  }

  @Test
  @DisplayName("FR-101/102: WELCOME first; chatting before /nick -> E_NOT_REGISTERED")
  void welcomeAndRegistrationRequired() throws IOException {
    int port = start();
    try (TestClient c = TestClient.connect(port)) {
      c.expect("WELCOME baatcheet 1");
      c.send("hello?");
      c.expect("ERR E_NOT_REGISTERED Use /nick <name> first");
      c.send("/nick alice");
      c.expect("OK NICK alice");
      c.expect("JOINED #general alice");
    }
  }

  @Test
  @DisplayName("Gherkin: nickname already taken (FR-102)")
  void nicknameTaken() throws IOException {
    int port = start();
    try (TestClient _ = TestClient.registered(port, "alice");
        TestClient b = TestClient.connect(port)) {
      b.expect("WELCOME baatcheet 1");
      b.send("/nick ALICE");
      b.expect("ERR E_NICK_TAKEN Nickname 'ALICE' is already in use");
      b.send("/join #java");
      b.expect("ERR E_NOT_REGISTERED Use /nick <name> first"); // still unregistered
    }
  }

  @Test
  @DisplayName("04-protocol §1.5: the example session works as written")
  void specExampleSession() throws IOException {
    int port = start();
    try (TestClient alice = TestClient.registered(port, "alice");
        TestClient bob = TestClient.registered(port, "bob")) {
      alice.expect("JOINED #general bob");
      alice.send("/join #java");
      alice.expect("JOINED #java alice");
      bob.send("/join #java");
      bob.expect("JOINED #java bob");
      alice.expect("JOINED #java bob");

      bob.send("hi alice!");
      assertThat(alice.expectPrefix("MSG #java bob ")).endsWith(" hi alice!");
      bob.expectPrefix("MSG #java bob ");

      alice.send("hey bob, records are great");
      assertThat(bob.expectPrefix("MSG #java alice ")).endsWith(" hey bob, records are great");
      alice.expectPrefix("MSG #java alice ");

      alice.send("/msg bob want to pair on T1.08?");
      assertThat(alice.expectPrefix("PM alice bob ")).endsWith(" want to pair on T1.08?");
      bob.expectPrefix("PM alice bob ");

      alice.send("/who");
      alice.expect("WHO #java alice bob");

      alice.send("/quit see you");
      alice.expect("BYE see you");
      alice.expectClosed();
      bob.expect("LEFT #general alice see you");
      bob.expect("LEFT #java alice see you");
    }
  }

  @Test
  @DisplayName("Gherkin: fan-out with per-room ordering (FR-106, NFR-04)")
  void fanOutKeepsTheSameOrderForEveryone() throws Exception {
    int port = start();
    try (TestClient alice = TestClient.registered(port, "alice");
        TestClient bob = TestClient.registered(port, "bob");
        TestClient carol = TestClient.registered(port, "carol")) {
      alice.readUntil("JOINED #general carol");
      bob.readUntil("JOINED #general carol");

      int perSender = 30;
      CompletableFuture<Void> a =
          CompletableFuture.runAsync(() -> {
            for (int i = 0; i < perSender; i++) {
              alice.send("a" + i);
            }
          });
      CompletableFuture<Void> b =
          CompletableFuture.runAsync(() -> {
            for (int i = 0; i < perSender; i++) {
              bob.send("b" + i);
            }
          });
      CompletableFuture.allOf(a, b).get(10, TimeUnit.SECONDS);

      List<String> seenByAlice = messageTexts(alice, 2 * perSender);
      assertThat(seenByAlice).hasSize(60).doesNotHaveDuplicates();
      assertThat(messageTexts(bob, 2 * perSender)).isEqualTo(seenByAlice);
      assertThat(messageTexts(carol, 2 * perSender)).isEqualTo(seenByAlice);
    }
  }

  private static List<String> messageTexts(TestClient client, int count) {
    List<String> texts = new ArrayList<>();
    while (texts.size() < count) {
      String line = client.expectPrefix("MSG #general ");
      texts.add(line.substring(line.lastIndexOf(' ') + 1));
    }
    return texts;
  }

  @Test
  @DisplayName("Gherkin: disconnect cleans up rooms and the nickname (FR-113, FR-116)")
  void disconnectCleansUp() throws IOException {
    int port = start();
    try (TestClient bob = TestClient.registered(port, "bob")) {
      TestClient alice = TestClient.registered(port, "alice");
      bob.expect("JOINED #general alice");
      alice.send("/join #rust");
      alice.expect("JOINED #rust alice");

      alice.close(); // socket closed without /quit

      bob.expect("LEFT #general alice connection-lost");
      bob.send("/rooms");
      bob.expect("ROOMS #general=1");
      try (TestClient _ = TestClient.registered(port, "alice")) {
        bob.expect("JOINED #general alice");
      }
    }
  }

  @Test
  @DisplayName("06-security: over-long lines are rejected, the connection survives")
  void lineTooLong() throws IOException {
    int port = start();
    try (TestClient c = TestClient.registered(port, "alice")) {
      c.sendRaw(("x".repeat(1_000_000) + "\n").getBytes(StandardCharsets.UTF_8));
      c.expect("ERR E_LINE_TOO_LONG Line too long (max 4096 bytes)");
      c.send("/ping");
      c.expectPrefix("PONG ");
    }
  }

  @Test
  @DisplayName("06-security §2.3: terminal escape codes never reach other clients")
  void controlCharactersAreStripped() throws IOException {
    int port = start();
    try (TestClient alice = TestClient.registered(port, "alice");
        TestClient bob = TestClient.registered(port, "bob")) {
      alice.expect("JOINED #general bob");
      alice.send("hi \u001B[2Jthere\u0007");
      String line = bob.expectPrefix("MSG #general alice ");
      assertThat(line).endsWith(" hi [2Jthere").doesNotContain("\u001B", "\u0007");
    }
  }

  @Test
  @DisplayName("idle connections get E_IDLE_TIMEOUT and are closed")
  void idleTimeout() throws IOException {
    int port = start(config(100, 100, Duration.ofMillis(500), 1000));
    try (TestClient c = TestClient.connect(port)) {
      c.expect("WELCOME baatcheet 1");
      c.expect("ERR E_IDLE_TIMEOUT Idle for too long");
      c.expect("BYE idle-timeout");
      c.expectClosed();
    }
  }

  @Test
  @DisplayName("06-security: global connection limit -> E_SERVER_FULL; slot freed on close")
  void serverFull() throws Exception {
    int port = start(config(2, 100, Duration.ofSeconds(30), 1000));
    TestClient first = TestClient.connect(port);
    first.expect("WELCOME baatcheet 1");
    // Connect one at a time: admission runs on a virtual thread per socket (ADR-015), so of two
    // simultaneous connections either may win the last slot. Found by Linux CI.
    try (TestClient second = TestClient.connect(port)) {
      second.expect("WELCOME baatcheet 1");
      TestClient third = TestClient.connect(port);
      third.expect("ERR E_SERVER_FULL Server is full; try again later");
      third.expect("BYE server-full");
      third.expectClosed();

      first.close();
      await("first connection released", () -> server.connectionCount() == 1);
      try (TestClient fourth = TestClient.connect(port)) {
        fourth.expect("WELCOME baatcheet 1");
      }
    }
  }

  @Test
  @DisplayName("06-security: per-IP connection limit")
  void perIpLimit() throws IOException {
    int port = start(config(100, 1, Duration.ofSeconds(30), 1000));
    try (TestClient first = TestClient.connect(port)) {
      first.expect(
          "WELCOME baatcheet 1"); // admitted before the second one connects (see serverFull)
      try (TestClient second = TestClient.connect(port)) {
        second.expect("ERR E_SERVER_FULL Too many connections from your address");
        second.expect("BYE server-full");
      }
    }
  }

  @Test
  @DisplayName("ADR-005: a client that stops reading is dropped; others keep receiving")
  void slowConsumerIsDisconnected() throws Exception {
    int port = start(config(100, 100, Duration.ofSeconds(30), 8));
    try (TestClient lazy = TestClient.connect(port, 4096);
        TestClient flooder = TestClient.registered(port, "flood")) {
      lazy.expect("WELCOME baatcheet 1");
      lazy.send("/nick lazy"); // ...and never reads again
      flooder.readUntil("JOINED #general lazy");

      BlockingQueue<String> received = new LinkedBlockingQueue<>();
      Thread reader =
          Thread.ofVirtual()
              .start(() -> {
                String line;
                while ((line = flooder.nextLine(Duration.ofSeconds(20))) != null) {
                  received.add(line);
                }
              });

      // The queue capacity (8) applies to every client, so the flooder must not become a slow
      // consumer itself: it waits for the echo of each message before sending the next one.
      // Only `lazy`, which never reads, falls behind.
      String big = "x".repeat(1900);
      String left = null;
      for (int i = 0; i < 2000 && left == null; i++) {
        flooder.send(big);
        String line;
        do {
          line = received.poll(5, TimeUnit.SECONDS);
          assertThat(line).as("echo of message %d", i).isNotNull();
          if (line.startsWith("LEFT ")) {
            left = line;
          }
        } while (!line.startsWith("MSG "));
      }
      assertThat(left).isEqualTo("LEFT #general lazy slow-consumer");

      flooder.send("/who");
      assertThat(pollFor(received, "WHO ")).isEqualTo("WHO #general flood");
      reader.interrupt();
    }
  }

  private static String pollFor(BlockingQueue<String> lines, String prefix)
      throws InterruptedException {
    long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
    while (System.nanoTime() < deadline) {
      String line = lines.poll(100, TimeUnit.MILLISECONDS);
      if (line != null && line.startsWith(prefix)) {
        return line;
      }
    }
    return null;
  }

  @Test
  @DisplayName("FR-117: shutdown sends SYS then BYE shutdown and closes every client")
  void gracefulShutdown() throws Exception {
    int port = start();
    try (TestClient alice = TestClient.registered(port, "alice");
        TestClient bob = TestClient.registered(port, "bob")) {
      alice.expect("JOINED #general bob");

      long started = System.nanoTime();
      server.stop();
      assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(3));

      for (TestClient c : List.of(alice, bob)) {
        List<String> lines = c.readUntil("BYE ");
        assertThat(lines).contains("SYS Server is shutting down");
        assertThat(lines.getLast()).isEqualTo("BYE shutdown");
        c.expectClosed();
      }
    }
  }
}
