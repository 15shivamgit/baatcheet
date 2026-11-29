package dev.baatcheet.web.message;

import jakarta.validation.constraints.NotNull;
import java.util.UUID;

/**
 * Body of {@code SEND /app/rooms/{slug}/messages} (04-protocol §3.3).
 *
 * @param clientMsgId chosen by the client; resending the same id never creates a duplicate
 * @param content message text, 1-2000 characters after sanitizing
 * @param type {@code TEXT} or {@code ACTION}
 */
public record SendMessage(
    @NotNull UUID clientMsgId, @NotNull String content, @NotNull ClientMessageType type) {}
