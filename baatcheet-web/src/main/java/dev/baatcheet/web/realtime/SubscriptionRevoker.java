package dev.baatcheet.web.realtime;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.user.SimpSession;
import org.springframework.messaging.simp.user.SimpSubscription;
import org.springframework.messaging.simp.user.SimpUser;
import org.springframework.messaging.simp.user.SimpUserRegistry;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.stereotype.Component;

/**
 * Ends a user's room subscriptions when the membership ends (06-security §3.4).
 *
 * <p>{@link SubscriptionGuard} checks membership only when a client subscribes. Without this, a
 * user who leaves — or is removed by the owner of a private room — would keep receiving the room's
 * events until reconnecting. For each of the user's sessions on this instance, every subscription
 * to {@code /topic/rooms/{slug}[/typing]} is removed from the broker with a server-side {@code
 * UNSUBSCRIBE}. The {@code member.left} event is sent first, so the client still learns why.
 */
@Component
public class SubscriptionRevoker {

  private static final Logger log = LoggerFactory.getLogger(SubscriptionRevoker.class);

  private final ObjectProvider<SimpUserRegistry> registry;
  private final ObjectProvider<MessageChannel> brokerChannel; // lazy: built after the channels

  public SubscriptionRevoker(
      ObjectProvider<SimpUserRegistry> registry,
      @Qualifier("brokerChannel") ObjectProvider<MessageChannel> brokerChannel) {
    this.registry = registry;
    this.brokerChannel = brokerChannel;
  }

  /** Removes {@code username}'s subscriptions to room {@code slug} on this instance. */
  public void revoke(String username, String slug) {
    SimpUser user = registry.getObject().getUser(username);
    if (user == null) {
      return;
    }
    int removed = 0;
    for (SimpSession session : user.getSessions()) {
      for (SimpSubscription subscription : session.getSubscriptions()) {
        boolean sameRoom =
            StompDestinations.roomOf(subscription.getDestination())
                .filter(slug::equals)
                .isPresent();
        if (sameRoom) {
          unsubscribe(session.getId(), subscription);
          removed++;
        }
      }
    }
    if (removed > 0) {
      log.info("Revoked {} subscription(s) of user {} to room {}", removed, username, slug);
    }
  }

  private void unsubscribe(String sessionId, SimpSubscription subscription) {
    SimpMessageHeaderAccessor headers =
        SimpMessageHeaderAccessor.create(SimpMessageType.UNSUBSCRIBE);
    headers.setSessionId(sessionId);
    headers.setSubscriptionId(subscription.getId());
    headers.setDestination(subscription.getDestination());
    brokerChannel
        .getObject()
        .send(MessageBuilder.createMessage(new byte[0], headers.getMessageHeaders()));
  }
}
