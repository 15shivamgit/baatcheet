package dev.baatcheet.web.auth;

import dev.baatcheet.web.user.UserDto;
import jakarta.validation.Valid;
import java.net.URI;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Register and log in (05-api §2.1). Both endpoints are public. */
@RestController
@RequestMapping("/api/v1/auth")
class AuthController {

  private final AuthService auth;

  AuthController(AuthService auth) {
    this.auth = auth;
  }

  @PostMapping("/register")
  ResponseEntity<UserDto> register(@Valid @RequestBody RegisterRequest request) {
    UserDto user = auth.register(request);
    return ResponseEntity.created(URI.create("/api/v1/users/" + user.username())).body(user);
  }

  @PostMapping("/login")
  LoginResponse login(@Valid @RequestBody LoginRequest request) {
    return auth.login(request);
  }
}
