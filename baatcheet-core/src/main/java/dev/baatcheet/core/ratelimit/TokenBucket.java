package dev.baatcheet.core.ratelimit;

import java.time.Duration;
import java.util.Objects;
import java.util.function.LongSupplier;

/**
 * Classic token bucket: starts full with {@code capacity} tokens, each message takes one, and one
 * token comes back every refill interval ({@code 1 s / perSecond} for a {@link RateLimit}; any
 * interval with the other constructor, e.g. 12 s for "5 per minute").
 *
 * <p>Refill is computed lazily on each call from elapsed time, in exact integer arithmetic, with
 * the remainder carried over so partial intervals add up. Time comes from a monotonic nanosecond
 * source ({@code System::nanoTime} in production) rather than the wall clock, which can jump
 * backwards when the system clock is adjusted.
 *
 * <p><b>Not thread-safe.</b> Callers serialize access: the chat service holds the session's lock;
 * the web app synchronizes on the bucket.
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
    this(
        Objects.requireNonNull(limit, "limit").burst(),
        Duration.ofNanos(NANOS_PER_SECOND / limit.perSecond()),
        nanoTime);
  }

  /**
   * A bucket for slow rates such as "5 per minute" (capacity 5, one token every 12 s).
   *
   * @param capacity tokens when full, at least 1
   * @param refillInterval time to earn back one token, at least 1 ns
   * @param nanoTime monotonic time source in nanoseconds, e.g. {@code System::nanoTime}
   */
  public TokenBucket(long capacity, Duration refillInterval, LongSupplier nanoTime) {
    Objects.requireNonNull(refillInterval, "refillInterval");
    this.nanoTime = Objects.requireNonNull(nanoTime, "nanoTime");
    if (capacity < 1) {
      throw new IllegalArgumentException("capacity must be >= 1");
    }
    if (refillInterval.isNegative() || refillInterval.isZero()) {
      throw new IllegalArgumentException("refillInterval must be positive");
    }
    this.capacity = capacity;
    this.nanosPerToken = refillInterval.toNanos();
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

  /**
   * How long until {@link #tryConsume()} can succeed: zero if a token is available now. Used for
   * {@code Retry-After} answers.
   */
  public Duration timeUntilNextToken() {
    refill();
    if (tokens > 0) {
      return Duration.ZERO;
    }
    long waited = Math.max(0, nanoTime.getAsLong() - lastRefill);
    return Duration.ofNanos(Math.max(0, nanosPerToken - waited));
  }

  /** True when the bucket is full again, i.e. forgetting it would change nothing. */
  public boolean isFull() {
    refill();
    return tokens >= capacity;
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
