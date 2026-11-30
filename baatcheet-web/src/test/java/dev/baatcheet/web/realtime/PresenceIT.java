package dev.baatcheet.web.realtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import dev.baatcheet.web.TestUsers;
import dev.baatcheet.web.TestcontainersConfiguration;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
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
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * T3.02 — presence (FR-302): online while at least one tab is connected, offline with "last seen"
 * when the last one closes — also when the socket just drops — and the same state in the REST DTOs.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@Testcontainers(disabledWithoutDocker = true)
@DisabledIfEnvironmentVariable(named = "BAATCHEET_SKIP_LINUX_CONTAINERS", matches = "true")
class PresenceIT {

  private static final Duration QUIET = StompTestClient.QUIET;

  @Autowired private MockMvc mvc;
  @Autowired private Environment environment;
  @Autowired private SimpMessagingTemplate messaging;
  @Autowired private SessionMessaging sessionMessaging;

  private StompTestClient stomp;
  private String watcherToken;
  private BlockingQueue<String> presenceEvents;

  @BeforeEach
  void watcher() throws Exception {
    stomp = new StompTestClient(port(), messaging, sessionMessaging);
    watcherToken = TestUsers.register(mvc, TestUsers.newName("watcher"));
    presenceEvents = stomp.topic(stomp.connect(watcherToken), StompDestinations.PRESENCE);
  }

  @AfterEach
  void close() {
    stomp.close();
  }

  private int port() {
    return environment.getRequiredProperty("local.server.port", Integer.class);
  }

  /** The next presence event about {@code username} (events of other test users are skipped). */
  private String nextAbout(String username, Duration wait) throws Exception {
    long deadline = System.nanoTime() + wait.toNanos();
    while (System.nanoTime() < deadline) {
      String event =
          StompTestClient.next(presenceEvents, Duration.ofNanos(deadline - System.nanoTime()));
      if (event != null && username.equals(JsonPath.read(event, "$.data.username"))) {
        return event;
      }
    }
    return null;
  }

  private String user(String username) throws Exception {
    return mvc.perform(
            get("/api/v1/users/" + username).header("Authorization", "Bearer " + watcherToken))
        .andExpect(status().isOk())
        .andReturn()
        .getResponse()
        .getContentAsString();
  }

  @Test
  @DisplayName(
      "FR-302: two tabs of the same user -> closing one keeps them online; closing both -> offline")
  void twoTabs() throws Exception {
    String alice = TestUsers.newName("alice");
    String token = TestUsers.register(mvc, alice);
    assertThat((boolean) JsonPath.read(user(alice), "$.online")).isFalse();

    StompSession tab1 = stomp.connect(token);
    String online = nextAbout(alice, StompTestClient.WAIT);
    assertThat(online).isNotNull();
    assertThat(JsonPath.<String>read(online, "$.type")).isEqualTo("presence.online");
    assertThat(JsonPath.<Object>read(online, "$.room")).isNull();
    assertThat((boolean) JsonPath.read(user(alice), "$.online")).isTrue();

    StompSession tab2 = stomp.connect(token);
    assertThat(nextAbout(alice, QUIET)).as("second tab: no new event").isNull();
    tab1.disconnect();
    assertThat(nextAbout(alice, QUIET)).as("one tab left: still online").isNull();
    assertThat((boolean) JsonPath.read(user(alice), "$.online")).isTrue();

    tab2.disconnect();
    String offline = nextAbout(alice, StompTestClient.WAIT);
    assertThat(offline).isNotNull();
    assertThat(JsonPath.<String>read(offline, "$.type")).isEqualTo("presence.offline");
    String lastSeen = JsonPath.read(offline, "$.data.lastSeenAt");
    assertThat(Instant.parse(lastSeen).getNano() % 1_000_000).isZero();

    String profile = user(alice);
    assertThat((boolean) JsonPath.read(profile, "$.online")).isFalse();
    assertThat(JsonPath.<String>read(profile, "$.lastSeenAt")).isEqualTo(lastSeen);
  }

