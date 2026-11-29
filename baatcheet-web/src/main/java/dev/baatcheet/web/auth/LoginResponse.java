package dev.baatcheet.web.auth;

import dev.baatcheet.web.user.UserDto;

/** Successful login (05-api §2.1). */
public record LoginResponse(String accessToken, String tokenType, long expiresIn, UserDto user) {

  @Override
  public String toString() {
    return "LoginResponse[accessToken=****, user=" + user + "]";
  }
}
