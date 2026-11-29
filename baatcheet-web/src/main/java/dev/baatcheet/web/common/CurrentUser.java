package dev.baatcheet.web.common;

import org.springframework.security.oauth2.jwt.Jwt;

/**
 * Reads the caller's identity from a validated access token. Lives in {@code common} because every
 * controller needs it; {@code auth} only issues tokens.
 */
public final class CurrentUser {

  /** JWT claim holding the numeric user id (06-security §3.2). */
  public static final String USER_ID_CLAIM = "uid";

  private CurrentUser() {}

  /** The user id from the {@code uid} claim (stable even if the username's case changes). */
  public static long id(Jwt token) {
    Number id = token.getClaim(USER_ID_CLAIM);
    return id.longValue();
  }
}
