package dev.baatcheet.core.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.baatcheet.core.domain.ChatMessage;
import dev.baatcheet.core.domain.MessageText;
import dev.baatcheet.core.domain.MessageType;
import dev.baatcheet.core.domain.Nickname;
import dev.baatcheet.core.domain.RoomName;
import dev.baatcheet.core.error.ChatException;
import dev.baatcheet.core.error.ErrorCode;
import dev.baatcheet.core.event.MemberJoined;
import dev.baatcheet.core.event.MemberLeft;
import dev.baatcheet.core.event.MessagePosted;
import dev.baatcheet.core.event.NickChanged;
import dev.baatcheet.core.event.PrivateMessage;
import dev.baatcheet.core.ratelimit.RateLimit;
import dev.baatcheet.core.service.ChatService.JoinResult;
import dev.baatcheet.core.service.ChatService.NickResult;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** T1.05 — functional behaviour of the in-memory chat service. */
class DefaultChatServiceTest {

  private static final Instant NOW = Instant.parse("2026-11-29T10:15:30.123Z");
  private static final RoomName GENERAL = RoomName.GENERAL;
  private static final RoomName JAVA = RoomName.parse("#java");
  private static final RoomName RUST = RoomName.parse("#rust");

  private final DefaultChatService chat = new DefaultChatService(Clock.fixed(NOW, ZoneOffset.UTC));
  private final Map<Session, RecordingSink> sinks = new HashMap<>();

  private Session connect() {
    RecordingSink sink = new RecordingSink();
    Session session = chat.connect(sink);
    sinks.put(session, sink);
    return session;
  }

  private Session registered(String nick) {
    Session session = connect();
    chat.setNickname(session, nick);
    return session;
  }

  private Session inRooms(String nick, String... rooms) {
    Session session = registered(nick);
    for (String room : rooms) {
      chat.join(session, room);
    }
    return session;
  }

  private RecordingSink sink(Session session) {
    return sinks.get(session);
  }

  private void drainAll() {
    sinks.values().forEach(RecordingSink::drain);
  }

  private static Nickname nick(String value) {
    return new Nickname(value);
  }

  private static void assertError(ErrorCode code, ThrowingCallable call) {
    assertThatThrownBy(call)
        .isInstanceOf(ChatException.class)
        .extracting(e -> ((ChatException) e).code())
        .isEqualTo(code);
  }

  @Nested
  class Connecting {

    @Test
    @DisplayName("FR-101: a new session is open, unregistered and in no room")
    void newSessionIsUnregistered() {
      Session session = connect();

      assertThat(session.isRegistered()).isFalse();
      assertThat(session.nickname()).isEmpty();
      assertThat(session.rooms()).isEmpty();
      assertThat(session.activeRoom()).isEmpty();
      assertThat(session.isClosed()).isFalse();
    }

    @Test
    void sessionIdsAreUniqueAndIncreasing() {
      Session first = connect();
      Session second = connect();
      assertThat(second.id()).isGreaterThan(first.id());
      assertThat(first.toString()).contains("id=" + first.id());
    }

    @Test
    @DisplayName("E_NOT_REGISTERED for every room/message operation before /nick")
    void unregisteredSessionsCannotChat() {
      Session s = connect();

      assertError(ErrorCode.E_NOT_REGISTERED, () -> chat.join(s, "#java"));
      assertError(ErrorCode.E_NOT_REGISTERED, () -> chat.leave(s, Optional.empty()));
      assertError(ErrorCode.E_NOT_REGISTERED, () -> chat.say(s, "hello"));
      assertError(ErrorCode.E_NOT_REGISTERED, () -> chat.action(s, "waves"));
      assertError(ErrorCode.E_NOT_REGISTERED, () -> chat.privateMessage(s, "bob", "hi"));
      assertError(ErrorCode.E_NOT_REGISTERED, () -> chat.listRooms(s));
      assertError(ErrorCode.E_NOT_REGISTERED, () -> chat.listMembers(s, Optional.empty()));
    }
  }

  @Nested
  class Nicknames {

    @Test
    @DisplayName("FR-102: registering sets the nickname without joining any room")
    void registers() {
      Session s = connect();

      assertThat(chat.setNickname(s, "Alice")).isEqualTo(NickResult.REGISTERED);
      assertThat(s.nickname()).contains(nick("Alice"));
      assertThat(s.rooms()).isEmpty(); // auto-join #general is the command handler's job (T1.09)
    }

