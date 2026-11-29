package dev.baatcheet.web.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.baatcheet.core.domain.MessageType;
import dev.baatcheet.web.TestcontainersConfiguration;
import dev.baatcheet.web.config.ClockConfig;
import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.LongStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Limit;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * T2.02 — schema (Flyway V1), entities and repositories against a real PostgreSQL 18. Each test
 * runs in a transaction that is rolled back afterwards ({@code @DataJpaTest}).
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({TestcontainersConfiguration.class, ClockConfig.class, MessageWriter.class})
@Testcontainers(disabledWithoutDocker = true)
@DisabledIfEnvironmentVariable(named = "BAATCHEET_SKIP_LINUX_CONTAINERS", matches = "true")
class PersistenceIT {

  private static final Instant NOW = Instant.parse("2026-11-29T10:15:30Z");

  @Autowired private UserRepository users;
  @Autowired private RoomRepository rooms;
  @Autowired private RoomMemberRepository members;
  @Autowired private MessageRepository messages;
  @Autowired private MessageWriter writer;
  @Autowired private EntityManager em;

  private UserEntity user(String name) {
    return users.saveAndFlush(new UserEntity(name, null, "{bcrypt}hash", NOW));
  }

  private RoomEntity room(String slug, RoomType type) {
    return rooms.saveAndFlush(new RoomEntity(slug, slug, null, type, null, NOW));
  }

  private static void assertViolation(Runnable action) {
    assertThatThrownBy(action::run).isInstanceOf(DataIntegrityViolationException.class);
  }

  @Nested
  class Schema {

    @Test
    @DisplayName("Flyway V1 created the schema and the #general room")
    void generalRoomExists() {
      RoomEntity general = rooms.findBySlug("general").orElseThrow();
      assertThat(general.getType()).isEqualTo(RoomType.PUBLIC);
      assertThat(general.getCreatedBy()).isNull();
    }
  }

  @Nested
  class Users {

    @Test
    @DisplayName("usernames are unique case-insensitively (username_key)")
    void usernameKeyIsUnique() {
      UserEntity alice = user("Alice");
      assertThat(users.findByUsernameKey("alice"))
          .get()
          .extracting(UserEntity::getId)
          .isEqualTo(alice.getId());
      assertThat(users.existsByUsernameKey("alice")).isTrue();

      assertViolation(() -> user("ALICE"));
    }
  }

  @Nested
  class Rooms {

    @Test
    void slugIsUnique() {
      room("java", RoomType.PUBLIC);
      assertViolation(() -> room("java", RoomType.PRIVATE));
    }

    @Test
    @DisplayName("FR-205: joined rooms of a user, filtered by type, sorted by slug")
    void joinedRooms() {
      UserEntity alice = user("alice");
      RoomEntity java = room("java", RoomType.PUBLIC);
      RoomEntity secret = room("secret", RoomType.PRIVATE);
      RoomEntity dm = room("dm-1-2", RoomType.DIRECT);
      room("rust", RoomType.PUBLIC); // not joined
      for (RoomEntity r : List.of(secret, java, dm)) {
        members.save(new RoomMemberEntity(r.getId(), alice.getId(), MemberRole.MEMBER, NOW));
      }

      assertThat(rooms.findJoined(alice.getId(), List.of(RoomType.PUBLIC, RoomType.PRIVATE)))
          .extracting(RoomEntity::getSlug)
          .containsExactly("java", "secret");
      assertThat(rooms.findJoined(alice.getId(), List.of(RoomType.DIRECT)))
          .extracting(RoomEntity::getSlug)
          .containsExactly("dm-1-2");
    }

    @Test
    @DisplayName("membership key (room, user) is unique; counts and listing work")
    void memberships() {
      UserEntity alice = user("alice");
      UserEntity bob = user("bob");
      RoomEntity java = room("java", RoomType.PUBLIC);
      members.saveAndFlush(
          new RoomMemberEntity(java.getId(), alice.getId(), MemberRole.OWNER, NOW));
      members.saveAndFlush(
          new RoomMemberEntity(java.getId(), bob.getId(), MemberRole.MEMBER, NOW.plusSeconds(1)));

      assertThat(members.countByIdRoomId(java.getId())).isEqualTo(2);
      assertThat(members.isMember(java.getId(), bob.getId())).isTrue();
      assertThat(members.findByIdRoomIdOrderByJoinedAtAsc(java.getId()))
          .extracting(RoomMemberEntity::getUserId, RoomMemberEntity::getRole)
          .containsExactly(
              org.assertj.core.groups.Tuple.tuple(alice.getId(), MemberRole.OWNER),
              org.assertj.core.groups.Tuple.tuple(bob.getId(), MemberRole.MEMBER));
    }

    @Test
    @DisplayName("deleting a room deletes its memberships and messages (ON DELETE CASCADE)")
    void deleteCascades() {
      UserEntity alice = user("alice");
      RoomEntity java = room("java", RoomType.PUBLIC);
      members.saveAndFlush(
          new RoomMemberEntity(java.getId(), alice.getId(), MemberRole.OWNER, NOW));
      writer.insert(java.getId(), alice.getId(), MessageType.TEXT, "hi", null);

      rooms.deleteById(java.getId());
      rooms.flush();
      em.clear();

      assertThat(members.countByIdRoomId(java.getId())).isZero();
      assertThat(messages.findByRoomIdOrderByIdDesc(java.getId(), Limit.of(10))).isEmpty();
    }
  }

  @Nested
  class Messages {

    private long roomId;
    private long aliceId;

