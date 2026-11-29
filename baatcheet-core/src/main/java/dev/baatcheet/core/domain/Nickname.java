package dev.baatcheet.core.domain;

import dev.baatcheet.core.error.ChatException;
import dev.baatcheet.core.error.ErrorCode;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * A validated nickname (Phase 1) or username (Phase 2+). An invalid instance cannot exist.
 *
 * <p>Rule (docs/specs/01-requirements.md §1): a letter followed by 2-19 letters, digits or {@code
 * _}; reserved names are rejected. Display keeps the original case, but identity is
 * case-insensitive: use {@link #key()} for lookups and uniqueness. Record {@code equals} is
 * case-sensitive on purpose (it compares what the user typed). Thread-safe (immutable).
 */
public record Nickname(String value) {

  private static final Pattern VALID = Pattern.compile("[A-Za-z][A-Za-z0-9_]{2,19}");
  private static final Set<String> RESERVED =
      Set.of("server", "system", "admin", "root", "baatcheet");

  /** Validates the value; throws {@link ChatException} with {@code E_NICK_INVALID} if invalid. */
  public Nickname {
    Objects.requireNonNull(value, "value");
    if (!VALID.matcher(value).matches()) {
      throw new ChatException(ErrorCode.E_NICK_INVALID);
    }
    if (RESERVED.contains(value.toLowerCase(Locale.ROOT))) {
      throw new ChatException(
          ErrorCode.E_NICK_INVALID, "Nickname '%s' is reserved".formatted(value));
    }
  }

  /** Case-insensitive identity, used as a map key: {@code "Alice"} and {@code "alice"} match. */
  public String key() {
    return value.toLowerCase(Locale.ROOT);
  }

  @Override
  public String toString() {
    return value;
  }
}
