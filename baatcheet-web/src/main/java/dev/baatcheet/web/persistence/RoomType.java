package dev.baatcheet.web.persistence;

/** Room visibility. A {@code DIRECT} room is a two-person conversation (ADR-010). */
public enum RoomType {
  PUBLIC,
  PRIVATE,
  DIRECT
}
