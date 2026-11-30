package dev.baatcheet.web.room;

import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.baatcheet.web.TestUsers;
import dev.baatcheet.web.TestcontainersConfiguration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.junit.jupiter.Testcontainers;

/** T2.04 — rooms REST API through the real security chain and PostgreSQL (05-api §2.2). */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@Testcontainers(disabledWithoutDocker = true)
@DisabledIfEnvironmentVariable(named = "BAATCHEET_SKIP_LINUX_CONTAINERS", matches = "true")
class RoomIT {

  @Autowired private MockMvc mvc;
  @Autowired private jakarta.persistence.EntityManagerFactory entityManagerFactory;

  private String alice;
  private String aliceName;
  private String bob;
  private String bobName;
  private String carol;
  private String carolName;

  @BeforeEach
  void users() throws Exception {
    aliceName = TestUsers.newName("alice");
    bobName = TestUsers.newName("bob");
    carolName = TestUsers.newName("carol");
    alice = TestUsers.register(mvc, aliceName);
    bob = TestUsers.register(mvc, bobName);
    carol = TestUsers.register(mvc, carolName);
  }

  private static String newSlug(String prefix) {
    return TestUsers.newName(prefix).toLowerCase();
  }

  private ResultActions as(String token, MockHttpServletRequestBuilder request) throws Exception {
    return mvc.perform(request.header("Authorization", "Bearer " + token));
  }

  private ResultActions create(String token, String slug, String type) throws Exception {
    return as(
        token,
        post("/api/v1/rooms")
            .contentType(MediaType.APPLICATION_JSON)
            .content(
                "{\"slug\":\"%s\",\"name\":\"Room %s\",\"description\":\"About %s\",\"type\":\"%s\"}"
                    .formatted(slug, slug, slug, type)));
  }

  private static void problem(ResultActions result, int status, String code) throws Exception {
    result.andExpect(status().is(status)).andExpect(jsonPath("$.code").value(code));
  }

  @Nested
  class Create {

    @Test
    @DisplayName("FR-204: 201 with Location; creator is OWNER; slug is lower-cased")
    void createsRoom() throws Exception {
      String slug = newSlug("java-");
      create(alice, slug.toUpperCase(), "PUBLIC")
          .andExpect(status().isCreated())
          .andExpect(header().string("Location", "/api/v1/rooms/" + slug))
          .andExpect(jsonPath("$.slug").value(slug))
          .andExpect(jsonPath("$.name").value("Room " + slug.toUpperCase()))
          .andExpect(jsonPath("$.type").value("PUBLIC"))
          .andExpect(jsonPath("$.memberCount").value(1))
          .andExpect(jsonPath("$.joined").value(true))
          .andExpect(jsonPath("$.role").value("OWNER"))
          .andExpect(jsonPath("$.unreadCount").value(0));
    }

    @Test
    @DisplayName("409 E_ROOM_EXISTS for a taken slug (any case)")
    void duplicateSlug() throws Exception {
      String slug = newSlug("dup-");
      create(alice, slug, "PUBLIC").andExpect(status().isCreated());
      problem(create(bob, slug.toUpperCase(), "PRIVATE"), 409, "E_ROOM_EXISTS");
    }

    @Test
    @DisplayName("400 for invalid slugs, reserved 'dm-' slugs, DIRECT type and bad names")
    void invalidInput() throws Exception {
      problem(create(alice, "a", "PUBLIC"), 400, "E_ROOM_INVALID");
      problem(create(alice, "-java", "PUBLIC"), 400, "E_ROOM_INVALID");
      problem(create(alice, "has space", "PUBLIC"), 400, "E_ROOM_INVALID");
      problem(create(alice, "dm-1-2", "PUBLIC"), 400, "E_ROOM_INVALID");
      problem(create(alice, newSlug("x"), "DIRECT"), 400, "E_BAD_ARGS");
      problem(
          as(
              alice,
              post("/api/v1/rooms")
                  .contentType(MediaType.APPLICATION_JSON)
                  .content(
                      "{\"slug\":\"%s\",\"name\":\"%s\",\"type\":\"PUBLIC\"}"
                          .formatted(newSlug("long"), "n".repeat(61)))),
          400,
          "E_BAD_ARGS");
    }

    @Test
    void requiresAuthentication() throws Exception {
      mvc.perform(get("/api/v1/rooms")).andExpect(status().isUnauthorized());
    }
  }

  @Nested
  class ListAndJoin {

