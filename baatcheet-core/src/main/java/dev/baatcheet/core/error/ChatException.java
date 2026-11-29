package dev.baatcheet.core.error;

import java.util.Objects;

/**
 * The single domain exception: a rule was broken and the client should be told which one.
 *
 * <p>Unchecked on purpose (docs/guides/coding-conventions.md §3.5). Transport adapters translate it
 * into their own wire format at the boundary. The message is safe to show to the client; never put
 * internal details or stack traces in it.
 */
public class ChatException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  private final ErrorCode code;

  /** Creates an exception with the code's default message. */
  public ChatException(ErrorCode code) {
    this(code, Objects.requireNonNull(code, "code").defaultMessage());
  }

  /** Creates an exception with a specific, client-safe message. */
  public ChatException(ErrorCode code, String message) {
    super(Objects.requireNonNull(message, "message"));
    this.code = Objects.requireNonNull(code, "code");
  }

  public ErrorCode code() {
    return code;
  }
}
