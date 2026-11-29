package dev.baatcheet.web.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** T2.03 — the application must not start with a missing or weak JWT secret (06-security §3.2). */
class JwtPropertiesTest {

  private static final String GOOD = "0123456789abcdef0123456789abcdef"; // exactly 32 bytes

  @Test
  @DisplayName("missing or blank secret -> startup fails with a hint to BAATCHEET_JWT_SECRET")
  void missingSecret() {
    assertThatIllegalStateException()
        .isThrownBy(() -> new JwtProperties(null, "baatcheet", Duration.ofMinutes(60)))
        .withMessageContaining("BAATCHEET_JWT_SECRET");
    assertThatIllegalStateException()
        .isThrownBy(() -> new JwtProperties("   ", "baatcheet", Duration.ofMinutes(60)));
  }

  @Test
  @DisplayName("secrets shorter than 256 bits are rejected")
  void shortSecret() {
    assertThatIllegalStateException()
        .isThrownBy(() -> new JwtProperties(GOOD.substring(1), "baatcheet", Duration.ofMinutes(60)))
        .withMessageContaining("32 bytes");
    assertThat(new JwtProperties(GOOD, "baatcheet", Duration.ofMinutes(60)).key().getAlgorithm())
        .isEqualTo("HmacSHA256");
  }

  @Test
  void issuerAndTtlAreValidated() {
    assertThatIllegalStateException()
        .isThrownBy(() -> new JwtProperties(GOOD, " ", Duration.ofMinutes(60)));
    assertThatIllegalStateException()
        .isThrownBy(() -> new JwtProperties(GOOD, "baatcheet", Duration.ZERO));
  }

  @Test
  @DisplayName("toString never prints the secret")
  void toStringMasksTheSecret() {
    assertThat(new JwtProperties(GOOD, "baatcheet", Duration.ofMinutes(60)).toString())
        .doesNotContain(GOOD)
        .contains("****");
  }

  @Test
  void bcryptStrengthIsValidated() {
    assertThatIllegalStateException().isThrownBy(() -> new PasswordHashingProperties(3));
    assertThat(new PasswordHashingProperties(12).bcryptStrength()).isEqualTo(12);
  }
}
