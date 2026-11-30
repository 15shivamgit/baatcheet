package dev.baatcheet.web.message;

import dev.baatcheet.core.error.ChatException;
import dev.baatcheet.web.common.Timestamps;
import dev.baatcheet.web.ratelimit.RateLimits;
import dev.baatcheet.web.room.RoomRef;
import dev.baatcheet.web.room.RoomService;
import java.time.Clock;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

/**
 * Typing indicators (T3.01, FR-301): members of a room — or the two people of a DM — tell the
 * others that they are typing. Nothing is stored. The server enforces the client rule "at most one
 * event per 2 s" per user and room (burst 3) and drops the rest silently: the indicator simply
 * expires on the clients after 5 s without a refresh.
 */
@Service
public class TypingService {

  private final RoomService rooms;
  private final RateLimits limits;
  private final ApplicationEventPublisher events;
  private final Clock clock;

  public TypingService(
      RoomService rooms, RateLimits limits, ApplicationEventPublisher events, Clock clock) {
    this.rooms = rooms;
    this.limits = limits;
    this.events = events;
    this.clock = clock;
  }

  /**
   * @return true if the event was forwarded, false if it was dropped by the throttle
   * @throws ChatException {@code E_ROOM_NOT_FOUND}, {@code E_NOT_IN_ROOM}
   */
  public boolean typing(long userId, String username, String slug, boolean typing) {
    RoomRef room = rooms.memberRoom(userId, slug);
    if (!limits.tryTyping(userId, room.slug())) {
      return false;
    }
    events.publishEvent(new TypingChanged(room.slug(), username, typing, Timestamps.now(clock)));
    return true;
  }
}
