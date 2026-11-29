package dev.baatcheet.web.realtime;

import dev.baatcheet.core.error.ChatException;
import dev.baatcheet.core.error.ErrorCode;
import java.io.Serial;
import java.util.UUID;

/**
 * A {@link ChatException} together with the {@code clientMsgId} of the message that was refused, so
 * the {@link ErrorEvent} can name the message the client should mark as failed.
 */
final class RejectedMessage extends RuntimeException {

  @Serial private static final long serialVersionUID = 1L;

  private final ErrorCode code;
  private final UUID clientMsgId;

  RejectedMessage(ChatException cause, UUID clientMsgId) {
    super(cause.getMessage(), cause, false, false);
    this.code = cause.code();
    this.clientMsgId = clientMsgId;
  }

  ErrorCode code() {
    return code;
  }

  UUID clientMsgId() {
    return clientMsgId;
  }
}
