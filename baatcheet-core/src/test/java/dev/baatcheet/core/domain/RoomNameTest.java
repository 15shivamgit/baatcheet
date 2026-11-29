package dev.baatcheet.core.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.baatcheet.core.error.ChatException;
import dev.baatcheet.core.error.ErrorCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class RoomNameTest {

  private static final String THIRTY = "abcdefghijklmnopqrstuvwxyz0123";

  @ParameterizedTest
  @ValueSource(strings = {"#ab", "#general", "#java-25", "#0day", "#a-", "#" + THIRTY})
  @DisplayName("FR-104: valid room names are accepted")
  void acceptsValidNames(String value) {
    assertThat(new RoomName(value).value()).isEqualTo(value);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "", // empty
        "#", // no name
        "#a", // too short (1)
        "#" + THIRTY + "x", // too long (31)
        "general", // missing '#'
        "##java", // double '#'
        "#-java", // must not start with '-'
        "#ja va", // space
        "#ja_va", // underscore
        "#Java", // canonical form is lowercase; use parse()
        "#जावा", // non-ASCII
        "#java\u001B" // control character
      })
  @DisplayName("FR-104: invalid room names are rejected with E_ROOM_INVALID")
  void rejectsInvalidNames(String value) {
    assertThatThrownBy(() -> new RoomName(value))
        .isInstanceOf(ChatException.class)
        .extracting(e -> ((ChatException) e).code())
        .isEqualTo(ErrorCode.E_ROOM_INVALID);
  }

  @ParameterizedTest
  @CsvSource({"#Java, #java", "#GENERAL, #general", "#java-25, #java-25"})
  @DisplayName("FR-104: parse() lower-cases user input before validating")
  void parseLowerCases(String input, String expected) {
    assertThat(RoomName.parse(input)).isEqualTo(new RoomName(expected));
  }

  @Test
  void parseStillValidates() {
    assertThatThrownBy(() -> RoomName.parse("Java"))
        .isInstanceOf(ChatException.class)
        .extracting(e -> ((ChatException) e).code())
        .isEqualTo(ErrorCode.E_ROOM_INVALID);
  }

  @Test
  @DisplayName("slug() drops the '#' for Phase 2+ URLs")
  void slugDropsHash() {
    assertThat(RoomName.parse("#Java-25").slug()).isEqualTo("java-25");
  }

  @Test
  @DisplayName("FR-103: #general is predefined")
  void generalConstant() {
    assertThat(RoomName.GENERAL.value()).isEqualTo("#general");
    assertThat(RoomName.GENERAL.toString()).isEqualTo("#general");
  }

  @Test
  void rejectsNull() {
    assertThatNullPointerException().isThrownBy(() -> new RoomName(null));
    assertThatNullPointerException().isThrownBy(() -> RoomName.parse(null));
  }
}
