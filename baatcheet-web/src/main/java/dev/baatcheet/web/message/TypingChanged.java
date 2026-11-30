package dev.baatcheet.web.message;

import java.time.Instant;

/**
 * Domain event (T3.01, FR-301): {@code username} started or stopped typing in room {@code slug}.
 * Never stored; the real-time layer delivers it to the room's typing topic at once.
 */
public record TypingChanged(String slug, String username, boolean typing, Instant at) {}
