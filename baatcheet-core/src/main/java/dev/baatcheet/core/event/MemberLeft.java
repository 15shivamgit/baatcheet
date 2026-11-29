package dev.baatcheet.core.event;

import dev.baatcheet.core.domain.Nickname;
import dev.baatcheet.core.domain.RoomName;
import dev.baatcheet.core.domain.TextSanitizer;
import java.util.Objects;

/**
 * Someone left a room (FR-105, FR-113).
 *
 * <p>{@code reason} is one of the standard reasons (docs/specs/04-protocol.md §1.3) or the user's
 * own {@code /quit} text, so it is sanitized and trimmed here as a last line of defence; it must
 * not be blank.
 */
public record MemberLeft(RoomName room, Nickname who, String reason) implements ChatEvent {

  public static final String LEFT = "left";
  public static final String QUIT = "quit";
  public static final String CONNECTION_LOST = "connection-lost";
  public static final String IDLE_TIMEOUT = "idle-timeout";
  public static final String SLOW_CONSUMER = "slow-consumer";
  public static final String SHUTDOWN = "shutdown";

  public MemberLeft {
    Objects.requireNonNull(room, "room");
    Objects.requireNonNull(who, "who");
    reason = TextSanitizer.strip(Objects.requireNonNull(reason, "reason")).strip();
    if (reason.isEmpty()) {
      throw new IllegalArgumentException("reason must not be blank");
    }
  }
}
