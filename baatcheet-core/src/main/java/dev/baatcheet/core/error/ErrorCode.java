package dev.baatcheet.core.error;

/**
 * Every error the system can report, shared by all transports (docs/specs/04-protocol.md §1.4).
 *
 * <p>The constant name is the wire code: TCP renders it as {@code ERR <code> <message>}, REST as
 * the {@code code} field of a Problem Details body, and STOMP as an {@code ErrorEvent}. Thread-safe
 * (immutable).
 */
public enum ErrorCode {
  E_NOT_REGISTERED("Use /nick <name> first"),
  E_NICK_INVALID("Nickname must be 3-20 characters: a letter, then letters, digits or '_'"),
  E_NICK_TAKEN("Nickname is already in use"),
  E_ROOM_INVALID(
      "Room name must be '#' followed by 2-30 characters: lowercase letters, digits or '-'"),
  E_ROOM_NOT_FOUND("Room does not exist"),
  E_ROOM_EXISTS("Room already exists"),
  E_NOT_IN_ROOM("You are not a member of that room"),
  E_NO_ACTIVE_ROOM("You are not in any room. Use /join <#room>"),
  E_NO_SUCH_USER("No such user"),
  E_MESSAGE_INVALID("Message must be 1-2000 characters"),
  E_LINE_TOO_LONG("Line too long"),
  E_UNKNOWN_COMMAND("Unknown command. Try /help"),
  E_BAD_ARGS("Wrong arguments. Try /help"),
  E_RATE_LIMITED("Slow down: you are sending messages too fast"),
  E_SLOW_CONSUMER("You are not reading messages fast enough; disconnecting"),
  E_IDLE_TIMEOUT("Idle for too long; disconnecting"),
  E_SERVER_FULL("Server is full; try again later"),
  E_FORBIDDEN("You are not allowed to do that"),
  E_NOT_FOUND("No such endpoint or resource"),
  E_UNAUTHORIZED("Authentication required"),
  E_INTERNAL("Internal server error");

  private final String defaultMessage;

  ErrorCode(String defaultMessage) {
    this.defaultMessage = defaultMessage;
  }

  /** The code as it appears on the wire, e.g. {@code E_NICK_TAKEN}. */
  public String code() {
    return name();
  }

  /** A human-readable message used when no more specific message is given. */
  public String defaultMessage() {
    return defaultMessage;
  }
}
