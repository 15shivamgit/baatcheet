package dev.baatcheet.web.common;

import static org.assertj.core.api.Assertions.assertThat;

import dev.baatcheet.core.error.ErrorCode;
import java.util.EnumSet;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;

/** T2.12 — the error code → HTTP status table of 05-api §1, for every code. */
class ErrorStatusTest {

  /** 05-api §1, plus the TCP-only codes (never sent over HTTP, mapped for completeness). */
  private static final Map<ErrorCode, Integer> SPEC =
      Map.ofEntries(
          Map.entry(ErrorCode.E_BAD_ARGS, 400),
          Map.entry(ErrorCode.E_NICK_INVALID, 400),
          Map.entry(ErrorCode.E_ROOM_INVALID, 400),
          Map.entry(ErrorCode.E_MESSAGE_INVALID, 400),
          Map.entry(ErrorCode.E_LINE_TOO_LONG, 400),
          Map.entry(ErrorCode.E_UNKNOWN_COMMAND, 400),
          Map.entry(ErrorCode.E_NO_ACTIVE_ROOM, 400),
          Map.entry(ErrorCode.E_NOT_REGISTERED, 400),
          Map.entry(ErrorCode.E_UNAUTHORIZED, 401),
          Map.entry(ErrorCode.E_FORBIDDEN, 403),
          Map.entry(ErrorCode.E_NOT_IN_ROOM, 403),
          Map.entry(ErrorCode.E_ROOM_NOT_FOUND, 404),
          Map.entry(ErrorCode.E_NO_SUCH_USER, 404),
          Map.entry(ErrorCode.E_NOT_FOUND, 404),
          Map.entry(ErrorCode.E_NICK_TAKEN, 409),
          Map.entry(ErrorCode.E_ROOM_EXISTS, 409),
          Map.entry(ErrorCode.E_RATE_LIMITED, 429),
          Map.entry(ErrorCode.E_INTERNAL, 500),
          Map.entry(ErrorCode.E_SERVER_FULL, 503),
          Map.entry(ErrorCode.E_SLOW_CONSUMER, 503),
          Map.entry(ErrorCode.E_IDLE_TIMEOUT, 503));

  @Test
  @DisplayName("the table covers every error code (a new code must be added here and to 05-api)")
  void tableIsComplete() {
    assertThat(SPEC.keySet()).isEqualTo(EnumSet.allOf(ErrorCode.class));
  }

  @ParameterizedTest
  @EnumSource(ErrorCode.class)
  @DisplayName("05-api §1: each code maps to its HTTP status")
  void mapsToSpecifiedStatus(ErrorCode code) {
    assertThat(ErrorStatus.of(code).value()).isEqualTo(SPEC.get(code));
  }

  @ParameterizedTest
  @CsvSource({
    "400, E_BAD_ARGS",
    "401, E_UNAUTHORIZED",
    "403, E_FORBIDDEN",
    "404, E_NOT_FOUND",
    "405, E_BAD_ARGS",
    "406, E_BAD_ARGS",
    "413, E_BAD_ARGS",
    "415, E_BAD_ARGS",
    "429, E_RATE_LIMITED",
    "500, E_INTERNAL",
    "503, E_INTERNAL"
  })
  @DisplayName("framework errors get a code derived from their status")
  void codeForFrameworkErrors(int status, ErrorCode expected) {
    assertThat(ApiExceptionHandler.codeFor(HttpStatusCode.valueOf(status))).isEqualTo(expected);
  }

  @Test
  void problemCarriesCodeTypeAndTitle() {
    var problem =
        ApiExceptionHandler.problem(ErrorCode.E_ROOM_EXISTS, "Room 'java' already exists");
    assertThat(problem.getStatus()).isEqualTo(HttpStatus.CONFLICT.value());
    assertThat(problem.getTitle()).isEqualTo("Conflict");
    assertThat(problem.getType()).hasToString("urn:baatcheet:error:E_ROOM_EXISTS");
    assertThat(problem.getProperties()).containsEntry("code", "E_ROOM_EXISTS");
  }
}