    @Test
    @DisplayName("FR-102: duplicate nickname (any case) -> E_NICK_TAKEN, still unregistered")
    void duplicateIsRejected() {
      registered("alice");
      Session b = connect();

      assertThatThrownBy(() -> chat.setNickname(b, "ALICE"))
          .isInstanceOf(ChatException.class)
          .hasMessage("Nickname 'ALICE' is already in use");
      assertThat(b.isRegistered()).isFalse();
    }

    @Test
    void invalidNicknameIsRejected() {
      Session s = connect();
      assertError(ErrorCode.E_NICK_INVALID, () -> chat.setNickname(s, "x"));
      assertThat(s.isRegistered()).isFalse();
    }

    @Test
    @DisplayName("FR-115: rename frees the old name and notifies each room-mate once")
    void renameNotifiesRoomMatesOnce() {
      Session alice = inRooms("alice", "#java", "#rust");
      Session bob = inRooms("bob", "#java", "#rust"); // shares two rooms
      Session carol = inRooms("carol", "#java");
      Session dave = inRooms("dave", "#go"); // shares nothing
      drainAll();

      assertThat(chat.setNickname(alice, "ally")).isEqualTo(NickResult.CHANGED);

      NickChanged expected = new NickChanged(nick("alice"), nick("ally"));
      assertThat(sink(alice).events()).containsExactly(expected);
      assertThat(sink(bob).events()).containsExactly(expected);
      assertThat(sink(carol).events()).containsExactly(expected);
      assertThat(sink(dave).events()).isEmpty();
      assertThat(chat.setNickname(connect(), "alice")).isEqualTo(NickResult.REGISTERED);
    }

    @Test
    @DisplayName("FR-115: changing only the case is allowed")
    void caseOnlyRename() {
      Session alice = registered("alice");
      assertThat(chat.setNickname(alice, "Alice")).isEqualTo(NickResult.CHANGED);
      assertThat(alice.nickname()).contains(nick("Alice"));
      assertError(ErrorCode.E_NICK_TAKEN, () -> chat.setNickname(connect(), "alice"));
    }

    @Test
    void renameToTakenNameIsRejected() {
      Session alice = registered("alice");
      registered("bob");

      assertError(ErrorCode.E_NICK_TAKEN, () -> chat.setNickname(alice, "Bob"));
      assertThat(alice.nickname()).contains(nick("alice"));
    }

    @Test
    void sameNicknameIsUnchanged() {
      Session alice = registered("alice");
      assertThat(chat.setNickname(alice, "alice")).isEqualTo(NickResult.UNCHANGED);
    }
  }

  @Nested
  class Rooms {

    @Test
    @DisplayName("FR-104: join creates the room, everyone incl. the joiner gets JOINED")
    void joinCreatesRoomAndBroadcasts() {
      Session alice = inRooms("alice", "#java");
      Session bob = registered("bob");
      drainAll();

      assertThat(chat.join(bob, "#Java")).isEqualTo(JoinResult.JOINED);

      MemberJoined joined = new MemberJoined(JAVA, nick("bob"));
      assertThat(sink(alice).events()).containsExactly(joined);
      assertThat(sink(bob).events()).containsExactly(joined);
      assertThat(bob.rooms()).containsExactly(JAVA);
      assertThat(bob.activeRoom()).contains(JAVA);
    }

    @Test
    @DisplayName("FR-107: joining a room you are in only switches the active room")
    void rejoinSwitchesActiveRoom() {
      Session alice = inRooms("alice", "#java", "#rust");
      drainAll();

      assertThat(chat.join(alice, "#java")).isEqualTo(JoinResult.SWITCHED);
      assertThat(alice.activeRoom()).contains(JAVA);
      assertThat(sink(alice).events()).isEmpty();
      assertThat(alice.rooms()).containsExactly(JAVA, RUST);
    }

    @Test
    void invalidRoomIsRejected() {
      Session alice = registered("alice");
      assertError(ErrorCode.E_ROOM_INVALID, () -> chat.join(alice, "java"));
    }

