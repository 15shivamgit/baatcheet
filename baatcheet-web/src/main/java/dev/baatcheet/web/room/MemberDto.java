package dev.baatcheet.web.room;

import java.time.Instant;

/**
 * A room member (05-api §2.2) with presence (T3.02): {@code online}, and {@code lastSeenAt} for
 * when they were last connected (null if never).
 */
public record MemberDto(
    String username,
    String displayName,
    String role,
    Instant joinedAt,
    boolean online,
    Instant lastSeenAt) {}
