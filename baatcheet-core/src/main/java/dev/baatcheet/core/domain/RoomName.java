package dev.baatcheet.core.domain;

import dev.baatcheet.core.error.ChatException;
import dev.baatcheet.core.error.ErrorCode;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * A validated room name such as {@code #general}. An invalid instance cannot exist.
 *
 * <p>Rule (docs/specs/01-requirements.md §1): {@code #} followed by 2-30 lowercase letters, digits
 * or {@code -}, not starting with {@code -}. The canonical constructor accepts only the canonical
 * lowercase form; use {@link #parse(String)} for user input. Thread-safe (immutable).
 */
public record RoomName(String value) {

  // Must be declared before GENERAL: static fields initialise top to bottom, and GENERAL's
  // constructor call needs VALID to exist already.
  private static final Pattern VALID = Pattern.compile("#[a-z0-9][a-z0-9-]{1,29}");

  /** The default room every user joins; it always exists (FR-103, FR-116). */
  public static final RoomName GENERAL = new RoomName("#general");

  /** Validates the value; throws {@link ChatException} with {@code E_ROOM_INVALID} if invalid. */
  public RoomName {
    Objects.requireNonNull(value, "value");
    if (!VALID.matcher(value).matches()) {
      throw new ChatException(ErrorCode.E_ROOM_INVALID);
    }
  }

  /** Parses user input: lower-cases it, then validates. {@code "#Java"} becomes {@code "#java"}. */
  public static RoomName parse(String raw) {
    Objects.requireNonNull(raw, "raw");
    return new RoomName(raw.toLowerCase(Locale.ROOT));
  }

  /** The name without {@code #}, used as the room slug in Phase 2+ ({@code "general"}). */
  public String slug() {
    return value.substring(1);
  }

  @Override
  public String toString() {
    return value;
  }
}
