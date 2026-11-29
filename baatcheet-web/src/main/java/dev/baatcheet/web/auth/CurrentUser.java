package dev.baatcheet.web.auth;

import org.springframework.security.oauth2.jwt.Jwt;

/** Reads the caller's identity from a validated access token. */
public final class CurrentUser {

  private CurrentUser() {}

  /** The user id from the {@code uid} claim (stable even if the username's case changes). */
  public static long id(Jwt token) {
    Number id = token.getClaim(TokenService.USER_ID_CLAIM);
    return id.longValue();
  }
}
