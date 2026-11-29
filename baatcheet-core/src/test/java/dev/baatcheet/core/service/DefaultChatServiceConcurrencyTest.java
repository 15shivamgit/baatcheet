package dev.baatcheet.core.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import dev.baatcheet.core.domain.Nickname;
import dev.baatcheet.core.domain.RoomName;
import dev.baatcheet.core.error.ChatException;
import dev.baatcheet.core.event.ChatEvent;
import dev.baatcheet.core.event.MessagePosted;
import dev.baatcheet.core.ratelimit.RateLimit;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * T1.05 — concurrency tests from docs/specs/07-testing-strategy.md §4. Every task waits on a start
 * gate so threads really run at the same time; virtual threads make hundreds of them cheap.
 */
class DefaultChatServiceConcurrencyTest {

  private static final Duration TIMEOUT = Duration.ofSeconds(30);

  // These tests send messages as fast as possible on purpose, so rate limiting is switched off.
  private final DefaultChatService chat =
      new DefaultChatService(Clock.systemUTC(), RateLimit.UNLIMITED, System::nanoTime);
  private final Map<Session, RecordingSink> sinks = new ConcurrentHashMap<>();

  private Session connect() {
    RecordingSink sink = new RecordingSink();
    Session session = chat.connect(sink);
    sinks.put(session, sink);
    return session;
  }

