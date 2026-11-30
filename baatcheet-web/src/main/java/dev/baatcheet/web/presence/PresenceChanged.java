package dev.baatcheet.web.presence;

import java.time.Instant;

/**
 * Domain event (T3.02, FR-302): a user came online (first open session) or went offline (last
 * session closed). {@code lastSeenAt} is set for offline only. {@code version} increases with every
 * transition of that user (T3.05); clients ignore events older than the newest they have seen.
 */
public record PresenceChanged(
    String username, boolean online, Instant lastSeenAt, Instant at, long version) {}