    @Test
    @DisplayName("FR-205/206: join a public room (idempotent); lists show joined/role/memberCount")
    void joinAndList() throws Exception {
      String slug = newSlug("pub-");
      create(alice, slug, "PUBLIC");

      as(bob, put("/api/v1/rooms/" + slug + "/members/me")).andExpect(status().isNoContent());
      as(bob, put("/api/v1/rooms/" + slug + "/members/me")).andExpect(status().isNoContent());

      as(bob, get("/api/v1/rooms/" + slug))
          .andExpect(jsonPath("$.memberCount").value(2))
          .andExpect(jsonPath("$.joined").value(true))
          .andExpect(jsonPath("$.role").value("MEMBER"));
      as(bob, get("/api/v1/rooms")) // default scope: joined
          .andExpect(status().isOk())
          .andExpect(jsonPath("$[*].slug", hasItem(slug)));
      as(carol, get("/api/v1/rooms?scope=public"))
          .andExpect(jsonPath("$[?(@.slug=='" + slug + "')].joined").value(false))
          .andExpect(jsonPath("$[?(@.slug=='general')].type").value("PUBLIC"));
      as(carol, get("/api/v1/rooms?scope=joined"))
          .andExpect(jsonPath("$[*].slug", not(hasItem(slug))));
    }

    @Test
    @DisplayName("Concurrent joins of the same user all succeed (no 500 from a unique violation)")
    void concurrentJoins() throws Exception {
      String slug = newSlug("race-");
      create(alice, slug, "PUBLIC");
      int requests = 16;
      CountDownLatch start = new CountDownLatch(1);
      try (ExecutorService pool = Executors.newFixedThreadPool(requests)) {
        List<Future<Integer>> statuses = new ArrayList<>();
        for (int i = 0; i < requests; i++) {
          statuses.add(
              pool.submit(() -> {
                start.await();
                return as(bob, put("/api/v1/rooms/" + slug + "/members/me"))
                    .andReturn()
                    .getResponse()
                    .getStatus();
              }));
        }
        start.countDown();
        for (Future<Integer> status : statuses) {
          org.assertj.core.api.Assertions.assertThat(status.get()).isEqualTo(204);
        }
      }
      as(bob, get("/api/v1/rooms/" + slug)).andExpect(jsonPath("$.memberCount").value(2));
    }

    @Test
    @DisplayName("private rooms never appear in the public list")
    void privateRoomsAreNotListedPublicly() throws Exception {
      String slug = newSlug("priv-");
      create(alice, slug, "PRIVATE");
      as(bob, get("/api/v1/rooms?scope=public"))
          .andExpect(jsonPath("$[*].slug", not(hasItem(slug))));
      as(alice, get("/api/v1/rooms")).andExpect(jsonPath("$[*].slug", hasItem(slug)));
    }

    @Test
    @DisplayName("no N+1: listing 1 or 12 rooms runs the same number of SQL statements")
    void roomListQueryCountIsConstant() throws Exception {
      String owner = TestUsers.register(mvc, TestUsers.newName("many"));
      create(owner, newSlug("first-"), "PUBLIC");
      long withOneRoom = statementsFor(owner);

      for (int i = 0; i < 11; i++) {
        create(owner, newSlug("more-"), i % 2 == 0 ? "PUBLIC" : "PRIVATE");
      }
      long withTwelveRooms = statementsFor(owner);

      org.assertj.core.api.Assertions.assertThat(withTwelveRooms)
          .isEqualTo(withOneRoom)
          .isLessThanOrEqualTo(4); // rooms, member counts, caller's memberships, unread counts
    }

    private long statementsFor(String token) throws Exception {
      org.hibernate.stat.Statistics stats =
          entityManagerFactory.unwrap(org.hibernate.SessionFactory.class).getStatistics();
      stats.clear();
      as(token, get("/api/v1/rooms")).andExpect(status().isOk());
      return stats.getPrepareStatementCount();
    }

    @Test
    void invalidScope() throws Exception {
      problem(as(alice, get("/api/v1/rooms?scope=everything")), 400, "E_BAD_ARGS");
    }
  }

  @Nested
  class PrivateRooms {

    private String slug;

    @BeforeEach
    void privateRoom() throws Exception {
      slug = newSlug("secret-");
      create(alice, slug, "PRIVATE").andExpect(status().isCreated());
    }

