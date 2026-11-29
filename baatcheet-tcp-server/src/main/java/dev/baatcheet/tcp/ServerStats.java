package dev.baatcheet.tcp;

import java.time.Duration;
import java.util.Arrays;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.LongSupplier;

/**
 * Operational counters for {@code /stats} (FR-119) and logs.
 *
 * <p>Totals use {@link LongAdder}, which scales better than {@code AtomicLong} when many threads
 * increment at once. The message rate uses a ring buffer of 60 one-second slots: each slot
 * remembers which second it belongs to, so stale slots are ignored without a background cleaner.
 * The ring buffer is guarded by a lock — cheap compared to a network write, and exact. Time comes
 * from a monotonic nanosecond source ({@code System::nanoTime} in production). Thread-safe.
 */
final class ServerStats {

  /** One-second slots kept for the message rate. */
  static final int WINDOW_SECONDS = 60;

  private static final long NANOS_PER_SECOND = 1_000_000_000L;

  private final LongSupplier nanoTime;
  private final long startNanos;
  private final AtomicInteger activeConnections = new AtomicInteger();
  private final LongAdder totalConnections = new LongAdder();
  private final LongAdder rejectedConnections = new LongAdder();
  private final LongAdder messages = new LongAdder();

  private final Object rateLock = new Object();
  private final long[] slotSecond = new long[WINDOW_SECONDS]; // guarded by rateLock
  private final long[] slotCount = new long[WINDOW_SECONDS]; // guarded by rateLock

  /** A consistent-enough view of the counters at one moment. */
  record Snapshot(
      Duration uptime,
      int activeConnections,
      long totalConnections,
      long rejectedConnections,
      long messages,
      double messagesPerSecond) {}

  ServerStats(LongSupplier nanoTime) {
    this.nanoTime = Objects.requireNonNull(nanoTime, "nanoTime");
    this.startNanos = nanoTime.getAsLong();
    Arrays.fill(slotSecond, Long.MIN_VALUE);
  }

  void connectionOpened() {
    activeConnections.incrementAndGet();
    totalConnections.increment();
  }

  void connectionClosed() {
    activeConnections.decrementAndGet();
  }

  void connectionRejected() {
    rejectedConnections.increment();
  }

  /** A room message, action or private message was accepted. */
  void messageSent() {
    messages.increment();
    long second = currentSecond();
    int slot = (int) Math.floorMod(second, (long) WINDOW_SECONDS);
    synchronized (rateLock) {
      if (slotSecond[slot] != second) {
        slotSecond[slot] = second; // slot last used a minute (or more) ago: start over
        slotCount[slot] = 0;
      }
      slotCount[slot]++;
    }
  }

  Snapshot snapshot() {
    return new Snapshot(
        Duration.ofNanos(nanoTime.getAsLong() - startNanos),
        activeConnections.get(),
        totalConnections.sum(),
        rejectedConnections.sum(),
        messages.sum(),
        messagesPerSecond());
  }

  /** Average over the last 60 seconds, the current (partial) second included. */
  private double messagesPerSecond() {
    long now = currentSecond();
    long total = 0;
    synchronized (rateLock) {
      for (int i = 0; i < WINDOW_SECONDS; i++) {
        if (slotSecond[i] > now - WINDOW_SECONDS && slotSecond[i] <= now) {
          total += slotCount[i];
        }
      }
    }
    return (double) total / WINDOW_SECONDS;
  }

  private long currentSecond() {
    return Math.floorDiv(nanoTime.getAsLong() - startNanos, NANOS_PER_SECOND);
  }
}
