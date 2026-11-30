package dev.baatcheet.core.ratelimit;

import java.time.Duration;
import java.util.Optional;

/**
 * A rate limit applied per key (a user id, an IP, IP + username): a token bucket with a fixed
 * capacity and refill interval per limiter. Implementations: in memory, one {@link TokenBucket} per
 * key (one instance); in Redis, shared by all instances (T3.06).
 *
 * <p>Thread-safe in every implementation.
 */
public interface RateLimiter {

  /**
   * Takes one request for {@code key}.
   *
   * @return empty if allowed, else how long to wait before the next request can succeed
   */
  Optional<Duration> tryAcquire(String key);
}
