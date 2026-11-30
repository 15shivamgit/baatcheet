package dev.baatcheet.web.ratelimit;

import dev.baatcheet.core.ratelimit.RateLimiter;
import dev.baatcheet.web.common.RateLimitedException;
import java.time.Duration;
import java.util.Locale;
import java.util.Optional;
import java.util.function.LongSupplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * The limits of 05-api §3, built on the core token bucket (T2.13):
 *
 * <ul>
 *   <li>login: per client IP + username (brute force against one account; the username is
 *       lower-cased so case variants share a bucket);
 *   <li>registration: per client IP;
 *   <li>chat messages: per user, burst 10 then 5/s — the Phase 1 rule;
 *   <li>other REST calls: per user;
 *   <li>typing events (T3.01): per user and room, burst 3, then one per 2 s.
 * </ul>
 *
 * <p>The limiters come from a {@link RateLimiterFactory}: in memory with one instance, in Redis
 * (shared by all instances) in redis mode (T3.06).
 *
 * <p>The client IP is the socket's remote address. Behind a reverse proxy (Phase 3) it must come
 * from a trusted {@code X-Forwarded-For} ({@code server.forward-headers-strategy}).
 */
@Component
@EnableConfigurationProperties(RateLimitProperties.class)
public class RateLimits {

  private final RateLimiter login;
  private final RateLimiter register;
  private final RateLimiter chat;
  private final RateLimiter rest;
  private final RateLimiter typing;
  private final RateLimiter reads;

  @Autowired
  public RateLimits(RateLimitProperties limits, RateLimiterFactory limiters) {
    login = perPeriod(limiters, "login", limits.loginPerMinute(), Duration.ofMinutes(1));
    register = perPeriod(limiters, "register", limits.registerPerHour(), Duration.ofHours(1));
    chat =
        limiters.create(
            "chat", limits.chatBurst(), Duration.ofSeconds(1).dividedBy(limits.chatPerSecond()));
    rest = perPeriod(limiters, "rest", limits.restPerMinute(), Duration.ofMinutes(1));
    typing =
        limiters.create(
            "typing", limits.typingBurst(), Duration.ofMillis(limits.typingIntervalMillis()));
    reads =
        limiters.create("read", limits.readBurst(), Duration.ofMillis(limits.readIntervalMillis()));
  }

  /** In memory, with a test clock. */
  RateLimits(RateLimitProperties limits, LongSupplier nanoTime) {
    this(
        limits,
        (name, capacity, interval) ->
            new KeyedRateLimiter(name, capacity, interval, nanoTime, limits.maxTrackedKeys()));
  }

  /** "{@code count} per {@code period}": capacity {@code count}, one back every period / count. */
  private static RateLimiter perPeriod(
      RateLimiterFactory limiters, String name, int count, Duration period) {
    return limiters.create(name, count, period.dividedBy(count));
  }

  /**
   * T3.03: may this user move a read marker over STOMP now (burst 10, then one per second)? Extra
   * updates are dropped: the client sends a newer one later anyway. REST updates count against the
   * REST limit instead.
   */
  public boolean tryRead(long userId) {
    return reads.tryAcquire(Long.toString(userId)).isEmpty();
  }

  /**
   * T3.01: may this user send a typing event to this room now? Clients send at most one per 2 s
   * (FR-301); the server enforces it, and extra events are dropped silently — a lost "typing" only
   * makes an indicator expire a little earlier.
   */
  public boolean tryTyping(long userId, String slug) {
    return typing.tryAcquire(userId + "\n" + slug).isEmpty();
  }

  /**
   * @throws RateLimitedException after too many login attempts for this IP and username
   */
  public void checkLogin(String clientIp, String username) {
    String key = clientIp + '\n' + String.valueOf(username).toLowerCase(Locale.ROOT);
    login
        .tryAcquire(key)
        .ifPresent(wait -> {
          throw new RateLimitedException("Too many login attempts; try again later", wait);
        });
  }

  /**
   * @throws RateLimitedException after too many registrations from this IP
   */
  public void checkRegister(String clientIp) {
    register
        .tryAcquire(clientIp)
        .ifPresent(wait -> {
          throw new RateLimitedException("Too many registrations from this address", wait);
        });
  }

  /**
   * @throws RateLimitedException when the user sends messages too fast
   */
  public void checkChat(long userId) {
    chat.tryAcquire(Long.toString(userId))
        .ifPresent(wait -> {
          throw new RateLimitedException("Slow down: you are sending messages too fast", wait);
        });
  }

  /** Empty if allowed, else how long the user must wait. */
  public Optional<Duration> tryRest(long userId) {
    return rest.tryAcquire(Long.toString(userId));
  }
}
