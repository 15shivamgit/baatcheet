package dev.baatcheet.web.message;

import dev.baatcheet.core.domain.MessageText;
import dev.baatcheet.core.domain.MessageType;
import dev.baatcheet.core.error.ChatException;
import dev.baatcheet.web.dm.DmService;
import dev.baatcheet.web.persistence.MessageWriter;
import dev.baatcheet.web.room.RoomRef;
import dev.baatcheet.web.room.RoomService;
import java.util.List;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Sending room messages and DMs (FR-207, FR-208, FR-209, FR-210; 02-architecture §5.2):
 *
 * <ol>
 *   <li>the sender must be a member of the room (a DM is opened on first use);
 *   <li>the text is sanitized and validated by the same {@link MessageText} rule as Phase 1;
 *   <li>the message is stored with an idempotent insert;
 *   <li>a {@link MessageStored} event is published, delivered only after commit — to the room
 *       topic, or for a DM to both participants' {@code /user/queue/dm}.
 * </ol>
 *
 * A resend with a known {@code clientMsgId} returns the original ack and broadcasts nothing.
 */
@Service
public class MessageService {

  private final RoomService rooms;
  private final DmService dms;
  private final MessageWriter writer;
  private final ApplicationEventPublisher events;

  public MessageService(
      RoomService rooms, DmService dms, MessageWriter writer, ApplicationEventPublisher events) {
    this.rooms = rooms;
    this.dms = dms;
    this.writer = writer;
    this.events = events;
  }

  /**
   * Stores a message for a room (or a DM addressed by its slug) and schedules its delivery.
   *
   * @throws ChatException {@code E_ROOM_NOT_FOUND}, {@code E_NOT_IN_ROOM}, {@code
   *     E_MESSAGE_INVALID}
   */
  @Transactional
  public MessageAck send(long userId, String username, String slug, SendMessage message) {
    return store(userId, username, rooms.memberRoom(userId, slug), message);
  }

  /**
   * T2.09: stores a DM to {@code peer}, opening the conversation if needed. Nothing is created if
   * the message is invalid (one transaction).
   *
   * @throws ChatException {@code E_NO_SUCH_USER}, {@code E_BAD_ARGS}, {@code E_MESSAGE_INVALID}
   */
  @Transactional
  public MessageAck sendDirect(long userId, String username, String peer, SendMessage message) {
    return store(userId, username, dms.open(userId, peer), message);
  }

  private MessageAck store(long userId, String username, RoomRef room, SendMessage message) {
    MessageText text = MessageText.of(message.content());
    MessageType type = MessageType.valueOf(message.type().name());
    MessageWriter.Stored stored =
        writer.insert(room.id(), userId, type, text.value(), message.clientMsgId());
    if (stored.created()) {
      List<String> recipients = room.direct() ? rooms.memberNames(room) : List.of();
      events.publishEvent(
          new MessageStored(
              room.slug(),
              stored.id(),
              username,
              type,
              text.value(),
              stored.createdAt(),
              recipients));
    }
    return new MessageAck(message.clientMsgId(), stored.id(), room.slug(), stored.createdAt());
  }
}
