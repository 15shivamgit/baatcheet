package dev.baatcheet.web.auth;

import dev.baatcheet.core.domain.Nickname;
import dev.baatcheet.core.domain.TextSanitizer;
import dev.baatcheet.core.error.ChatException;
import dev.baatcheet.core.error.ErrorCode;
import dev.baatcheet.web.persistence.UserEntity;
import dev.baatcheet.web.persistence.UserRepository;
import dev.baatcheet.web.user.UserDto;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

/**
 * Registration and login (FR-201, FR-202, docs/specs/06-security.md §3.1).
 *
 * <ul>
 *   <li>Usernames follow the same rules as Phase 1 nicknames ({@link Nickname}), unique
 *       case-insensitively.
 *   <li>Login failures always produce the same error, whether the user exists or not, and an
 *       unknown user still costs one password check (a dummy hash), so neither the message nor the
 *       response time reveals which usernames exist.
 *   <li>Hashing (BCrypt, deliberately slow) happens outside any database transaction, so a
 *       connection is not held while it runs.
 * </ul>
 */
@Service
public class AuthService {

  private static final Logger log = LoggerFactory.getLogger(AuthService.class);
  private static final int MAX_DISPLAY_NAME_CODE_POINTS = 40;
  private static final String INVALID_CREDENTIALS = "Invalid username or password";

  private final UserRepository users;
  private final PasswordEncoder passwordEncoder;
  private final TokenService tokens;
  private final Clock clock;
  private final String dummyHash;

  public AuthService(
      UserRepository users, PasswordEncoder passwordEncoder, TokenService tokens, Clock clock) {
    this.users = users;
    this.passwordEncoder = passwordEncoder;
    this.tokens = tokens;
    this.clock = clock;
    this.dummyHash = passwordEncoder.encode("timing-equaliser-for-unknown-users");
  }

  /**
   * Creates an account.
   *
   * @throws ChatException {@code E_NICK_INVALID}, {@code E_NICK_TAKEN}, {@code E_BAD_ARGS}
   */
  public UserDto register(RegisterRequest request) {
    Nickname username = new Nickname(request.username());
    if (request.password().equalsIgnoreCase(request.username())) {
      throw new ChatException(ErrorCode.E_BAD_ARGS, "Password must not be the username");
    }
    String displayName = cleanDisplayName(request.displayName());
    if (users.existsByUsernameKey(username.key())) {
      throw taken(username);
    }
    String hash = passwordEncoder.encode(request.password());
    try {
      UserEntity saved =
          users.saveAndFlush(new UserEntity(username.value(), displayName, hash, now()));
      log.info("Registered user {} (id {})", saved.getUsername(), saved.getId());
      return UserDto.of(saved);
    } catch (DataIntegrityViolationException concurrentRegistration) {
      throw taken(username); // someone registered the same name between the check and the insert
    }
  }

  /**
   * Checks credentials and issues an access token.
   *
   * @throws ChatException {@code E_UNAUTHORIZED} with the same message for every failure
   */
  public LoginResponse login(LoginRequest request) {
    Optional<UserEntity> user = findUser(request.username());
    // Always run exactly one password check, even for unknown users.
    String hash = user.map(UserEntity::getPasswordHash).orElse(dummyHash);
    boolean passwordMatches = passwordEncoder.matches(request.password(), hash);
    if (user.isEmpty() || !passwordMatches) {
      log.info("Failed login"); // no username: avoids log spam and user enumeration via logs
      throw new ChatException(ErrorCode.E_UNAUTHORIZED, INVALID_CREDENTIALS);
    }
    TokenService.Token token = tokens.issue(user.get());
    log.info("User {} logged in", user.get().getUsername());
    return new LoginResponse(
        token.value(), "Bearer", token.expiresInSeconds(), UserDto.of(user.get()));
  }

  /**
   * Millisecond precision, like every timestamp on the wire (02-architecture §7). Without this the
   * register response showed nanoseconds while later reads showed PostgreSQL's microseconds.
   */
  private Instant now() {
    return clock.instant().truncatedTo(ChronoUnit.MILLIS);
  }

  private Optional<UserEntity> findUser(String rawUsername) {
    try {
      return users.findByUsernameKey(new Nickname(rawUsername).key());
    } catch (ChatException invalidName) {
      return Optional.empty(); // cannot exist; still answered like a wrong password
    }
  }

  /** Sanitized and trimmed; blank means "use the username"; at most 40 code points. */
  private static String cleanDisplayName(String raw) {
    if (raw == null) {
      return null;
    }
    String clean = TextSanitizer.strip(raw).strip();
    if (clean.isEmpty()) {
      return null;
    }
    if (clean.codePointCount(0, clean.length()) > MAX_DISPLAY_NAME_CODE_POINTS) {
      throw new ChatException(
          ErrorCode.E_BAD_ARGS,
          "Display name must be at most " + MAX_DISPLAY_NAME_CODE_POINTS + " characters");
    }
    return clean;
  }

  private static ChatException taken(Nickname username) {
    return new ChatException(
        ErrorCode.E_NICK_TAKEN, "Username '%s' is already in use".formatted(username.value()));
  }
}
