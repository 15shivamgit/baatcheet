package dev.baatcheet.protocol;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * One line sent from the server to a client (docs/specs/04-protocol.md §1.3).
 *
 * <p>Every record validates its fields so that encoding is always unambiguous and reversible:
 *
 * <ul>
 *   <li><b>token</b> fields (room, nick, code …) are non-empty and contain no whitespace;
 *   <li><b>text</b> fields (the rest-of-line field) are non-empty and contain no CR or LF, so a
 *       field can never smuggle a second, forged line onto the wire;
 *   <li>timestamps are truncated to milliseconds, the precision of the wire format.
 * </ul>
 *
 * Values are not checked against chat rules (nickname syntax etc.); that is the core's job. All
 * implementations are immutable records.
 */
public sealed interface ServerLine {

  /** {@code WELCOME <server> <protocolVersion>}: first line after connecting (FR-101). */
  record Welcome(String server, int version) implements ServerLine {
    public Welcome {
      LineFields.token("server", server);
      if (version < 1) {
        throw new IllegalArgumentException("version must be >= 1");
      }
    }
  }

  /** {@code OK <COMMAND> [detail]}: a command succeeded with no more natural response. */
  record Ok(String command, Optional<String> detail) implements ServerLine {
    public Ok {
      LineFields.token("command", command);
      Objects.requireNonNull(detail, "detail").ifPresent(d -> LineFields.text("detail", d));
    }
  }

  /** {@code ERR <CODE> <message>}: a command failed. */
  record Err(String code, String message) implements ServerLine {
    public Err {
      LineFields.token("code", code);
      LineFields.text("message", message);
    }
  }

  /** {@code MSG <#room> <nick> <ts> <text>}: a room message. */
  record Msg(String room, String nick, Instant at, String text) implements ServerLine {
    public Msg {
      LineFields.token("room", room);
      LineFields.token("nick", nick);
      at = LineFields.millis(at);
      LineFields.text("text", text);
    }
  }

  /** {@code ACTION <#room> <nick> <ts> <text>}: a {@code /me} action. */
  record Action(String room, String nick, Instant at, String text) implements ServerLine {
    public Action {
      LineFields.token("room", room);
      LineFields.token("nick", nick);
      at = LineFields.millis(at);
      LineFields.text("text", text);
    }
  }

  /** {@code PM <from> <to> <ts> <text>}: a private message. */
  record Pm(String from, String to, Instant at, String text) implements ServerLine {
    public Pm {
      LineFields.token("from", from);
      LineFields.token("to", to);
      at = LineFields.millis(at);
      LineFields.text("text", text);
    }
  }

  /** {@code JOINED <#room> <nick>}: someone (possibly you) joined a room. */
  record Joined(String room, String nick) implements ServerLine {
    public Joined {
      LineFields.token("room", room);
      LineFields.token("nick", nick);
    }
  }

  /** {@code LEFT <#room> <nick> <reason>}: someone left a room. */
  record Left(String room, String nick, String reason) implements ServerLine {
    public Left {
      LineFields.token("room", room);
      LineFields.token("nick", nick);
      LineFields.text("reason", reason);
    }
  }

  /** {@code NICK <old> <new>}: a nickname change. */
  record NickChanged(String oldNick, String newNick) implements ServerLine {
    public NickChanged {
      LineFields.token("oldNick", oldNick);
      LineFields.token("newNick", newNick);
    }
  }

  /** {@code ROOMS [#room=count …]}: the room list. */
  record RoomsList(List<RoomCount> rooms) implements ServerLine {
    public RoomsList {
      rooms = List.copyOf(Objects.requireNonNull(rooms, "rooms"));
    }
  }

  /** One entry of {@link RoomsList}. Not a line by itself. */
  record RoomCount(String room, int members) {
    public RoomCount {
      LineFields.token("room", room);
      if (room.indexOf('=') >= 0) {
        throw new IllegalArgumentException("room must not contain '='");
      }
      if (members < 0) {
        throw new IllegalArgumentException("members must be >= 0");
      }
    }
  }

  /** {@code WHO <#room> [nick …]}: members of a room. */
  record WhoList(String room, List<String> members) implements ServerLine {
    public WhoList {
      LineFields.token("room", room);
      members = List.copyOf(Objects.requireNonNull(members, "members"));
      members.forEach(m -> LineFields.token("member", m));
    }
  }

  /** {@code PONG <ts>}: reply to {@code /ping}. */
  record Pong(Instant at) implements ServerLine {
    public Pong {
      at = LineFields.millis(at);
    }
  }

  /** {@code SYS <text>}: an informational server notice. */
  record Sys(String text) implements ServerLine {
    public Sys {
      LineFields.text("text", text);
    }
  }

  /** {@code BYE <reason>}: the server is about to close the connection. */
  record Bye(String reason) implements ServerLine {
    public Bye {
      LineFields.text("reason", reason);
    }
  }
}
