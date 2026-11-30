package dev.baatcheet.web.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.baatcheet.core.error.ErrorCode;
import dev.baatcheet.web.common.RateLimitedException;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** T2.13 — per-key limiting with a controllable clock (no sleeping). */
class KeyedRateLimiterTest {

  private final AtomicLong nanos = new AtomicLong(5_000_000_000L);

  private void advance(Duration d) {
    nanos.addAndGet(d.toNanos());
  }

  @Test
  @DisplayName("each key has its own bucket; the answer says how long to wait")
  void perKeyBuckets() {
    var limiter = KeyedRateLimiter.perPeriod("t", 2, Duration.ofMinutes(1), nanos::get, 100);
    assertThat(limiter.tryAcquire("a")).isEmpty();
    assertThat(limiter.tryAcquire("a")).isEmpty();
    assertThat(limiter.tryAcquire("a")).contains(Duration.ofSeconds(30));
    assertThat(limiter.tryAcquire("b")).as("other key unaffected").isEmpty();
    advance(Duration.ofSeconds(30));
    assertThat(limiter.tryAcquire("a")).isEmpty();
  }

  @Test
  @DisplayName("buckets that are full again are forgotten, so memory does not grow")
  void forgetsFullBuckets() {
    var limiter = KeyedRateLimiter.perPeriod("t", 1, Duration.ofSeconds(10), nanos::get, 100);
    for (int i = 0; i < 50; i++) {
      limiter.tryAcquire("user" + i);
    }
    assertThat(limiter.trackedKeys()).isEqualTo(50);
    advance(Duration.ofSeconds(10)); // all full again; the next call cleans up
    limiter.tryAcquire("someone-new");
    assertThat(limiter.trackedKeys()).isEqualTo(1);
  }

  @Test
  @DisplayName("at the key cap, new keys are refused (fail closed) while known keys keep working")
  void hardCapOnKeys() {
    var limiter = KeyedRateLimiter.perPeriod("t", 5, Duration.ofMinutes(1), nanos::get, 3);
    for (String key : new String[] {"a", "b", "c"}) {
      assertThat(limiter.tryAcquire(key)).isEmpty();
    }
    assertThat(limiter.tryAcquire("d")).isPresent();
    assertThat(limiter.tryAcquire("a")).isEmpty();
    assertThat(limiter.trackedKeys()).isEqualTo(3);
  }

  @Test
  @DisplayName("05-api §3: login 5/min per IP + username (case-insensitive), 6th -> E_RATE_LIMITED")
  void loginLimit() {
    var limits =
        new RateLimits(
            new RateLimitProperties(5, 10, 60, 10, 5, 3, 2000, 10, 1000, 1000), nanos::get);
    for (int i = 0; i < 5; i++) {
      limits.checkLogin("10.0.0.1", i % 2 == 0 ? "alice" : "ALICE");
    }
    assertThatThrownBy(() -> limits.checkLogin("10.0.0.1", "Alice"))
        .isInstanceOfSatisfying(
            RateLimitedException.class,
            e -> {
              assertThat(e.code()).isEqualTo(ErrorCode.E_RATE_LIMITED);
              assertThat(e.retryAfterSeconds()).isEqualTo(12);
            });
    limits.checkLogin("10.0.0.2", "alice"); // another address
    limits.checkLogin("10.0.0.1", "bob"); // another account
  }

  @Test
  @DisplayName("05-api §3: chat burst 10, then 5 per second")
  void chatLimit() {
    var limits =
        new RateLimits(
            new RateLimitProperties(5, 10, 60, 10, 5, 3, 2000, 10, 1000, 1000), nanos::get);
    for (int i = 0; i < 10; i++) {
      limits.checkChat(7);
    }
    assertThatThrownBy(() -> limits.checkChat(7)).isInstanceOf(RateLimitedException.class);
    advance(Duration.ofMillis(200));
    limits.checkChat(7);
    limits.checkChat(8); // another user
  }

  @Test
  void retryAfterIsRoundedUpToWholeSeconds() {
    assertThat(new RateLimitedException("x", Duration.ofMillis(1)).retryAfterSeconds())
        .isEqualTo(1);
    assertThat(new RateLimitedException("x", Duration.ofMillis(1001)).retryAfterSeconds())
        .isEqualTo(2);
    assertThat(new RateLimitedException("x", Duration.ZERO).retryAfterSeconds()).isEqualTo(1);
  }
}
