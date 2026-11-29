package dev.baatcheet.web.message;

import dev.baatcheet.core.domain.MessageType;
import java.time.Instant;
import java.util.List;

/**
 * Domain event: a new message was stored. Published by {@link MessageService} inside its
 * transaction; the real-time layer delivers {@code message.created} after commit. Not published for
 * de-duplicated resends.
 *
 * @param directRecipients for a DM, the usernames of both participants (delivered to their {@code
 *     /user/queue/dm}); empty for a room message (delivered to the room topic)
 */
public record MessageStored(
    String slug,
    long id,
    String sender,
    MessageType type,
    String content,
    Instant createdAt,
    List<String> directRecipients) {

  public MessageStored {
    directRecipients = List.copyOf(directRecipients);
  }

  public boolean direct() {
    return !directRecipients.isEmpty();
  }
}
