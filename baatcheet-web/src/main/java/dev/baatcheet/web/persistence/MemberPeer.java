package dev.baatcheet.web.persistence;

import java.time.Instant;

/** Another member of a room (the other side of a DM), loaded for many rooms in one query. */
public record MemberPeer(
    Long roomId, Long userId, String username, String displayName, Instant lastSeenAt) {}
