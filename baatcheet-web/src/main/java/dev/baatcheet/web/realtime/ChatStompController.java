package dev.baatcheet.web.realtime;

import dev.baatcheet.core.error.ChatException;
import dev.baatcheet.core.error.ErrorCode;
import dev.baatcheet.web.auth.CurrentUser;
import dev.baatcheet.web.message.MessageAck;
import dev.baatcheet.web.message.MessageService;
import dev.baatcheet.web.message.SendMessage;
import jakarta.validation.Valid;
import java.security.Principal;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.converter.MessageConversionException;
import org.springframework.messaging.handler.annotation.DestinationVariable;
import org.springframework.messaging.handler.annotation.MessageExceptionHandler;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.messaging.handler.annotation.support.MethodArgumentNotValidException;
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
 * to the sending session only, not to the user's other tabs.
 */
@Controller
public class ChatStompController {

  private static final Logger log = LoggerFactory.getLogger(ChatStompController.class);

  private final MessageService messages;

  public ChatStompController(MessageService messages) {
    this.messages = messages;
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

  @MessageExceptionHandler
  @SendToUser(destinations = StompDestinations.USER_ERRORS, broadcast = false)
  public ErrorEvent rejected(RejectedMessage e) {
    return new ErrorEvent(e.code.code(), e.getMessage(), e.clientMsgId.toString());
  }

  /** Missing or invalid fields; the {@code clientMsgId} is echoed if it was readable. */
  @MessageExceptionHandler
  @SendToUser(destinations = StompDestinations.USER_ERRORS, broadcast = false)
  public ErrorEvent invalid(MethodArgumentNotValidException e) {
    String clientMsgId = null;
    if (e.getBindingResult() != null
        && e.getBindingResult().getTarget() instanceof SendMessage m
        && m.clientMsgId() != null) {
      clientMsgId = m.clientMsgId().toString();
    }
    return new ErrorEvent(ErrorCode.E_BAD_ARGS.code(), "Invalid message", clientMsgId);
  }

  /** Not JSON, unknown {@code type} (e.g. {@code SYSTEM}), or a malformed {@code clientMsgId}. */
  @MessageExceptionHandler
  @SendToUser(destinations = StompDestinations.USER_ERRORS, broadcast = false)
  public ErrorEvent unreadable(MessageConversionException e) {
    log.debug("Unreadable STOMP payload", e);
    return new ErrorEvent(ErrorCode.E_BAD_ARGS.code(), "Malformed message payload", null);
  }

  /** A {@link ChatException} together with the {@code clientMsgId} of the refused message. */
  static final class RejectedMessage extends RuntimeException {
    @java.io.Serial private static final long serialVersionUID = 1L;
    private final ErrorCode code;
    private final UUID clientMsgId;

    RejectedMessage(ChatException cause, UUID clientMsgId) {
      super(cause.getMessage(), cause, false, false);
      this.code = cause.code();
      this.clientMsgId = clientMsgId;
    }
  }
}
