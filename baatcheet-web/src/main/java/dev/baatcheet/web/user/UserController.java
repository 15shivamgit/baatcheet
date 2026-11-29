package dev.baatcheet.web.user;

import dev.baatcheet.web.auth.TokenService;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Accounts (05-api §2.1). Requires a valid access token. */
@RestController
@RequestMapping("/api/v1/users")
class UserController {

  private final UserService users;

  UserController(UserService users) {
    this.users = users;
  }

  /** FR-203: the caller's own profile, identified by the token's {@code uid} claim. */
  @GetMapping("/me")
  UserDto me(@AuthenticationPrincipal Jwt token) {
    Number userId = token.getClaim(TokenService.USER_ID_CLAIM);
    return users.byId(userId.longValue());
  }

  @GetMapping("/{username}")
  UserDto byUsername(@PathVariable String username) {
    return users.byUsername(username);
  }
}
