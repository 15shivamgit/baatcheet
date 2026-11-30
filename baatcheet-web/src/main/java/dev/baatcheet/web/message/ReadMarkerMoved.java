package dev.baatcheet.web.message;

import java.time.Instant;

/**
 * Domain event (T3.03, FR-303): {@code username}'s read marker in room {@code slug} moved forward
 * to {@code lastReadMessageId}; the user's open sessions update their unread badge.
 */
public record ReadMarkerMoved(String username, String slug, long lastReadMessageId, Instant at) {}
