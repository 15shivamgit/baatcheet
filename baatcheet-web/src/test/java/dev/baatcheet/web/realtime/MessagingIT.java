package dev.baatcheet.web.realtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import dev.baatcheet.core.domain.MessageType;
import dev.baatcheet.web.TestUsers;
import dev.baatcheet.web.TestcontainersConfiguration;
import dev.baatcheet.web.message.MessageStored;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.messaging.converter.SimpleMessageConverter;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.simp.stomp.StompFrameHandler;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * T2.08 — sending messages over STOMP (FR-207, FR-208, FR-210, NFR-04): persist then publish, acks,
 * idempotent resends, validation errors, membership events and per-sender ordering.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@Testcontainers(disabledWithoutDocker = true)
@DisabledIfEnvironmentVariable(named = "BAATCHEET_SKIP_LINUX_CONTAINERS", matches = "true")
class MessagingIT {

  private static final Duration WAIT = Duration.ofSeconds(5);
  private static final Duration QUIET = Duration.ofSeconds(1);

  @Autowired private MockMvc mvc;
  @Autowired private Environment environment;
  @Autowired private SimpMessagingTemplate messaging;
  @Autowired private ApplicationEventPublisher events;
  @Autowired private TransactionTemplate transactions;
  @Autowired private DataSource dataSource;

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
  }

  @AfterEach
  void close() {
    sessions.stream().filter(StompSession::isConnected).forEach(StompSession::disconnect);
    scheduler.shutdown();
  }

  // ---- a connected user with live subscriptions ----

  /** A user's STOMP session with its acks, errors and the events of one room. */
  private final class Chatter {
    final String name;
    final String token;
    final StompSession session;
    final BlockingQueue<String> acks;
    final BlockingQueue<String> errors;
    BlockingQueue<String> events;

    Chatter(String prefix) throws Exception {
      name = TestUsers.newName(prefix);
      token = TestUsers.register(mvc, name);
      StompHeaders headers = new StompHeaders();
      headers.add("Authorization", "Bearer " + token);
      session =
          client
              .connectAsync(url(), new WebSocketHttpHeaders(), headers, new Quiet())
              .get(WAIT.toSeconds(), TimeUnit.SECONDS);
      sessions.add(session);
      acks =
          live(
              session,
              "/user/queue/acks",
              () -> messaging.convertAndSendToUser(name, "/queue/acks", "probe"));
      errors =
          live(
              session,
              "/user/queue/errors",
              () -> messaging.convertAndSendToUser(name, "/queue/errors", "probe"));
    }

    /** Subscribes to the room topic (the user must be a member) and waits until it is live. */
    Chatter watching(String slug) throws Exception {
      String topic = StompDestinations.roomTopic(slug);
      events = live(session, topic, () -> messaging.convertAndSend(topic, "probe"));
      return this;
    }

    void send(String slug, String json) {
      StompHeaders headers = new StompHeaders();
      headers.setDestination("/app/rooms/" + slug + "/messages");
      headers.setContentType(org.springframework.util.MimeTypeUtils.APPLICATION_JSON);
      session.send(headers, json.getBytes(StandardCharsets.UTF_8));
    }

    UUID sendText(String slug, String content) {
      UUID id = UUID.randomUUID();
      send(slug, message(id, content, "TEXT"));
      return id;
    }
  }

  private static final class Quiet extends StompSessionHandlerAdapter {
    @Override
    public Type getPayloadType(StompHeaders headers) {
      return byte[].class;
    }
  }

  private String url() {
    return "ws://localhost:" + environment.getRequiredProperty("local.server.port") + "/ws";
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

  /** Subscribes and publishes probes until one arrives (subscriptions register asynchronously). */
  private static BlockingQueue<String> live(
      StompSession session, String destination, Runnable probe) throws Exception {
    BlockingQueue<String> queue = subscribe(session, destination);
    long deadline = System.nanoTime() + WAIT.toNanos();
    while (System.nanoTime() < deadline) {
      probe.run();
      if (queue.poll(100, TimeUnit.MILLISECONDS) != null) {
        return queue;
      }
    }
    throw new AssertionError("subscription to " + destination + " never became live");
  }

  /** The next JSON frame (late probes are skipped), or null if none arrives within {@code wait}. */
  private static String next(BlockingQueue<String> queue, Duration wait) throws Exception {
    long deadline = System.nanoTime() + wait.toNanos();
    long left;
    while ((left = deadline - System.nanoTime()) > 0) {
      String frame = queue.poll(left, TimeUnit.NANOSECONDS);
      if (frame != null && frame.startsWith("{")) {
        return frame;
      }
    }
    return null;
  }

  private static String next(BlockingQueue<String> queue) throws Exception {
    String frame = next(queue, WAIT);
    assertThat(frame).as("frame within " + WAIT).isNotNull();
    return frame;
  }

  private static String message(UUID clientMsgId, String content, String type) {
    return "{\"clientMsgId\":\"%s\",\"content\":\"%s\",\"type\":\"%s\"}"
        .formatted(clientMsgId, content, type);
  }

  private static <T> T at(String json, String path) {
    return JsonPath.read(json, path);
  }

  private static long longAt(String json, String path) {
    return ((Number) JsonPath.read(json, path)).longValue();
  }

  private String createRoom(Chatter owner, String type) throws Exception {
    String slug = TestUsers.newName("msg-").toLowerCase();
    mvc.perform(
            post("/api/v1/rooms")
                .header("Authorization", "Bearer " + owner.token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    "{\"slug\":\"%s\",\"name\":\"%s\",\"type\":\"%s\"}"
                        .formatted(slug, slug, type)))
        .andExpect(status().isCreated());
    return slug;
  }

  /** A public room owned by {@code owner}, whose events {@code owner} is watching. */
  private String ownRoom(Chatter owner) throws Exception {
    String slug = createRoom(owner, "PUBLIC");
    owner.watching(slug);
    return slug;
  }

  private void join(Chatter user, String slug) throws Exception {
    mvc.perform(
            put("/api/v1/rooms/" + slug + "/members/me")
                .header("Authorization", "Bearer " + user.token))
        .andExpect(status().isNoContent());
  }

  private long storedRows(UUID clientMsgId) {
    return JdbcClient.create(dataSource)
        .sql("SELECT count(*) FROM messages WHERE client_msg_id = :id")
        .param("id", clientMsgId)
        .query(Long.class)
        .single();
  }

  // ---- tests ----

  @Test
  @DisplayName(
      "FR-207/208: a message is stored, broadcast to every member, and acked to the sender")
  void sendBroadcastsAndAcks() throws Exception {
    Chatter alice = new Chatter("alice");
    Chatter bob = new Chatter("bob");
    String slug = createRoom(alice, "PUBLIC");
    join(bob, slug);
    alice.watching(slug);
    bob.watching(slug);

    UUID id = alice.sendText(slug, "namaste sabko");

    String ack = next(alice.acks);
    assertThat(at(ack, "$.clientMsgId").toString()).isEqualTo(id.toString());
    assertThat(at(ack, "$.room").toString()).isEqualTo(slug);
    long messageId = longAt(ack, "$.messageId");
    assertThat(messageId).isPositive();
    String createdAt = at(ack, "$.createdAt");
    assertThat(Instant.parse(createdAt).getNano() % 1_000_000).isZero(); // milliseconds

    for (Chatter member : List.of(alice, bob)) {
      String event = next(member.events);
      assertThat((int) at(event, "$.v")).isEqualTo(1);
      assertThat(at(event, "$.type").toString()).isEqualTo("message.created");
      assertThat(at(event, "$.room").toString()).isEqualTo(slug);
      assertThat(at(event, "$.eventId").toString()).isNotBlank();
      assertThat(at(event, "$.origin").toString()).isNotBlank();
      assertThat(longAt(event, "$.data.id")).isEqualTo(messageId);
      assertThat(at(event, "$.data.sender").toString()).isEqualTo(alice.name);
      assertThat(at(event, "$.data.type").toString()).isEqualTo("TEXT");
      assertThat(at(event, "$.data.content").toString()).isEqualTo("namaste sabko");
      assertThat(at(event, "$.data.createdAt").toString()).isEqualTo(createdAt);
    }
    assertThat(storedRows(id)).isEqualTo(1);
    assertThat(next(bob.acks, QUIET)).as("acks go to the sender only").isNull();
  }

  @Test
  @DisplayName("FR-210: resending the same clientMsgId returns the same ack and broadcasts once")
  void resendIsIdempotent() throws Exception {
    Chatter alice = new Chatter("alice");
    String slug = ownRoom(alice);
    UUID id = UUID.randomUUID();

    alice.send(slug, message(id, "sirf ek baar", "TEXT"));
    String first = next(alice.acks);
    alice.send(slug, message(id, "sirf ek baar", "TEXT"));
    String second = next(alice.acks);

    assertThat(longAt(second, "$.messageId")).isEqualTo(longAt(first, "$.messageId"));
    assertThat(at(second, "$.createdAt").toString()).isEqualTo(at(first, "$.createdAt"));
    assertThat(storedRows(id)).isEqualTo(1);
    long messageId = longAt(first, "$.messageId");
    int broadcasts = 0;
    for (String e; (e = next(alice.events, QUIET)) != null; ) {
      if ("message.created".equals(at(e, "$.type")) && longAt(e, "$.data.id") == messageId) {
        broadcasts++;
      }
    }
    assertThat(broadcasts).isEqualTo(1);
  }

  @Test
  @DisplayName("Only members may send: E_NOT_IN_ROOM for public, E_ROOM_NOT_FOUND for private")
  void onlyMembersMaySend() throws Exception {
    Chatter owner = new Chatter("owner");
    Chatter stranger = new Chatter("stranger");
    String open = createRoom(owner, "PUBLIC");
    String closed = createRoom(owner, "PRIVATE");

    UUID first = stranger.sendText(open, "hello?");
    String error = next(stranger.errors);
    assertThat(at(error, "$.code").toString()).isEqualTo("E_NOT_IN_ROOM");
    assertThat(at(error, "$.clientMsgId").toString()).isEqualTo(first.toString());

    UUID second = stranger.sendText(closed, "hello?");
    error = next(stranger.errors);
    assertThat(at(error, "$.code").toString()).isEqualTo("E_ROOM_NOT_FOUND");
    assertThat(at(error, "$.clientMsgId").toString()).isEqualTo(second.toString());

    stranger.sendText("no-such-room", "hello?");
    assertThat(at(next(stranger.errors), "$.code").toString()).isEqualTo("E_ROOM_NOT_FOUND");

    assertThat(storedRows(first) + storedRows(second)).isZero();
    assertThat(next(stranger.acks, QUIET)).isNull();
  }

  @Test
  @DisplayName(
      "FR-207: blank or too long text -> E_MESSAGE_INVALID; control characters are removed")
  void contentRules() throws Exception {
    Chatter alice = new Chatter("alice");
    String slug = ownRoom(alice);

    UUID blank = alice.sendText(slug, "   ");
    String error = next(alice.errors);
    assertThat(at(error, "$.code").toString()).isEqualTo("E_MESSAGE_INVALID");
    assertThat(at(error, "$.clientMsgId").toString()).isEqualTo(blank.toString());

    alice.sendText(slug, "x".repeat(2001));
    assertThat(at(next(alice.errors), "$.code").toString()).isEqualTo("E_MESSAGE_INVALID");

    String emoji = "😀".repeat(2000); // 2000 code points, 4000 chars: allowed
    alice.sendText(slug, emoji);
    assertThat(longAt(next(alice.acks), "$.messageId")).isPositive();
    assertThat(at(next(alice.events), "$.data.content").toString()).isEqualTo(emoji);

    alice.sendText(slug, "\\u001B[31mred\\u0007 alert ");
    next(alice.acks);
    assertThat(at(next(alice.events), "$.data.content").toString()).isEqualTo("[31mred alert");
  }

  @Test
  @DisplayName("Malformed payloads -> E_BAD_ARGS, connection stays open")
  void malformedPayloads() throws Exception {
    Chatter alice = new Chatter("alice");
    String slug = createRoom(alice, "PUBLIC");
    UUID id = UUID.randomUUID();

    for (String payload :
        List.of(
            "not json",
            "{\"content\":\"hi\",\"type\":\"TEXT\"}", // no clientMsgId
            "{\"clientMsgId\":\"abc\",\"content\":\"hi\",\"type\":\"TEXT\"}",
            message(UUID.randomUUID(), "hi", "SYSTEM"), // clients may not send SYSTEM
            "{\"clientMsgId\":\"%s\",\"type\":\"TEXT\"}".formatted(id))) { // no content
      alice.send(slug, payload);
      String error = next(alice.errors);
      assertThat(at(error, "$.code").toString()).as(payload).isEqualTo("E_BAD_ARGS");
    }
    assertThat(alice.session.isConnected()).isTrue();
    assertThat(next(alice.acks, QUIET)).isNull();

    // The connection still works.
    alice.sendText(slug, "still here");
    assertThat(longAt(next(alice.acks), "$.messageId")).isPositive();
  }

  @Test
  @DisplayName("ACTION messages (/me) are stored and broadcast with their type")
  void actionMessages() throws Exception {
    Chatter alice = new Chatter("alice");
    String slug = ownRoom(alice);

    alice.send(slug, message(UUID.randomUUID(), "waves", "ACTION"));

    next(alice.acks);
    String event = next(alice.events);
    assertThat(at(event, "$.data.type").toString()).isEqualTo("ACTION");
    assertThat(at(event, "$.data.content").toString()).isEqualTo("waves");
  }

  @Test
  @DisplayName("member.joined / member.left are broadcast for join, leave, add and remove")
  void membershipEvents() throws Exception {
    Chatter alice = new Chatter("alice");
    Chatter bob = new Chatter("bob");
    Chatter carol = new Chatter("carol");
    String slug = createRoom(alice, "PUBLIC");
    alice.watching(slug);

    join(bob, slug);
    String joined = next(alice.events);
    assertThat(at(joined, "$.type").toString()).isEqualTo("member.joined");
    assertThat(at(joined, "$.data.username").toString()).isEqualTo(bob.name);
    assertThat(at(joined, "$.data.displayName").toString()).isEqualTo(bob.name);

    join(bob, slug); // already a member: nothing happens
    mvc.perform(
            delete("/api/v1/rooms/" + slug + "/members/me")
                .header("Authorization", "Bearer " + bob.token))
        .andExpect(status().isNoContent());
    String left = next(alice.events);
    assertThat(at(left, "$.type").toString()).isEqualTo("member.left");
    assertThat(at(left, "$.data.username").toString()).isEqualTo(bob.name);
    assertThat(at(left, "$.data.reason").toString()).isEqualTo("left");

    mvc.perform(
            put("/api/v1/rooms/" + slug + "/members/" + carol.name)
                .header("Authorization", "Bearer " + alice.token))
        .andExpect(status().isNoContent());
    assertThat(at(next(alice.events), "$.data.username").toString()).isEqualTo(carol.name);
    mvc.perform(
            delete("/api/v1/rooms/" + slug + "/members/" + carol.name)
                .header("Authorization", "Bearer " + alice.token))
        .andExpect(status().isNoContent());
    String removed = next(alice.events);
    assertThat(at(removed, "$.type").toString()).isEqualTo("member.left");
    assertThat(at(removed, "$.data.reason").toString()).isEqualTo("removed");

    assertThat(next(alice.events, QUIET)).isNull();
  }

  @Test
  @DisplayName("02-architecture §5.2: nothing is broadcast when the transaction rolls back")
  void rollbackPublishesNothing() throws Exception {
    Chatter alice = new Chatter("alice");
    String slug = ownRoom(alice);
    MessageStored ghost =
        new MessageStored(slug, -1, alice.name, MessageType.TEXT, "ghost", Instant.now());

    transactions.executeWithoutResult(status -> {
      events.publishEvent(ghost);
      status.setRollbackOnly();
    });
    assertThat(next(alice.events, QUIET)).as("rolled back: no event").isNull();

    transactions.executeWithoutResult(status -> events.publishEvent(ghost));
    assertThat(at(next(alice.events), "$.data.content").toString()).isEqualTo("ghost");
  }

  @Test
  @DisplayName("NFR-04: one sender's messages are stored and delivered in the order sent")
  void perSenderOrder() throws Exception {
    Chatter alice = new Chatter("alice");
    Chatter bob = new Chatter("bob");
    String slug = createRoom(alice, "PUBLIC");
    join(bob, slug);
    bob.watching(slug);

    int count = 20;
    for (int i = 0; i < count; i++) {
      alice.sendText(slug, "m" + i);
    }

    long previousAck = 0;
    long previousEvent = 0;
    for (int i = 0; i < count; i++) {
      long acked = longAt(next(alice.acks), "$.messageId");
      String event = next(bob.events);
      assertThat(at(event, "$.data.content").toString()).isEqualTo("m" + i);
      assertThat(acked).isGreaterThan(previousAck);
      assertThat(longAt(event, "$.data.id")).isGreaterThan(previousEvent);
      previousAck = acked;
      previousEvent = longAt(event, "$.data.id");
    }
  }
}
