package dev.baatcheet.web.auth;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import dev.baatcheet.core.error.ChatException;
import dev.baatcheet.core.error.ErrorCode;
import dev.baatcheet.web.persistence.UserEntity;
import dev.baatcheet.web.persistence.UserRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;

/** T2.03 — login hardening that is hard to observe end to end (06-security §3.1). */
class AuthServiceTest {

  private static final String DUMMY = "{bcrypt}dummy";

  private final UserRepository users = mock(UserRepository.class);
  private final PasswordEncoder encoder = mock(PasswordEncoder.class);
  private final TokenService tokens = mock(TokenService.class);
  private final AuthService auth;

  AuthServiceTest() {
    when(encoder.encode(anyString())).thenReturn(DUMMY);
    auth =
        new AuthService(
            users,
            encoder,
            tokens,
            Clock.fixed(Instant.parse("2026-11-29T10:00:00Z"), ZoneOffset.UTC));
  }

  @Test
  @DisplayName("an unknown user still costs one password check against a dummy hash")
  void unknownUserStillChecksAPassword() {
    when(users.findByUsernameKey("ghost")).thenReturn(Optional.empty());

    assertThatThrownBy(() -> auth.login(new LoginRequest("ghost", "whatever123")))
        .isInstanceOf(ChatException.class)
        .hasMessage("Invalid username or password");

    verify(encoder).matches("whatever123", DUMMY);
  }

  @Test
  @DisplayName("an invalid username is answered exactly like a wrong password")
  void invalidUsernameLooksLikeWrongPassword() {
    assertThatThrownBy(() -> auth.login(new LoginRequest("!!", "whatever123")))
        .isInstanceOf(ChatException.class)
        .extracting(e -> ((ChatException) e).code())
        .isEqualTo(ErrorCode.E_UNAUTHORIZED);
    verify(encoder).matches("whatever123", DUMMY);
  }

  @Test
  void wrongPasswordIsUnauthorized() {
    UserEntity alice = new UserEntity("alice", null, "{bcrypt}real", Instant.EPOCH);
    when(users.findByUsernameKey("alice")).thenReturn(Optional.of(alice));
    when(encoder.matches(eq("nope-nope"), eq("{bcrypt}real"))).thenReturn(false);

    assertThatThrownBy(() -> auth.login(new LoginRequest("alice", "nope-nope")))
        .isInstanceOf(ChatException.class)
        .hasMessage("Invalid username or password");
  }
}
