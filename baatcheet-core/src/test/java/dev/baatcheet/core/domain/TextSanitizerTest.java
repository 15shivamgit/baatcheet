package dev.baatcheet.core.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class TextSanitizerTest {

  @ParameterizedTest
  @ValueSource(chars = {'\u0000', '\u0007', '\t', '\n', '\r', '\u001B', '\u001F'})
  @DisplayName("strips C0 control characters")
  void stripsC0(char control) {
    assertThat(TextSanitizer.strip("a" + control + "b")).isEqualTo("ab");
  }

  @ParameterizedTest
  @ValueSource(chars = {'\u007F', '\u0080', '\u009B', '\u009F'})
  @DisplayName("strips DEL and C1 control characters")
  void stripsDelAndC1(char control) {
    assertThat(TextSanitizer.strip("a" + control + "b")).isEqualTo("ab");
  }

  @Test
  @DisplayName("06-security §2.3: terminal escape sequences lose their ESC and become harmless")
  void neutralisesAnsiEscapes() {
    assertThat(TextSanitizer.strip("\u001B[2Jhello\u001B[31m")).isEqualTo("[2Jhello[31m");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "hello world",
        "नमस्ते दुनिया",
        "👋 hi 🎉",
        " non-breaking", // U+00A0 is just above the C1 range
        " "
      })
  @DisplayName("keeps normal text, Unicode scripts, emoji and non-control characters")
  void keepsNormalText(String text) {
    assertThat(TextSanitizer.strip(text)).isEqualTo(text);
  }

  @Test
  @DisplayName("returns the same instance when nothing needs stripping")
  void returnsSameInstanceWhenClean() {
    String clean = "already clean";
    assertThat(TextSanitizer.strip(clean)).isSameAs(clean);
  }

  @Test
  void stripsEverythingWhenOnlyControls() {
    assertThat(TextSanitizer.strip("\u0001\u0002\u009F")).isEmpty();
  }

  @Test
  void containsControlDetectsControls() {
    assertThat(TextSanitizer.containsControl("ok")).isFalse();
    assertThat(TextSanitizer.containsControl("not\tok")).isTrue();
    assertThat(TextSanitizer.containsControl("")).isFalse();
  }

  @Test
  void rejectsNull() {
    assertThatNullPointerException().isThrownBy(() -> TextSanitizer.strip(null));
    assertThatNullPointerException().isThrownBy(() -> TextSanitizer.containsControl(null));
  }
}
