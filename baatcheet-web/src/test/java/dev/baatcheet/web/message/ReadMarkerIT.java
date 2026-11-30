package dev.baatcheet.web.message;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import dev.baatcheet.core.domain.MessageType;
import dev.baatcheet.web.TestUsers;
import dev.baatcheet.web.TestcontainersConfiguration;
import dev.baatcheet.web.persistence.MessageWriter;
import dev.baatcheet.web.persistence.RoomRepository;
import dev.baatcheet.web.persistence.UserRepository;
import dev.baatcheet.web.realtime.SessionMessaging;
import dev.baatcheet.web.realtime.StompTestClient;
import java.util.Locale;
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
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * T3.03 — read markers and unread counts (FR-303, 05-api §2.5): the marker only moves forward and
 * only to a message of the room, own messages never count, joining marks existing history as read,
 * and the user's other tabs hear {@code read.updated}.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@Testcontainers(disabledWithoutDocker = true)
@DisabledIfEnvironmentVariable(named = "BAATCHEET_SKIP_LINUX_CONTAINERS", matches = "true")
class ReadMarkerIT {

  @Autowired private MockMvc mvc;
  @Autowired private MessageWriter writer;
  @Autowired private RoomRepository rooms;
  @Autowired private UserRepository users;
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

  private record User(String name, String token) {}

  private User user(String prefix) throws Exception {
    String name = TestUsers.newName(prefix);
    return new User(name, TestUsers.register(mvc, name));
  }

  private ResultActions as(
      User user, org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request)
      throws Exception {
    return mvc.perform(request.header("Authorization", "Bearer " + user.token()));
  }

