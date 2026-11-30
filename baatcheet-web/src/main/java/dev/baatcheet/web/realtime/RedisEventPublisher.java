package dev.baatcheet.web.realtime;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@link EventPublisher} for several instances (T3.04, ADR-011, 02-architecture §6.2): every event
 * is published as a {@link FanoutMessage} on the Redis channel {@code baatcheet:events}; every
 * instance — this one included — receives it in {@link RedisEventSubscriber} and delivers it to its
 * own clients. One path for all instances keeps the order the same everywhere.
 *
 * <p>Redis Pub/Sub is fire and forget: if Redis is down, the event is lost and logged. The data is
 * already in PostgreSQL, and clients fetch what they missed after reconnecting (gap fill).
 */
@Component
@Primary
@ConditionalOnProperty(name = "baatcheet.events.mode", havingValue = "redis")
public class RedisEventPublisher implements EventPublisher {

  public static final String CHANNEL = "baatcheet:events";

  private static final Logger log = LoggerFactory.getLogger(RedisEventPublisher.class);

  private final StringRedisTemplate redis;
  private final JsonMapper json;

  public RedisEventPublisher(StringRedisTemplate redis, JsonMapper json) {
    this.redis = redis;
    this.json = json;
  }

  @Override
  public void toRoom(String slug, RealtimeEvent event) {
    publish(new FanoutMessage(FanoutMessage.ROOM, slug, event));
  }

  @Override
  public void toRoomTyping(String slug, RealtimeEvent event) {
    publish(new FanoutMessage(FanoutMessage.TYPING, slug, event));
  }

  @Override
  public void toDirect(String username, RealtimeEvent event) {
    publish(new FanoutMessage(FanoutMessage.DIRECT, username, event));
  }

  @Override
  public void toNotifications(String username, RealtimeEvent event) {
    publish(new FanoutMessage(FanoutMessage.NOTIFICATION, username, event));
  }

  @Override
  public void toPresence(RealtimeEvent event) {
    publish(new FanoutMessage(FanoutMessage.PRESENCE, null, event));
  }

  @Override
  public void revokeRoomSubscriptions(String username, String slug) {
    publish(new FanoutMessage(FanoutMessage.REVOKE, username + "\n" + slug, null));
  }

  private void publish(FanoutMessage message) {
    try {
      redis.convertAndSend(CHANNEL, json.writeValueAsString(message));
    } catch (RuntimeException e) {
      log.error("Could not publish {} event to Redis: {}", message.kind(), e.toString());
    }
  }
}
