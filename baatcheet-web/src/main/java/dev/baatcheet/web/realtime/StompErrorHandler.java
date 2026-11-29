package dev.baatcheet.web.realtime;

import dev.baatcheet.core.error.ChatException;
import dev.baatcheet.core.error.ErrorCode;
import java.nio.charset.StandardCharsets;
import org.jspecify.annotations.Nullable;
import org.springframework.messaging.Message;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.web.socket.messaging.StompSubProtocolErrorHandler;

/**
 * Builds the STOMP {@code ERROR} frame sent before a connection is closed because a frame could not
 * be processed: the {@code message} header carries the shared error code, the body a short
 * explanation. (A bad token on {@code CONNECT} is answered by {@link StompAuthInterceptor}
 * directly; errors inside {@code @MessageMapping} methods by {@link StompExceptionHandler}, without
 * closing.)
 *
 * <ul>
 *   <li>a frame that could not even be decoded (Spring passes no client message): {@code
 *       E_BAD_ARGS} — the client sent garbage;
 *   <li>a {@link ChatException}: its code;
 *   <li>anything else: {@code E_INTERNAL} without internal details.
 * </ul>
 */
public class StompErrorHandler extends StompSubProtocolErrorHandler {

  @Override
  public Message<byte[]> handleClientMessageProcessingError(
      @Nullable Message<byte[]> clientMessage, Throwable ex) {
    ChatException rule = findChatException(ex);
    ErrorCode code;
    String detail;
    if (rule != null) {
      code = rule.code();
      detail = rule.getMessage();
    } else if (clientMessage == null) {
      code = ErrorCode.E_BAD_ARGS;
      detail = "Malformed STOMP frame";
    } else {
      code = ErrorCode.E_INTERNAL;
      detail = code.defaultMessage();
    }

    StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.ERROR);
    accessor.setMessage(code.code());
    accessor.setLeaveMutable(true);
    return MessageBuilder.createMessage(
        detail.getBytes(StandardCharsets.UTF_8), accessor.getMessageHeaders());
  }

  private static @Nullable ChatException findChatException(Throwable ex) {
    for (Throwable t = ex; t != null; t = t.getCause()) {
      if (t instanceof ChatException chat) {
        return chat;
      }
    }
    return null;
  }
}
