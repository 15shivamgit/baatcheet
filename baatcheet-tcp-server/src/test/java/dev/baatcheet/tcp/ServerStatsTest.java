package dev.baatcheet.tcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** T1.12 — counters and the 60-second message rate, with a hand-driven clock. */
class ServerStatsTest {

  private final AtomicLong nanos = new AtomicLong(5_000_000_000L);
  private final ServerStats stats = new ServerStats(nanos::get);

  private void advance(Duration d) {
    nanos.addAndGet(d.toNanos());
  }

  private void send(int count) {
    for (int i = 0; i < count; i++) {
      stats.messageSent();
    }
  }

  @Test
  void startsEmpty() {
    ServerStats.Snapshot s = stats.snapshot();
    assertThat(s.uptime()).isZero();
    assertThat(s.activeConnections()).isZero();
    assertThat(s.messages()).isZero();
    assertThat(s.messagesPerSecond()).isZero();
  }

  @Test
  void tracksConnectionsAndUptime() {
    stats.connectionOpened();
    stats.connectionOpened();
    stats.connectionClosed();
    stats.connectionRejected();
    advance(Duration.ofMinutes(3));

    ServerStats.Snapshot s = stats.snapshot();
    assertThat(s.activeConnections()).isEqualTo(1);
    assertThat(s.totalConnections()).isEqualTo(2);
    assertThat(s.rejectedConnections()).isEqualTo(1);
    assertThat(s.uptime()).isEqualTo(Duration.ofMinutes(3));
  }

  @Test
  @DisplayName("FR-119: msgRate is the average over the last 60 seconds")
  void averagesOverSixtySeconds() {
    send(60); // second 0
    advance(Duration.ofSeconds(1));
    send(60); // second 1

    assertThat(stats.snapshot().messagesPerSecond()).isEqualTo(2.0);
    assertThat(stats.snapshot().messages()).isEqualTo(120);
  }

  @Test
  @DisplayName("messages older than 60 seconds drop out of the rate, not out of the total")
  void oldMessagesLeaveTheWindow() {
    send(120); // second 0
    advance(Duration.ofSeconds(59));
    assertThat(stats.snapshot().messagesPerSecond()).isEqualTo(2.0); // seconds 0..59

    advance(Duration.ofSeconds(1));
    assertThat(stats.snapshot().messagesPerSecond()).isZero(); // second 0 has left
    assertThat(stats.snapshot().messages()).isEqualTo(120);
  }

  @Test
  @DisplayName("a slot reused a minute later starts from zero")
  void reusedSlotsAreReset() {
    send(30); // second 0 -> slot 0
    advance(Duration.ofSeconds(60));
    send(6); // second 60 -> slot 0 again

    assertThat(stats.snapshot().messagesPerSecond()).isEqualTo(0.1);
  }

  @Test
  @DisplayName("exact under concurrency: 100 threads x 1,000 messages")
  void countsExactlyUnderConcurrency() throws Exception {
    try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
      for (int t = 0; t < 100; t++) {
        pool.submit(() -> send(1_000));
      }
    }
    ServerStats.Snapshot s = stats.snapshot();
    assertThat(s.messages()).isEqualTo(100_000);
    assertThat(s.messagesPerSecond()).isCloseTo(100_000 / 60.0, within(1e-9));
  }
}
