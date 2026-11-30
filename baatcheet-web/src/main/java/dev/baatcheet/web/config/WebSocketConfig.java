package dev.baatcheet.web.config;

import dev.baatcheet.web.realtime.StompAuthInterceptor;
import dev.baatcheet.web.realtime.StompDestinations;
import dev.baatcheet.web.realtime.StompErrorHandler;
import dev.baatcheet.web.realtime.SubscriptionGuard;
import dev.baatcheet.web.realtime.SubscriptionReceipts;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketTransportRegistration;

/**
 * T2.05 — STOMP over WebSocket (ADR-007, 04-protocol §3.1).
 *
 * <ul>
 *   <li>Endpoint {@code /ws}, native WebSocket (no SockJS), exact allowed origins.
 *   <li>Clients send to {@code /app/...}; the in-memory simple broker serves {@code /topic} and
 *       {@code /queue}; {@code /user/...} is rewritten per user.
 *   <li>Heart-beats every 10 s both ways; frames up to 64 KB; a client whose send buffer exceeds
 *       512 KB or that blocks a send for 10 s is disconnected — Spring's version of ADR-005's
 *       slow-consumer policy.
 *   <li>Frames from one client are processed in arrival order, and messages to one client keep
 *       their publish order (NFR-04).
 *   <li>Inbound frames pass {@link StompAuthInterceptor} (CONNECT) then {@link SubscriptionGuard}.
 * </ul>
 */
@Configuration
@EnableWebSocketMessageBroker
@EnableConfigurationProperties(CorsProperties.class)
public class WebSocketConfig implements WebSocketMessageBrokerConfigurer {

  private static final long HEARTBEAT_MILLIS = 10_000;
  private static final int MAX_FRAME_BYTES = 64 * 1024;
  private static final int SEND_BUFFER_BYTES = 512 * 1024;
  private static final int SEND_TIME_LIMIT_MILLIS = 10_000;

  private final CorsProperties cors;
  private final StompAuthInterceptor auth;
  private final SubscriptionGuard guard;
  private final SubscriptionReceipts receipts;

  public WebSocketConfig(
      CorsProperties cors,
      StompAuthInterceptor auth,
      SubscriptionGuard guard,
      SubscriptionReceipts receipts) {
    this.cors = cors;
    this.auth = auth;
    this.guard = guard;
    this.receipts = receipts;
  }

  @Override
  public void registerStompEndpoints(StompEndpointRegistry registry) {
    registry.addEndpoint("/ws").setAllowedOrigins(cors.allowedOrigins().toArray(String[]::new));
    registry.setErrorHandler(new StompErrorHandler());
    // Frames of one session are handled in arrival order, so one user's messages are stored and
    // broadcast in the order they were sent (NFR-04), as in Phase 1.
    registry.setPreserveReceiveOrder(true);
  }

  @Override
  public void configureMessageBroker(MessageBrokerRegistry registry) {
    registry.setApplicationDestinationPrefixes(StompDestinations.APP_PREFIX);
    registry
        .enableSimpleBroker(StompDestinations.TOPIC, StompDestinations.QUEUE)
        .setHeartbeatValue(new long[] {HEARTBEAT_MILLIS, HEARTBEAT_MILLIS})
        .setTaskScheduler(stompHeartbeatScheduler());
    registry.setUserDestinationPrefix(StompDestinations.USER_PREFIX);
    registry.setPreservePublishOrder(true);
  }

  @Override
  public void configureWebSocketTransport(WebSocketTransportRegistration registration) {
    registration
        .setMessageSizeLimit(MAX_FRAME_BYTES)
        .setSendBufferSizeLimit(SEND_BUFFER_BYTES)
        .setSendTimeLimit(SEND_TIME_LIMIT_MILLIS);
  }

  @Override
  public void configureClientInboundChannel(ChannelRegistration registration) {
    // Order matters: authenticate, authorize, then confirm registered subscriptions (T3.05).
    registration.interceptors(auth, guard, receipts);
  }

  @Bean
  ThreadPoolTaskScheduler stompHeartbeatScheduler() {
    ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
    scheduler.setPoolSize(1);
    scheduler.setThreadNamePrefix("stomp-heartbeat-");
    return scheduler;
  }
}
