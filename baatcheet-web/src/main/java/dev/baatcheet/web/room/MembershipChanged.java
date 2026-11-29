package dev.baatcheet.web.room;

import java.time.Instant;

/**
 * Domain event: someone joined or left a room. Published by {@link RoomService} inside its
 * transaction; the real-time layer turns it into {@code member.joined} / {@code member.left} after
 * commit. Not stored: history holds conversation only (FR-209).
 *
 * @param slug room slug
 * @param username who joined or left
 * @param displayName their display name (username if none)
 * @param change what happened
 * @param at when
 */
public record MembershipChanged(
    String slug, String username, String displayName, Change change, Instant at) {

  /** {@code REMOVED}: an owner removed someone else. */
  public enum Change {
    JOINED,
    LEFT,
    REMOVED
  }
}
