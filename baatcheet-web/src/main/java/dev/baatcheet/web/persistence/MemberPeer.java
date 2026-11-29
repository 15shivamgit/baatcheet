package dev.baatcheet.web.persistence;

/** Another member of a room (the other side of a DM), loaded for many rooms in one query. */
public record MemberPeer(Long roomId, String username, String displayName) {}
