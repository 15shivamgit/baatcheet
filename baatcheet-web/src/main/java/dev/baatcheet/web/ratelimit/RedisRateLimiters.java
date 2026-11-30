package dev.baatcheet.web.ratelimit;

import dev.baatcheet.core.ratelimit.RateLimiter;
import java.time.Duration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * Limiters shared by all instances (redis mode, T3.06). Each keeps an in-memory limiter as fallback
 * for when Redis cannot be reached.
 */
@Component
@ConditionalOnProperty(name = "baatcheet.events.mode", havingValue = "redis")
public class RedisRateLimiters implements RateLimiterFactory {

  private final StringRedisTemplate redis;
  private final LocalRateLimiters local;

  public RedisRateLimiters(StringRedisTemplate redis, RateLimitProperties properties) {
    this.redis = redis;
    this.local = new LocalRateLimiters(properties);
  }

  @Override
  public RateLimiter create(String name, long capacity, Duration refillInterval) {
    return new RedisRateLimiter(
        redis, name, capacity, refillInterval, local.create(name, capacity, refillInterval));
  }
}