    @BeforeEach
    void setUp() {
      roomId = room("java", RoomType.PUBLIC).getId();
      aliceId = user("alice").getId();
    }

    private List<Long> ids(List<MessageEntity> page) {
      return page.stream().map(MessageEntity::getId).toList();
    }

    @Test
    @DisplayName("FR-208: keyset pages — newest first, then older pages, last page smaller")
    void keysetPagination() {
      long otherRoom = room("rust", RoomType.PUBLIC).getId();
      long[] stored = new long[120];
      for (int i = 0; i < 120; i++) {
        stored[i] = writer.insert(roomId, aliceId, MessageType.TEXT, "m" + i, null).id();
        writer.insert(otherRoom, aliceId, MessageType.TEXT, "noise " + i, null); // must not leak
      }

      List<MessageEntity> first = messages.findByRoomIdOrderByIdDesc(roomId, Limit.of(50));
      assertThat(ids(first)).isEqualTo(descending(stored, 119, 70));
      assertThat(first.getFirst().getContent()).isEqualTo("m119");

      long cursor = first.getLast().getId();
      List<MessageEntity> second =
          messages.findByRoomIdAndIdLessThanOrderByIdDesc(roomId, cursor, Limit.of(50));
      assertThat(ids(second)).isEqualTo(descending(stored, 69, 20));

      cursor = second.getLast().getId();
      List<MessageEntity> last =
          messages.findByRoomIdAndIdLessThanOrderByIdDesc(roomId, cursor, Limit.of(50));
      assertThat(ids(last)).isEqualTo(descending(stored, 19, 0)); // 20 < 50: no more pages

      assertThat(messages.findByRoomIdAndIdLessThanOrderByIdDesc(roomId, stored[0], Limit.of(50)))
          .isEmpty();
    }

    @Test
    @DisplayName("04-protocol §3.4: gap fill after reconnect returns newer messages oldest first")
    void gapFill() {
      long[] stored =
          LongStream.range(0, 10)
              .map(i -> writer.insert(roomId, aliceId, MessageType.TEXT, "m" + i, null).id())
              .toArray();

      assertThat(
              ids(
                  messages.findByRoomIdAndIdGreaterThanOrderByIdAsc(
                      roomId, stored[6], Limit.of(50))))
          .containsExactly(stored[7], stored[8], stored[9]);
    }

    @Test
    @DisplayName("FR-210: same clientMsgId twice -> one row, same id, second marked as duplicate")
    void idempotentInsert() {
      UUID clientMsgId = UUID.randomUUID();

      MessageWriter.Stored first =
          writer.insert(roomId, aliceId, MessageType.TEXT, "hello", clientMsgId);
      MessageWriter.Stored retry =
          writer.insert(roomId, aliceId, MessageType.TEXT, "hello", clientMsgId);

      assertThat(first.created()).isTrue();
      assertThat(retry.created()).isFalse();
      assertThat(retry.id()).isEqualTo(first.id());
      assertThat(retry.createdAt()).isEqualTo(first.createdAt());
      assertThat(messages.findByRoomIdOrderByIdDesc(roomId, Limit.of(10))).hasSize(1);
      assertThat(messages.findBySenderIdAndClientMsgId(aliceId, clientMsgId))
          .get()
          .extracting(MessageEntity::getId)
          .isEqualTo(first.id());
    }

    @Test
    @DisplayName("the same clientMsgId from two different senders is two messages")
    void clientIdsAreScopedPerSender() {
      UUID shared = UUID.randomUUID();
      long bobId = user("bob").getId();

      long a = writer.insert(roomId, aliceId, MessageType.TEXT, "a", shared).id();
      long b = writer.insert(roomId, bobId, MessageType.TEXT, "b", shared).id();

      assertThat(a).isNotEqualTo(b);
    }

    @Test
    @DisplayName("system messages (no sender, no client id) are always inserted")
    void systemMessages() {
      writer.insert(roomId, null, MessageType.SYSTEM, "bob joined", null);
      writer.insert(roomId, null, MessageType.SYSTEM, "bob joined", null);

      List<MessageEntity> page = messages.findByRoomIdOrderByIdDesc(roomId, Limit.of(10));
      assertThat(page).hasSize(2).allSatisfy(m -> assertThat(m.getSenderId()).isNull());
      assertThat(page.getFirst().getType()).isEqualTo(MessageType.SYSTEM);
      assertThat(page.getFirst().isDeleted()).isFalse();
    }

    @Test
    @DisplayName("content length is checked in code points: 2000 emoji fit, 2001 characters do not")
    void contentLengthCheck() {
      String twoThousandEmoji = "😀".repeat(2000); // 4000 UTF-16 chars, 2000 characters
      writer.insert(roomId, aliceId, MessageType.TEXT, twoThousandEmoji, null);
      assertThat(messages.findByRoomIdOrderByIdDesc(roomId, Limit.of(1)).getFirst().getContent())
          .isEqualTo(twoThousandEmoji);

      assertViolation(
          () -> writer.insert(roomId, aliceId, MessageType.TEXT, "x".repeat(2001), null));
    }

    @Test
    void emptyContentIsRejectedByTheDatabase() {
      assertViolation(() -> writer.insert(roomId, aliceId, MessageType.TEXT, "", null));
    }

    private static List<Long> descending(long[] stored, int fromIndex, int toIndex) {
      return LongStream.rangeClosed(toIndex, fromIndex)
          .map(i -> stored[(int) (fromIndex + toIndex - i)])
          .boxed()
          .toList();
    }
  }
}