  /** Runs {@code count} tasks concurrently, released together, and rethrows any failure. */
  private static void runConcurrently(int count, Task task) throws Exception {
    CountDownLatch start = new CountDownLatch(1);
    try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
      List<Future<?>> futures = new ArrayList<>();
      for (int i = 0; i < count; i++) {
        int index = i;
        futures.add(
            executor.submit(() -> {
              start.await();
              task.run(index);
              return null;
            }));
      }
      start.countDown();
      for (Future<?> future : futures) {
        future.get(); // propagates assertion errors and exceptions from tasks
      }
    }
  }

  @FunctionalInterface
  private interface Task {
    void run(int index) throws Exception;
  }

  @Test
  @DisplayName("FR-102: 100 threads register the same nickname -> exactly one wins")
  void nicknameRaceHasExactlyOneWinner() {
    assertTimeoutPreemptively(
        TIMEOUT,
        () -> {
          AtomicInteger winners = new AtomicInteger();
          AtomicInteger taken = new AtomicInteger();

          runConcurrently(
              100,
              i -> {
                try {
                  chat.setNickname(connect(), i % 2 == 0 ? "alice" : "ALICE");
                  winners.incrementAndGet();
                } catch (ChatException e) {
                  taken.incrementAndGet();
                }
              });

          assertThat(winners).hasValue(1);
          assertThat(taken).hasValue(99);
        });
  }

  @Test
  @DisplayName("NFR-04: concurrent senders -> every member sees the same order, nothing lost")
  void concurrentSendersProduceIdenticalOrderEverywhere() {
    assertTimeoutPreemptively(
        TIMEOUT,
        () -> {
          int senders = 20;
          int messagesEach = 200;
          List<Session> members = new ArrayList<>();
          for (int i = 0; i < senders; i++) {
            Session s = connect();
            chat.setNickname(s, "user" + i);
            chat.join(s, "#load");
            members.add(s);
          }
          sinks.values().forEach(RecordingSink::drain);

          runConcurrently(
              senders,
              i -> {
                for (int m = 0; m < messagesEach; m++) {
                  chat.say(members.get(i), "u" + i + "-m" + m);
                }
              });

          List<String> reference = messageTexts(sinks.get(members.getFirst()).events());
          assertThat(reference).hasSize(senders * messagesEach).doesNotHaveDuplicates();
          for (Session member : members) {
            assertThat(messageTexts(sinks.get(member).events())).isEqualTo(reference);
          }
        });
  }

  @Test
  @DisplayName("join/leave/disconnect storm keeps all invariants (03-data-model §3)")
  void joinLeaveStormKeepsInvariants() {
    assertTimeoutPreemptively(
        TIMEOUT,
        () -> {
          List<String> roomNames = List.of("#a1", "#b2", "#c3", "#d4", "#general");
          int clients = 60;
          List<Session> sessions = new ArrayList<>();
          for (int i = 0; i < clients; i++) {
            Session s = connect();
            chat.setNickname(s, "user" + i);
            sessions.add(s);
          }

          runConcurrently(
              clients,
              i -> {
                Session s = sessions.get(i);
                ThreadLocalRandom random = ThreadLocalRandom.current();
                for (int op = 0; op < 400; op++) {
                  String room = roomNames.get(random.nextInt(roomNames.size()));
                  int dice = random.nextInt(10);
                  if (dice < 5) {
                    chat.join(s, room);
                  } else if (dice < 9) {
                    if (s.rooms().contains(RoomName.parse(room))) {
                      chat.leave(s, Optional.of(room));
                    }
                  } else if (s.activeRoom().isPresent()) {
                    chat.say(s, "hi");
                  }
                }
                if (i % 3 == 0) {
                  chat.disconnect(s, "quit"); // a third of the clients also leave entirely
                }
              });

          assertInvariants();
        });
  }

  @Test
  @DisplayName("lock-order rule: mutual slow consumers never deadlock")
  void slowConsumersDoNotDeadlock() {
    assertTimeoutPreemptively(
        TIMEOUT,
        () -> {
          int clients = 40;
          List<Session> sessions = new ArrayList<>();
          for (int i = 0; i < clients; i++) {
            Session s = connect();
            chat.setNickname(s, "user" + i);
            chat.join(s, "#busy");
            chat.join(s, i % 2 == 0 ? "#even" : "#odd");
            sessions.add(s);
          }
          // Half of the clients stop reading: every broadcast will find slow consumers.
          for (int i = 0; i < clients; i += 2) {
            sinks.get(sessions.get(i)).rejectEverything();
          }

          runConcurrently(
              clients,
              i -> {
                Session s = sessions.get(i);
                for (int m = 0; m < 50 && !s.isClosed(); m++) {
                  try {
                    chat.say(s, "msg " + m);
                    chat.privateMessage(s, "user" + ((i + 1) % clients), "pm " + m);
                  } catch (ChatException | IllegalStateException expected) {
                    // the peer (or this session) may already be gone
                  }
                }
              });

          for (int i = 0; i < clients; i++) {
            assertThat(sessions.get(i).isClosed()).as("user" + i).isEqualTo(i % 2 == 0);
          }
          assertInvariants();
        });
  }

  /** Invariants from docs/specs/03-data-model.md §3, checked through the public API. */
  private void assertInvariants() {
    Session observer = connect();
    chat.setNickname(observer, "observer");

    List<Session> open =
        sinks.keySet().stream().filter(s -> !s.isClosed() && s.isRegistered()).toList();

    for (RoomInfo info : chat.listRooms(observer)) {
      List<Nickname> members =
          chat.listMembers(observer, Optional.of(info.room().value())).members();
      // 3. a listed room has members, unless it is #general
      assertThat(info.members() > 0 || info.room().equals(RoomName.GENERAL))
          .as("room %s is empty but still listed", info.room())
          .isTrue();
      assertThat(members).hasSize(info.members());
      // 1. (room -> session) every member is an open session that lists the room
      for (Nickname member : members) {
        Session session =
            open.stream()
                .filter(s -> s.nickname().orElseThrow().equals(member))
                .findFirst()
                .orElseThrow(() -> new AssertionError(member + " is not an open session"));
        assertThat(session.rooms()).contains(info.room());
      }
    }
    // 1. (session -> room) every room a session lists contains that session
    for (Session session : open) {
      for (RoomName room : session.rooms()) {
        assertThat(chat.listMembers(observer, Optional.of(room.value())).members())
            .contains(session.nickname().orElseThrow());
      }
      assertThat(session.activeRoom().map(session.rooms()::contains).orElse(true)).isTrue();
    }
    // 2. closed sessions released their nicknames
    for (Session closed : sinks.keySet().stream().filter(Session::isClosed).toList()) {
      closed
          .nickname()
          .ifPresent(nick -> {
            Session probe = connect();
            chat.setNickname(probe, nick.value()); // would throw E_NICK_TAKEN if leaked
            chat.disconnect(probe, "probe");
          });
    }
  }

  private static List<String> messageTexts(List<ChatEvent> events) {
    return events.stream()
        .filter(MessagePosted.class::isInstance)
        .map(e -> ((MessagePosted) e).message().text().value())
        .toList();
  }
}
