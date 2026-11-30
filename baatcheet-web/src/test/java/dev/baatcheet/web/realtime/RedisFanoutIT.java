package dev.baatcheet.web.realtime;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import dev.baatcheet.web.BaatcheetWebApplication;
import dev.baatcheet.web.TestUsers;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledIfEnvironmentVariable;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.simp.stomp.StompSession;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * T3.04 — FR-304 / ADR-011: <b>two application instances</b> (two Spring contexts on random ports)
 * share one PostgreSQL and one Redis; a user connected to instance A receives what is sent through
 * instance B — room messages, DMs, typing, read markers — in order, and a member removed through A
 * loses the room on B too. T3.05: presence is shared, including users of a crashed instance. T3.06:
 * the chat rate limit holds across instances.
 */
@Testcontainers(disabledWithoutDocker = true)
@DisabledIfEnvironmentVariable(named = "BAATCHEET_SKIP_LINUX_CONTAINERS", matches = "true")
class RedisFanoutIT {

  private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18");
  private static final GenericContainer<?> REDIS =
      new GenericContainer<>("redis:8.12").withExposedPorts(6379);

  private static Instance a;
  private static Instance b;

  private final List<StompTestClient> clients = new ArrayList<>();
  private final HttpClient http = HttpClient.newHttpClient();

  /** One running application: its port and the beans the STOMP test client needs. */
  private record Instance(String id, ConfigurableApplicationContext context, int port) {

    static Instance start(String id) {
      // Command-line arguments: they win over application.yml (builder "properties" would not).
      ConfigurableApplicationContext context =
          new SpringApplicationBuilder(BaatcheetWebApplication.class)
              .run(
                  "--server.port=0",
                  "--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                  "--spring.datasource.username=" + POSTGRES.getUsername(),
                  "--spring.datasource.password=" + POSTGRES.getPassword(),
                  "--spring.data.redis.host=" + REDIS.getHost(),
                  "--spring.data.redis.port=" + REDIS.getMappedPort(6379),
                  "--baatcheet.events.mode=redis",
                  "--management.health.redis.enabled=true",
                  "--baatcheet.instance-id=" + id,
                  // T3.05: fast heartbeats so a crashed instance is detected within seconds
                  "--baatcheet.presence.heartbeat-interval=500ms",
                  "--baatcheet.presence.instance-ttl=2s",
                  // T3.06: a real chat limit (the suite raises it): a burst of 25, then 1 per
                  // second
                  "--baatcheet.rate-limits.chat-burst=25",
                  "--baatcheet.rate-limits.chat-per-second=1");
      int port = context.getEnvironment().getRequiredProperty("local.server.port", Integer.class);
      return new Instance(id, context, port);
    }

    StompTestClient stomp() {
      return new StompTestClient(
          port,
          context.getBean(SimpMessagingTemplate.class),
          context.getBean(SessionMessaging.class));
    }
  }

  @BeforeAll
  static void start() {
    POSTGRES.start();
    REDIS.start();
    a = Instance.start("app-a");
    b = Instance.start("app-b");
  }

  @AfterAll
  static void stop() {
    if (b != null) b.context().close();
    if (a != null) a.context().close();
    REDIS.stop();
    POSTGRES.stop();
  }

  @BeforeEach
  void noClients() {
    clients.clear();
  }

  @AfterEach
  void closeClients() {
    clients.forEach(StompTestClient::close);
  }

  private StompTestClient stompOn(Instance instance) {
    StompTestClient client = instance.stomp();
    clients.add(client);
    return client;
  }

  // ---- plain HTTP against a running instance ----

  private HttpResponse<String> call(
      Instance on, String method, String path, String token, String json) throws Exception {
    HttpRequest.Builder request =
        HttpRequest.newBuilder(URI.create("http://localhost:" + on.port() + path))
            .header("Content-Type", "application/json")
            .method(
                method,
                json == null
                    ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(json));
    if (token != null) request.header("Authorization", "Bearer " + token);
    return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
  }

  private record User(String name, String token) {}

  private User register(Instance on, String prefix) throws Exception {
    String name = TestUsers.newName(prefix);
    String credentials =
        "{\"username\":\"%s\",\"password\":\"%s\"}".formatted(name, TestUsers.PASSWORD);
    assertThat(call(on, "POST", "/api/v1/auth/register", null, credentials).statusCode())
        .isEqualTo(201);
    HttpResponse<String> login = call(on, "POST", "/api/v1/auth/login", null, credentials);
    return new User(name, JsonPath.read(login.body(), "$.accessToken"));
  }

