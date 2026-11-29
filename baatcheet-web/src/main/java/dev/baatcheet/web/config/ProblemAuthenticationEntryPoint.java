package dev.baatcheet.web.config;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springframework.http.MediaType;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.server.resource.web.BearerTokenAuthenticationEntryPoint;
import org.springframework.security.web.AuthenticationEntryPoint;

/**
 * 401 responses in the API's error format (05-api §1): the standard {@code WWW-Authenticate: Bearer
 * …} header plus an RFC 9457 Problem Details body with {@code code: E_UNAUTHORIZED}. The body is
 * fixed text: nothing from the request is echoed back.
 */
final class ProblemAuthenticationEntryPoint implements AuthenticationEntryPoint {

  private static final String BODY =
      """
      {"type":"urn:baatcheet:error:E_UNAUTHORIZED","title":"Unauthorized","status":401,\
      "detail":"Authentication required: missing, invalid or expired token","code":"E_UNAUTHORIZED"}\
      """;

  private final BearerTokenAuthenticationEntryPoint bearer =
      new BearerTokenAuthenticationEntryPoint();

  @Override
  public void commence(
      HttpServletRequest request, HttpServletResponse response, AuthenticationException exception)
      throws IOException {
    bearer.commence(request, response, exception); // status 401 + WWW-Authenticate header
    response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
    response.setCharacterEncoding(StandardCharsets.UTF_8.name());
    response.getWriter().write(BODY);
  }
}
