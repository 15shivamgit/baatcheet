package dev.baatcheet.web.config;

import dev.baatcheet.web.realtime.RedisEventPublisher;
import dev.baatcheet.web.realtime.RedisEventSubscriber;
import java.util.concurrent.Executors;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.support.TaskExecutorAdapter;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

/**
 * T3.04: subscribes this instance to the Redis channel {@code baatcheet:events} (redis mode only).
 *
 * <p>The container would by default hand every message to a new task, so two events of one room
 * could be delivered out of order. A single-threaded executor keeps channel order (NFR-04); a
 * delivery only hands the event to the local broker, so one thread is plenty.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "baatcheet.events.mode", havingValue = "redis")
public class RedisFanoutConfig {

  @Bean
  RedisMessageListenerContainer fanoutListenerContainer(
      RedisConnectionFactory connections, RedisEventSubscriber subscriber) {
    RedisMessageListenerContainer container = new RedisMessageListenerContainer();
    container.setConnectionFactory(connections);
    container.setTaskExecutor(
        new TaskExecutorAdapter(
            Executors.newSingleThreadExecutor(
                Thread.ofPlatform().name("redis-fanout").daemon().factory())));
    container.addMessageListener(subscriber, new ChannelTopic(RedisEventPublisher.CHANNEL));
    return container;
  }
}
