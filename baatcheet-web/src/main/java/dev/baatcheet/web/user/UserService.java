package dev.baatcheet.web.user;

import dev.baatcheet.core.domain.Nickname;
import dev.baatcheet.core.error.ChatException;
import dev.baatcheet.core.error.ErrorCode;
import dev.baatcheet.web.persistence.UserEntity;
import dev.baatcheet.web.persistence.UserRepository;
import dev.baatcheet.web.presence.PresenceService;
import org.springframework.stereotype.Service;

/** Reads accounts and returns DTOs (entities stay inside the service layer). */
@Service
public class UserService {

  private final UserRepository users;
  private final PresenceService presence;

  public UserService(UserRepository users, PresenceService presence) {
    this.users = users;
    this.presence = presence;
  }

  private UserDto dto(UserEntity user) {
    return UserDto.of(user, presence.isOnline(user.getId()));
  }

  /**
   * @throws ChatException {@code E_NO_SUCH_USER}
   */
  public UserDto byUsername(String rawUsername) {
    Nickname name;
    try {
      name = new Nickname(rawUsername);
    } catch (ChatException invalid) {
      throw new ChatException(ErrorCode.E_NO_SUCH_USER); // an invalid name cannot exist
    }
    return users
        .findByUsernameKey(name.key())
        .map(this::dto)
        .orElseThrow(() ->
            new ChatException(ErrorCode.E_NO_SUCH_USER, "No such user '" + name.value() + "'"));
  }

  /**
   * The account behind a valid token. A token for a deleted account is treated as invalid.
   *
   * @throws ChatException {@code E_UNAUTHORIZED}
   */
  public UserDto byId(long userId) {
    return users
        .findById(userId)
        .map(this::dto)
        .orElseThrow(() -> new ChatException(ErrorCode.E_UNAUTHORIZED));
  }
}
