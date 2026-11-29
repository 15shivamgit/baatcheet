package dev.baatcheet.web.auth;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Password hashing cost (docs/specs/06-security.md §3.1). BCrypt cost 12 in production; tests lower
 * it to keep the suite fast. Each +1 doubles the work.
 *
 * @param bcryptStrength BCrypt log2 rounds, 4 to 31
 */
@ConfigurationProperties("baatcheet.security")
public record PasswordHashingProperties(@DefaultValue("12") int bcryptStrength) {

  public PasswordHashingProperties {
    if (bcryptStrength < 4 || bcryptStrength > 31) {
      throw new IllegalStateException("baatcheet.security.bcrypt-strength must be 4-31");
    }
  }
}
