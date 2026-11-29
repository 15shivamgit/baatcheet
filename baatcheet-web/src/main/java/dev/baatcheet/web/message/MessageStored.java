package dev.baatcheet.web.message;

import dev.baatcheet.core.domain.MessageType;
import java.time.Instant;

/**
 * Domain event: a new message was stored. Published by {@link MessageService} inside its
 * transaction; the real-time layer broadcasts {@code message.created} after commit. Not published
 * for de-duplicated resends.
 */
public record MessageStored(
    String slug, long id, String sender, MessageType type, String content, Instant createdAt) {}
