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
import jakarta.persistence.EntityManagerFactory;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * T2.10 — message history (FR-208, 05-api §2.3): keyset pages in both directions, exact page
 * boundaries, parameter validation, membership checks and a constant number of SQL statements.
 * Messages are seeded through {@link MessageWriter}, the same writer the STOMP path uses.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@Testcontainers(disabledWithoutDocker = true)
@DisabledIfEnvironmentVariable(named = "BAATCHEET_SKIP_LINUX_CONTAINERS", matches = "true")
class MessageHistoryIT {

  @Autowired private MockMvc mvc;
  @Autowired private MessageWriter writer;
  @Autowired private RoomRepository rooms;
  @Autowired private UserRepository users;
  @Autowired private EntityManagerFactory entityManagerFactory;

  private String aliceName;
  private String alice;
  private String bobName;
  private String bob;

  @BeforeEach
  void users() throws Exception {
    aliceName = TestUsers.newName("alice");
    alice = TestUsers.register(mvc, aliceName);
    bobName = TestUsers.newName("bob");
    bob = TestUsers.register(mvc, bobName);
  }

  // ---- helpers ----

  private ResultActions as(String token, String url) throws Exception {
    return mvc.perform(get(url).header("Authorization", "Bearer " + token));
  }

  private String createRoom(String token, String type) throws Exception {
    String slug = TestUsers.newName("hist-").toLowerCase(Locale.ROOT);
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

  private long userId(String username) {
    return users.findByUsernameKey(username.toLowerCase(Locale.ROOT)).orElseThrow().getId();
  }

  private long roomId(String slug) {
    return rooms.findBySlug(slug).orElseThrow().getId();
  }

  /** Stores {@code count} messages "m0".."m{count-1}" by {@code sender}; returns their ids. */
  private long[] seed(String slug, String sender, int count) {
    long room = roomId(slug);
    long senderId = userId(sender);
    long[] ids = new long[count];
    for (int i = 0; i < count; i++) {
      ids[i] = writer.insert(room, senderId, MessageType.TEXT, "m" + i, null).id();
    }
    return ids;
  }

  private record Page(List<Long> ids, Long nextCursor) {}

  private Page page(String token, String slug, String query) throws Exception {
    String body =
        as(token, "/api/v1/rooms/" + slug + "/messages" + query)
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    List<Number> ids = JsonPath.read(body, "$.items[*].id");
    Number next = JsonPath.read(body, "$.nextCursor");
    return new Page(
        ids.stream().map(Number::longValue).toList(), next == null ? null : next.longValue());
  }

  private static List<Long> pick(long[] ids, int... indexes) {
    return java.util.Arrays.stream(indexes).mapToObj(i -> ids[i]).toList();
  }

  // ---- tests ----

  @Test
  @DisplayName("Empty room: no items, nextCursor null")
  void emptyRoom() throws Exception {
    String slug = createRoom(alice, "PUBLIC");
    as(alice, "/api/v1/rooms/" + slug + "/messages")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items.length()").value(0))
        .andExpect(jsonPath("$.nextCursor").isEmpty());
  }

  @Test
  @DisplayName("FR-208: newest page first, then older pages via before=, last page has no cursor")
  void scrollBack() throws Exception {
    String slug = createRoom(alice, "PUBLIC");
    long[] m = seed(slug, aliceName, 7);

    Page first = page(alice, slug, "?limit=3");
    assertThat(first.ids()).isEqualTo(pick(m, 6, 5, 4));
    assertThat(first.nextCursor()).isEqualTo(m[4]);

    Page second = page(alice, slug, "?limit=3&before=" + first.nextCursor());
    assertThat(second.ids()).isEqualTo(pick(m, 3, 2, 1));
    assertThat(second.nextCursor()).isEqualTo(m[1]);

    Page last = page(alice, slug, "?limit=3&before=" + second.nextCursor());
    assertThat(last.ids()).isEqualTo(pick(m, 0));
    assertThat(last.nextCursor()).isNull();
  }

  @Test
  @DisplayName(
      "Exact page boundary: a full last page ends with nextCursor null (no empty extra page)")
  void exactBoundary() throws Exception {
    String slug = createRoom(alice, "PUBLIC");
    long[] m = seed(slug, aliceName, 6);

    Page first = page(alice, slug, "?limit=3");
    assertThat(first.nextCursor()).isEqualTo(m[3]);
    Page second = page(alice, slug, "?limit=3&before=" + first.nextCursor());
    assertThat(second.ids()).isEqualTo(pick(m, 2, 1, 0));
    assertThat(second.nextCursor()).isNull();

    Page all = page(alice, slug, "?limit=6");
    assertThat(all.ids()).hasSize(6);
    assertThat(all.nextCursor()).isNull();
  }

  @Test
  @DisplayName("04-protocol §3.4: after= fills the gap oldest first, page by page")
  void gapFill() throws Exception {
    String slug = createRoom(alice, "PUBLIC");
    long[] m = seed(slug, aliceName, 7);

    Page first = page(alice, slug, "?limit=3&after=" + m[1]);
    assertThat(first.ids()).isEqualTo(pick(m, 2, 3, 4));
    assertThat(first.nextCursor()).isEqualTo(m[4]);

    Page rest = page(alice, slug, "?limit=3&after=" + first.nextCursor());
    assertThat(rest.ids()).isEqualTo(pick(m, 5, 6));
    assertThat(rest.nextCursor()).isNull();

    assertThat(page(alice, slug, "?after=" + m[6]).ids()).isEmpty();
    assertThat(page(alice, slug, "?after=0").ids()).hasSize(7); // from the very beginning
  }

  @Test
  @DisplayName("Default limit is 50; other rooms never leak into a page")
  void defaultLimitAndIsolation() throws Exception {
    String slug = createRoom(alice, "PUBLIC");
    String other = createRoom(alice, "PUBLIC");
    seed(other, aliceName, 5);
    long[] m = seed(slug, aliceName, 55);

    Page first = page(alice, slug, "");
    assertThat(first.ids()).hasSize(50).first().isEqualTo(m[54]);
    assertThat(first.nextCursor()).isEqualTo(m[5]);
    assertThat(page(alice, slug, "?before=" + m[5]).ids()).isEqualTo(pick(m, 4, 3, 2, 1, 0));
  }

  @Test
  @DisplayName("Items carry room, sender, type, content and millisecond timestamps")
  void itemFields() throws Exception {
    String slug = createRoom(alice, "PUBLIC");
    long room = roomId(slug);
    writer.insert(room, userId(aliceName), MessageType.ACTION, "waves", null);
    writer.insert(room, null, MessageType.SYSTEM, "server restarted", null);

    String body =
        as(alice, "/api/v1/rooms/" + slug + "/messages")
            .andExpect(jsonPath("$.items[0].type").value("SYSTEM"))
            .andExpect(jsonPath("$.items[0].sender").isEmpty())
            .andExpect(jsonPath("$.items[1].room").value(slug))
            .andExpect(jsonPath("$.items[1].sender").value(aliceName))
            .andExpect(jsonPath("$.items[1].type").value("ACTION"))
            .andExpect(jsonPath("$.items[1].content").value("waves"))
            .andExpect(jsonPath("$.items[1].editedAt").isEmpty())
            .andExpect(jsonPath("$.items[1].deleted").value(false))
            .andReturn()
            .getResponse()
            .getContentAsString();
    String createdAt = JsonPath.read(body, "$.items[1].createdAt");
    assertThat(Instant.parse(createdAt).getNano() % 1_000_000).isZero();
  }

  @Test
  @DisplayName("Invalid parameters -> 400 E_BAD_ARGS")
  void invalidParameters() throws Exception {
    String slug = createRoom(alice, "PUBLIC");
    String base = "/api/v1/rooms/" + slug + "/messages";
    for (String query :
        List.of(
            "?limit=0",
            "?limit=101",
            "?limit=abc",
            "?before=abc",
            "?before=0",
            "?after=-1",
            "?before=10&after=5")) {
      as(alice, base + query)
          .andExpect(status().isBadRequest())
          .andExpect(jsonPath("$.code").value("E_BAD_ARGS"));
    }
    as(alice, base + "?limit=100").andExpect(status().isOk());
  }

  @Test
  @DisplayName(
      "06-security §3.4: members only — 403 public, 404 private, DM and unknown, 401 anonymous")
  void membersOnly() throws Exception {
    String open = createRoom(alice, "PUBLIC");
    String closed = createRoom(alice, "PRIVATE");
    seed(open, aliceName, 1);

    as(bob, "/api/v1/rooms/" + open + "/messages")
        .andExpect(status().isForbidden())
        .andExpect(jsonPath("$.code").value("E_NOT_IN_ROOM"));
    as(bob, "/api/v1/rooms/" + closed + "/messages")
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("E_ROOM_NOT_FOUND"));
    as(bob, "/api/v1/rooms/no-such-room/messages").andExpect(status().isNotFound());
    mvc.perform(get("/api/v1/rooms/" + open + "/messages")).andExpect(status().isUnauthorized());

    // After joining, the same request works.
    mvc.perform(
            put("/api/v1/rooms/" + open + "/members/me").header("Authorization", "Bearer " + bob))
        .andExpect(status().isNoContent());
    as(bob, "/api/v1/rooms/" + open + "/messages")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.items.length()").value(1));
  }

