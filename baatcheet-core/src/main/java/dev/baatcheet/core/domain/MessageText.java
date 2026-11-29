package dev.baatcheet.core.domain;

import dev.baatcheet.core.error.ChatException;
import dev.baatcheet.core.error.ErrorCode;
import java.util.Objects;

/**
 * The text of a chat message, private message or action: sanitized, trimmed and 1-2000 Unicode code
 * points long (docs/specs/01-requirements.md §1).
 *
 * <p>Use {@link #of(String)} for user input; it sanitizes and trims first. The canonical
 * constructor only accepts text that is already in canonical form, so every instance is safe to
 * send to other clients. Length counts code points, not {@code char}s: an emoji is one character.
 * Thread-safe (immutable).
 */
public record MessageText(String value) {

  /** Maximum length in Unicode code points. */
  public static final int MAX_CODE_POINTS = 2000;

  /** Rejects text that is empty, too long, untrimmed or contains control characters. */
  public MessageText {
    Objects.requireNonNull(value, "value");
    if (value.isEmpty()
        || value.codePointCount(0, value.length()) > MAX_CODE_POINTS
        || !value.equals(value.strip())
        || TextSanitizer.containsControl(value)) {
      throw new ChatException(ErrorCode.E_MESSAGE_INVALID);
    }
  }

  /** Sanitizes and trims raw user input, then validates it. */
  public static MessageText of(String raw) {
    Objects.requireNonNull(raw, "raw");
    return new MessageText(TextSanitizer.strip(raw).strip());
  }

  @Override
  public String toString() {
    return value;
  }
}
