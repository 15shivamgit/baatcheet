package dev.baatcheet.web.realtime;

import dev.baatcheet.core.error.ChatException;
import dev.baatcheet.core.error.ErrorCode;
import dev.baatcheet.web.message.SendMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.converter.MessageConversionException;
import org.springframework.messaging.handler.annotation.MessageExceptionHandler;
import org.springframework.messaging.handler.annotation.support.MethodArgumentNotValidException;
import org.springframework.messaging.simp.annotation.SendToUser;
import org.springframework.web.bind.annotation.ControllerAdvice;

/**
 * Errors of every {@code @MessageMapping} method, as {@link ErrorEvent}s on the sending session's
 * {@code /user/queue/errors} (04-protocol §3.3, T2.12). The connection always stays open. The STOMP
 * counterpart of {@link dev.baatcheet.web.common.ApiExceptionHandler}.
 *
 * <ul>
 *   <li>a refused message: its code and {@code clientMsgId};
 *   <li>a {@link ChatException} from elsewhere: its code;
 *   <li>missing or invalid fields, unreadable JSON: {@code E_BAD_ARGS};
 *   <li>anything unexpected: {@code E_INTERNAL} with a fixed text; details only in the log.
 * </ul>
 */
@ControllerAdvice
public class StompExceptionHandler {

  private static final Logger log = LoggerFactory.getLogger(StompExceptionHandler.class);

  @MessageExceptionHandler
  @SendToUser(destinations = StompDestinations.USER_ERRORS, broadcast = false)
  public ErrorEvent rejected(RejectedMessage e) {
    return new ErrorEvent(e.code().code(), e.getMessage(), e.clientMsgId().toString());
  }

  @MessageExceptionHandler
  @SendToUser(destinations = StompDestinations.USER_ERRORS, broadcast = false)
  public ErrorEvent chatRuleBroken(ChatException e) {
    return new ErrorEvent(e.code().code(), e.getMessage(), null);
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

  @MessageExceptionHandler
  @SendToUser(destinations = StompDestinations.USER_ERRORS, broadcast = false)
  public ErrorEvent unexpected(Exception e) {
    log.error("Unexpected error while handling a STOMP message", e);
    return new ErrorEvent(ErrorCode.E_INTERNAL.code(), "Internal server error", null);
  }
}