  @Test
  @DisplayName("a socket that just drops (no DISCONNECT frame) also ends presence")
  void droppedConnection() throws Exception {
    String alice = TestUsers.newName("alice");
    String token = TestUsers.register(mvc, alice);
    BlockingQueue<String> frames = new LinkedBlockingQueue<>();
    WebSocketSession raw =
        new StandardWebSocketClient()
            .execute(
                new TextWebSocketHandler() {
                  @Override
                  protected void handleTextMessage(WebSocketSession s, TextMessage message) {
                    frames.add(message.getPayload());
                  }
                },
                new WebSocketHttpHeaders(),
                URI.create("ws://localhost:" + port() + "/ws"))
            .get(5, TimeUnit.SECONDS);
    String connect =
        "CONNECT\naccept-version:1.2\nheart-beat:0,0\nAuthorization:Bearer " + token + "\n\n\0";
    raw.sendMessage(new TextMessage(connect.getBytes(StandardCharsets.UTF_8)));
    assertThat(frames.poll(5, TimeUnit.SECONDS)).startsWith("CONNECTED");
    assertThat(nextAbout(alice, StompTestClient.WAIT)).contains("presence.online");

    raw.close(); // no DISCONNECT frame

    assertThat(nextAbout(alice, StompTestClient.WAIT)).contains("presence.offline");
  }

  @Test
  @DisplayName("members and DM lists carry online / lastSeenAt")
  void presenceInDtos() throws Exception {
    String alice = TestUsers.newName("alice");
    String bob = TestUsers.newName("bob");
    String aliceToken = TestUsers.register(mvc, alice);
    String bobToken = TestUsers.register(mvc, bob);
    String slug = TestUsers.newName("pres-").toLowerCase();
    mvc.perform(
            post("/api/v1/rooms")
                .header("Authorization", "Bearer " + aliceToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"slug\":\"%s\",\"name\":\"x\",\"type\":\"PUBLIC\"}".formatted(slug)))
        .andExpect(status().isCreated());
    mvc.perform(
            put("/api/v1/rooms/" + slug + "/members/me")
                .header("Authorization", "Bearer " + bobToken))
        .andExpect(status().isNoContent());
    mvc.perform(put("/api/v1/dm/" + alice).header("Authorization", "Bearer " + bobToken))
        .andExpect(status().isOk());

    // alice was online once and left; bob is online now
    StompSession aliceTab = stomp.connect(aliceToken);
    assertThat(nextAbout(alice, StompTestClient.WAIT)).isNotNull();
    aliceTab.disconnect();
    assertThat(nextAbout(alice, StompTestClient.WAIT)).contains("presence.offline");
    stomp.connect(bobToken);
    assertThat(nextAbout(bob, StompTestClient.WAIT)).contains("presence.online");

    String members =
        mvc.perform(
                get("/api/v1/rooms/" + slug + "/members")
                    .header("Authorization", "Bearer " + bobToken))
            .andReturn()
            .getResponse()
            .getContentAsString();
    List<Boolean> aliceOnline =
        JsonPath.read(members, "$[?(@.username == '" + alice + "')].online");
    List<Boolean> bobOnline = JsonPath.read(members, "$[?(@.username == '" + bob + "')].online");
    List<String> aliceSeen =
        JsonPath.read(members, "$[?(@.username == '" + alice + "')].lastSeenAt");
    assertThat(aliceOnline).containsExactly(false);
    assertThat(bobOnline).containsExactly(true);
    assertThat(aliceSeen).hasSize(1).doesNotContainNull();

    String dms =
        mvc.perform(get("/api/v1/dm").header("Authorization", "Bearer " + bobToken))
            .andReturn()
            .getResponse()
            .getContentAsString();
    assertThat(JsonPath.<String>read(dms, "$[0].peer.username")).isEqualTo(alice);
    assertThat((boolean) JsonPath.read(dms, "$[0].peer.online")).isFalse();
    assertThat(JsonPath.<String>read(dms, "$[0].peer.lastSeenAt")).isEqualTo(aliceSeen.getFirst());
  }
}
