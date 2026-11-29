package dev.baatcheet.web.realtime;

import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;

/** Phase 2 {@link EventPublisher}: hands events to this instance's simple broker. */
@Component
public class StompEventPublisher implements EventPublisher {

  private final SimpMessagingTemplate messaging;

  public StompEventPublisher(SimpMessagingTemplate messaging) {
    this.messaging = messaging;
  }

  @Override
  public void toRoom(String slug, RealtimeEvent event) {
    messaging.convertAndSend(StompDestinations.roomTopic(slug), event);
  }
}
