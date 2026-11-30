package dev.baatcheet.web.user;

import dev.baatcheet.web.persistence.UserEntity;
import java.time.Instant;

/**
 * Public view of an account (05-api §2.1). Never contains the password hash; entities never leave
 * the service layer (06-security §3.6). {@code online} and {@code lastSeenAt} come from presence
 * (T3.02): online while the user has an open real-time connection; last seen when the last one
 * closed (null if never connected).
 */
public record UserDto(
    String username, String displayName, Instant createdAt, boolean online, Instant lastSeenAt) {

  public static UserDto of(UserEntity user, boolean online) {
    String display = user.getDisplayName() != null ? user.getDisplayName() : user.getUsername();
    return new UserDto(
        user.getUsername(), display, user.getCreatedAt(), online, user.getLastSeenAt());
  }

  /** For responses about the caller before any real-time connection (register, login). */
  public static UserDto of(UserEntity user) {
    return of(user, false);
  }
}
