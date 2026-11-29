package dev.baatcheet.web.user;

import dev.baatcheet.web.persistence.UserEntity;
import java.time.Instant;

/**
 * Public view of an account (05-api §2.1). Never contains the password hash; entities never leave
 * the service layer (06-security §3.6). {@code online}/{@code lastSeenAt} arrive in Phase 3.
 */
public record UserDto(String username, String displayName, Instant createdAt) {

  public static UserDto of(UserEntity user) {
    String display = user.getDisplayName() != null ? user.getDisplayName() : user.getUsername();
    return new UserDto(user.getUsername(), display, user.getCreatedAt());
  }
}
