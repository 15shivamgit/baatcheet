package dev.baatcheet.web.room;

import java.time.Instant;

/** A room member (05-api §2.2). {@code online} arrives with presence in Phase 3. */
public record MemberDto(String username, String displayName, String role, Instant joinedAt) {}
