package dev.baatcheet.web.realtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import dev.baatcheet.web.TestUsers;
import dev.baatcheet.web.TestcontainersConfiguration;
import java.time.Duration;
import java.util.concurrent.BlockingQueue;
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
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * T3.01 — typing indicators (FR-301, 04-protocol §3.2): delivered to the room's members on {@code
 * /topic/rooms/{slug}/typing}, never to others; throttled per user and room; works in DMs. The
 * sender's own subscription also receives its event — the event names the user, and clients ignore
 * their own.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@Testcontainers(disabledWithoutDocker = true)
@DisabledIfEnvironmentVariable(named = "BAATCHEET_SKIP_LINUX_CONTAINERS", matches = "true")
class TypingIT {

  private static final Duration QUIET = StompTestClient.QUIET;

  @Autowired private MockMvc mvc;
  @Autowired private Environment environment;
  @Autowired private SimpMessagingTemplate messaging;
  @Autowired private SessionMessaging sessionMessaging;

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

  /** A connected user with live error queue. */
  private final class User {
    final String name;
    final String token;
    final StompSession session;
    final BlockingQueue<String> errors;

    User(String prefix) throws Exception {
      name = TestUsers.newName(prefix);
      token = TestUsers.register(mvc, name);
      session = stomp.connect(token);
      errors = stomp.userQueue(session, name, "/queue/errors");
    }

    BlockingQueue<String> watchTyping(String slug) throws Exception {
      return stomp.topic(session, StompDestinations.roomTypingTopic(slug));
    }

    void typing(String slug, boolean typing) {
      StompTestClient.send(
          session, "/app/rooms/" + slug + "/typing", "{\"typing\":" + typing + "}");
    }
  }

  private String createRoom(User owner, String type) throws Exception {
    String slug = TestUsers.newName("typ-").toLowerCase();
    mvc.perform(
            post("/api/v1/rooms")
                .header("Authorization", "Bearer " + owner.token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"slug\":\"%s\",\"name\":\"x\",\"type\":\"%s\"}".formatted(slug, type)))
        .andExpect(status().isCreated());
    return slug;
  }

  private void join(User user, String slug) throws Exception {
    mvc.perform(
            put("/api/v1/rooms/" + slug + "/members/me")
                .header("Authorization", "Bearer " + user.token))
        .andExpect(status().isNoContent());
  }

  private static <T> T at(String json, String path) {
    return JsonPath.read(json, path);
  }

  @Test
  @DisplayName("FR-301: members receive typing on/off; a non-member cannot subscribe or hear it")
  void deliveredToMembersOnly() throws Exception {
    User alice = new User("alice");
    User bob = new User("bob");
    User carol = new User("carol");
    String slug = createRoom(alice, "PUBLIC");
    join(bob, slug);
    BlockingQueue<String> bobHears = bob.watchTyping(slug);
    BlockingQueue<String> carolHears =
        StompTestClient.subscribe(carol.session, StompDestinations.roomTypingTopic(slug));
    assertThat(at(StompTestClient.next(carol.errors), "$.code").toString())
        .isEqualTo("E_FORBIDDEN");

    alice.typing(slug, true);
    String on = StompTestClient.next(bobHears);
    assertThat(at(on, "$.type").toString()).isEqualTo("typing");
    assertThat(at(on, "$.room").toString()).isEqualTo(slug);
    assertThat(at(on, "$.data.username").toString()).isEqualTo(alice.name);
    assertThat((boolean) at(on, "$.data.typing")).isTrue();

    alice.typing(slug, false);
    assertThat((boolean) at(StompTestClient.next(bobHears), "$.data.typing")).isFalse();
    assertThat(StompTestClient.next(carolHears, QUIET)).as("non-member hears nothing").isNull();
  }

  @Test
  @DisplayName("Only members may send typing: E_NOT_IN_ROOM / E_ROOM_NOT_FOUND, nothing delivered")
  void onlyMembersMaySend() throws Exception {
    User owner = new User("owner");
    User stranger = new User("stranger");
    String open = createRoom(owner, "PUBLIC");
    String closed = createRoom(owner, "PRIVATE");
    BlockingQueue<String> ownerHears = owner.watchTyping(open);

    stranger.typing(open, true);
    assertThat(at(StompTestClient.next(stranger.errors), "$.code").toString())
        .isEqualTo("E_NOT_IN_ROOM");
    stranger.typing(closed, true);
    assertThat(at(StompTestClient.next(stranger.errors), "$.code").toString())
        .isEqualTo("E_ROOM_NOT_FOUND");
    assertThat(StompTestClient.next(ownerHears, QUIET)).isNull();

    owner.typing(open, true);
    assertThat(at(StompTestClient.next(ownerHears), "$.data.username").toString())
        .as("the sender's own subscription gets its event; clients ignore their own")
        .isEqualTo(owner.name);
  }

  @Test
  @DisplayName(
      "FR-301: the server throttles typing to a burst of 3, then one per 2 s, per user and room")
  void throttled() throws Exception {
    User alice = new User("alice");
    User bob = new User("bob");
    String slug = createRoom(alice, "PUBLIC");
    join(bob, slug);
    BlockingQueue<String> bobHears = bob.watchTyping(slug);

    for (int i = 0; i < 10; i++) {
      alice.typing(slug, true);
    }
    int heard = 0;
    while (StompTestClient.next(bobHears, QUIET) != null) {
      heard++;
    }
    assertThat(heard).isEqualTo(3);
    assertThat(alice.session.isConnected()).as("dropped silently, no disconnect").isTrue();
  }

  @Test
  @DisplayName("Typing works in DMs, for the two participants")
  void directMessages() throws Exception {
    User alice = new User("alice");
    User bob = new User("bob");
    String dm =
        JsonPath.read(
            mvc.perform(
                    put("/api/v1/dm/" + bob.name).header("Authorization", "Bearer " + alice.token))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString(),
            "$.slug");
    BlockingQueue<String> bobHears = bob.watchTyping(dm);

    alice.typing(dm, true);

    assertThat(at(StompTestClient.next(bobHears), "$.data.username").toString())
        .isEqualTo(alice.name);
  }

  @Test
  @DisplayName("A malformed typing payload -> E_BAD_ARGS")
  void malformedPayload() throws Exception {
    User alice = new User("alice");
    String slug = createRoom(alice, "PUBLIC");

    StompTestClient.send(alice.session, "/app/rooms/" + slug + "/typing", "{}");

    assertThat(at(StompTestClient.next(alice.errors), "$.code").toString()).isEqualTo("E_BAD_ARGS");
  }
}
