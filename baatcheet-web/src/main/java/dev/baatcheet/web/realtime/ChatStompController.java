package dev.baatcheet.web.realtime;

import dev.baatcheet.core.error.ChatException;
import dev.baatcheet.core.error.ErrorCode;
import dev.baatcheet.web.common.CurrentUser;
import dev.baatcheet.web.message.MessageAck;
import dev.baatcheet.web.message.MessageService;
import dev.baatcheet.web.message.ReadMarkerService;
import dev.baatcheet.web.message.ReadRequest;
import dev.baatcheet.web.message.SendMessage;
import dev.baatcheet.web.message.TypingRequest;
import dev.baatcheet.web.message.TypingService;
import dev.baatcheet.web.ratelimit.RateLimits;
import jakarta.validation.Valid;
import java.security.Principal;
import org.springframework.messaging.handler.annotation.DestinationVariable;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.messaging.simp.annotation.SendToUser;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Controller;

/**
 * T2.08/T2.09 — STOMP entry point for room messages and DMs (04-protocol §3.2–3.3).
 *
 * <p>{@code SEND /app/rooms/{slug}/messages} → the sender's session receives a {@link MessageAck}
 * on {@code /user/queue/acks}; room members receive {@code message.created} on the room topic. A
 * refused message produces an {@link ErrorEvent} on {@code /user/queue/errors} carrying the
 * message's {@code clientMsgId}, so the client can mark exactly that message as failed. Replies go
 * to the sending session only, not to the user's other tabs. Errors are rendered by {@link
 * StompExceptionHandler}.
 */
@Controller
public class ChatStompController {

  private final MessageService messages;
  private final TypingService typing;
  private final ReadMarkerService markers;
  private final RateLimits limits;

  public ChatStompController(
      MessageService messages, TypingService typing, ReadMarkerService markers, RateLimits limits) {
    this.messages = messages;
    this.typing = typing;
    this.markers = markers;
    this.limits = limits;
  }

  @MessageMapping("/rooms/{slug}/messages")
  @SendToUser(destinations = "/queue/acks", broadcast = false)
  public MessageAck send(
      @DestinationVariable String slug, @Payload @Valid SendMessage message, Principal principal) {
    JwtAuthenticationToken token = (JwtAuthenticationToken) principal;
    try {
      return messages.send(CurrentUser.id(token.getToken()), token.getName(), slug, message);
    } catch (ChatException refused) {
      throw new RejectedMessage(refused, message.clientMsgId());
    }
  }

  /** T2.09: a DM to {@code username}; the conversation is opened on first use (ADR-010). */
  @MessageMapping("/dm/{username}/messages")
  @SendToUser(destinations = "/queue/acks", broadcast = false)
  public MessageAck sendDirect(
      @DestinationVariable String username,
      @Payload @Valid SendMessage message,
      Principal principal) {
    JwtAuthenticationToken token = (JwtAuthenticationToken) principal;
    try {
      return messages.sendDirect(
          CurrentUser.id(token.getToken()), token.getName(), username, message);
    } catch (ChatException refused) {
      throw new RejectedMessage(refused, message.clientMsgId());
    }
  }

  /**
   * T3.01: "I am (not) typing" for a room or DM; goes to {@code /topic/rooms/{slug}/typing}. Errors
   * (not a member) go to {@code /user/queue/errors}; throttled events are dropped silently.
   */
  @MessageMapping("/rooms/{slug}/typing")
  public void typing(
      @DestinationVariable String slug,
      @Payload @Valid TypingRequest request,
      Principal principal) {
    JwtAuthenticationToken token = (JwtAuthenticationToken) principal;
    typing.typing(CurrentUser.id(token.getToken()), token.getName(), slug, request.typing());
  }

  /**
   * T3.03: "I have read up to message N" over STOMP (the UI's normal way; REST has the same).
   * Throttled per user: extra updates are dropped, a newer one follows anyway.
   */
  @MessageMapping("/rooms/{slug}/read")
  public void read(
      @DestinationVariable String slug, @Payload @Valid ReadRequest request, Principal principal) {
    JwtAuthenticationToken token = (JwtAuthenticationToken) principal;
    long userId = CurrentUser.id(token.getToken());
    if (limits.tryRead(userId)) {
      markers.markRead(userId, token.getName(), slug, request.lastReadMessageId());
    }
  }

  /**
   * T2.12: a SEND to an {@code /app} destination nobody handles gets {@code E_NOT_FOUND} instead of
   * silence. The most specific pattern wins, so this only catches what nothing else matched.
   */
  @MessageMapping("/**")
  @SendToUser(destinations = StompDestinations.USER_ERRORS, broadcast = false)
  public ErrorEvent unknownDestination() {
    return new ErrorEvent(ErrorCode.E_NOT_FOUND.code(), "No such destination", null);
  }
}
