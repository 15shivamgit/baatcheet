package dev.baatcheet.web.realtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import dev.baatcheet.web.TestUsers;
import dev.baatcheet.web.TestcontainersConfiguration;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.http.MediaType;
import org.springframework.messaging.converter.SimpleMessageConverter;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.simp.stomp.StompFrameHandler;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * T2.05–T2.07 — a real STOMP client over a real WebSocket (04-protocol §3, 06-security §3.3–3.4,
 * §5): connect/authentication, heart-beats, subscription authorization, send rules, frame limit.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@Testcontainers(disabledWithoutDocker = true)
@DisabledIfEnvironmentVariable(named = "BAATCHEET_SKIP_LINUX_CONTAINERS", matches = "true")
class StompIT {

  private static final Duration WAIT = Duration.ofSeconds(5);

  @Autowired private MockMvc mvc;
  @Autowired private Environment environment;
  @Autowired private SimpMessagingTemplate messaging;
  @Autowired private JwtEncoder jwtEncoder;

  private WebSocketStompClient client;
  private ThreadPoolTaskScheduler scheduler;
  private final List<StompSession> sessions = new ArrayList<>();

  @BeforeEach
  void client() {
    scheduler = new ThreadPoolTaskScheduler();
    scheduler.initialize();
    client = new WebSocketStompClient(new StandardWebSocketClient());
    client.setMessageConverter(new SimpleMessageConverter()); // raw bytes; JSON parsed in tests
    client.setTaskScheduler(scheduler);
    client.setDefaultHeartbeat(new long[] {10_000, 10_000});
  }

  @AfterEach
  void close() {
    sessions.stream().filter(StompSession::isConnected).forEach(StompSession::disconnect);
    scheduler.shutdown();
  }

  /** Records ERROR frames, CONNECTED headers and transport errors. */
  private static final class Probe extends StompSessionHandlerAdapter {
    final BlockingQueue<String> errorFrames = new LinkedBlockingQueue<>();
    final BlockingQueue<Throwable> transportErrors = new LinkedBlockingQueue<>();
    volatile StompHeaders connected;

    @Override
    public Type getPayloadType(StompHeaders headers) {
      return byte[].class;
    }

    @Override
    public void afterConnected(StompSession session, StompHeaders headers) {
      connected = headers;
    }

    @Override
    public void handleFrame(StompHeaders headers, Object payload) {
      errorFrames.add(headers.getFirst("message")); // only ERROR frames reach the session handler
    }

    @Override
    public void handleTransportError(StompSession session, Throwable exception) {
      transportErrors.add(exception);
    }
  }

  private String url() {
    return "ws://localhost:" + environment.getRequiredProperty("local.server.port") + "/ws";
  }

  private StompSession connect(String token, Probe probe) throws Exception {
    StompHeaders headers = new StompHeaders();
    headers.add("Authorization", "Bearer " + token);
    StompSession session =
        client
            .connectAsync(url(), new WebSocketHttpHeaders(), headers, probe)
            .get(WAIT.toSeconds(), TimeUnit.SECONDS);
    sessions.add(session);
    return session;
  }

  /** Connects with the given headers and returns the code of the ERROR frame the server sends. */
  private String connectExpectingError(StompHeaders headers) throws Exception {
    Probe probe = new Probe();
    client.connectAsync(url(), new WebSocketHttpHeaders(), headers, probe);
    return probe.errorFrames.poll(WAIT.toSeconds(), TimeUnit.SECONDS);
  }

  private static BlockingQueue<String> subscribe(StompSession session, String destination) {
    BlockingQueue<String> received = new LinkedBlockingQueue<>();
    session.subscribe(
        destination,
        new StompFrameHandler() {
          @Override
          public Type getPayloadType(StompHeaders headers) {
            return byte[].class;
          }

          @Override
          public void handleFrame(StompHeaders headers, Object payload) {
            received.add(new String((byte[]) payload, StandardCharsets.UTF_8));
          }
        });
    return received;
  }

  /**
   * Publishes server-side until the subscription delivers (subscriptions register asynchronously).
   */
  private boolean deliveredTo(BlockingQueue<String> queue, Runnable publish) throws Exception {
    long deadline = System.nanoTime() + WAIT.toNanos();
    while (System.nanoTime() < deadline) {
      publish.run();
      if (queue.poll(100, TimeUnit.MILLISECONDS) != null) {
        queue.clear();
        return true;
      }
    }
    return false;
  }

