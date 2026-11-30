package dev.baatcheet.web.room;

/**
 * A room as seen by the caller (05-api §2.2). {@code joined}/{@code role} describe the caller's
 * membership; {@code role} is null when not a member. {@code unreadCount} stays 0 until FR-303.
 * {@code peer} is the other person of a DM (null for rooms).
 */
public record RoomDto(
    String slug,
    String name,
    String description,
    String type,
    long memberCount,
    boolean joined,
    String role,
    long unreadCount,
    PeerDto peer) {}
