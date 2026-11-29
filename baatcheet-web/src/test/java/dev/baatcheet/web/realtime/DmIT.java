package dev.baatcheet.web.realtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import dev.baatcheet.web.TestUsers;
import dev.baatcheet.web.TestcontainersConfiguration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import javax.sql.DataSource;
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
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * T2.09 — direct messages (FR-209, ADR-010, 05-api §2.4): get-or-create (idempotent, also under
 * concurrency), DM list, privacy towards third users, and delivery on {@code /user/queue/dm}.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@Testcontainers(disabledWithoutDocker = true)
@DisabledIfEnvironmentVariable(named = "BAATCHEET_SKIP_LINUX_CONTAINERS", matches = "true")
class DmIT {

  @Autowired private MockMvc mvc;
  @Autowired private Environment environment;
  @Autowired private SimpMessagingTemplate messaging;
  @Autowired private SessionMessaging sessionMessaging;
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

  private record User(String name, String token) {
    String bearer() {
      return "Bearer " + token;
    }
  }

  private User user(String prefix) throws Exception {
    String name = TestUsers.newName(prefix);
    return new User(name, TestUsers.register(mvc, name));
  }

  private String open(User caller, String peer) throws Exception {
    String body =
        mvc.perform(put("/api/v1/dm/" + peer).header("Authorization", caller.bearer()))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    return JsonPath.read(body, "$.slug");
  }

  /** A user's STOMP session with live acks, errors and DM queues. */
  private final class Session {
    final StompSession stompSession;
    final BlockingQueue<String> acks;
    final BlockingQueue<String> errors;
    final BlockingQueue<String> dms;

    Session(User user) throws Exception {
      stompSession = stomp.connect(user.token());
      acks = stomp.userQueue(stompSession, user.name(), "/queue/acks");
      errors = stomp.userQueue(stompSession, user.name(), "/queue/errors");
      dms = stomp.userQueue(stompSession, user.name(), StompDestinations.USER_DM);
    }

    UUID send(String destination, String content) {
      UUID id = UUID.randomUUID();
      StompTestClient.send(
          stompSession,
          destination,
          "{\"clientMsgId\":\"%s\",\"content\":\"%s\",\"type\":\"TEXT\"}".formatted(id, content));
      return id;
    }
  }

  private static <T> T at(String json, String path) {
    return JsonPath.read(json, path);
  }

  private static long longAt(String json, String path) {
    return ((Number) JsonPath.read(json, path)).longValue();
  }

  @Test
  @DisplayName(
      "PUT /dm/{user} is idempotent from both sides and case-insensitive; GET /dm lists it")
  void openIsIdempotent() throws Exception {
    User alice = user("alice");
    User bob = user("bob");

    String slug = open(alice, bob.name());
    assertThat(slug).matches("dm-\\d+-\\d+");
    assertThat(open(alice, bob.name())).isEqualTo(slug);
    assertThat(open(alice, bob.name().toUpperCase(Locale.ROOT))).isEqualTo(slug);
    assertThat(open(bob, alice.name())).isEqualTo(slug);

    mvc.perform(put("/api/v1/dm/" + bob.name()).header("Authorization", alice.bearer()))
        .andExpect(jsonPath("$.name").value(bob.name()))
        .andExpect(jsonPath("$.type").value("DIRECT"))
        .andExpect(jsonPath("$.memberCount").value(2))
        .andExpect(jsonPath("$.joined").value(true));
    mvc.perform(get("/api/v1/dm").header("Authorization", alice.bearer()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.length()").value(1))
        .andExpect(jsonPath("$[0].slug").value(slug))
        .andExpect(jsonPath("$[0].name").value(bob.name()));
    mvc.perform(get("/api/v1/dm").header("Authorization", bob.bearer()))
        .andExpect(jsonPath("$[0].name").value(alice.name()));
    // DMs are not rooms in the room list.
    mvc.perform(get("/api/v1/rooms").header("Authorization", alice.bearer()))
        .andExpect(jsonPath("$[?(@.slug == '" + slug + "')]").isEmpty());
  }

  @Test
  @DisplayName("Unknown user -> 404 E_NO_SUCH_USER; yourself -> 400 E_BAD_ARGS")
  void openErrors() throws Exception {
    User alice = user("alice");
    mvc.perform(put("/api/v1/dm/nobody-here").header("Authorization", alice.bearer()))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("E_NO_SUCH_USER"));
    mvc.perform(put("/api/v1/dm/" + alice.name()).header("Authorization", alice.bearer()))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("E_BAD_ARGS"));
    mvc.perform(get("/api/v1/dm").header("Authorization", alice.bearer()))
        .andExpect(jsonPath("$.length()").value(0));
    mvc.perform(get("/api/v1/dm")).andExpect(status().isUnauthorized());
  }

  @Test
  @DisplayName("A third user cannot see, join or list a DM (404); participants cannot leave or add")
  void dmsArePrivate() throws Exception {
    User alice = user("alice");
    User bob = user("bob");
    User carol = user("carol");
    String slug = open(alice, bob.name());
    String room = "/api/v1/rooms/" + slug;

    mvc.perform(get(room).header("Authorization", carol.bearer()))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("E_ROOM_NOT_FOUND"));
    mvc.perform(get(room + "/members").header("Authorization", carol.bearer()))
        .andExpect(status().isNotFound());
    mvc.perform(put(room + "/members/me").header("Authorization", carol.bearer()))
        .andExpect(status().isNotFound());

    mvc.perform(get(room + "/members").header("Authorization", alice.bearer()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.length()").value(2));
    mvc.perform(delete(room + "/members/me").header("Authorization", alice.bearer()))
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("E_FORBIDDEN"));
    mvc.perform(put(room + "/members/" + carol.name()).header("Authorization", alice.bearer()))
        .andExpect(status().isForbidden());
  }

