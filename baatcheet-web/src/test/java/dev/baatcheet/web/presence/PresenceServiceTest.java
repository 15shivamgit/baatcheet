package dev.baatcheet.web.presence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import dev.baatcheet.web.persistence.UserRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** T3.02 — presence rules without a server: sessions per user, transitions, last seen. */
class PresenceServiceTest {

  private static final Instant NOW = Instant.parse("2026-11-30T10:15:30.123456Z");

  private final List<PresenceChanged> events = new ArrayList<>();
  private final UserRepository users = mock(UserRepository.class);
  private final PresenceService presence =
      new PresenceService(
          users,
          event -> {
            synchronized (events) {
              events.add((PresenceChanged) event);
            }
          },
          Clock.fixed(NOW, ZoneOffset.UTC));

  @Test
  @DisplayName("FR-302: two tabs -> one online event; closing one tab keeps the user online")
  void severalTabs() {
    presence.connected(1, "alice", "s1");
    presence.connected(1, "alice", "s2");
    assertThat(events).extracting(PresenceChanged::online).containsExactly(true);

    presence.disconnected(1, "alice", "s1");
    assertThat(presence.isOnline(1)).isTrue();
    assertThat(events).hasSize(1);
    verify(users, never()).updateLastSeen(1, NOW);
  }

  @Test
  @DisplayName("the last tab closing -> offline event with last seen (ms) and stored last_seen_at")
  void lastTabCloses() {
    presence.connected(1, "alice", "s1");
    presence.disconnected(1, "alice", "s1");

    Instant ms = Instant.parse("2026-11-30T10:15:30.123Z");
    assertThat(presence.isOnline(1)).isFalse();
    assertThat(events).hasSize(2);
    assertThat(events.get(1)).isEqualTo(new PresenceChanged("alice", false, ms, ms));
    verify(users).updateLastSeen(1, ms);
  }

  @Test
  @DisplayName("a disconnect reported twice, or for an unknown session, changes nothing")
  void idempotentDisconnects() {
    presence.connected(1, "alice", "s1");
    presence.connected(1, "alice", "s2");
    presence.disconnected(1, "alice", "s1");
    presence.disconnected(1, "alice", "s1"); // Spring may repeat it
    presence.disconnected(1, "alice", "nope");
    presence.disconnected(2, "bob", "s9"); // never connected
    assertThat(presence.isOnline(1)).isTrue();
    assertThat(events).hasSize(1);
  }

  @Test
  @DisplayName("a failing last-seen write does not break presence (e.g. during shutdown)")
  void lastSeenFailureIsTolerated() {
    when(users.updateLastSeen(1, Instant.parse("2026-11-30T10:15:30.123Z")))
        .thenThrow(new IllegalStateException("database is gone"));
    presence.connected(1, "alice", "s1");
    presence.disconnected(1, "alice", "s1");
    assertThat(presence.isOnline(1)).isFalse();
    assertThat(events).hasSize(2);
  }

  @Test
  @DisplayName(
      "concurrent connects and disconnects of many tabs end offline; no offline twice in a row")
  void concurrentSessions() throws Exception {
    int tabs = 200;
    CountDownLatch start = new CountDownLatch(1);
    try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
      for (int i = 0; i < tabs; i++) {
        String session = "s" + i;
        pool.submit(() -> {
          start.await();
          presence.connected(1, "alice", session);
          presence.disconnected(1, "alice", session);
          return null;
        });
      }
      start.countDown();
      pool.shutdown();
      assertThat(pool.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
    }
    assertThat(presence.isOnline(1)).isFalse();
    // Starts online, ends offline, never two "offline" in a row (a quick reconnect may repeat
    // "online", which clients treat as a no-op).
    assertThat(events.getFirst().online()).isTrue();
    assertThat(events.getLast().online()).isFalse();
    for (int i = 1; i < events.size(); i++) {
      if (!events.get(i).online()) {
        assertThat(events.get(i - 1).online()).as("event %d follows an online", i).isTrue();
      }
    }
  }
}
