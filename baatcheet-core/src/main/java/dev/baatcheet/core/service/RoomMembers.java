package dev.baatcheet.core.service;

import dev.baatcheet.core.domain.Nickname;
import dev.baatcheet.core.domain.RoomName;
import java.util.List;
import java.util.Objects;

/** A room and its members, as listed by {@code /who} (FR-109). */
public record RoomMembers(RoomName room, List<Nickname> members) {

  public RoomMembers {
    Objects.requireNonNull(room, "room");
    members = List.copyOf(Objects.requireNonNull(members, "members"));
  }
}
