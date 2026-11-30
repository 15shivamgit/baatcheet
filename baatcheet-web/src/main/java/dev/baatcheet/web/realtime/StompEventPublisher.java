package dev.baatcheet.web.realtime;

import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;

/**
 * Delivery to <b>this instance's</b> STOMP clients. It is the {@link EventPublisher} in the local
 * mode (one instance, Phase 2); in the redis mode (T3.04) {@link RedisEventPublisher} takes over
 * and {@link RedisEventSubscriber} calls this class for every event that arrives from Redis — on
 * every instance, the sender's included.
 */
@Component
public class StompEventPublisher implements EventPublisher {

  private final SimpMessagingTemplate messaging;
  private final SessionMessaging sessions;
  private final SubscriptionRevoker revoker;

  public StompEventPublisher(
      SimpMessagingTemplate messaging, SessionMessaging sessions, SubscriptionRevoker revoker) {
    this.messaging = messaging;
    this.sessions = sessions;
    this.revoker = revoker;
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

  @Override
  public void revokeRoomSubscriptions(String username, String slug) {
    revoker.revoke(username, slug);
  }
}
