package dev.baatcheet.web.ratelimit;

import dev.baatcheet.core.ratelimit.RateLimiter;
import java.time.Duration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** In-memory limiters, one instance (local mode, the T2.13 behaviour). */
@Component
@ConditionalOnProperty(name = "baatcheet.events.mode", havingValue = "local", matchIfMissing = true)
public class LocalRateLimiters implements RateLimiterFactory {

  private final int maxTrackedKeys;

  public LocalRateLimiters(RateLimitProperties properties) {
    this.maxTrackedKeys = properties.maxTrackedKeys();
  }

  @Override
  public RateLimiter create(String name, long capacity, Duration refillInterval) {
    return new KeyedRateLimiter(name, capacity, refillInterval, System::nanoTime, maxTrackedKeys);
  }
}
