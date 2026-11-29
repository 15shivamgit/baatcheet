package dev.baatcheet.web.auth;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * {@code POST /api/v1/auth/register} body (FR-201). The username is checked against the shared
 * nickname rules in the core; the password policy follows NIST SP 800-63B: 8–128 characters, no
 * composition rules (06-security §3.1).
 */
public record RegisterRequest(
    @NotBlank String username,
    @NotNull @Size(min = 8, max = 128) String password,
    String displayName) {

  @Override
  public String toString() {
    return "RegisterRequest[username=" + username + ", password=****]";
  }
}
