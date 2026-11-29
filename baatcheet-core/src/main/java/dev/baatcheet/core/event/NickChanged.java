package dev.baatcheet.core.event;

import dev.baatcheet.core.domain.Nickname;
import java.util.Objects;

/** A user changed nickname; delivered to everyone sharing a room with them (FR-115). */
public record NickChanged(Nickname oldNick, Nickname newNick) implements ChatEvent {

  public NickChanged {
    Objects.requireNonNull(oldNick, "oldNick");
    Objects.requireNonNull(newNick, "newNick");
  }
}
