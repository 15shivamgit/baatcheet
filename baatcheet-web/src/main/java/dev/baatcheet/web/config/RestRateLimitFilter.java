package dev.baatcheet.web.config;

import dev.baatcheet.web.common.CurrentUser;
import dev.baatcheet.web.common.RateLimitedException;
import dev.baatcheet.web.ratelimit.RateLimits;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Optional;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * "Other REST per user: 60 / minute" (05-api §3). Runs in the security chain after authentication,
 * so it knows the user; anonymous requests (login and register have their own limits) pass. The
 * answer is a fixed {@code 429 E_RATE_LIMITED} Problem Details body with {@code Retry-After}.
 *
 * <p>Deliberately not a Spring bean: a {@code Filter} bean would also be registered with the
 * servlet container and run twice.
 */
class RestRateLimitFilter extends OncePerRequestFilter {

  private static final String BODY =
      """
      {"type":"urn:baatcheet:error:E_RATE_LIMITED","title":"Too Many Requests","status":429,\
      "detail":"Too many requests; slow down","code":"E_RATE_LIMITED"}\
      """;

  private final RateLimits limits;

  RestRateLimitFilter(RateLimits limits) {
    this.limits = limits;
  }

  @Override
  protected boolean shouldNotFilter(HttpServletRequest request) {
    return !request.getRequestURI().startsWith("/api/");
  }

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    if (SecurityContextHolder.getContext().getAuthentication()
        instanceof JwtAuthenticationToken jwt) {
      Optional<Duration> wait = limits.tryRest(CurrentUser.id(jwt.getToken()));
      if (wait.isPresent()) {
        RateLimitedException limited =
            new RateLimitedException("Too many requests; slow down", wait.get());
        response.setStatus(429);
        response.setHeader(HttpHeaders.RETRY_AFTER, Long.toString(limited.retryAfterSeconds()));
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(BODY);
        return;
      }
    }
    chain.doFilter(request, response);
  }
}