    @Test
    @DisplayName("FR-105: leave notifies everyone incl. the leaver; active falls back")
    void leaveNotifiesAndFallsBack() {
      Session alice = inRooms("alice", "#general", "#java", "#rust");
      Session bob = inRooms("bob", "#rust");
      drainAll();

      chat.leave(alice, Optional.empty()); // active room is #rust

      MemberLeft left = new MemberLeft(RUST, nick("alice"), MemberLeft.LEFT);
      assertThat(sink(alice).events()).containsExactly(left);
      assertThat(sink(bob).events()).containsExactly(left);
      assertThat(alice.rooms()).containsExactly(GENERAL, JAVA);
      assertThat(alice.activeRoom()).contains(JAVA); // most recently joined remaining room
    }

    @Test
    void leavingANonActiveRoomKeepsTheActiveRoom() {
      Session alice = inRooms("alice", "#java", "#rust");
      chat.leave(alice, Optional.of("#java"));
      assertThat(alice.activeRoom()).contains(RUST);
    }

    @Test
    void leavingTheLastRoomClearsTheActiveRoom() {
      Session alice = inRooms("alice", "#java");
      chat.leave(alice, Optional.empty());
      assertThat(alice.activeRoom()).isEmpty();
      assertError(ErrorCode.E_NO_ACTIVE_ROOM, () -> chat.leave(alice, Optional.empty()));
    }

    @Test
    void leavingARoomYouAreNotInIsRejected() {
      Session alice = inRooms("alice", "#java");
      inRooms("bob", "#rust");
      assertThatThrownBy(() -> chat.leave(alice, Optional.of("#rust")))
          .isInstanceOf(ChatException.class)
          .hasMessage("You are not in #rust");
    }

    @Test
    @DisplayName("FR-116: empty rooms disappear, #general always stays")
    void emptyRoomsAreDeleted() {
      Session alice = inRooms("alice", "#general", "#java");
      chat.leave(alice, Optional.of("#java"));
      chat.leave(alice, Optional.of("#general"));

      assertThat(chat.listRooms(alice)).containsExactly(new RoomInfo(GENERAL, 0));
    }

    @Test
    @DisplayName("FR-108: rooms are listed sorted by name with member counts")
    void listsRooms() {
      Session alice = inRooms("alice", "#java", "#rust");
      inRooms("bob", "#java");

      assertThat(chat.listRooms(alice))
          .containsExactly(new RoomInfo(GENERAL, 0), new RoomInfo(JAVA, 2), new RoomInfo(RUST, 1));
    }

    @Test
    @DisplayName("FR-109: members of the active room, sorted case-insensitively")
    void listsMembersOfActiveRoom() {
      Session carol = inRooms("carol", "#java");
      inRooms("Bob", "#java");
      inRooms("alice", "#java");

      assertThat(chat.listMembers(carol, Optional.empty()))
          .isEqualTo(new RoomMembers(JAVA, List.of(nick("alice"), nick("Bob"), nick("carol"))));
    }

    @Test
    void listsMembersOfAnyExistingRoom() {
      Session alice = inRooms("alice", "#java");
      inRooms("bob", "#rust");

      assertThat(chat.listMembers(alice, Optional.of("#rust")).members())
          .containsExactly(nick("bob"));
      assertThatThrownBy(() -> chat.listMembers(alice, Optional.of("#nope")))
          .isInstanceOf(ChatException.class)
          .hasMessage("Room #nope does not exist");
      assertError(
          ErrorCode.E_NO_ACTIVE_ROOM, () -> chat.listMembers(registered("x_y"), Optional.empty()));
    }
  }

  @Nested
  class Messages {

    @Test
    @DisplayName("FR-106: a message reaches every member incl. the sender, nobody else")
    void sayBroadcastsToRoom() {
      Session alice = inRooms("alice", "#java");
      Session bob = inRooms("bob", "#java");
      Session carol = inRooms("carol", "#rust");
      drainAll();

      chat.say(alice, "  hello \u001B[2Jeveryone ");

      MessagePosted expected =
          new MessagePosted(
              new ChatMessage(
                  JAVA, nick("alice"), MessageType.TEXT, MessageText.of("hello [2Jeveryone"), NOW));
      assertThat(sink(alice).events()).containsExactly(expected);
      assertThat(sink(bob).events()).containsExactly(expected);
      assertThat(sink(carol).events()).isEmpty();
    }

    @Test
    @DisplayName("FR-111: /me posts an ACTION message")
    void actionPostsActionType() {
      Session alice = inRooms("alice", "#java");
      drainAll();

      chat.action(alice, "waves");

      assertThat(sink(alice).events())
          .singleElement()
          .isInstanceOfSatisfying(
              MessagePosted.class,
              e -> assertThat(e.message().type()).isEqualTo(MessageType.ACTION));
    }

