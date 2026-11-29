package dev.baatcheet.core.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** T1.10 — token bucket with a controllable time source (no sleeping in tests). */
class TokenBucketTest {

  private final AtomicLong nanos = new AtomicLong(1_000_000_000L); // arbitrary start
  private final TokenBucket bucket = new TokenBucket(RateLimit.DEFAULT, nanos::get);

  private void advance(Duration duration) {
    nanos.addAndGet(duration.toNanos());
  }

  private int consumeAll() {
    int consumed = 0;
    while (bucket.tryConsume()) {
      consumed++;
    }
    return consumed;
  }

  @Test
  @DisplayName("starts full: a burst of 10 is allowed, the 11th is rejected")
  void allowsBurstThenRejects() {
    for (int i = 0; i < 10; i++) {
      assertThat(bucket.tryConsume()).as("message %d", i + 1).isTrue();
    }
    assertThat(bucket.tryConsume()).isFalse();
  }

  @Test
  @DisplayName("refills 1 token per 200 ms at 5/s, exactly")
  void refillsAtConfiguredRate() {
    consumeAll();

    advance(Duration.ofMillis(199));
    assertThat(bucket.tryConsume()).isFalse();

    advance(Duration.ofMillis(1)); // 200 ms total
    assertThat(bucket.tryConsume()).isTrue();
    assertThat(bucket.tryConsume()).isFalse();

    advance(Duration.ofSeconds(1));
    assertThat(consumeAll()).isEqualTo(5);
  }

  @Test
  @DisplayName("partial intervals add up (the remainder is not thrown away)")
  void keepsRemainderBetweenRefills() {
    consumeAll();

    advance(Duration.ofMillis(150));
    assertThat(bucket.tryConsume()).isFalse();
    advance(Duration.ofMillis(150)); // 300 ms total -> 1 token, 100 ms carried over
    assertThat(bucket.tryConsume()).isTrue();
    advance(Duration.ofMillis(100)); // 200 ms since the token -> 1 more
    assertThat(bucket.tryConsume()).isTrue();
  }

  @Test
  @DisplayName("never exceeds capacity, even after a long idle period")
  void neverExceedsCapacity() {
    consumeAll();
    advance(Duration.ofHours(1));
    assertThat(consumeAll()).isEqualTo(10);
  }

  @Test
  @DisplayName("idle time while full is not banked for later")
  void idleTimeWhileFullIsNotBanked() {
    advance(Duration.ofSeconds(10)); // already full, nothing to add
    assertThat(consumeAll()).isEqualTo(10);
    advance(Duration.ofMillis(199));
    assertThat(bucket.tryConsume()).isFalse();
  }

  @Test
  @DisplayName("a time source that goes backwards never adds tokens")
  void toleratesTimeGoingBackwards() {
    consumeAll();
    nanos.addAndGet(-Duration.ofSeconds(5).toNanos());
    assertThat(bucket.tryConsume()).isFalse();
  }

  @Test
  void unlimitedPolicyEffectivelyNeverRejects() {
    TokenBucket unlimited = new TokenBucket(RateLimit.UNLIMITED, nanos::get);
    for (int i = 0; i < 100_000; i++) {
      assertThat(unlimited.tryConsume()).isTrue();
    }
  }

  @Test
  void validatesPolicy() {
    assertThatIllegalArgumentException().isThrownBy(() -> new RateLimit(0, 5));
    assertThatIllegalArgumentException().isThrownBy(() -> new RateLimit(10, 0));
    assertThatIllegalArgumentException().isThrownBy(() -> new RateLimit(10, 2_000_000_000));
    assertThat(RateLimit.DEFAULT).isEqualTo(new RateLimit(10, 5));
    assertThatNullPointerException().isThrownBy(() -> new TokenBucket(null, nanos::get));
    assertThatNullPointerException().isThrownBy(() -> new TokenBucket(RateLimit.DEFAULT, null));
  }
}
