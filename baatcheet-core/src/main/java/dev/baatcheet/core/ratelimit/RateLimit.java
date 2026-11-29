package dev.baatcheet.core.ratelimit;

/**
 * A rate-limit policy: up to {@code burst} messages at once, refilling at {@code perSecond}
 * messages per second (docs/specs/06-security.md §2.1). Thread-safe (immutable).
 *
 * @param burst bucket capacity, at least 1
 * @param perSecond refill rate, 1 to 1,000,000,000 per second
 */
public record RateLimit(int burst, int perSecond) {

  /** The chat default: 5 messages per second, bursts of up to 10. */
  public static final RateLimit DEFAULT = new RateLimit(10, 5);

  /** Practically no limit; for load tests and tests that send many messages quickly. */
  public static final RateLimit UNLIMITED = new RateLimit(Integer.MAX_VALUE, 1_000_000_000);

  public RateLimit {
    if (burst < 1) {
      throw new IllegalArgumentException("burst must be >= 1");
    }
    if (perSecond < 1 || perSecond > 1_000_000_000) {
      throw new IllegalArgumentException("perSecond must be between 1 and 1,000,000,000");
    }
  }
}
