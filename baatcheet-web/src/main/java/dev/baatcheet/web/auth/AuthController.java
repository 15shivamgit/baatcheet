package dev.baatcheet.web.auth;

import dev.baatcheet.web.ratelimit.RateLimits;
import dev.baatcheet.web.user.UserDto;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.net.URI;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Register and log in (05-api §2.1). Both endpoints are public and rate-limited (05-api §3): login
 * per client IP + username — every attempt counts, so password guessing stops after 5 a minute —
 * and registration per client IP.
 */
@RestController
@RequestMapping("/api/v1/auth")
class AuthController {

  private final AuthService auth;
  private final RateLimits limits;

  AuthController(AuthService auth, RateLimits limits) {
    this.auth = auth;
    this.limits = limits;
  }

  @PostMapping("/register")
  ResponseEntity<UserDto> register(
      @Valid @RequestBody RegisterRequest request, HttpServletRequest http) {
    limits.checkRegister(http.getRemoteAddr());
    UserDto user = auth.register(request);
    return ResponseEntity.created(URI.create("/api/v1/users/" + user.username())).body(user);
  }

  @PostMapping("/login")
  LoginResponse login(@Valid @RequestBody LoginRequest request, HttpServletRequest http) {
    limits.checkLogin(http.getRemoteAddr(), request.username());
    return auth.login(request);
  }
}