  @Test
  @DisplayName("ADR-010: a DM reaches both participants (all tabs) on /user/queue/dm, nobody else")
  void deliveredToParticipantsOnly() throws Exception {
    User alice = user("alice");
    User bob = user("bob");
    User carol = user("carol");
    Session aliceTab1 = new Session(alice);
    Session aliceTab2 = new Session(alice);
    Session bobSession = new Session(bob);
    Session carolSession = new Session(carol);

    // First message opens the conversation (no PUT before).
    UUID id = aliceTab1.send("/app/dm/" + bob.name() + "/messages", "kaise ho?");

    String ack = StompTestClient.next(aliceTab1.acks);
    assertThat(at(ack, "$.clientMsgId").toString()).isEqualTo(id.toString());
    String slug = at(ack, "$.room");
    assertThat(slug).matches("dm-\\d+-\\d+");
    long messageId = longAt(ack, "$.messageId");
    for (Session participant : List.of(aliceTab1, aliceTab2, bobSession)) {
      String event = StompTestClient.next(participant.dms);
      assertThat(at(event, "$.type").toString()).isEqualTo("message.created");
      assertThat(at(event, "$.room").toString()).isEqualTo(slug);
      assertThat(longAt(event, "$.data.id")).isEqualTo(messageId);
      assertThat(at(event, "$.data.sender").toString()).isEqualTo(alice.name());
      assertThat(at(event, "$.data.content").toString()).isEqualTo("kaise ho?");
    }
    assertThat(StompTestClient.next(aliceTab2.acks, StompTestClient.QUIET))
        .as("the ack goes to the sending tab only")
        .isNull();

    // Bob replies through the room destination with the DM's slug: same delivery.
    bobSession.send("/app/rooms/" + slug + "/messages", "badhiya!");
    assertThat(at(StompTestClient.next(aliceTab1.dms), "$.data.content").toString())
        .isEqualTo("badhiya!");
    StompTestClient.next(bobSession.acks);

    // Carol: no events, cannot post into the DM, cannot subscribe to its topic.
    carolSession.send("/app/rooms/" + slug + "/messages", "main bhi?");
    assertThat(at(StompTestClient.next(carolSession.errors), "$.code").toString())
        .isEqualTo("E_ROOM_NOT_FOUND");
    StompTestClient.subscribe(carolSession.stompSession, StompDestinations.roomTopic(slug));
    assertThat(at(StompTestClient.next(carolSession.errors), "$.code").toString())
        .isEqualTo("E_FORBIDDEN");
    assertThat(StompTestClient.next(carolSession.dms, StompTestClient.QUIET)).isNull();
  }

  @Test
  @DisplayName("A refused DM creates no conversation; unknown user and self are refused")
  void refusedDmsCreateNothing() throws Exception {
    User alice = user("alice");
    User dave = user("dave");
    Session session = new Session(alice);

    UUID blank = session.send("/app/dm/" + dave.name() + "/messages", "   ");
    String error = StompTestClient.next(session.errors);
    assertThat(at(error, "$.code").toString()).isEqualTo("E_MESSAGE_INVALID");
    assertThat(at(error, "$.clientMsgId").toString()).isEqualTo(blank.toString());
    mvc.perform(get("/api/v1/dm").header("Authorization", dave.bearer()))
        .andExpect(jsonPath("$.length()").value(0));

    session.send("/app/dm/nobody-here/messages", "hello");
    assertThat(at(StompTestClient.next(session.errors), "$.code").toString())
        .isEqualTo("E_NO_SUCH_USER");
    session.send("/app/dm/" + alice.name() + "/messages", "hello me");
    assertThat(at(StompTestClient.next(session.errors), "$.code").toString())
        .isEqualTo("E_BAD_ARGS");
    assertThat(StompTestClient.next(session.acks, StompTestClient.QUIET)).isNull();
  }

  @Test
  @DisplayName("Both users opening the DM at the same moment get one room with two members")
  void concurrentOpenCreatesOneRoom() throws Exception {
    User alice = user("alice");
    User bob = user("bob");
    int perSide = 8;
    CountDownLatch start = new CountDownLatch(1);
    Set<String> slugs = ConcurrentHashMap.newKeySet();
    List<Callable<Void>> calls = new ArrayList<>();
    for (int i = 0; i < perSide; i++) {
      calls.add(opener(alice, bob.name(), start, slugs));
      calls.add(opener(bob, alice.name(), start, slugs));
    }
    try (ExecutorService pool = Executors.newFixedThreadPool(calls.size())) {
      List<Future<Void>> results = calls.stream().map(pool::submit).toList();
      start.countDown();
      for (Future<Void> result : results) {
        result.get(); // rethrows a failed request (e.g. a 500)
      }
    }

    assertThat(slugs).hasSize(1);
    String slug = slugs.iterator().next();
    JdbcClient jdbc = JdbcClient.create(dataSource);
    assertThat(
            jdbc.sql("SELECT count(*) FROM rooms WHERE slug = :slug")
                .param("slug", slug)
                .query(Long.class)
                .single())
        .isEqualTo(1);
    assertThat(
            jdbc.sql(
                    "SELECT count(*) FROM room_members m JOIN rooms r ON r.id = m.room_id"
                        + " WHERE r.slug = :slug")
                .param("slug", slug)
                .query(Long.class)
                .single())
        .isEqualTo(2);
  }

  private Callable<Void> opener(User caller, String peer, CountDownLatch start, Set<String> slugs) {
    return () -> {
      start.await();
      slugs.add(open(caller, peer));
      return null;
    };
  }
}
