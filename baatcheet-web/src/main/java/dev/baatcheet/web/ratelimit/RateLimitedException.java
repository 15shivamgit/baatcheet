package dev.baatcheet.web.ratelimit;

import dev.baatcheet.core.error.ChatException;
import dev.baatcheet.core.error.ErrorCode;
import java.io.Serial;
import java.time.Duration;

/**
 * {@code E_RATE_LIMITED} with the time after which a retry can succeed — REST sends it as {@code
 * Retry-After} (05-api §3). It is a {@link ChatException}, so every transport renders it.
 */
public final class RateLimitedException extends ChatException {

  @Serial private static final long serialVersionUID = 1L;

  private final Duration retryAfter;

  public RateLimitedException(String message, Duration retryAfter) {
    super(ErrorCode.E_RATE_LIMITED, message);
    this.retryAfter = retryAfter;
  }

  public Duration retryAfter() {
    return retryAfter;
  }

  /** Whole seconds for {@code Retry-After}, rounded up, at least 1. */
  public long retryAfterSeconds() {
    return Math.max(1, (retryAfter.toMillis() + 999) / 1000);
  }
}
