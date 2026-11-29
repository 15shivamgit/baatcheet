package dev.baatcheet.web.realtime;

import dev.baatcheet.core.error.ErrorCode;
import dev.baatcheet.web.auth.CurrentUser;
import dev.baatcheet.web.room.RoomService;
import java.security.Principal;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

/**
 * T2.07 — authorizes every {@code SUBSCRIBE} and {@code SEND} (06-security §3.4, deny by default):
 *
 * <ul>
 *   <li>{@code SUBSCRIBE /topic/rooms/{slug}[/typing]}: only members of that room;
 *   <li>{@code SUBSCRIBE /topic/presence} and the caller's own {@code /user/queue/...}: allowed;
 *   <li>{@code SEND}: only to {@code /app/...} — clients never publish to topics or queues;
 *   <li>everything else: refused.
 * </ul>
 *
 * A refused frame is dropped (the subscription never exists) and the client receives an {@code
 * E_FORBIDDEN} {@link ErrorEvent} on {@code /user/queue/errors}; the connection stays open.
 * Services re-check permissions too (defence in depth).
 */
@Component
public class SubscriptionGuard implements ChannelInterceptor {

  private static final Logger log = LoggerFactory.getLogger(SubscriptionGuard.class);

  private final RoomService rooms;
  private final ObjectProvider<SimpMessagingTemplate> messaging; // lazy: built after the channels

  public SubscriptionGuard(RoomService rooms, ObjectProvider<SimpMessagingTemplate> messaging) {
    this.rooms = rooms;
    this.messaging = messaging;
  }

  @Override
  public Message<?> preSend(Message<?> message, MessageChannel channel) {
    StompHeaderAccessor accessor =
        MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
    if (accessor == null || accessor.getCommand() == null) {
      return message;
    }
    StompCommand command = accessor.getCommand();
    if (command != StompCommand.SUBSCRIBE && command != StompCommand.SEND) {
      return message;
    }
    Principal user = accessor.getUser();
    String destination = Optional.ofNullable(accessor.getDestination()).orElse("");
    if (!(user instanceof JwtAuthenticationToken token)) {
      return refuse(null, destination, "Not authenticated");
    }
    boolean allowed =
        command == StompCommand.SEND
            ? destination.startsWith(StompDestinations.APP_PREFIX + "/")
            : maySubscribe(token, destination);
    return allowed ? message : refuse(token.getName(), destination, refusal(command, destination));
  }

  private boolean maySubscribe(JwtAuthenticationToken token, String destination) {
    if (destination.equals(StompDestinations.PRESENCE)
        || StompDestinations.isOwnQueue(destination)) {
      return true;
    }
    return StompDestinations.roomOf(destination)
        .map(slug -> rooms.isMember(CurrentUser.id(token.getToken()), slug))
        .orElse(false);
  }

  private Message<?> refuse(String username, String destination, String reason) {
    log.info("Refused STOMP frame for destination {}: {}", safe(destination), reason);
    if (username != null) {
      messaging
          .getObject()
          .convertAndSendToUser(
              username,
              StompDestinations.USER_ERRORS,
              new ErrorEvent(ErrorCode.E_FORBIDDEN.code(), reason, null));
    }
    return null; // drop the frame
  }

  private static String refusal(StompCommand command, String destination) {
    return command == StompCommand.SEND
        ? "Clients may only send to /app destinations"
        : "Not allowed to subscribe to " + safe(destination);
  }

  /** Destinations are client input: echo only harmless characters, and not too many. */
  private static String safe(String destination) {
    String cleaned = destination.replaceAll("[^A-Za-z0-9/_.-]", "?");
    return cleaned.length() > 100 ? cleaned.substring(0, 100) + "…" : cleaned;
  }
}
