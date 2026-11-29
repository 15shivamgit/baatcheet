package dev.baatcheet.web.message;

import dev.baatcheet.core.domain.MessageText;
import dev.baatcheet.core.domain.MessageType;
import dev.baatcheet.core.error.ChatException;
import dev.baatcheet.web.persistence.MessageWriter;
import dev.baatcheet.web.room.RoomRef;
import dev.baatcheet.web.room.RoomService;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Sending room messages (FR-207, FR-208, FR-210; 02-architecture §5.2):
 *
 * <ol>
 *   <li>the sender must be a member of the room;
 *   <li>the text is sanitized and validated by the same {@link MessageText} rule as Phase 1;
 *   <li>the message is stored with an idempotent insert;
 *   <li>a {@link MessageStored} event is published, delivered to subscribers only after commit.
 * </ol>
 *
 * A resend with a known {@code clientMsgId} returns the original ack and broadcasts nothing.
 */
@Service
public class MessageService {

  private final RoomService rooms;
  private final MessageWriter writer;
  private final ApplicationEventPublisher events;

  public MessageService(RoomService rooms, MessageWriter writer, ApplicationEventPublisher events) {
    this.rooms = rooms;
    this.writer = writer;
    this.events = events;
  }

  /**
   * Stores a message and schedules its broadcast.
   *
   * @throws ChatException {@code E_ROOM_NOT_FOUND}, {@code E_NOT_IN_ROOM}, {@code
   *     E_MESSAGE_INVALID}
   */
  @Transactional
  public MessageAck send(long userId, String username, String slug, SendMessage message) {
    RoomRef room = rooms.memberRoom(userId, slug);
    MessageText text = MessageText.of(message.content());
    MessageType type = MessageType.valueOf(message.type().name());
    MessageWriter.Stored stored =
        writer.insert(room.id(), userId, type, text.value(), message.clientMsgId());
    if (stored.created()) {
      events.publishEvent(
          new MessageStored(
              room.slug(), stored.id(), username, type, text.value(), stored.createdAt()));
    }
    return new MessageAck(message.clientMsgId(), stored.id(), room.slug(), stored.createdAt());
  }
}