    @Test
    @DisplayName("06-security §3.4: non-members get 404 everywhere — existence stays hidden")
    void hiddenFromNonMembers() throws Exception {
      problem(as(bob, get("/api/v1/rooms/" + slug)), 404, "E_ROOM_NOT_FOUND");
      problem(as(bob, put("/api/v1/rooms/" + slug + "/members/me")), 404, "E_ROOM_NOT_FOUND");
      problem(as(bob, get("/api/v1/rooms/" + slug + "/members")), 404, "E_ROOM_NOT_FOUND");
      problem(as(bob, delete("/api/v1/rooms/" + slug + "/members/me")), 404, "E_ROOM_NOT_FOUND");
    }

    @Test
    @DisplayName("FR-214: the owner adds and removes members; members cannot")
    void ownerManagesMembers() throws Exception {
      as(alice, put("/api/v1/rooms/" + slug + "/members/" + bobName))
          .andExpect(status().isNoContent());
      as(bob, get("/api/v1/rooms/" + slug))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.role").value("MEMBER"));

      problem(as(bob, put("/api/v1/rooms/" + slug + "/members/" + carolName)), 403, "E_FORBIDDEN");
      problem(
          as(bob, delete("/api/v1/rooms/" + slug + "/members/" + aliceName)), 403, "E_FORBIDDEN");

      as(alice, delete("/api/v1/rooms/" + slug + "/members/" + bobName))
          .andExpect(status().isNoContent());
      problem(as(bob, get("/api/v1/rooms/" + slug)), 404, "E_ROOM_NOT_FOUND");
    }

    @Test
    void addingUnknownUsersFails() throws Exception {
      problem(
          as(alice, put("/api/v1/rooms/" + slug + "/members/nobody999999")), 404, "E_NO_SUCH_USER");
      problem(as(alice, put("/api/v1/rooms/" + slug + "/members/!!")), 404, "E_NO_SUCH_USER");
    }
  }

  @Nested
  class LeavingAndMembers {

    @Test
    @DisplayName("FR-211: members in join order with roles; non-members of public rooms get 403")
    void listsMembers() throws Exception {
      String slug = newSlug("team-");
      create(alice, slug, "PUBLIC");
      as(bob, put("/api/v1/rooms/" + slug + "/members/me"));

      as(bob, get("/api/v1/rooms/" + slug + "/members"))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.length()").value(2))
          .andExpect(jsonPath("$[0].username").value(aliceName))
          .andExpect(jsonPath("$[0].role").value("OWNER"))
          .andExpect(jsonPath("$[0].displayName").value(aliceName))
          .andExpect(jsonPath("$[1].username").value(bobName))
          .andExpect(jsonPath("$[1].role").value("MEMBER"));
      problem(as(carol, get("/api/v1/rooms/" + slug + "/members")), 403, "E_NOT_IN_ROOM");
    }

    @Test
    @DisplayName(
        "owner leaves -> longest-standing member becomes owner; last member keeps the room")
    void ownershipTransfer() throws Exception {
      String slug = newSlug("hand-");
      create(alice, slug, "PUBLIC");
      as(bob, put("/api/v1/rooms/" + slug + "/members/me"));
      as(carol, put("/api/v1/rooms/" + slug + "/members/me"));

      as(alice, delete("/api/v1/rooms/" + slug + "/members/me")).andExpect(status().isNoContent());
      as(bob, get("/api/v1/rooms/" + slug + "/members"))
          .andExpect(jsonPath("$.length()").value(2))
          .andExpect(jsonPath("$[0].username").value(bobName))
          .andExpect(jsonPath("$[0].role").value("OWNER"));

      as(bob, delete("/api/v1/rooms/" + slug + "/members/me"));
      as(carol, delete("/api/v1/rooms/" + slug + "/members/me"));
      as(alice, get("/api/v1/rooms/" + slug))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.memberCount").value(0));
    }

    @Test
    @DisplayName("leaving a room you are not in is a no-op (204)")
    void leaveIsIdempotent() throws Exception {
      String slug = newSlug("idem-");
      create(alice, slug, "PUBLIC");
      as(bob, delete("/api/v1/rooms/" + slug + "/members/me")).andExpect(status().isNoContent());
    }

    @Test
    @DisplayName("#general has no owner: nobody can manage its members")
    void generalHasNoOwner() throws Exception {
      as(alice, put("/api/v1/rooms/general/members/me")).andExpect(status().isNoContent());
      problem(as(alice, put("/api/v1/rooms/general/members/" + bobName)), 403, "E_FORBIDDEN");
    }

    @Test
    void unknownRoom() throws Exception {
      problem(as(alice, get("/api/v1/rooms/no-such-room")), 404, "E_ROOM_NOT_FOUND");
    }
  }
}