  @Test
  @DisplayName("06-security §5: DM history is visible to both participants and 404 for anyone else")
  void dmHistory() throws Exception {
    String carol = TestUsers.register(mvc, TestUsers.newName("carol"));
    String dm =
        JsonPath.read(
            mvc.perform(put("/api/v1/dm/" + bobName).header("Authorization", "Bearer " + alice))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString(),
            "$.slug");
    seed(dm, aliceName, 2);

    assertThat(page(alice, dm, "").ids()).hasSize(2);
    assertThat(page(bob, dm, "").ids()).hasSize(2);
    as(carol, "/api/v1/rooms/" + dm + "/messages")
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.code").value("E_ROOM_NOT_FOUND"));
  }

  @Test
  @DisplayName("No N+1: a page from 1 sender and a page from 10 senders run the same SQL count")
  void constantStatementCount() throws Exception {
    String slug = createRoom(alice, "PUBLIC");
    seed(slug, aliceName, 10);
    long oneSender = statementsFor(slug);

    long room = roomId(slug);
    for (int i = 0; i < 10; i++) {
      String name = TestUsers.newName("s");
      TestUsers.register(mvc, name);
      writer.insert(room, userId(name), MessageType.TEXT, "hi from " + name, null);
    }
    long tenSenders = statementsFor(slug);

    assertThat(tenSenders).isEqualTo(oneSender).isLessThanOrEqualTo(3); // room, membership, page
  }

  private long statementsFor(String slug) throws Exception {
    Statistics stats = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
    stats.clear();
    as(alice, "/api/v1/rooms/" + slug + "/messages").andExpect(status().isOk());
    return stats.getPrepareStatementCount();
  }
}
