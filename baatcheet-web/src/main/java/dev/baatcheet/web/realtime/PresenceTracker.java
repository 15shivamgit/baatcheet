package dev.baatcheet.web.realtime;

import dev.baatcheet.web.common.CurrentUser;
import dev.baatcheet.web.presence.PresenceService;
import org.springframework.context.event.EventListener;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.messaging.SessionConnectedEvent;
import org.springframework.web.socket.messaging.SessionDisconnectEvent;

/**
 * Feeds STOMP session lifecycle into {@link PresenceService} (T3.02). It lives in {@code realtime}
 * because the events are Spring messaging types; the presence rules themselves know nothing about
 * STOMP. Sessions without an authenticated user (a refused {@code CONNECT}) are ignored.
 */
@Component
public class PresenceTracker {

  private final PresenceService presence;

  public PresenceTracker(PresenceService presence) {
    this.presence = presence;
  }

  /** After {@code CONNECTED} was sent: the session is authenticated and live. */
  @EventListener
  public void connected(SessionConnectedEvent event) {
    String sessionId = SimpMessageHeaderAccessor.getSessionId(event.getMessage().getHeaders());
    if (event.getUser() instanceof JwtAuthenticationToken token && sessionId != null) {
      presence.connected(CurrentUser.id(token.getToken()), token.getName(), sessionId);
    }
  }

  /** The WebSocket closed (DISCONNECT frame, browser closed, network lost, heart-beat timeout). */
  @EventListener
  public void disconnected(SessionDisconnectEvent event) {
    if (event.getUser() instanceof JwtAuthenticationToken token) {
      presence.disconnected(
          CurrentUser.id(token.getToken()), token.getName(), event.getSessionId());
    }
  }
}
