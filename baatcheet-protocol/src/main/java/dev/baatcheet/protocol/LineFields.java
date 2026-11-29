package dev.baatcheet.protocol;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

/** Field rules shared by the {@link ServerLine} records. Package-private; stateless. */
final class LineFields {

  private LineFields() {}

  /** A single non-empty word without whitespace (room, nick, code, command …). */
  static void token(String name, String value) {
    Objects.requireNonNull(value, name);
    if (value.isEmpty() || value.chars().anyMatch(Character::isWhitespace)) {
      throw new IllegalArgumentException(name + " must be one non-empty word: '" + value + "'");
    }
  }

  /** A rest-of-line field: not blank, and never a CR or LF (no forged second line). */
  static void text(String name, String value) {
    Objects.requireNonNull(value, name);
    if (value.isBlank()) {
      throw new IllegalArgumentException(name + " must not be blank");
    }
    if (value.indexOf('\n') >= 0 || value.indexOf('\r') >= 0) {
      throw new IllegalArgumentException(name + " must not contain line breaks");
    }
  }

  /** Truncates to milliseconds, the precision of the wire format. */
  static Instant millis(Instant at) {
    return Objects.requireNonNull(at, "at").truncatedTo(ChronoUnit.MILLIS);
  }
}
