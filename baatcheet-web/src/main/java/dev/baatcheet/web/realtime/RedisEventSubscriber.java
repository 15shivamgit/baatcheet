package dev.baatcheet.web.realtime;

import java.nio.charset.StandardCharsets;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Receives every {@link FanoutMessage} from the Redis channel and delivers it to this instance's
 * clients through {@link StompEventPublisher} (T3.04). Instances with nobody subscribed simply
 * deliver to nobody. Messages are handled one at a time, in channel order (see {@code
 * RedisFanoutConfig}), so per-room ordering survives the trip.
 */
@Component
@ConditionalOnProperty(name = "baatcheet.events.mode", havingValue = "redis")
public class RedisEventSubscriber implements MessageListener {

  private static final Logger log = LoggerFactory.getLogger(RedisEventSubscriber.class);

  private final StompEventPublisher local;
  private final JsonMapper json;

  public RedisEventSubscriber(StompEventPublisher local, JsonMapper json) {
    this.local = local;
    this.json = json;
  }

  @Override
  public void onMessage(Message message, byte[] pattern) {
    FanoutMessage m;
    try {
      m =
          json.readValue(
              new String(message.getBody(), StandardCharsets.UTF_8), FanoutMessage.class);
    } catch (RuntimeException e) {
      log.warn("Ignoring unreadable message on {}: {}", RedisEventPublisher.CHANNEL, e.toString());
      return;
    }
    switch (m.kind()) {
      case FanoutMessage.ROOM -> local.toRoom(m.target(), m.event());
      case FanoutMessage.TYPING -> local.toRoomTyping(m.target(), m.event());
      case FanoutMessage.DIRECT -> local.toDirect(m.target(), m.event());
      case FanoutMessage.NOTIFICATION -> local.toNotifications(m.target(), m.event());
      case FanoutMessage.PRESENCE -> local.toPresence(m.event());
      case FanoutMessage.REVOKE -> {
        String[] parts = m.target().split("\n", 2);
        local.revokeRoomSubscriptions(parts[0], parts[1]);
      }
      default -> log.warn("Ignoring unknown fan-out kind '{}'", m.kind());
    }
  }
}
