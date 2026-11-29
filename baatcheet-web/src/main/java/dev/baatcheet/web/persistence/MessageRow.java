package dev.baatcheet.web.persistence;

import dev.baatcheet.core.domain.MessageType;
import java.time.Instant;

/**
 * A history row with the sender's username, loaded in the same query (no N+1). {@code sender} is
 * null for system messages and for deleted accounts.
 */
public record MessageRow(
    Long id,
    String sender,
    MessageType type,
    String content,
    Instant createdAt,
    Instant editedAt,
    Instant deletedAt) {}
