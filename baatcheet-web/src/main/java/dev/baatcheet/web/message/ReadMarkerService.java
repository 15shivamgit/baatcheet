package dev.baatcheet.web.message;

import dev.baatcheet.core.error.ChatException;
import dev.baatcheet.core.error.ErrorCode;
import dev.baatcheet.web.common.Timestamps;
import dev.baatcheet.web.persistence.RoomWriter;
import dev.baatcheet.web.room.RoomRef;
import dev.baatcheet.web.room.RoomService;
import java.time.Clock;
import java.util.OptionalLong;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

/**
 * Read markers (T3.03, FR-303): "I have read up to message N" for a room or DM. The marker only
 * moves forward and must name a message of that room. When it moves, the user's sessions get {@code
 * read.updated}, so a badge cleared in one tab disappears in the others.
 */
@Service
public class ReadMarkerService {

  private final RoomService rooms;
  private final RoomWriter writer;
  private final ApplicationEventPublisher events;
  private final Clock clock;

  public ReadMarkerService(
      RoomService rooms, RoomWriter writer, ApplicationEventPublisher events, Clock clock) {
    this.rooms = rooms;
    this.writer = writer;
    this.events = events;
    this.clock = clock;
  }

  /**
   * @return the marker after the call (unchanged if {@code messageId} was older)
   * @throws ChatException {@code E_ROOM_NOT_FOUND}, {@code E_NOT_IN_ROOM}, {@code E_BAD_ARGS} (not
   *     a message of this room)
   */
  public long markRead(long userId, String username, String slug, long messageId) {
    RoomRef room = rooms.memberRoom(userId, slug);
    OptionalLong marker = writer.markRead(room.id(), userId, messageId);
    if (marker.isEmpty()) {
      throw new ChatException(ErrorCode.E_BAD_ARGS, "No such message in " + room.slug());
    }
    if (marker.getAsLong() == messageId) { // moved (or was already exactly there)
      events.publishEvent(
          new ReadMarkerMoved(username, room.slug(), messageId, Timestamps.now(clock)));
    }
    return marker.getAsLong();
  }
}
