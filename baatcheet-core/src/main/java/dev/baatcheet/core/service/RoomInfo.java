package dev.baatcheet.core.service;

import dev.baatcheet.core.domain.RoomName;
import java.util.Objects;

/** A room and its member count, as listed by {@code /rooms} (FR-108). */
public record RoomInfo(RoomName room, int members) {

  public RoomInfo {
    Objects.requireNonNull(room, "room");
  }
}
