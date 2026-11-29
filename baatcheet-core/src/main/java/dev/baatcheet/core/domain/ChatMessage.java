package dev.baatcheet.core.domain;

import java.time.Instant;
import java.util.Objects;

/**
 * A message posted to a room. The sender always comes from the server-side session, never from
 * client input (docs/specs/06-security.md §2.2). Thread-safe (immutable).
 */
public record ChatMessage(
    RoomName room, Nickname sender, MessageType type, MessageText text, Instant sentAt) {

  /** All fields are required. */
  public ChatMessage {
    Objects.requireNonNull(room, "room");
    Objects.requireNonNull(sender, "sender");
    Objects.requireNonNull(type, "type");
    Objects.requireNonNull(text, "text");
    Objects.requireNonNull(sentAt, "sentAt");
  }
}
