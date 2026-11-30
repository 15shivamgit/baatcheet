package dev.baatcheet.web.ratelimit;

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
 * The client IP is the socket's remote address. Behind a reverse proxy (Phase 3) it must come from
 * a trusted {@code X-Forwarded-For} ({@code server.forward-headers-strategy}).
 */
@Component
@EnableConfigurationProperties(RateLimitProperties.class)
public class RateLimits {

  private final KeyedRateLimiter login;
  private final KeyedRateLimiter register;
  private final KeyedRateLimiter chat;
  private final KeyedRateLimiter rest;
  private final KeyedRateLimiter typing;
  private final KeyedRateLimiter reads;

  @Autowired
  public RateLimits(RateLimitProperties limits) {
    this(limits, System::nanoTime);
  }

  RateLimits(RateLimitProperties limits, LongSupplier nanoTime) {
    int max = limits.maxTrackedKeys();
    login =
        KeyedRateLimiter.perPeriod(
            "login", limits.loginPerMinute(), Duration.ofMinutes(1), nanoTime, max);
    register =
        KeyedRateLimiter.perPeriod(
            "register", limits.registerPerHour(), Duration.ofHours(1), nanoTime, max);
    chat =
        new KeyedRateLimiter(
            "chat",
            limits.chatBurst(),
            Duration.ofSeconds(1).dividedBy(limits.chatPerSecond()),
            nanoTime,
            max);
    rest =
        KeyedRateLimiter.perPeriod(
            "rest", limits.restPerMinute(), Duration.ofMinutes(1), nanoTime, max);
    typing =
        new KeyedRateLimiter(
            "typing",
            limits.typingBurst(),
            Duration.ofMillis(limits.typingIntervalMillis()),
            nanoTime,
            max);
    reads =
        new KeyedRateLimiter(
            "read",
            limits.readBurst(),
            Duration.ofMillis(limits.readIntervalMillis()),
            nanoTime,
            max);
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
