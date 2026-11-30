package dev.baatcheet.web.realtime;

import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;

/** Phase 2 {@link EventPublisher}: hands events to this instance's simple broker. */
@Component
public class StompEventPublisher implements EventPublisher {

  private final SimpMessagingTemplate messaging;
  private final SessionMessaging sessions;

  public StompEventPublisher(SimpMessagingTemplate messaging, SessionMessaging sessions) {
    this.messaging = messaging;
    this.sessions = sessions;
  }

  @Override
  public void toRoom(String slug, RealtimeEvent event) {
    messaging.convertAndSend(StompDestinations.roomTopic(slug), event);
  }

  @Override
  public void toNotifications(String username, RealtimeEvent event) {
    sessions.toAllSessions(username, StompDestinations.USER_NOTIFICATIONS, event);
  }

  @Override
  public void toPresence(RealtimeEvent event) {
    messaging.convertAndSend(StompDestinations.PRESENCE, event);
  }

  @Override
  public void toRoomTyping(String slug, RealtimeEvent event) {
    messaging.convertAndSend(StompDestinations.roomTypingTopic(slug), event);
  }

  @Override
  public void toDirect(String username, RealtimeEvent event) {
    sessions.toAllSessions(username, StompDestinations.USER_DM, event);
  }
}
