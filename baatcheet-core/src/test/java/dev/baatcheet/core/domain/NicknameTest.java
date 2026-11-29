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

class NicknameTest {

  @ParameterizedTest
  @ValueSource(
      strings = {
        "abc", // minimum length 3
        "Alice",
        "bob_99",
        "a__",
        "Z12",
        "abcdefghijklmnopqrst" // maximum length 20
      })
  @DisplayName("FR-102: valid nicknames are accepted unchanged")
  void acceptsValidNicknames(String value) {
    assertThat(new Nickname(value).value()).isEqualTo(value);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "", // empty
        "ab", // too short (2)
        "abcdefghijklmnopqrstu", // too long (21)
        "1abc", // must start with a letter
        "_abc", // must start with a letter
        "ab-c", // '-' not allowed
        "ab c", // space not allowed
        " abc", // leading space
        "abc\t", // control character
        "ålice", // non-ASCII letter
        "अमित", // non-Latin script
        "bob😀" // emoji
      })
  @DisplayName("FR-102: invalid nicknames are rejected with E_NICK_INVALID")
  void rejectsInvalidNicknames(String value) {
    assertThatThrownBy(() -> new Nickname(value))
        .isInstanceOf(ChatException.class)
        .extracting(e -> ((ChatException) e).code())
        .isEqualTo(ErrorCode.E_NICK_INVALID);
  }

  @ParameterizedTest
  @ValueSource(strings = {"server", "system", "admin", "root", "baatcheet", "ADMIN", "Server"})
  @DisplayName("FR-102: reserved names are rejected in any case")
  void rejectsReservedNames(String value) {
    assertThatThrownBy(() -> new Nickname(value))
        .isInstanceOf(ChatException.class)
        .hasMessageContaining("reserved")
        .extracting(e -> ((ChatException) e).code())
        .isEqualTo(ErrorCode.E_NICK_INVALID);
  }

  @Test
  @DisplayName("FR-102: identity key is case-insensitive, display keeps original case")
  void keyIsCaseInsensitive() {
    Nickname upper = new Nickname("ALICE");
    Nickname mixed = new Nickname("Alice");

    assertThat(upper.key()).isEqualTo("alice").isEqualTo(mixed.key());
    assertThat(mixed.value()).isEqualTo("Alice");
    assertThat(mixed.toString()).isEqualTo("Alice");
  }

  @Test
  @DisplayName("record equality is case-sensitive (compare keys for identity)")
  void recordEqualityIsCaseSensitive() {
    assertThat(new Nickname("Alice")).isEqualTo(new Nickname("Alice"));
    assertThat(new Nickname("Alice")).isNotEqualTo(new Nickname("alice"));
  }

  @Test
  void rejectsNull() {
    assertThatNullPointerException().isThrownBy(() -> new Nickname(null));
  }
}
