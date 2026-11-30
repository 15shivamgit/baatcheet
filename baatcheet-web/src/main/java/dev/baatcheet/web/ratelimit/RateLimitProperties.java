package dev.baatcheet.web.ratelimit;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Rate limits (05-api §3). Defaults are the specified values; tests that need to send a lot raise
 * them.
 *
 * @param loginPerMinute login attempts per client IP + username
 * @param registerPerHour registrations per client IP
 * @param restPerMinute other REST calls per user
 * @param chatBurst chat messages a user may send at once
 * @param chatPerSecond chat messages per user and second, sustained
 * @param typingBurst typing events per user and room at once (FR-301)
 * @param typingIntervalMillis then one typing event per user and room every this many milliseconds
 * @param readBurst read-marker updates over STOMP per user at once (T3.03)
 * @param readIntervalMillis then one read-marker update per user every this many milliseconds
 * @param maxTrackedKeys at most this many buckets per limit are kept in memory
 */
@ConfigurationProperties("baatcheet.rate-limits")
public record RateLimitProperties(
    @DefaultValue("5") int loginPerMinute,
    @DefaultValue("10") int registerPerHour,
    @DefaultValue("60") int restPerMinute,
    @DefaultValue("10") int chatBurst,
    @DefaultValue("5") int chatPerSecond,
    @DefaultValue("3") int typingBurst,
    @DefaultValue("2000") int typingIntervalMillis,
    @DefaultValue("10") int readBurst,
    @DefaultValue("1000") int readIntervalMillis,
    @DefaultValue("100000") int maxTrackedKeys) {

  public RateLimitProperties {
    if (loginPerMinute < 1
        || registerPerHour < 1
        || restPerMinute < 1
        || chatBurst < 1
        || chatPerSecond < 1
        || typingBurst < 1
        || typingIntervalMillis < 1
        || readBurst < 1
        || readIntervalMillis < 1
        || maxTrackedKeys < 1) {
      throw new IllegalStateException("baatcheet.rate-limits.* must all be positive");
    }
  }
}
