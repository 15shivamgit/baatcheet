package dev.baatcheet.web.message;

import java.time.Instant;

/**
 * A message in a history page (05-api §2.3). {@code sender} is null for system messages and deleted
 * accounts; {@code content} is null once a message is deleted (FR-305, Phase 3).
 */
public record MessageDto(
    long id,
    String room,
    String sender,
    String type,
    String content,
    Instant createdAt,
    Instant editedAt,
    boolean deleted) {}
