package dev.baatcheet.protocol.command;

import java.util.Objects;
import java.util.Optional;

/**
 * A parsed client line (docs/specs/04-protocol.md §1.2). Sealed, so the command handler can use an
 * exhaustive {@code switch}.
 *
 * <p>Commands only guarantee <em>shape</em> (the right number of arguments). Values such as
 * nicknames, room names and message text are validated and sanitized by the core, not here.
 * Optional arguments are modelled as {@code Optional} components. All implementations are immutable
 * records.
 */
public sealed interface Command {

  /** Plain text for the active room ({@code hello}) or an escaped {@code //text}. */
  record Say(String text) implements Command {
    public Say {
      Objects.requireNonNull(text, "text");
    }
  }

  /** {@code /nick <name>} */
  record Nick(String name) implements Command {
    public Nick {
      Objects.requireNonNull(name, "name");
    }
  }

  /** {@code /join <#room>} */
  record Join(String room) implements Command {
    public Join {
      Objects.requireNonNull(room, "room");
    }
  }

  /** {@code /leave [#room]}; empty means the active room. */
  record Leave(Optional<String> room) implements Command {
    public Leave {
      Objects.requireNonNull(room, "room");
    }
  }

  /** {@code /msg <nick> <text>} */
  record Msg(String to, String text) implements Command {
    public Msg {
      Objects.requireNonNull(to, "to");
      Objects.requireNonNull(text, "text");
    }
  }

  /** {@code /me <action>} */
  record Me(String action) implements Command {
    public Me {
      Objects.requireNonNull(action, "action");
    }
  }

  /** {@code /rooms} */
  record Rooms() implements Command {}

  /** {@code /who [#room]}; empty means the active room. */
  record Who(Optional<String> room) implements Command {
    public Who {
      Objects.requireNonNull(room, "room");
    }
  }

  /** {@code /help} */
  record Help() implements Command {}

  /** {@code /ping} */
  record Ping() implements Command {}

  /** {@code /stats} */
  record Stats() implements Command {}

  /** {@code /quit [reason]} */
  record Quit(Optional<String> reason) implements Command {
    public Quit {
      Objects.requireNonNull(reason, "reason");
    }
  }
}
