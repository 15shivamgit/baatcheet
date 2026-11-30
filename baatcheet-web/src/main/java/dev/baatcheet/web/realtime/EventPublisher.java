package dev.baatcheet.web.realtime;

/**
 * Port for delivering real-time events (ADR-006/ADR-011). Phase 2: {@link StompEventPublisher}
 * (this instance's STOMP broker). Phase 3 adds a Redis implementation that reaches the clients of
 * every instance. It lives in the web module because envelopes carry database ids.
 */
public interface EventPublisher {

  /** Sends an event to everyone subscribed to {@code /topic/rooms/{slug}}. */
  void toRoom(String slug, RealtimeEvent event);

  /** Sends a DM event to every session of {@code username}, on its {@code /user/queue/dm}. */
  void toDirect(String username, RealtimeEvent event);

  /** T3.01: sends a typing event to {@code /topic/rooms/{slug}/typing} (rooms and DMs). */
  void toRoomTyping(String slug, RealtimeEvent event);

  /**
   * T3.03: sends an event to every session of {@code username} on {@code
   * /user/queue/notifications}.
   */
  void toNotifications(String username, RealtimeEvent event);

  /** T3.02: sends a presence event to {@code /topic/presence} (every signed-in user). */
  void toPresence(RealtimeEvent event);
}
