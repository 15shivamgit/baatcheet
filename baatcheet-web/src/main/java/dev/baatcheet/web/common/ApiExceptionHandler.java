package dev.baatcheet.web.common;

import dev.baatcheet.core.error.ChatException;
import dev.baatcheet.core.error.ErrorCode;
import dev.baatcheet.web.ratelimit.RateLimitedException;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.TypeMismatchException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * Every REST error as RFC 9457 Problem Details with the shared {@code code} field (05-api §1,
 * T2.12). The same {@link ErrorCode}s are used by the TCP server and STOMP, rendered differently.
 *
 * <ul>
 *   <li>{@link ChatException}: the rule's code, status from {@link ErrorStatus}.
 *   <li>Spring MVC's own errors (unknown path, wrong method or media type, unreadable body, …) keep
 *       their HTTP status and get a code derived from it — this class extends {@link
 *       ResponseEntityExceptionHandler}, which also makes Boot's generic handler step back.
 *   <li>Anything unexpected: {@code 500 E_INTERNAL} with a fixed text; details only in the log.
 * </ul>
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {

  private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);
  private static final String INTERNAL_DETAIL = "Internal server error";

  @ExceptionHandler(ChatException.class)
  ProblemDetail chatRuleBroken(ChatException e) {
    return problem(e.code(), e.getMessage());
  }

  /** 429 with {@code Retry-After} in whole seconds (05-api §3). */
  @ExceptionHandler(RateLimitedException.class)
  ResponseEntity<ProblemDetail> rateLimited(RateLimitedException e) {
    return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
        .header(HttpHeaders.RETRY_AFTER, Long.toString(e.retryAfterSeconds()))
        .body(problem(e.code(), e.getMessage()));
  }

  /** A bug or an unavailable dependency: never echo the exception to the client. */
  @ExceptionHandler(Exception.class)
  ProblemDetail unexpected(Exception e, HttpServletRequest request) {
    log.error("Unexpected error on {} {}", request.getMethod(), request.getRequestURI(), e);
    return problem(ErrorCode.E_INTERNAL, INTERNAL_DETAIL);
  }

  /** Bean Validation on request bodies: one entry per invalid field, sorted by field name. */
  @Override
  protected ResponseEntity<Object> handleMethodArgumentNotValid(
      MethodArgumentNotValidException e,
      HttpHeaders headers,
      HttpStatusCode status,
      WebRequest request) {
    ProblemDetail problem = problem(ErrorCode.E_BAD_ARGS, "Request validation failed");
    List<Map<String, String>> errors =
        e.getBindingResult().getFieldErrors().stream()
            .sorted(Comparator.comparing(f -> f.getField()))
            .map(f ->
                Map.of("field", f.getField(), "message", String.valueOf(f.getDefaultMessage())))
            .toList();
    problem.setProperty("errors", errors);
    return handleExceptionInternal(e, problem, headers, status, request);
  }

  @Override
  protected ResponseEntity<Object> handleHttpMessageNotReadable(
      HttpMessageNotReadableException e,
      HttpHeaders headers,
      HttpStatusCode status,
      WebRequest request) {
    return handleExceptionInternal(
        e, problem(ErrorCode.E_BAD_ARGS, "Malformed JSON request body"), headers, status, request);
  }

  /** A query or path parameter of the wrong type, e.g. {@code ?before=abc}. */
  @Override
  protected ResponseEntity<Object> handleTypeMismatch(
      TypeMismatchException e, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
    String name =
        e instanceof MethodArgumentTypeMismatchException m ? m.getName() : e.getPropertyName();
    return handleExceptionInternal(
        e,
        problem(ErrorCode.E_BAD_ARGS, "Invalid value for parameter '" + name + "'"),
        headers,
        status,
        request);
  }

  /** Unknown path: 404 E_NOT_FOUND, without echoing the path. */
  @Override
  protected ResponseEntity<Object> handleNoResourceFoundException(
      NoResourceFoundException e, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
    return handleExceptionInternal(
        e, problem(ErrorCode.E_NOT_FOUND, "No such endpoint"), headers, status, request);
  }

  /** Last stop for every response built by the base class: make sure it carries our fields. */
  @Override
  protected ResponseEntity<Object> createResponseEntity(
      @Nullable Object body, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
    if (body instanceof ProblemDetail problem && !hasCode(problem)) {
      ErrorCode code = codeFor(status);
      HttpStatus resolved = HttpStatus.resolve(status.value());
      problem.setType(type(code));
      problem.setTitle(resolved != null ? resolved.getReasonPhrase() : null);
      problem.setProperty("code", code.code());
      if (status.is5xxServerError()) {
        problem.setDetail(INTERNAL_DETAIL);
      }
    }
    return super.createResponseEntity(body, headers, status, request);
  }

  /** A Problem Details body for an error code; {@code type} is a URN, never a foreign URL. */
  public static ProblemDetail problem(ErrorCode code, String detail) {
    HttpStatus status = ErrorStatus.of(code);
    ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
    problem.setType(type(code));
    problem.setTitle(status.getReasonPhrase());
    problem.setProperty("code", code.code());
    return problem;
  }

  /** The code for a framework error, by its status (405, 406, 415 … are argument errors). */
  static ErrorCode codeFor(HttpStatusCode status) {
    return switch (status.value()) {
      case 401 -> ErrorCode.E_UNAUTHORIZED;
      case 403 -> ErrorCode.E_FORBIDDEN;
      case 404 -> ErrorCode.E_NOT_FOUND;
      case 429 -> ErrorCode.E_RATE_LIMITED;
      default -> status.is5xxServerError() ? ErrorCode.E_INTERNAL : ErrorCode.E_BAD_ARGS;
    };
  }

  private static URI type(ErrorCode code) {
    return URI.create("urn:baatcheet:error:" + code.code());
  }

  private static boolean hasCode(ProblemDetail problem) {
    return problem.getProperties() != null && problem.getProperties().containsKey("code");
  }
}