  private String createRoom(User owner, String type) throws Exception {
    String slug = TestUsers.newName("read-").toLowerCase(Locale.ROOT);
    as(
            owner,
            post("/api/v1/rooms")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"slug\":\"%s\",\"name\":\"x\",\"type\":\"%s\"}".formatted(slug, type)))
        .andExpect(status().isCreated());
    return slug;
  }

  private void join(User user, String slug) throws Exception {
    as(user, put("/api/v1/rooms/" + slug + "/members/me")).andExpect(status().isNoContent());
  }

  /** Stores {@code count} messages by {@code sender} in {@code slug}; returns their ids. */
  private long[] write(String slug, User sender, int count) {
    long room = rooms.findBySlug(slug).orElseThrow().getId();
    long senderId =
        users.findByUsernameKey(sender.name().toLowerCase(Locale.ROOT)).orElseThrow().getId();
    long[] ids = new long[count];
    for (int i = 0; i < count; i++) {
      ids[i] = writer.insert(room, senderId, MessageType.TEXT, "m" + i, null).id();
    }
    return ids;
  }

  private long unread(User user, String slug) throws Exception {
    String body =
        as(user, get("/api/v1/rooms/" + slug))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    return ((Number) JsonPath.read(body, "$.unreadCount")).longValue();
  }

  private ResultActions markRead(User user, String slug, long messageId) throws Exception {
    return as(
        user,
        put("/api/v1/rooms/" + slug + "/read")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"lastReadMessageId\":" + messageId + "}"));
  }

  @Test
  @DisplayName(
      "FR-303: unread counts others' messages after the marker; the marker only moves forward")
  void forwardOnlyMarker() throws Exception {
    User alice = user("alice");
    User bob = user("bob");
    String slug = createRoom(alice, "PUBLIC");
    join(bob, slug);
    long[] m = write(slug, bob, 5);
    assertThat(unread(alice, slug)).isEqualTo(5);

    markRead(alice, slug, m[2]).andExpect(status().isNoContent());
    assertThat(unread(alice, slug)).isEqualTo(2);
    markRead(alice, slug, m[0]).andExpect(status().isNoContent()); // older: ignored
    assertThat(unread(alice, slug)).isEqualTo(2);
    markRead(alice, slug, m[4]).andExpect(status().isNoContent());
    assertThat(unread(alice, slug)).isZero();

    write(slug, alice, 2); // own messages never count
    assertThat(unread(alice, slug)).isZero();
    write(slug, bob, 1);
    assertThat(unread(alice, slug)).isEqualTo(1);
    as(alice, get("/api/v1/rooms"))
        .andExpect(jsonPath("$[?(@.slug == '" + slug + "')].unreadCount").value(1));
  }

  @Test
  @DisplayName("joining a room marks its existing history as read")
  void joiningMarksHistoryRead() throws Exception {
    User owner = user("owner");
    User carol = user("carol");
    String slug = createRoom(owner, "PUBLIC");
    write(slug, owner, 5);

    join(carol, slug);

    assertThat(unread(carol, slug)).isZero();
    write(slug, owner, 1);
    assertThat(unread(carol, slug)).isEqualTo(1);
  }

  @Test
  @DisplayName("the marker must name a message of the room; members only; valid body")
  void invalidMarkers() throws Exception {
    User alice = user("alice");
    User stranger = user("stranger");
    String slug = createRoom(alice, "PUBLIC");
    String other = createRoom(alice, "PUBLIC");
    String closed = createRoom(alice, "PRIVATE");
    long[] elsewhere = write(other, alice, 1);
    long[] here = write(slug, alice, 1);

    markRead(alice, slug, elsewhere[0])
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("E_BAD_ARGS"));
    markRead(alice, slug, here[0] + 1_000_000)
        .andExpect(status().isBadRequest()); // cannot park the marker beyond future messages
    as(
            alice,
            put("/api/v1/rooms/" + slug + "/read")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"lastReadMessageId\":0}"))
        .andExpect(status().isBadRequest());
    markRead(stranger, slug, here[0])
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("E_NOT_IN_ROOM"));
    markRead(stranger, closed, here[0]).andExpect(status().isNotFound());
  }

  @Test
  @DisplayName("read.updated reaches the user's other tabs; moving backwards sends nothing")
  void readUpdatedToOtherTabs() throws Exception {
    User alice = user("alice");
    User bob = user("bob");
    String slug = createRoom(alice, "PUBLIC");
    join(bob, slug);
    long[] m = write(slug, bob, 3);
    StompSession tab1 = stomp.connect(alice.token());
    StompSession tab2 = stomp.connect(alice.token());
    BlockingQueue<String> tab2Notes = stomp.userQueue(tab2, alice.name(), "/queue/notifications");

    StompTestClient.send(
        tab1, "/app/rooms/" + slug + "/read", "{\"lastReadMessageId\":" + m[2] + "}");

    String event = StompTestClient.next(tab2Notes);
    assertThat(JsonPath.<String>read(event, "$.type")).isEqualTo("read.updated");
    assertThat(JsonPath.<String>read(event, "$.data.room")).isEqualTo(slug);
    assertThat(((Number) JsonPath.read(event, "$.data.lastReadMessageId")).longValue())
        .isEqualTo(m[2]);
    assertThat(unread(alice, slug)).isZero();

    StompTestClient.send(
        tab1, "/app/rooms/" + slug + "/read", "{\"lastReadMessageId\":" + m[0] + "}");
    assertThat(StompTestClient.next(tab2Notes, StompTestClient.QUIET))
        .as("an older marker changes nothing")
        .isNull();
  }

  @Test
  @DisplayName("DM entries carry their unread count")
  void directMessages() throws Exception {
    User alice = user("alice");
    User bob = user("bob");
    String dm =
        JsonPath.read(
            as(alice, put("/api/v1/dm/" + bob.name()))
                .andReturn()
                .getResponse()
                .getContentAsString(),
            "$.slug");
    long[] m = write(dm, bob, 2);

    as(alice, get("/api/v1/dm")).andExpect(jsonPath("$[0].unreadCount").value(2));
    markRead(alice, dm, m[1]).andExpect(status().isNoContent());
    as(alice, get("/api/v1/dm")).andExpect(jsonPath("$[0].unreadCount").value(0));
  }
}
