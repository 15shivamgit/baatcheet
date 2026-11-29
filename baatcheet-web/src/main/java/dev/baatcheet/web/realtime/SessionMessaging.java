package dev.baatcheet.web.realtime;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.simp.user.SimpUser;
import org.springframework.messaging.simp.user.SimpUserRegistry;
import org.springframework.stereotype.Component;

/**
 * Sends to {@code /user/...} destinations <b>one session at a time</b>.
 *
 * <p>Why not {@code convertAndSendToUser(username, …)}? With ordered inbound handling ({@code
 * setPreserveReceiveOrder}, T2.08) Spring 7.1's {@code UserDestinationMessageHandler} re-sends the
 * <em>same</em> message object to each of the user's sessions through a per-session ordered
 * template, which needs mutable headers; after the first send they are immutable, so the second
 * session fails with "Expected mutable SimpMessageHeaderAccessor" and never gets the message (found
 * in T2.09 with a user in two browser tabs). A message carrying a session id resolves to exactly
 * one target, which works.
 */
@Component
public class SessionMessaging {

  private final ObjectProvider<SimpMessagingTemplate> messaging; // lazy: built after the channels
  private final ObjectProvider<SimpUserRegistry> registry;

  public SessionMessaging(
      ObjectProvider<SimpMessagingTemplate> messaging, ObjectProvider<SimpUserRegistry> registry) {
    this.messaging = messaging;
    this.registry = registry;
  }

  /** Sends to every connected session of {@code username} (e.g. all open tabs). */
  public void toAllSessions(String username, String destination, Object payload) {
    SimpUser user = registry.getObject().getUser(username);
    if (user == null) {
      return; // not connected to this instance
    }
    user.getSessions()
        .forEach(session -> toSession(username, session.getId(), destination, payload));
  }

  /** Sends to one session of {@code username} only. */
  public void toSession(String username, String sessionId, String destination, Object payload) {
    SimpMessageHeaderAccessor headers = SimpMessageHeaderAccessor.create(SimpMessageType.MESSAGE);
    headers.setSessionId(sessionId);
    headers.setLeaveMutable(true);
    messaging
        .getObject()
        .convertAndSendToUser(username, destination, payload, headers.getMessageHeaders());
  }
}
