package dev.baatcheet.web.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;

import dev.baatcheet.core.ratelimit.RateLimiter;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledIfEnvironmentVariable;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * T3.06 — the Redis limiter on its own: two limiter objects stand for two instances sharing one
 * Redis. The end-to-end check through two running instances is in {@code RedisFanoutIT}.
 */
@Testcontainers(disabledWithoutDocker = true)
@DisabledIfEnvironmentVariable(named = "BAATCHEET_SKIP_LINUX_CONTAINERS", matches = "true")
class RedisRateLimiterIT {

  private static final GenericContainer<?> REDIS =
      new GenericContainer<>("redis:8.12").withExposedPorts(6379);

  private static LettuceConnectionFactory connections;
  private static StringRedisTemplate redis;

  @BeforeAll
  static void start() {
    REDIS.start();
    connections = new LettuceConnectionFactory(REDIS.getHost(), REDIS.getMappedPort(6379));
    connections.afterPropertiesSet();
    connections.start();
    redis = new StringRedisTemplate(connections);
  }

  @AfterAll
  static void stop() {
    if (connections != null) connections.destroy();
    REDIS.stop();
  }

  private static RedisRateLimiter limiter(String name, long capacity, Duration interval) {
    return new RedisRateLimiter(redis, name, capacity, interval, key -> Optional.empty());
  }

  private static String newKey() {
    return UUID.randomUUID().toString();
  }

  @Test
  @DisplayName("T3.06: burst 10 holds when requests alternate between two instances")
  void limitHoldsAcrossInstances() {
    RateLimiter onA = limiter("chat", 10, Duration.ofSeconds(1));
    RateLimiter onB = limiter("chat", 10, Duration.ofSeconds(1));
    String user = newKey();
    for (int i = 0; i < 10; i++) {
      assertThat((i % 2 == 0 ? onA : onB).tryAcquire(user)).as("request %d", i).isEmpty();
    }
    assertThat(onA.tryAcquire(user)).isPresent();
    assertThat(onB.tryAcquire(user)).isPresent();
    assertThat(onA.tryAcquire(newKey())).as("another user").isEmpty();
  }

  @Test
  @DisplayName("T3.06: refused requests say how long to wait; one comes back per interval")
  void refillsAndReportsTheWait() throws Exception {
    RateLimiter limiter = limiter("chat", 2, Duration.ofMillis(300));
    String user = newKey();
    assertThat(limiter.tryAcquire(user)).isEmpty();
    assertThat(limiter.tryAcquire(user)).isEmpty();
    Optional<Duration> wait = limiter.tryAcquire(user);
    assertThat(wait)
        .hasValueSatisfying(
            d -> assertThat(d).isBetween(Duration.ofMillis(1), Duration.ofMillis(300)));
    Thread.sleep(wait.orElseThrow().toMillis() + 50);
    assertThat(limiter.tryAcquire(user)).as("one back").isEmpty();
    assertThat(limiter.tryAcquire(user)).as("only one").isPresent();
  }

  @Test
  @DisplayName("T3.06: the key expires once the bucket is full again")
  void keyExpires() {
    RedisRateLimiter limiter = limiter("login", 5, Duration.ofSeconds(12));
    String key = newKey();
    limiter.tryAcquire(key);
    long ttl = redis.getExpire(limiter.redisKey(key));
    assertThat(ttl).isBetween(1L, 12L);
  }

  @Test
  @DisplayName("T3.06: limits with different names do not share buckets")
  void namesAreSeparate() {
    String key = newKey();
    RateLimiter chat = limiter("chat", 1, Duration.ofMinutes(1));
    RateLimiter rest = limiter("rest", 1, Duration.ofMinutes(1));
    assertThat(chat.tryAcquire(key)).isEmpty();
    assertThat(rest.tryAcquire(key)).isEmpty();
    assertThat(chat.tryAcquire(key)).isPresent();
  }

  @Test
  @DisplayName("T3.06: very long keys (typed usernames) are hashed")
  void longKeysAreHashed() {
    RedisRateLimiter limiter = limiter("login", 1, Duration.ofMinutes(1));
    String longKey = "10.0.0.1\n" + "x".repeat(10_000);
    assertThat(limiter.redisKey(longKey)).hasSize("ratelimit:login:".length() + 64);
    assertThat(limiter.redisKey("10.0.0.1\nalice")).isEqualTo("ratelimit:login:10.0.0.1\nalice");
    assertThat(limiter.tryAcquire(longKey)).isEmpty();
    assertThat(limiter.tryAcquire(longKey)).isPresent();
  }

  @Test
  @DisplayName("T3.06: without Redis the in-memory fallback decides")
  void fallsBackWithoutRedis() {
    LettuceConnectionFactory nowhere = new LettuceConnectionFactory("127.0.0.1", 1);
    nowhere.afterPropertiesSet();
    nowhere.start();
    try {
      RateLimiter fallback =
          new KeyedRateLimiter("chat", 1, Duration.ofMinutes(1), System::nanoTime, 100);
      RateLimiter limiter =
          new RedisRateLimiter(
              new StringRedisTemplate(nowhere), "chat", 1, Duration.ofMinutes(1), fallback);
      String key = newKey();
      assertThat(limiter.tryAcquire(key)).isEmpty();
      assertThat(limiter.tryAcquire(key)).as("the fallback's limit").isPresent();
    } finally {
      nowhere.destroy();
    }
  }
}
