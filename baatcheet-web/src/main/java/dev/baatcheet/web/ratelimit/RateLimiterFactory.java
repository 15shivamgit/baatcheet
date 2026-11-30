package dev.baatcheet.web.ratelimit;

import dev.baatcheet.core.ratelimit.RateLimiter;
import java.time.Duration;

/**
 * Builds the limiters behind {@link RateLimits} (T3.06): in memory in local mode ({@link
 * LocalRateLimiters}), in Redis when several instances run ({@link RedisRateLimiters}).
 */
@FunctionalInterface
public interface RateLimiterFactory {

  /**
   * @param name the limit, e.g. {@code login}: log messages and Redis key prefix
   * @param capacity requests allowed at once
   * @param refillInterval time to earn back one request
   */
  RateLimiter create(String name, long capacity, Duration refillInterval);
}
