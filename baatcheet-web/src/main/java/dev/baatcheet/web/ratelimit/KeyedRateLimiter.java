package dev.baatcheet.web.ratelimit;

import dev.baatcheet.core.ratelimit.RateLimiter;
import dev.baatcheet.core.ratelimit.TokenBucket;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One core {@link TokenBucket} per key (a user id, an IP, IP + username), in memory.
 *
 * <p><b>Memory stays bounded.</b> A bucket that is full again carries no information, so it is
 * forgotten — checked lazily, at most once per refill interval, no scheduler needed. Keys can be
 * attacker-controlled (any username on the login form), so there is also a hard cap: when the map
 * is full even after forgetting full buckets, new keys are refused (fail closed) and a warning is
 * logged. Existing keys keep working.
 *
 * <p>Thread-safe: the map is concurrent and each bucket is used under its own lock. A bucket
 * forgotten while another thread uses it can let one extra request through; that is acceptable.
 *
 * <p>Per instance: with several instances (redis mode) {@link RedisRateLimiter} is used instead,
 * with this class as its fallback while Redis is unreachable (T3.06).
 */
public final class KeyedRateLimiter implements RateLimiter {

  private static final Logger log = LoggerFactory.getLogger(KeyedRateLimiter.class);

  private final String name;
  private final long capacity;
  private final Duration refillInterval;
  private final LongSupplier nanoTime;
  private final int maxKeys;
  private final ConcurrentHashMap<String, TokenBucket> buckets = new ConcurrentHashMap<>();
  private final AtomicLong lastEviction;

  /**
   * @param name for log messages, e.g. {@code login}
   * @param capacity requests allowed at once
   * @param refillInterval time to earn back one request
   * @param nanoTime monotonic clock, {@code System::nanoTime} in production
   * @param maxKeys at most this many buckets
   */
  public KeyedRateLimiter(
      String name, long capacity, Duration refillInterval, LongSupplier nanoTime, int maxKeys) {
    this.name = name;
    this.capacity = capacity;
    this.refillInterval = refillInterval;
    this.nanoTime = nanoTime;
    this.maxKeys = maxKeys;
    this.lastEviction = new AtomicLong(nanoTime.getAsLong());
  }

  /** "{@code count} per {@code period}": capacity {@code count}, one back every period / count. */
  public static KeyedRateLimiter perPeriod(
      String name, int count, Duration period, LongSupplier nanoTime, int maxKeys) {
    return new KeyedRateLimiter(name, count, period.dividedBy(count), nanoTime, maxKeys);
  }

  /** Takes one request for {@code key}: empty if allowed, else how long to wait. */
  @Override
  public Optional<Duration> tryAcquire(String key) {
    evictFullBucketsNowAndThen();
    TokenBucket bucket = buckets.get(key);
    if (bucket == null) {
      if (buckets.size() >= maxKeys) {
        evictFullBuckets();
        if (buckets.size() >= maxKeys) {
          log.warn("Rate limiter '{}' tracks {} keys; refusing new ones", name, buckets.size());
          return Optional.of(refillInterval);
        }
      }
      bucket =
          buckets.computeIfAbsent(key, k -> new TokenBucket(capacity, refillInterval, nanoTime));
    }
    synchronized (bucket) {
      return bucket.tryConsume() ? Optional.empty() : Optional.of(bucket.timeUntilNextToken());
    }
  }

  int trackedKeys() {
    return buckets.size();
  }

  void evictFullBuckets() {
    buckets
        .values()
        .removeIf(bucket -> {
          synchronized (bucket) {
            return bucket.isFull();
          }
        });
  }

  private void evictFullBucketsNowAndThen() {
    long now = nanoTime.getAsLong();
    long last = lastEviction.get();
    if (now - last >= refillInterval.toNanos() && lastEviction.compareAndSet(last, now)) {
      evictFullBuckets();
    }
  }
}
