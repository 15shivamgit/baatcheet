package dev.baatcheet.core.ratelimit;

import java.util.Objects;
import java.util.function.LongSupplier;

/**
 * Classic token bucket: starts full with {@code burst} tokens, each message takes one, and tokens
 * come back at {@code perSecond}.
 *
 * <p>Refill is computed lazily on each call from elapsed time, in exact integer arithmetic: one
 * token every {@code 1e9 / perSecond} nanoseconds, with the remainder carried over so partial
 * intervals add up. Time comes from a monotonic nanosecond source ({@code System::nanoTime} in
 * production) rather than the wall clock, which can jump backwards when the system clock is
 * adjusted.
 *
 * <p><b>Not thread-safe.</b> Each session owns one bucket, and the chat service only uses it while
 * holding that session's lock.
 */
public final class TokenBucket {

  private static final long NANOS_PER_SECOND = 1_000_000_000L;

  private final long capacity;
  private final long nanosPerToken;
  private final LongSupplier nanoTime;
  private long tokens;
  private long lastRefill;

  /**
   * @param limit the policy
   * @param nanoTime monotonic time source in nanoseconds, e.g. {@code System::nanoTime}
   */
  public TokenBucket(RateLimit limit, LongSupplier nanoTime) {
    Objects.requireNonNull(limit, "limit");
    this.nanoTime = Objects.requireNonNull(nanoTime, "nanoTime");
    this.capacity = limit.burst();
    this.nanosPerToken = NANOS_PER_SECOND / limit.perSecond();
    this.tokens = capacity;
    this.lastRefill = nanoTime.getAsLong();
  }

  /** Takes one token if available. */
  public boolean tryConsume() {
    refill();
    if (tokens > 0) {
      tokens--;
      return true;
    }
    return false;
  }

  private void refill() {
    long now = nanoTime.getAsLong();
    long elapsed = now - lastRefill;
    if (tokens >= capacity) {
      lastRefill = now; // full: idle time must not be banked
      return;
    }
    if (elapsed <= 0) {
      return; // no time passed (or the source went backwards): nothing to add
    }
    long earned = elapsed / nanosPerToken;
    if (earned >= capacity - tokens) {
      tokens = capacity;
      lastRefill = now;
    } else if (earned > 0) {
      tokens += earned;
      lastRefill += earned * nanosPerToken; // keep the remainder for next time
    }
  }
}
