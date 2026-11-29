package dev.baatcheet.core.domain;

import java.util.Objects;

/**
 * Removes control characters from user text so they can never reach another client.
 *
 * <p>Strips C0 controls (U+0000–U+001F, including ESC, which starts terminal escape sequences), DEL
 * (U+007F) and C1 controls (U+0080–U+009F). See docs/specs/06-security.md §2.3. All of these are
 * single UTF-16 code units, so filtering per {@code char} never splits a surrogate pair.
 * Thread-safe (stateless).
 */
public final class TextSanitizer {

  private TextSanitizer() {}

  /** Returns {@code text} without control characters; returns the same instance if it has none. */
  public static String strip(String text) {
    Objects.requireNonNull(text, "text");
    int first = indexOfControl(text);
    if (first < 0) {
      return text;
    }
    StringBuilder clean = new StringBuilder(text.length());
    clean.append(text, 0, first);
    for (int i = first + 1; i < text.length(); i++) {
      char c = text.charAt(i);
      if (!isControl(c)) {
        clean.append(c);
      }
    }
    return clean.toString();
  }

  /** True if {@code text} contains at least one character that {@link #strip} would remove. */
  public static boolean containsControl(String text) {
    return indexOfControl(Objects.requireNonNull(text, "text")) >= 0;
  }

  private static int indexOfControl(String text) {
    for (int i = 0; i < text.length(); i++) {
      if (isControl(text.charAt(i))) {
        return i;
      }
    }
    return -1;
  }

  private static boolean isControl(char c) {
    return c <= '\u001F' || (c >= '\u007F' && c <= '\u009F');
  }
}