  private String createRoom(Instance on, User owner, String type) throws Exception {
    String slug = TestUsers.newName("fan-").toLowerCase(Locale.ROOT);
    HttpResponse<String> created =
        call(
            on,
            "POST",
            "/api/v1/rooms",
            owner.token(),
            "{\"slug\":\"%s\",\"name\":\"x\",\"type\":\"%s\"}".formatted(slug, type));
    assertThat(created.statusCode()).isEqualTo(201);
    return slug;
  }

  private void join(Instance on, User user, String slug) throws Exception {
    assertThat(
            call(on, "PUT", "/api/v1/rooms/" + slug + "/members/me", user.token(), null)
                .statusCode())
        .isEqualTo(204);
  }

  private static String message(String content) {
    return "{\"clientMsgId\":\"%s\",\"content\":\"%s\",\"type\":\"TEXT\"}"
        .formatted(UUID.randomUUID(), content);
  }

  /** The next event of the given type (other events, e.g. member.joined, are skipped). */
  private static String nextOfType(BlockingQueue<String> queue, String type, Duration wait)
      throws Exception {
    long deadline = System.nanoTime() + wait.toNanos();
    while (System.nanoTime() < deadline) {
      String frame = StompTestClient.next(queue, Duration.ofNanos(deadline - System.nanoTime()));
      if (frame != null && type.equals(JsonPath.read(frame, "$.type"))) return frame;
    }
    return null;
  }

  @Test
  @DisplayName("FR-304: a room message sent through B reaches a member connected to A")
  void roomMessagesCrossInstances() throws Exception {
    User alice = register(a, "alice");
    User bob = register(b, "bob");
    String slug = createRoom(a, alice, "PUBLIC");
    join(b, bob, slug);

    StompTestClient onA = stompOn(a);
    BlockingQueue<String> aliceHears =
        onA.topic(onA.connect(alice.token()), StompDestinations.roomTopic(slug));
    StompTestClient onB = stompOn(b);
    StompSession bobSession = onB.connect(bob.token());
    BlockingQueue<String> bobAcks = onB.userQueue(bobSession, bob.name(), "/queue/acks");

    StompTestClient.send(bobSession, "/app/rooms/" + slug + "/messages", message("from b"));

    assertThat(StompTestClient.next(bobAcks)).isNotNull();
    String event = nextOfType(aliceHears, "message.created", StompTestClient.WAIT);
    assertThat(event).isNotNull();
    assertThat(JsonPath.<String>read(event, "$.data.content")).isEqualTo("from b");
    assertThat(JsonPath.<String>read(event, "$.origin")).isEqualTo("app-b");
  }

  @Test
  @DisplayName("FR-304: a DM sent through B reaches the recipient on A")
  void directMessagesCrossInstances() throws Exception {
    User alice = register(a, "alice");
    User bob = register(b, "bob");
    StompTestClient onA = stompOn(a);
    StompSession aliceSession = onA.connect(alice.token());
    BlockingQueue<String> aliceDms = onA.userQueue(aliceSession, alice.name(), "/queue/dm");
    StompSession bobSession = stompOn(b).connect(bob.token());

    StompTestClient.send(bobSession, "/app/dm/" + alice.name() + "/messages", message("psst"));

    String event = nextOfType(aliceDms, "message.created", StompTestClient.WAIT);
    assertThat(event).isNotNull();
    assertThat(JsonPath.<String>read(event, "$.data.sender")).isEqualTo(bob.name());
  }

  @Test
  @DisplayName("typing through B and a read marker set on B reach the user's session on A")
  void typingAndReadMarkersCrossInstances() throws Exception {
    User alice = register(a, "alice");
    User bob = register(b, "bob");
    String slug = createRoom(a, alice, "PUBLIC");
    join(b, bob, slug);

    StompTestClient onA = stompOn(a);
    StompSession aliceOnA = onA.connect(alice.token());
    BlockingQueue<String> typingOnA = onA.topic(aliceOnA, StompDestinations.roomTypingTopic(slug));
    BlockingQueue<String> notesOnA = onA.userQueue(aliceOnA, alice.name(), "/queue/notifications");
    StompTestClient onB = stompOn(b);
    StompSession bobOnB = onB.connect(bob.token());
    StompSession aliceOnB = onB.connect(alice.token());
    BlockingQueue<String> bobAcks = onB.userQueue(bobOnB, bob.name(), "/queue/acks");

    StompTestClient.send(bobOnB, "/app/rooms/" + slug + "/typing", "{\"typing\":true}");
    assertThat(nextOfType(typingOnA, "typing", StompTestClient.WAIT)).contains(bob.name());

    StompTestClient.send(bobOnB, "/app/rooms/" + slug + "/messages", message("read me"));
    long id = ((Number) JsonPath.read(StompTestClient.next(bobAcks), "$.messageId")).longValue();
    StompTestClient.send(
        aliceOnB, "/app/rooms/" + slug + "/read", "{\"lastReadMessageId\":" + id + "}");
    String read = nextOfType(notesOnA, "read.updated", StompTestClient.WAIT);
    assertThat(read).isNotNull();
    assertThat(((Number) JsonPath.read(read, "$.data.lastReadMessageId")).longValue())
        .isEqualTo(id);
  }