    @Test
    void messageErrors() {
      Session alice = registered("alice");
      assertError(ErrorCode.E_NO_ACTIVE_ROOM, () -> chat.say(alice, "hi"));
      chat.join(alice, "#java");
      assertError(ErrorCode.E_MESSAGE_INVALID, () -> chat.say(alice, "   "));
      assertError(ErrorCode.E_MESSAGE_INVALID, () -> chat.action(alice, "a".repeat(2001)));
    }

    @Test
    @DisplayName("FR-110: a private message reaches recipient and sender only")
    void privateMessage() {
      Session alice = inRooms("alice", "#java");
      Session bob = inRooms("bob", "#java");
      Session carol = inRooms("carol", "#java");
      drainAll();

      chat.privateMessage(alice, "BOB", "psst");

      PrivateMessage expected =
          new PrivateMessage(nick("alice"), nick("bob"), MessageText.of("psst"), NOW);
      assertThat(sink(bob).events()).containsExactly(expected);
      assertThat(sink(alice).events()).containsExactly(expected);
      assertThat(sink(carol).events()).isEmpty();
    }

    @Test
    void privateMessageToSelfIsDeliveredOnce() {
      Session alice = registered("alice");
      chat.privateMessage(alice, "alice", "note to self");
      assertThat(sink(alice).events()).hasSize(1);
    }

    @Test
    void privateMessageErrors() {
      Session alice = registered("alice");
      registered("bob");

      assertThatThrownBy(() -> chat.privateMessage(alice, "zed", "hi"))
          .isInstanceOf(ChatException.class)
          .hasMessage("No such user 'zed'");
      assertError(ErrorCode.E_NO_SUCH_USER, () -> chat.privateMessage(alice, "!!", "hi"));
      assertError(ErrorCode.E_MESSAGE_INVALID, () -> chat.privateMessage(alice, "bob", " "));
    }
  }

  @Nested
  class Disconnecting {

    @Test
    @DisplayName("FR-113: disconnect notifies remaining members, frees nick, deletes empty rooms")
    void disconnectCleansUp() {
      Session alice = inRooms("alice", "#general", "#rust");
      Session bob = inRooms("bob", "#general");
      drainAll();

      chat.disconnect(alice, "connection-lost");

      assertThat(sink(bob).events())
          .containsExactly(new MemberLeft(GENERAL, nick("alice"), "connection-lost"));
      assertThat(sink(alice).events()).isEmpty(); // the leaver's connection is going away
      assertThat(sink(alice).closeReason()).isEqualTo("connection-lost");
      assertThat(alice.isClosed()).isTrue();
      assertThat(alice.rooms()).isEmpty();
      assertThat(chat.listRooms(bob)).extracting(RoomInfo::room).containsExactly(GENERAL);
      assertThat(chat.setNickname(connect(), "alice")).isEqualTo(NickResult.REGISTERED);
    }

    @Test
    @DisplayName("disconnect is idempotent and closes the sink exactly once")
    void disconnectIsIdempotent() {
      Session alice = inRooms("alice", "#java");
      Session bob = inRooms("bob", "#java");
      drainAll();

      chat.disconnect(alice, "quit");
      chat.disconnect(alice, "quit");

      assertThat(sink(alice).closeCalls()).isEqualTo(1);
      assertThat(sink(bob).events()).hasSize(1);
    }

    @Test
    void unregisteredSessionCanDisconnect() {
      Session s = connect();
      chat.disconnect(s, "quit");
      assertThat(s.isClosed()).isTrue();
      assertThat(sink(s).closeReason()).isEqualTo("quit");
    }

    @Test
    @DisplayName("quit reasons are sanitized, capped at 200 code points, blank -> 'quit'")
    void reasonsAreCleaned() {
      Session bob = inRooms("bob", "#java");
      Session a = inRooms("aaa", "#java");
      Session b = inRooms("bbb", "#java");
      Session c = inRooms("ccc", "#java");
      drainAll();

      chat.disconnect(a, "  bye\u0007 ");
      chat.disconnect(b, " \t ");
      chat.disconnect(c, "x".repeat(500));

      assertThat(sink(bob).events())
          .extracting(e -> ((MemberLeft) e).reason())
          .containsExactly("bye", "quit", "x".repeat(200));
    }