  /** Subscribes to the caller's error queue and waits until it is live. */
  private BlockingQueue<String> errorsOf(StompSession session, String username) throws Exception {
    BlockingQueue<String> errors = subscribe(session, "/user/queue/errors");
    assertThat(
            deliveredTo(
                errors, () -> messaging.convertAndSendToUser(username, "/queue/errors", "probe")))
        .as("error queue subscription is live")
        .isTrue();
    return errors;
  }

  private String createRoom(String token, String type) throws Exception {
    String slug = TestUsers.newName("rt-").toLowerCase();
    mvc.perform(
            post("/api/v1/rooms")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"slug\":\"%s\",\"name\":\"%s\",\"type\":\"%s\"}"
                        .formatted(slug, slug, type)))
        .andExpect(status().isCreated());
    return slug;
  }

  private static String codeOf(String json) {
    return JsonPath.read(json, "$.code");
  }

  @Test
  @DisplayName("T2.05/T2.06: a valid token connects; heart-beats are negotiated at 10 s")
  void connectsWithValidToken() throws Exception {
    Probe probe = new Probe();
    StompSession session = connect(TestUsers.register(mvc, TestUsers.newName("ws")), probe);

    assertThat(session.isConnected()).isTrue();
    assertThat(probe.connected.getHeartbeat()).containsExactly(10_000, 10_000);
  }

  @Test
  @DisplayName(
      "06-security §5: CONNECT without, with a malformed or with an expired token -> ERROR E_UNAUTHORIZED")
  void rejectsBadTokens() throws Exception {
    assertThat(connectExpectingError(new StompHeaders())).isEqualTo("E_UNAUTHORIZED");

    StompHeaders garbage = new StompHeaders();
    garbage.add("Authorization", "Bearer not-a-jwt");
    assertThat(connectExpectingError(garbage)).isEqualTo("E_UNAUTHORIZED");

    Instant past = Instant.now().minus(Duration.ofHours(2));
    String expired =
        jwtEncoder
            .encode(
                JwtEncoderParameters.from(
                    JwsHeader.with(MacAlgorithm.HS256).build(),
                    JwtClaimsSet.builder()
                        .issuer("baatcheet")
                        .subject("someone")
                        .claim("uid", 1L)
                        .issuedAt(past)
                        .expiresAt(past.plus(Duration.ofHours(1)))
                        .build()))
            .getTokenValue();
    StompHeaders expiredHeaders = new StompHeaders();
    expiredHeaders.add("Authorization", "Bearer " + expired);
    assertThat(connectExpectingError(expiredHeaders)).isEqualTo("E_UNAUTHORIZED");
  }

  @Test
  @DisplayName("T2.07: members receive room events; non-members are refused with E_FORBIDDEN")
  void roomTopicsAreForMembersOnly() throws Exception {
    String aliceName = TestUsers.newName("alice");
    String bobName = TestUsers.newName("bob");
    String alice = TestUsers.register(mvc, aliceName);
    String bob = TestUsers.register(mvc, bobName);
    String slug = createRoom(alice, "PUBLIC");
    String topic = StompDestinations.roomTopic(slug);

    StompSession aliceSession = connect(alice, new Probe());
    BlockingQueue<String> aliceEvents = subscribe(aliceSession, topic);
    assertThat(deliveredTo(aliceEvents, () -> messaging.convertAndSend(topic, "event"))).isTrue();

    StompSession bobSession = connect(bob, new Probe());
    BlockingQueue<String> bobErrors = errorsOf(bobSession, bobName);
    BlockingQueue<String> bobEvents = subscribe(bobSession, topic); // not a member yet

    assertThat(codeOf(bobErrors.poll(WAIT.toSeconds(), TimeUnit.SECONDS))).isEqualTo("E_FORBIDDEN");
    messaging.convertAndSend(topic, "secret");
    assertThat(bobEvents.poll(1, TimeUnit.SECONDS)).isNull();

    // After joining over REST, the same subscription request is accepted.
    mvc.perform(
            put("/api/v1/rooms/" + slug + "/members/me").header("Authorization", "Bearer " + bob))
        .andExpect(status().isNoContent());
    BlockingQueue<String> bobEventsAfterJoin = subscribe(bobSession, topic);
    assertThat(deliveredTo(bobEventsAfterJoin, () -> messaging.convertAndSend(topic, "welcome")))
        .isTrue();
  }

  @Test
  @DisplayName("T2.07: private, unknown and unlisted destinations are refused (deny by default)")
  void denyByDefault() throws Exception {
    String aliceName = TestUsers.newName("alice");
    String alice = TestUsers.register(mvc, aliceName);
    String owner = TestUsers.register(mvc, TestUsers.newName("owner"));
    String privateSlug = createRoom(owner, "PRIVATE");

    StompSession session = connect(alice, new Probe());
    BlockingQueue<String> errors = errorsOf(session, aliceName);
    for (String destination :
        List.of(
            StompDestinations.roomTopic(privateSlug),
            StompDestinations.roomTopic(privateSlug) + "/typing",
            "/topic/rooms/no-such-room",
            "/topic/anything",
            "/queue/somebody-else",
            "/user/" + "owner1/queue/errors")) {
      subscribe(session, destination);
      String error = errors.poll(WAIT.toSeconds(), TimeUnit.SECONDS);
      assertThat(error).as(destination).isNotNull();
      assertThat(codeOf(error)).as(destination).isEqualTo("E_FORBIDDEN");
    }
  }

  @Test
  @DisplayName("06-security §5: clients cannot SEND to topics; other members never see it")
  void cannotSendToTopics() throws Exception {
    String aliceName = TestUsers.newName("alice");
    String alice = TestUsers.register(mvc, aliceName);
    String slug = createRoom(alice, "PUBLIC");
    String topic = StompDestinations.roomTopic(slug);

    StompSession session = connect(alice, new Probe());
    BlockingQueue<String> events = subscribe(session, topic);
    assertThat(deliveredTo(events, () -> messaging.convertAndSend(topic, "ok"))).isTrue();
    BlockingQueue<String> errors = errorsOf(session, aliceName);

    session.send(topic, "forged message".getBytes(StandardCharsets.UTF_8));

    assertThat(codeOf(errors.poll(WAIT.toSeconds(), TimeUnit.SECONDS))).isEqualTo("E_FORBIDDEN");
    assertThat(events.poll(1, TimeUnit.SECONDS)).isNull();
  }

  @Test
  @DisplayName("T2.05: frames over 64 KB close the connection")
  void oversizedFramesAreRejected() throws Exception {
    Probe probe = new Probe();
    StompSession session = connect(TestUsers.register(mvc, TestUsers.newName("big")), probe);

    try {
      session.send("/app/anything", new byte[70 * 1024]);
    } catch (org.springframework.messaging.MessageDeliveryException closedWhileSending) {
      // The server may close the socket (1009, too big) before the client finishes writing.
    }

    long deadline = System.nanoTime() + WAIT.toNanos();
    while (session.isConnected() && System.nanoTime() < deadline) {
      Thread.sleep(50);
    }
    assertThat(session.isConnected()).isFalse();
  }

  @Test
  @DisplayName(
      "T3.05: a SUBSCRIBE with a receipt header is confirmed once registered; refused ones are not")
  void subscriptionReceipts() throws Exception {
    String aliceName = TestUsers.newName("alice");
    String alice = TestUsers.register(mvc, aliceName);
    String slug = createRoom(alice, "PUBLIC");
    String owner = TestUsers.register(mvc, TestUsers.newName("owner"));
    String privateSlug = createRoom(owner, "PRIVATE");
    StompSession session = connect(alice, new Probe());
    BlockingQueue<String> confirmed = new LinkedBlockingQueue<>();

    for (String destination :
        List.of(
            StompDestinations.roomTopic(slug),
            "/user/queue/dm",
            StompDestinations.roomTopic(privateSlug))) {
      StompHeaders headers = new StompHeaders();
      headers.setDestination(destination);
      headers.setReceipt("r-" + destination);
      session
          .subscribe(
              headers,
              new StompFrameHandler() {
                @Override
                public Type getPayloadType(StompHeaders frame) {
                  return byte[].class;
                }

                @Override
                public void handleFrame(StompHeaders frame, Object payload) {}
              })
          .addReceiptTask(() -> confirmed.add(destination));
    }

    List<String> got = new ArrayList<>();
    for (String d; (d = confirmed.poll(2, TimeUnit.SECONDS)) != null; ) {
      got.add(d);
    }
    assertThat(got)
        .containsExactlyInAnyOrder(StompDestinations.roomTopic(slug), "/user/queue/dm")
        .as("the refused private room gets no receipt")
        .doesNotContain(StompDestinations.roomTopic(privateSlug));
  }
}
