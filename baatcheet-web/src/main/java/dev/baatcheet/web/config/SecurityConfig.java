package dev.baatcheet.web.config;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import dev.baatcheet.web.auth.JwtProperties;
import dev.baatcheet.web.auth.PasswordHashingProperties;
import dev.baatcheet.web.ratelimit.RateLimits;
import dev.baatcheet.web.ratelimit.RestRateLimitFilter;
import java.util.Map;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.DelegatingPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy;

/**
 * HTTP security (docs/specs/06-security.md §3, ADR-008).
 *
 * <ul>
 *   <li>Stateless: no HTTP session; every request carries {@code Authorization: Bearer <jwt>}.
 *   <li>CSRF protection is off: it defends cookie-based sessions, and this API uses no cookies.
 *   <li>Public: register, login, health probes and the static web UI (T2.11). Everything else needs
 *       a valid token.
 *   <li>Browser headers (06-security §3.5): a strict Content-Security-Policy (scripts, styles and
 *       connections only from this origin; no inline code), {@code nosniff}, no referrer, no
 *       framing.
 *   <li>Tokens: HS256, signed and verified with the same secret; issuer and expiry (60 s clock
 *       skew) are checked on every request.
 * </ul>
 */
@Configuration
@EnableConfigurationProperties({JwtProperties.class, PasswordHashingProperties.class})
public class SecurityConfig {

  /**
   * 06-security §3.5. {@code 'self'} in {@code connect-src} also covers same-origin {@code ws:} and
   * {@code wss:} (CSP Level 3). The UI has no inline scripts or styles.
   */
  static final String CONTENT_SECURITY_POLICY =
      "default-src 'self'; connect-src 'self'; img-src 'self' data:; style-src 'self'; "
          + "script-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'self'; "
          + "object-src 'none'";

  /** The web UI: plain files from {@code static/} (ADR-012). The API behind it needs a token. */
  private static final String[] STATIC_UI = {
    "/", "/index.html", "/app.html", "/favicon.svg", "/css/**", "/js/**", "/vendor/**"
  };

  @Bean
  SecurityFilterChain securityFilterChain(HttpSecurity http, RateLimits limits) throws Exception {
    ProblemAuthenticationEntryPoint unauthorized = new ProblemAuthenticationEntryPoint();
    http.csrf(csrf -> csrf.disable()) // bearer tokens, no cookies (06-security §3.5)
        .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .authorizeHttpRequests(auth ->
            auth.requestMatchers(HttpMethod.POST, "/api/v1/auth/register", "/api/v1/auth/login")
                .permitAll()
                .requestMatchers(HttpMethod.GET, STATIC_UI)
                .permitAll()
                .requestMatchers("/actuator/health", "/actuator/health/**")
                .permitAll()
                // WebSocket handshake: browsers cannot send headers here; the STOMP CONNECT
                // frame carries the token and StompAuthInterceptor checks it (06-security §3.3).
                .requestMatchers("/ws")
                .permitAll()
                .requestMatchers("/error")
                .permitAll()
                .anyRequest()
                .authenticated())
        .oauth2ResourceServer(
            jwt -> jwt.jwt(Customizer.withDefaults()).authenticationEntryPoint(unauthorized))
        .exceptionHandling(e -> e.authenticationEntryPoint(unauthorized))
        // After authentication and authorization: limits authenticated API calls per user (T2.13).
        .addFilterAfter(new RestRateLimitFilter(limits), AuthorizationFilter.class)
        .headers(headers ->
            headers
                .contentSecurityPolicy(csp -> csp.policyDirectives(CONTENT_SECURITY_POLICY))
                .referrerPolicy(referrer -> referrer.policy(ReferrerPolicy.NO_REFERRER))
                .frameOptions(frame -> frame.deny()));
    return http.build();
  }

  /**
   * BCrypt behind a DelegatingPasswordEncoder: hashes carry {@code {bcrypt}} for future upgrades.
   */
  @Bean
  PasswordEncoder passwordEncoder(PasswordHashingProperties hashing) {
    String id = "bcrypt";
    return new DelegatingPasswordEncoder(
        id, Map.of(id, new BCryptPasswordEncoder(hashing.bcryptStrength())));
  }

  @Bean
  JwtEncoder jwtEncoder(JwtProperties jwt) {
    return new NimbusJwtEncoder(new ImmutableSecret<>(jwt.key()));
  }

  @Bean
  JwtDecoder jwtDecoder(JwtProperties jwt) {
    NimbusJwtDecoder decoder =
        NimbusJwtDecoder.withSecretKey(jwt.key()).macAlgorithm(MacAlgorithm.HS256).build();
    decoder.setJwtValidator(JwtValidators.createDefaultWithIssuer(jwt.issuer()));
    return decoder;
  }
}
