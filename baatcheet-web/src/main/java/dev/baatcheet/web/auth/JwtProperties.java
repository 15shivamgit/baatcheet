package dev.baatcheet.web.auth;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * JWT settings (docs/specs/06-security.md §3.2, ADR-008). Bound from {@code baatcheet.jwt.*}; the
 * secret normally comes from the environment variable {@code BAATCHEET_JWT_SECRET}.
 *
 * <p>Fails fast: the application does not start without a secret of at least 256 bits (32 bytes),
 * the minimum for HMAC-SHA256. {@link #toString()} never prints the secret.
 *
 * @param secret HMAC signing key material, at least 32 bytes in UTF-8
 * @param issuer value of the {@code iss} claim, checked on every request
 * @param ttl lifetime of access tokens
 */
@ConfigurationProperties("baatcheet.jwt")
public record JwtProperties(
    String secret, @DefaultValue("baatcheet") String issuer, @DefaultValue("60m") Duration ttl) {

  private static final int MIN_SECRET_BYTES = 32;

  public JwtProperties {
    if (secret == null || secret.isBlank()) {
      throw new IllegalStateException(
          "baatcheet.jwt.secret is not set (environment variable BAATCHEET_JWT_SECRET)");
    }
    if (secret.getBytes(StandardCharsets.UTF_8).length < MIN_SECRET_BYTES) {
      throw new IllegalStateException(
          "baatcheet.jwt.secret must be at least " + MIN_SECRET_BYTES + " bytes (256 bits)");
    }
    if (issuer == null || issuer.isBlank()) {
      throw new IllegalStateException("baatcheet.jwt.issuer must not be blank");
    }
    if (ttl == null || ttl.isNegative() || ttl.isZero()) {
      throw new IllegalStateException("baatcheet.jwt.ttl must be positive");
    }
  }

  /** The HMAC-SHA256 key. */
  public SecretKey key() {
    return new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
  }

  @Override
  public String toString() {
    return "JwtProperties[secret=****, issuer=" + issuer + ", ttl=" + ttl + "]";
  }
}
