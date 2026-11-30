package dev.baatcheet.web.ratelimit;

import dev.baatcheet.core.ratelimit.RateLimiter;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

/**
 * A token bucket in Redis, shared by all instances (T3.06, 03-data-model §5).
 *
 * <p>Stored as the <b>generic cell rate algorithm</b>: one key per limited key holding the
 * "theoretical arrival time" (TAT) in microseconds. A request moves the TAT one refill interval
 * forward; it is refused when the TAT would run more than {@code capacity} intervals ahead of now.
 * That is exactly a token bucket of that capacity — burst 10, then 5/s, as in local mode — in one
 * value, one Lua script (atomic) and one round trip. Time is Redis's own clock ({@code TIME}), so
 * instance clocks never matter. The key expires when the bucket would be full again.
 *
 * <p><i>Deviation from the plan:</i> phase-3.md proposed a fixed-window counter ({@code INCR} +
 * {@code EXPIRE}). That cannot express "burst 10, then 5/s" and lets twice the limit through around
 * a window boundary; GCRA costs the same.
 *
 * <p>If Redis cannot be reached, the instance's in-memory limiter decides (limits per instance
 * again, but never unlimited, and logins keep working); a warning is logged at most once a minute.
 */
public final class RedisRateLimiter implements RateLimiter {

  private static final Logger log = LoggerFactory.getLogger(RedisRateLimiter.class);
  private static final long WARN_EVERY_NANOS = Duration.ofMinutes(1).toNanos();

  /** Longer keys (any username can be typed into the login form) are hashed. */
  static final int MAX_PLAIN_KEY_LENGTH = 100;

  /**
   * KEYS: the bucket. ARGV: refill interval (µs), capacity. Returns 0 if allowed, else the wait in
   * µs. {@code %d} because Lua prints large numbers in exponent notation.
   */
  private static final DefaultRedisScript<Long> ACQUIRE =
      new DefaultRedisScript<>(
          """
          local t = redis.call('TIME')
          local now = tonumber(t[1]) * 1000000 + tonumber(t[2])
          local interval = tonumber(ARGV[1])
          local limit = interval * tonumber(ARGV[2])
          local tat = tonumber(redis.call('GET', KEYS[1]) or now)
          if tat < now then tat = now end
          local nxt = tat + interval
          if nxt - now > limit then
            return nxt - now - limit
          end
          redis.call('SET', KEYS[1], string.format('%d', nxt), 'PX',
            math.ceil((nxt - now) / 1000))
          return 0
          """,
          Long.class);

  private static final AtomicLong lastWarning =
      new AtomicLong(System.nanoTime() - WARN_EVERY_NANOS);

  private final StringRedisTemplate redis;
  private final String prefix;
  private final String intervalMicros;
  private final String capacity;
  private final RateLimiter fallback;

  /**
   * @param name the limit, part of the key ({@code ratelimit:{name}:{key}})
   * @param capacity requests allowed at once
   * @param refillInterval time to earn back one request; below 1 µs counts as 1 µs
   * @param fallback decides while Redis is unreachable
   */
  public RedisRateLimiter(
      StringRedisTemplate redis,
      String name,
      long capacity,
      Duration refillInterval,
      RateLimiter fallback) {
    if (capacity < 1) {
      throw new IllegalArgumentException("capacity must be >= 1");
    }
    this.redis = redis;
    this.prefix = "ratelimit:" + name + ":";
    this.intervalMicros = Long.toString(Math.max(1, refillInterval.toNanos() / 1000));
    this.capacity = Long.toString(capacity);
    this.fallback = fallback;
  }

  @Override
  public Optional<Duration> tryAcquire(String key) {
    Long waitMicros;
    try {
      waitMicros = redis.execute(ACQUIRE, List.of(redisKey(key)), intervalMicros, capacity);
    } catch (RuntimeException e) {
      warnNowAndThen(e);
      return fallback.tryAcquire(key);
    }
    return waitMicros == null || waitMicros <= 0
        ? Optional.empty()
        : Optional.of(Duration.ofNanos(waitMicros * 1000));
  }

  String redisKey(String key) {
    return prefix + (key.length() <= MAX_PLAIN_KEY_LENGTH ? key : sha256(key));
  }

  private static String sha256(String key) {
    try {
      return HexFormat.of()
          .formatHex(
              MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 is always available", e);
    }
  }

  private static void warnNowAndThen(RuntimeException e) {
    long now = System.nanoTime();
    long last = lastWarning.get();
    if (now - last >= WARN_EVERY_NANOS && lastWarning.compareAndSet(last, now)) {
      log.warn("Redis rate limiter unavailable, limiting per instance: {}", e.toString());
    }
  }
}