  @Test
  @DisplayName("06-security §3.4: a member removed through A stops receiving the room on B")
  void revocationCrossesInstances() throws Exception {
    User alice = register(a, "alice");
    User bob = register(b, "bob");
    String slug = createRoom(a, alice, "PRIVATE");
    assertThat(
            call(a, "PUT", "/api/v1/rooms/" + slug + "/members/" + bob.name(), alice.token(), null)
                .statusCode())
        .isEqualTo(204);
    StompTestClient onB = stompOn(b);
    BlockingQueue<String> bobHears =
        onB.topic(onB.connect(bob.token()), StompDestinations.roomTopic(slug));
    StompSession aliceOnA = stompOn(a).connect(alice.token());

    assertThat(
            call(
                    a,
                    "DELETE",
                    "/api/v1/rooms/" + slug + "/members/" + bob.name(),
                    alice.token(),
                    null)
                .statusCode())
        .isEqualTo(204);
    assertThat(nextOfType(bobHears, "member.left", StompTestClient.WAIT)).contains("removed");

    StompTestClient.send(aliceOnA, "/app/rooms/" + slug + "/messages", message("secret"));
    assertThat(nextOfType(bobHears, "message.created", StompTestClient.QUIET))
        .as("bob was removed: nothing more on B")
        .isNull();
  }

  @Test
  @DisplayName("NFR-04: 20 rapid messages through B arrive on A in order")
  void orderSurvivesTheChannel() throws Exception {
    User alice = register(a, "alice");
    User bob = register(b, "bob");
    String slug = createRoom(a, alice, "PUBLIC");
    join(b, bob, slug);
    StompTestClient onA = stompOn(a);
    BlockingQueue<String> aliceHears =
        onA.topic(onA.connect(alice.token()), StompDestinations.roomTopic(slug));
    StompSession bobSession = stompOn(b).connect(bob.token());

    for (int i = 0; i < 20; i++) {
      StompTestClient.send(bobSession, "/app/rooms/" + slug + "/messages", message("m" + i));
    }

    long previous = 0;
    for (int i = 0; i < 20; i++) {
      String event = nextOfType(aliceHears, "message.created", StompTestClient.WAIT);
      assertThat(event).as("message %d", i).isNotNull();
      assertThat(JsonPath.<String>read(event, "$.data.content")).isEqualTo("m" + i);
      long id = ((Number) JsonPath.read(event, "$.data.id")).longValue();
      assertThat(id).isGreaterThan(previous);
      previous = id;
    }
  }

  @Test
  @DisplayName("T3.06: the chat limit holds when a user's messages alternate between A and B")
  void rateLimitHoldsAcrossInstances() throws Exception {
    User alice = register(a, "alice");
    String slug = createRoom(a, alice, "PUBLIC");
    StompTestClient onA = stompOn(a);
    StompSession sessionA = onA.connect(alice.token());
    StompTestClient onB = stompOn(b);
    StompSession sessionB = onB.connect(alice.token());
    List<BlockingQueue<String>> acks =
        List.of(
            onA.userQueue(sessionA, alice.name(), "/queue/acks"),
            onB.userQueue(sessionB, alice.name(), "/queue/acks"));
    List<BlockingQueue<String>> errors =
        List.of(
            onA.userQueue(sessionA, alice.name(), "/queue/errors"),
            onB.userQueue(sessionB, alice.name(), "/queue/errors"));

    // 30 messages, every other one through B: each instance sees 15, below its own burst of 25 —
    // only a shared limit refuses any.
    long started = System.nanoTime();
    for (int i = 0; i < 30; i++) {
      StompTestClient.send(
          i % 2 == 0 ? sessionA : sessionB, "/app/rooms/" + slug + "/messages", message("r" + i));
    }
    int accepted = 0;
    int refused = 0;
    long deadline = System.nanoTime() + StompTestClient.WAIT.toNanos();
    while (accepted + refused < 30 && System.nanoTime() < deadline) {
      for (int side = 0; side < 2; side++) {
        if (acks.get(side).poll() != null) accepted++;
        String error = errors.get(side).poll();
        if (error != null) {
          assertThat(JsonPath.<String>read(error, "$.code")).isEqualTo("E_RATE_LIMITED");
          refused++;
        }
      }
      Thread.sleep(5);
    }
    long seconds = Duration.ofNanos(System.nanoTime() - started).toSeconds();

    assertThat(accepted + refused).as("an answer for every message").isEqualTo(30);
    // burst 25, plus at most one more per second that passed meanwhile
    assertThat(accepted).isBetween(25, 25 + (int) seconds + 1);
    assertThat(accepted).as("limited across instances, not per instance").isLessThan(30);
  }

