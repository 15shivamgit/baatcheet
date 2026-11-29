package dev.baatcheet.web.common;

import dev.baatcheet.core.error.ErrorCode;
import org.springframework.http.HttpStatus;

/**
 * Maps the shared error codes to HTTP statuses (docs/specs/05-api.md §1, "Error code → HTTP
 * status").
 */
public final class ErrorStatus {

  private ErrorStatus() {}

  public static HttpStatus of(ErrorCode code) {
    return switch (code) {
      case E_BAD_ARGS,
          E_NICK_INVALID,
          E_ROOM_INVALID,
          E_MESSAGE_INVALID,
          E_LINE_TOO_LONG,
          E_UNKNOWN_COMMAND,
          E_NO_ACTIVE_ROOM,
          E_NOT_REGISTERED ->
          HttpStatus.BAD_REQUEST;
      case E_UNAUTHORIZED -> HttpStatus.UNAUTHORIZED;
      case E_FORBIDDEN, E_NOT_IN_ROOM -> HttpStatus.FORBIDDEN;
      case E_ROOM_NOT_FOUND, E_NO_SUCH_USER, E_NOT_FOUND -> HttpStatus.NOT_FOUND;
      case E_NICK_TAKEN, E_ROOM_EXISTS -> HttpStatus.CONFLICT;
      case E_RATE_LIMITED -> HttpStatus.TOO_MANY_REQUESTS;
      case E_SERVER_FULL, E_SLOW_CONSUMER, E_IDLE_TIMEOUT -> HttpStatus.SERVICE_UNAVAILABLE;
      case E_INTERNAL -> HttpStatus.INTERNAL_SERVER_ERROR;
    };
  }
}
