package dev.baatcheet.web.user;

import dev.baatcheet.core.domain.Nickname;
import dev.baatcheet.core.error.ChatException;
import dev.baatcheet.core.error.ErrorCode;
import dev.baatcheet.web.persistence.UserRepository;
import org.springframework.stereotype.Service;

/** Reads accounts and returns DTOs (entities stay inside the service layer). */
@Service
public class UserService {

  private final UserRepository users;

  public UserService(UserRepository users) {
    this.users = users;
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
        .map(UserDto::of)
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
        .map(UserDto::of)
        .orElseThrow(() -> new ChatException(ErrorCode.E_UNAUTHORIZED));
  }
}
