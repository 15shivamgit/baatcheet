package dev.baatcheet.core.event;

import dev.baatcheet.core.domain.ChatMessage;
import java.util.Objects;

/** A message (text or action) was posted to a room; delivered to every member (FR-106, FR-111). */
public record MessagePosted(ChatMessage message) implements ChatEvent {

  public MessagePosted {
    Objects.requireNonNull(message, "message");
  }
}
