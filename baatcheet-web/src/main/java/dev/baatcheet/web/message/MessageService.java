package dev.baatcheet.web.message;

import dev.baatcheet.core.domain.MessageText;
import dev.baatcheet.core.domain.MessageType;
import dev.baatcheet.core.error.ChatException;
import dev.baatcheet.core.error.ErrorCode;
import dev.baatcheet.web.dm.DmService;
import dev.baatcheet.web.persistence.MessageRepository;
import dev.baatcheet.web.persistence.MessageRow;
import dev.baatcheet.web.persistence.MessageWriter;
import dev.baatcheet.web.ratelimit.RateLimits;
import dev.baatcheet.web.room.RoomRef;
import dev.baatcheet.web.room.RoomService;
import java.util.List;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Limit;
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
 *
 * <p>History pages (T2.10) are members-only, like everything else in a room, and cost one query for
 * the page plus the membership check, whatever the number of senders.
 */
@Service
public class MessageService {

  static final int DEFAULT_PAGE_SIZE = 50;
  static final int MAX_PAGE_SIZE = 100;

  private final RoomService rooms;
  private final DmService dms;
  private final MessageWriter writer;
  private final MessageRepository history;
  private final RateLimits limits;
  private final ApplicationEventPublisher events;

  public MessageService(
      RoomService rooms,
      DmService dms,
      MessageWriter writer,
      MessageRepository history,
      RateLimits limits,
      ApplicationEventPublisher events) {
    this.rooms = rooms;
    this.dms = dms;
    this.writer = writer;
    this.history = history;
    this.limits = limits;
    this.events = events;
  }

  /**
   * T2.10: one page of a room's (or DM's) history; see {@link MessagePage}.
   *
   * @param before only messages with a smaller id, newest first (null: from the newest)
   * @param after only messages with a larger id, oldest first; not together with {@code before}
   * @param limit page size, 1-100
   * @throws ChatException {@code E_BAD_ARGS}, {@code E_ROOM_NOT_FOUND}, {@code E_NOT_IN_ROOM}
   */
  @Transactional(readOnly = true)
  public MessagePage history(long userId, String slug, Long before, Long after, int limit) {
    if (before != null && after != null) {
      throw new ChatException(ErrorCode.E_BAD_ARGS, "Use either before or after, not both");
    }
    if (limit < 1 || limit > MAX_PAGE_SIZE) {
      throw new ChatException(ErrorCode.E_BAD_ARGS, "limit must be between 1 and " + MAX_PAGE_SIZE);
    }
    if ((before != null && before < 1) || (after != null && after < 0)) {
      throw new ChatException(
          ErrorCode.E_BAD_ARGS, "Cursors are message ids (before >= 1, after >= 0)");
    }
    RoomRef room = rooms.memberRoom(userId, slug);
    // One extra row tells whether another page exists, so an exactly full last page ends with null.
    Limit probe = Limit.of(limit + 1);
    List<MessageRow> rows =
        after != null
            ? history.findPageAfter(room.id(), after, probe)
            : history.findPageBefore(room.id(), before != null ? before : Long.MAX_VALUE, probe);
    boolean more = rows.size() > limit;
    List<MessageDto> items =
        rows.stream().limit(limit).map(row -> toDto(room.slug(), row)).toList();
    return new MessagePage(items, more ? items.getLast().id() : null);
  }

  private static MessageDto toDto(String slug, MessageRow row) {
    boolean deleted = row.deletedAt() != null;
    return new MessageDto(
        row.id(),
        slug,
        row.sender(),
        row.type().name(),
        deleted ? null : row.content(),
        row.createdAt(),
        row.editedAt(),
        deleted);
  }

  /**
   * Stores a message for a room (or a DM addressed by its slug) and schedules its delivery.
   *
   * @throws ChatException {@code E_RATE_LIMITED} (5/s, burst 10, checked first), {@code
   *     E_ROOM_NOT_FOUND}, {@code E_NOT_IN_ROOM}, {@code E_MESSAGE_INVALID}
   */
  @Transactional
  public MessageAck send(long userId, String username, String slug, SendMessage message) {
    limits.checkChat(userId);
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
    limits.checkChat(userId);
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
