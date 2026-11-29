package dev.baatcheet.web.realtime;

import dev.baatcheet.core.error.ChatException;
import dev.baatcheet.core.error.ErrorCode;
import java.nio.charset.StandardCharsets;
import org.springframework.messaging.Message;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.web.socket.messaging.StompSubProtocolErrorHandler;

/**
 * Builds the STOMP {@code ERROR} frame sent before a connection is closed (e.g. a bad token on
 * {@code CONNECT}): the {@code message} header carries the shared error code ({@code
 * E_UNAUTHORIZED}), the body a short explanation. Unexpected exceptions become {@code E_INTERNAL}
 * without internal details.
 */
public class StompErrorHandler extends StompSubProtocolErrorHandler {

  @Override
  public Message<byte[]> handleClientMessageProcessingError(
      Message<byte[]> clientMessage, Throwable ex) {
    ChatException rule = findChatException(ex);
    ErrorCode code = rule != null ? rule.code() : ErrorCode.E_INTERNAL;
    String detail = rule != null ? rule.getMessage() : code.defaultMessage();

    StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.ERROR);
    accessor.setMessage(code.code());
    accessor.setLeaveMutable(true);
    return MessageBuilder.createMessage(
        detail.getBytes(StandardCharsets.UTF_8), accessor.getMessageHeaders());
  }

  private static ChatException findChatException(Throwable ex) {
    for (Throwable t = ex; t != null; t = t.getCause()) {
      if (t instanceof ChatException chat) {
        return chat;
      }
    }
    return null;
  }
}
