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
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.stream.IntStream;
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
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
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

  private static final Duration QUIET = StompTestClient.QUIET;

  @Autowired private MockMvc mvc;
  @Autowired private Environment environment;
  @Autowired private SimpMessagingTemplate messaging;
  @Autowired private SessionMessaging sessionMessaging;
  @Autowired private ApplicationEventPublisher events;
  @Autowired private TransactionTemplate transactions;
  @Autowired private DataSource dataSource;

  private StompTestClient stomp;

  @BeforeEach
  void client() {
    stomp =
        new StompTestClient(
            environment.getRequiredProperty("local.server.port", Integer.class),
            messaging,
            sessionMessaging);
  }

  @AfterEach
  void close() {
    stomp.close();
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
      session = stomp.connect(token);
      acks = stomp.userQueue(session, name, "/queue/acks");
      errors = stomp.userQueue(session, name, "/queue/errors");
    }

    /** Subscribes to the room topic (the user must be a member) and waits until it is live. */
    Chatter watching(String slug) throws Exception {
      events = stomp.topic(session, StompDestinations.roomTopic(slug));
      return this;
    }

    void send(String slug, String json) {
      StompTestClient.send(session, "/app/rooms/" + slug + "/messages", json);
    }

    UUID sendText(String slug, String content) {
      UUID id = UUID.randomUUID();
      send(slug, message(id, content, "TEXT"));
      return id;
    }
  }

  private static String next(BlockingQueue<String> queue, Duration wait) throws Exception {
    return StompTestClient.next(queue, wait);
  }

  private static String next(BlockingQueue<String> queue) throws Exception {
    return StompTestClient.next(queue);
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

  /** The next event of the given type, skipping others; fails after the default wait. */
  private static String nextOfType(BlockingQueue<String> queue, String type) throws Exception {
    long deadline = System.nanoTime() + StompTestClient.WAIT.toNanos();
    while (System.nanoTime() < deadline) {
      String frame = next(queue, Duration.ofNanos(deadline - System.nanoTime()));
      if (frame != null && type.equals(at(frame, "$.type"))) {
        return frame;
      }
    }
    throw new AssertionError("no " + type + " event");
  }

  @Test
  @DisplayName(
      "06-security §3.4: a member who is removed or leaves stops receiving the room's events")
  void formerMembersStopReceiving() throws Exception {
    Chatter alice = new Chatter("alice");
    Chatter bob = new Chatter("bob");
    Chatter carol = new Chatter("carol");
    String slug = createRoom(alice, "PRIVATE");
    for (Chatter member : List.of(bob, carol)) {
      mvc.perform(
              put("/api/v1/rooms/" + slug + "/members/" + member.name)
                  .header("Authorization", "Bearer " + alice.token))
          .andExpect(status().isNoContent());
    }
    alice.watching(slug);
    bob.watching(slug);
    carol.watching(slug);

    // Removed by the owner: bob still learns why, then hears nothing more.
    mvc.perform(
            delete("/api/v1/rooms/" + slug + "/members/" + bob.name)
                .header("Authorization", "Bearer " + alice.token))
        .andExpect(status().isNoContent());
    String removed = nextOfType(bob.events, "member.left");
    assertThat(at(removed, "$.data.username").toString()).isEqualTo(bob.name);
    assertThat(at(removed, "$.data.reason").toString()).isEqualTo("removed");

    alice.sendText(slug, "secret plan");
    next(alice.acks);
    assertThat(at(nextOfType(carol.events, "message.created"), "$.data.content").toString())
        .isEqualTo("secret plan");
    assertThat(next(bob.events, QUIET)).as("removed member receives nothing").isNull();

    // Leaving voluntarily works the same way.
    mvc.perform(
            delete("/api/v1/rooms/" + slug + "/members/me")
                .header("Authorization", "Bearer " + carol.token))
        .andExpect(status().isNoContent());
    assertThat(at(nextOfType(carol.events, "member.left"), "$.data.reason").toString())
        .isEqualTo("left");
    alice.sendText(slug, "carol is gone");
    next(alice.acks);
    assertThat(next(carol.events, QUIET)).as("former member receives nothing").isNull();
  }

  @Test
  @DisplayName("02-architecture §5.2: nothing is broadcast when the transaction rolls back")
  void rollbackPublishesNothing() throws Exception {
    Chatter alice = new Chatter("alice");
    String slug = ownRoom(alice);
    MessageStored ghost =
        new MessageStored(
            slug, -1, alice.name, MessageType.TEXT, "ghost", Instant.now(), List.of());

    transactions.executeWithoutResult(status -> {
      events.publishEvent(ghost);
      status.setRollbackOnly();
    });
    assertThat(next(alice.events, QUIET)).as("rolled back: no event").isNull();

    transactions.executeWithoutResult(status -> events.publishEvent(ghost));
    assertThat(at(next(alice.events), "$.data.content").toString()).isEqualTo("ghost");
  }

  @Test
  @DisplayName(
      "NFR-04: two concurrent senders -> every member gets all messages, each sender in order")
  void concurrentSendersInOneRoom() throws Exception {
    Chatter alice = new Chatter("alice");
    Chatter bob = new Chatter("bob");
    Chatter carol = new Chatter("carol");
    String slug = createRoom(alice, "PUBLIC");
    join(bob, slug);
    join(carol, slug);
    for (Chatter member : List.of(alice, bob, carol)) {
      member.watching(slug);
    }

    int perSender = 15;
    Thread aliceSends =
        Thread.ofVirtual()
            .start(() -> {
              for (int i = 0; i < perSender; i++) alice.sendText(slug, "a" + i);
            });
    Thread bobSends =
        Thread.ofVirtual()
            .start(() -> {
              for (int i = 0; i < perSender; i++) bob.sendText(slug, "b" + i);
            });
    aliceSends.join();
    bobSends.join();

    Set<Long> expectedIds = null;
    for (Chatter member : List.of(alice, bob, carol)) {
      List<String> contents = new ArrayList<>();
      Map<String, Long> idOf = new HashMap<>();
      while (contents.size() < 2 * perSender) {
        String event = next(member.events);
        if (!"message.created".equals(at(event, "$.type"))) continue;
        String content = at(event, "$.data.content");
        contents.add(content);
        idOf.put(content, longAt(event, "$.data.id"));
      }
      // Each sender's own messages arrive in the order sent, with increasing ids.
      for (String sender : List.of("a", "b")) {
        List<String> own = contents.stream().filter(c -> c.startsWith(sender)).toList();
        assertThat(own)
            .as("%s sees %s's messages in order", member.name, sender)
            .isEqualTo(IntStream.range(0, perSender).mapToObj(i -> sender + i).toList());
        assertThat(own.stream().map(idOf::get).toList()).isSorted();
      }
      // Everyone has exactly the same messages (the UI orders them by id).
      Set<Long> ids = new HashSet<>(idOf.values());
      assertThat(ids).hasSize(2 * perSender);
      if (expectedIds == null) expectedIds = ids;
      assertThat(ids).isEqualTo(expectedIds);
      assertThat(next(member.events, QUIET)).as("no duplicates").isNull();
    }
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
