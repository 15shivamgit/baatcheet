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
          new LocalPresenceStore(),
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
    assertThat(events.get(1)).isEqualTo(new PresenceChanged("alice", false, ms, ms, 2));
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
  @DisplayName("T3.05: events carry increasing versions: online 1, offline 2, online 3")
  void versions() {
    presence.connected(1, "alice", "s1");
    presence.disconnected(1, "alice", "s1");
    presence.connected(1, "alice", "s2");
    assertThat(events).extracting(PresenceChanged::version).containsExactly(1L, 2L, 3L);
    assertThat(events).extracting(PresenceChanged::online).containsExactly(true, false, true);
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
  @DisplayName("200 tabs connecting and closing at once: the newest event says offline")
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
    // What a client ends up with: it keeps the event with the highest version (T3.05). That one
    // must say "offline", and versions are never reused.
    PresenceChanged newest =
        events.stream()
            .max(java.util.Comparator.comparingLong(PresenceChanged::version))
            .orElseThrow();
    assertThat(newest.online()).isFalse();
    assertThat(events).extracting(PresenceChanged::version).doesNotHaveDuplicates();
  }
}
