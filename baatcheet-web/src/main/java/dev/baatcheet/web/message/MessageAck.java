package dev.baatcheet.web.message;

import java.time.Instant;
import java.util.UUID;

/**
 * Sent to the sender's {@code /user/queue/acks} once a message is stored (04-protocol §3.3). A
 * resend with the same {@code clientMsgId} gets the same {@code messageId} and {@code createdAt}.
 */
public record MessageAck(UUID clientMsgId, long messageId, String room, Instant createdAt) {}
