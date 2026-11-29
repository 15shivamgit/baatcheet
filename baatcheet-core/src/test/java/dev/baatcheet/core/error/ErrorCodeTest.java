package dev.baatcheet.core.error;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import java.util.Arrays;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class ErrorCodeTest {

  @ParameterizedTest
  @EnumSource(ErrorCode.class)
  @DisplayName("every code is wire-safe and has a default message")
  void everyCodeIsWellFormed(ErrorCode code) {
    assertThat(code.code()).isEqualTo(code.name()).matches("E_[A-Z_]+");
    assertThat(code.defaultMessage()).isNotBlank().doesNotContain("\n");
  }

  @Test
  @DisplayName("04-protocol §1.4: all specified error codes exist")
  void containsEveryCodeFromTheSpec() {
    assertThat(Arrays.stream(ErrorCode.values()).map(ErrorCode::code))
        .containsExactlyInAnyOrder(
            "E_NOT_REGISTERED",
            "E_NICK_INVALID",
            "E_NICK_TAKEN",
            "E_ROOM_INVALID",
            "E_ROOM_NOT_FOUND",
            "E_ROOM_EXISTS",
            "E_NOT_IN_ROOM",
            "E_NO_ACTIVE_ROOM",
            "E_NO_SUCH_USER",
            "E_MESSAGE_INVALID",
            "E_LINE_TOO_LONG",
            "E_UNKNOWN_COMMAND",
            "E_BAD_ARGS",
            "E_RATE_LIMITED",
            "E_SLOW_CONSUMER",
            "E_IDLE_TIMEOUT",
            "E_SERVER_FULL",
            "E_FORBIDDEN",
            "E_NOT_FOUND",
            "E_UNAUTHORIZED",
            "E_INTERNAL");
  }

  @Test
  void exceptionUsesDefaultMessage() {
    ChatException e = new ChatException(ErrorCode.E_NICK_TAKEN);
    assertThat(e.code()).isEqualTo(ErrorCode.E_NICK_TAKEN);
    assertThat(e).hasMessage(ErrorCode.E_NICK_TAKEN.defaultMessage());
  }

  @Test
  void exceptionUsesCustomMessage() {
    ChatException e = new ChatException(ErrorCode.E_NICK_TAKEN, "Nickname 'alice' is taken");
    assertThat(e.code()).isEqualTo(ErrorCode.E_NICK_TAKEN);
    assertThat(e).hasMessage("Nickname 'alice' is taken").isInstanceOf(RuntimeException.class);
  }

  @Test
  void exceptionRejectsNulls() {
    assertThatNullPointerException().isThrownBy(() -> new ChatException(null));
    assertThatNullPointerException().isThrownBy(() -> new ChatException(null, "msg"));
    assertThatNullPointerException()
        .isThrownBy(() -> new ChatException(ErrorCode.E_INTERNAL, null));
  }
}
