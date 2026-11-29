package dev.baatcheet.web.auth;

import jakarta.validation.constraints.NotBlank;

/** {@code POST /api/v1/auth/login} body (FR-202). */
public record LoginRequest(@NotBlank String username, @NotBlank String password) {

  @Override
  public String toString() {
    return "LoginRequest[username=" + username + ", password=****]";
  }
}