  // ---- T3.05: presence across instances ----

  private String profile(Instance on, String token, String username) throws Exception {
    HttpResponse<String> response = call(on, "GET", "/api/v1/users/" + username, token, null);
    assertThat(response.statusCode()).isEqualTo(200);
    return response.body();
  }

  /** The next presence event about {@code username}, from a /topic/presence queue. */
  private static String presenceOf(BlockingQueue<String> queue, String username, Duration wait)
      throws Exception {
    long deadline = System.nanoTime() + wait.toNanos();
    while (System.nanoTime() < deadline) {
      String frame = StompTestClient.next(queue, Duration.ofNanos(deadline - System.nanoTime()));
      if (frame != null && username.equals(JsonPath.read(frame, "$.data.username"))) return frame;
    }
    return null;
  }

  @Test
  @DisplayName(
      "FR-302/T3.05: online on A is online on B; one tab per instance, closing one keeps it")
  void presenceCrossesInstances() throws Exception {
    User watcher = register(b, "watcher");
    User alice = register(a, "alice");
    StompTestClient onB = stompOn(b);
    BlockingQueue<String> presence =
        onB.topic(onB.connect(watcher.token()), StompDestinations.PRESENCE);

    StompSession tabOnA = stompOn(a).connect(alice.token());
    String online = presenceOf(presence, alice.name(), StompTestClient.WAIT);
    assertThat(online).contains("presence.online");
    assertThat(((Number) JsonPath.read(online, "$.data.version")).longValue()).isPositive();
    assertThat((boolean) JsonPath.read(profile(b, watcher.token(), alice.name()), "$.online"))
        .as("instance B sees a user connected to A")
        .isTrue();

    StompSession tabOnB = onB.connect(alice.token());
    tabOnA.disconnect();
    assertThat(presenceOf(presence, alice.name(), StompTestClient.QUIET))
        .as("still connected on B")
        .isNull();
    tabOnB.disconnect();
    String offline = presenceOf(presence, alice.name(), StompTestClient.WAIT);
    assertThat(offline).contains("presence.offline");
    String seen = profile(a, watcher.token(), alice.name());
    assertThat((boolean) JsonPath.read(seen, "$.online")).isFalse();
    assertThat(JsonPath.<String>read(seen, "$.lastSeenAt"))
        .isEqualTo(JsonPath.<String>read(offline, "$.data.lastSeenAt"));
  }

  @Test
  @DisplayName("T3.05: the users of a crashed instance (no heartbeat) go offline within seconds")
  void crashedInstanceIsRepaired() throws Exception {
    User watcher = register(b, "watcher");
    User ghostUser = register(a, "ghost");
    long id =
        a.context()
            .getBean(dev.baatcheet.web.persistence.UserRepository.class)
            .findByUsernameKey(ghostUser.name().toLowerCase(Locale.ROOT))
            .orElseThrow()
            .getId();
    // Listen first: a live instance repairs within half a second of the keys appearing.
    StompTestClient onB = stompOn(b);
    BlockingQueue<String> presence =
        onB.topic(onB.connect(watcher.token()), StompDestinations.PRESENCE);
    // A session that belonged to an instance which died without telling anyone.
    var redis = a.context().getBean(org.springframework.data.redis.core.StringRedisTemplate.class);
    // (The instance is registered last: a repair in between must not see it without sessions.)
    redis.opsForSet().add("presence:user:" + id, "crashed-app|s1");
    redis
        .opsForSet()
        .add("presence:inst-sessions:crashed-app", id + "|" + ghostUser.name() + "|s1");
    redis.opsForSet().add("presence:instances", "crashed-app");

    String offline = presenceOf(presence, ghostUser.name(), Duration.ofSeconds(10));

    assertThat(offline).as("repaired by a live instance").contains("presence.offline");
    assertThat((boolean) JsonPath.read(profile(b, watcher.token(), ghostUser.name()), "$.online"))
        .isFalse();
    assertThat(redis.opsForSet().isMember("presence:instances", "crashed-app")).isFalse();
  }
}