    @Test
    @DisplayName("operations on a closed session fail fast")
    void closedSessionRejectsOperations() {
      Session alice = registered("alice");
      chat.disconnect(alice, "quit");

      assertThatIllegalStateException().isThrownBy(() -> chat.say(alice, "hi"));
      assertThatIllegalStateException().isThrownBy(() -> chat.setNickname(alice, "bob"));
    }
  }

  @Nested
  class SlowConsumers {

    @Test
    @DisplayName("ADR-005: a member whose queue is full is disconnected; others carry on")
    void slowConsumerIsDisconnected() {
      Session alice = inRooms("alice", "#java");
      Session bob = inRooms("bob", "#java");
      Session carol = inRooms("carol", "#java");
      drainAll();
      sink(bob).rejectEverything();

      chat.say(alice, "hello");

      assertThat(bob.isClosed()).isTrue();
      assertThat(sink(bob).closeReason()).isEqualTo(MemberLeft.SLOW_CONSUMER);
      assertThat(sink(carol).events())
          .hasSize(2)
          .last()
          .isEqualTo(new MemberLeft(JAVA, nick("bob"), MemberLeft.SLOW_CONSUMER));
      assertThat(chat.listMembers(alice, Optional.empty()).members())
          .containsExactly(nick("alice"), nick("carol"));
    }

    @Test
    void slowPrivateMessageRecipientIsDisconnected() {
      Session alice = registered("alice");
      Session bob = registered("bob");
      sink(bob).rejectEverything();

      chat.privateMessage(alice, "bob", "hi");

      assertThat(bob.isClosed()).isTrue();
      assertThat(alice.isClosed()).isFalse();
    }
  }

  @Nested
  class RateLimiting {

    private final AtomicLong nanos = new AtomicLong();
    private final DefaultChatService limited =
        new DefaultChatService(Clock.fixed(NOW, ZoneOffset.UTC), new RateLimit(3, 1), nanos::get);

    private Session member(String nick) {
      Session s = limited.connect(new RecordingSink());
      limited.setNickname(s, nick);
      limited.join(s, "#java");
      return s;
    }

    @Test
    @DisplayName("T1.10: messages beyond the burst -> E_RATE_LIMITED with the limit in the text")
    void rejectsMessagesBeyondBurst() {
      Session alice = member("alice");
      limited.say(alice, "1");
      limited.say(alice, "2");
      limited.say(alice, "3");

      assertThatThrownBy(() -> limited.say(alice, "4"))
          .isInstanceOf(ChatException.class)
          .hasMessage("Slow down: max 1 messages per second")
          .extracting(e -> ((ChatException) e).code())
          .isEqualTo(ErrorCode.E_RATE_LIMITED);
    }

    @Test
    @DisplayName("say, /me and /msg share one allowance per session")
    void allMessageKindsShareOneBucket() {
      Session alice = member("alice");
      member("bob");
      limited.say(alice, "hi");
      limited.action(alice, "waves");
      limited.privateMessage(alice, "bob", "psst");

      assertError(ErrorCode.E_RATE_LIMITED, () -> limited.say(alice, "again"));
      assertError(ErrorCode.E_RATE_LIMITED, () -> limited.action(alice, "again"));
      assertError(ErrorCode.E_RATE_LIMITED, () -> limited.privateMessage(alice, "bob", "again"));
    }

    @Test
    @DisplayName("each session has its own allowance, and it refills over time")
    void perSessionAndRefills() {
      Session alice = member("alice");
      Session bob = member("bob");
      for (int i = 0; i < 3; i++) {
        limited.say(alice, "m" + i);
      }
      assertError(ErrorCode.E_RATE_LIMITED, () -> limited.say(alice, "too fast"));

      limited.say(bob, "bob is not affected");

      nanos.addAndGet(Duration.ofSeconds(1).toNanos());
      limited.say(alice, "allowed again after 1 s");
    }

    @Test
    @DisplayName("rejected (invalid) messages do not use up the allowance")
    void invalidMessagesAreFree() {
      Session alice = member("alice");
      for (int i = 0; i < 10; i++) {
        assertError(ErrorCode.E_MESSAGE_INVALID, () -> limited.say(alice, "   "));
      }
      limited.say(alice, "1");
      limited.say(alice, "2");
      limited.say(alice, "3");
    }
  }
}
