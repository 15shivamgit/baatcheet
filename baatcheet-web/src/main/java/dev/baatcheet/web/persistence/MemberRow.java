package dev.baatcheet.web.persistence;

import java.time.Instant;

/** A member with the user's public fields, loaded in one query (no N+1). */
public record MemberRow(
    Long userId,
    String username,
    String displayName,
    MemberRole role,
    Instant joinedAt,
    Instant lastSeenAt) {}
