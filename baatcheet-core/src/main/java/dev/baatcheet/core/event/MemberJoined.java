package dev.baatcheet.core.event;

import dev.baatcheet.core.domain.Nickname;
import dev.baatcheet.core.domain.RoomName;
import java.util.Objects;

/** Someone joined a room; delivered to every member, including the joiner (FR-104). */
public record MemberJoined(RoomName room, Nickname who) implements ChatEvent {

  public MemberJoined {
    Objects.requireNonNull(room, "room");
    Objects.requireNonNull(who, "who");
  }
}
