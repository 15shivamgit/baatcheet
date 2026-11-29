package dev.baatcheet.core.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.baatcheet.core.error.ChatException;
import dev.baatcheet.core.error.ErrorCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class MessageTextTest {

  @Test
  @DisplayName("of() trims surrounding whitespace")
  void trims() {
    assertThat(MessageText.of("   hello world  ").value()).isEqualTo("hello world");
  }

  @Test
  @DisplayName("06-security §2.3: of() strips control characters before validating")
  void stripsControlCharacters() {
    assertThat(MessageText.of("\u001B[2Jhi\u0007").value()).isEqualTo("[2Jhi");
  }

  @Test
  @DisplayName("of() keeps Unicode text and emoji")
  void keepsUnicode() {
    assertThat(MessageText.of("नमस्ते 👋").value()).isEqualTo("नमस्ते 👋");
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "   ", "\t\t", "\u0001\u001B", " \u0007 "})
  @DisplayName("FR-106: empty after sanitizing and trimming -> E_MESSAGE_INVALID")
  void rejectsEmpty(String raw) {
    assertMessageInvalid(() -> MessageText.of(raw));
  }

  @Test
  @DisplayName("FR-106: exactly 2000 code points is accepted, even when made of emoji")
  void acceptsMaximumLengthInCodePoints() {
    String twoThousandEmoji = "😀".repeat(MessageText.MAX_CODE_POINTS); // 4000 UTF-16 chars
    assertThat(MessageText.of(twoThousandEmoji).value()).hasSize(4000);
    assertThat(MessageText.of("a".repeat(2000)).value()).hasSize(2000);
  }

  @Test
  @DisplayName("FR-106: 2001 code points -> E_MESSAGE_INVALID")
  void rejectsTooLong() {
    assertMessageInvalid(() -> MessageText.of("a".repeat(2001)));
    assertMessageInvalid(() -> MessageText.of("😀".repeat(2001)));
  }

  @ParameterizedTest
  @ValueSource(strings = {" padded", "padded ", "has\u001Bescape", ""})
  @DisplayName("canonical constructor only accepts already-canonical text")
  void constructorRejectsNonCanonicalText(String value) {
    assertMessageInvalid(() -> new MessageText(value));
  }

  @Test
  void toStringIsTheText() {
    assertThat(MessageText.of("hi").toString()).isEqualTo("hi");
  }

  @Test
  void rejectsNull() {
    assertThatNullPointerException().isThrownBy(() -> MessageText.of(null));
    assertThatNullPointerException().isThrownBy(() -> new MessageText(null));
  }

  private static void assertMessageInvalid(
      org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
    assertThatThrownBy(call)
        .isInstanceOf(ChatException.class)
        .extracting(e -> ((ChatException) e).code())
        .isEqualTo(ErrorCode.E_MESSAGE_INVALID);
  }
}
