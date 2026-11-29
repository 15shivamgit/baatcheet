package dev.baatcheet.web.common;

import dev.baatcheet.core.error.ChatException;
import dev.baatcheet.core.error.ErrorCode;
import java.net.URI;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/**
 * Turns errors into RFC 9457 Problem Details with the shared {@code code} field (05-api §1). The
 * same {@link ErrorCode}s are used by the TCP server and STOMP, rendered differently. T2.12 extends
 * this handler (STOMP errors, remaining cases).
 */
// Runs before Boot's generic Problem Details handler, which would answer without `code`.
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class ApiExceptionHandler {

  @ExceptionHandler(ChatException.class)
  ProblemDetail chatRuleBroken(ChatException e) {
    return problem(e.code(), e.getMessage());
  }

  /** Bean Validation on request bodies: one entry per invalid field, sorted by field name. */
  @ExceptionHandler(MethodArgumentNotValidException.class)
  ProblemDetail invalidRequest(MethodArgumentNotValidException e) {
    ProblemDetail problem = problem(ErrorCode.E_BAD_ARGS, "Request validation failed");
    List<Map<String, String>> errors =
        e.getBindingResult().getFieldErrors().stream()
            .sorted(Comparator.comparing(f -> f.getField()))
            .map(f ->
                Map.of("field", f.getField(), "message", String.valueOf(f.getDefaultMessage())))
            .toList();
    problem.setProperty("errors", errors);
    return problem;
  }

  /** A query or path parameter of the wrong type, e.g. {@code ?before=abc}. */
  @ExceptionHandler(MethodArgumentTypeMismatchException.class)
  ProblemDetail wrongParameterType(MethodArgumentTypeMismatchException e) {
    return problem(ErrorCode.E_BAD_ARGS, "Invalid value for parameter '" + e.getName() + "'");
  }

  @ExceptionHandler(HttpMessageNotReadableException.class)
  ProblemDetail unreadableBody(HttpMessageNotReadableException e) {
    return problem(ErrorCode.E_BAD_ARGS, "Malformed JSON request body");
  }

  /** A Problem Details body for an error code; {@code type} is a URN, never a foreign URL. */
  public static ProblemDetail problem(ErrorCode code, String detail) {
    HttpStatus status = ErrorStatus.of(code);
    ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
    problem.setType(URI.create("urn:baatcheet:error:" + code.code()));
    problem.setTitle(status.getReasonPhrase());
    problem.setProperty("code", code.code());
    return problem;
  }
}
