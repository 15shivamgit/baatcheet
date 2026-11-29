package dev.baatcheet.web.room;

/**
 * Room types a user may create (FR-204). {@code DIRECT} rooms are created only by the DM endpoints
 * (ADR-010), so it is not representable here and Jackson rejects it with 400.
 */
public enum RoomVisibility {
  PUBLIC,
  PRIVATE
}
