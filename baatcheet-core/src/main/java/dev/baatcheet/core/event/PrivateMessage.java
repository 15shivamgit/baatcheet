package dev.baatcheet.core.event;

import dev.baatcheet.core.domain.MessageText;
import dev.baatcheet.core.domain.Nickname;
import java.time.Instant;
import java.util.Objects;

/** A private message; delivered to both sender and recipient (FR-110). */
public record PrivateMessage(Nickname from, Nickname to, MessageText text, Instant sentAt)
    implements ChatEvent {

  public PrivateMessage {
    Objects.requireNonNull(from, "from");
    Objects.requireNonNull(to, "to");
    Objects.requireNonNull(text, "text");
    Objects.requireNonNull(sentAt, "sentAt");
  }
}
