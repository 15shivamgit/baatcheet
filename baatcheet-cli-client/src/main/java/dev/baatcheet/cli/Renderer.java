package dev.baatcheet.cli;

import dev.baatcheet.protocol.ServerLine;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Turns server lines into readable terminal text (FR-118), e.g. {@code [10:15] #java <bob> hi}.
 *
 * <p>Every piece of text that came from the network is sanitized before printing: control
 * characters are removed so a malicious server or user can never inject terminal escape sequences
 * (docs/specs/06-security.md §2.3). Only this class adds ANSI colour codes, and only when colours
 * are enabled. Thread-safe (immutable).
 */
final class Renderer {

  private static final String RESET = "\u001B[0m";
  private static final String BOLD = "\u001B[1m";
  private static final String DIM = "\u001B[2m";
  private static final String RED = "\u001B[31m";
  private static final String MAGENTA = "\u001B[35m";
  private static final String CYAN = "\u001B[36m";
  private static final String[] NICK_COLOURS = {
    "\u001B[32m", "\u001B[33m", "\u001B[34m", "\u001B[92m", "\u001B[93m", "\u001B[94m", "\u001B[96m"
  };

  private final boolean color;
  private final DateTimeFormatter time;

  Renderer(boolean color, ZoneId zone) {
    this.color = color;
    this.time = DateTimeFormatter.ofPattern("HH:mm").withZone(Objects.requireNonNull(zone, "zone"));
  }

  /** The text to print for a line, or empty for lines that need no output. */
  Optional<String> render(ServerLine line) {
    return Optional.ofNullable(
        switch (line) {
          case ServerLine.Welcome(var server, var version) ->
              notice(
                  "Connected to %s (protocol %d). Type /nick <name> to start, /help for commands."
                      .formatted(clean(server), version));
          case ServerLine.Ok(var command, var detail) -> ok(command, detail);
          case ServerLine.Err(var code, var message) ->
              style(RED, "! " + clean(message) + " (" + clean(code) + ")");
          case ServerLine.Msg(var room, var nick, var at, var text) ->
              stamp(at) + " " + room(room) + " <" + nick(nick) + "> " + clean(text);
          case ServerLine.Action(var room, var nick, var at, var text) ->
              stamp(at) + " " + room(room) + " * " + nick(nick) + " " + clean(text);
          case ServerLine.Pm(var from, var to, var at, var text) ->
              stamp(at)
                  + " "
                  + style(MAGENTA, "[PM " + clean(from) + " -> " + clean(to) + "] " + clean(text));
          case ServerLine.Joined(var room, var nick) ->
              style(DIM, "--> " + clean(nick) + " joined " + clean(room));
          case ServerLine.Left(var room, var nick, var reason) ->
              style(
                  DIM, "<-- " + clean(nick) + " left " + clean(room) + " (" + clean(reason) + ")");
          case ServerLine.NickChanged(var oldNick, var newNick) ->
              notice(clean(oldNick) + " is now known as " + clean(newNick));
          case ServerLine.RoomsList(var rooms) ->
              rooms.isEmpty()
                  ? notice("No rooms")
                  : notice(
                      "Rooms: "
                          + rooms.stream()
                              .map(r -> clean(r.room()) + " (" + r.members() + ")")
                              .collect(Collectors.joining(", ")));
          case ServerLine.WhoList(var room, var members) ->
              members.isEmpty()
                  ? notice(clean(room) + " is empty")
                  : notice(
                      clean(room)
                          + ": "
                          + members.stream()
                              .map(Renderer::clean)
                              .collect(Collectors.joining(", ")));
          case ServerLine.Pong(var unused) -> notice("pong");
          case ServerLine.Sys(var text) -> style(DIM, "* " + clean(text));
          case ServerLine.Bye(var reason) -> notice("Disconnected: " + clean(reason));
        });
  }

  /** A line the client could not decode (unknown type or malformed): shown raw but sanitized. */
  String unknown(String raw) {
    return style(DIM, "? " + clean(raw));
  }

  /** A client-side notice, e.g. connection status. */
  String notice(String text) {
    return style(DIM, "* " + text);
  }

  /** A client-side error. */
  String error(String text) {
    return style(RED, "! " + text);
  }

  private String ok(String command, Optional<String> detail) {
    String d = detail.map(Renderer::clean).orElse("");
    return switch (command) {
      case "NICK" -> notice("You are now known as " + d);
      case "JOIN" -> notice("Active room: " + d);
      case "HELP" -> null; // the help lines themselves were already printed
      default -> notice("OK " + clean(command) + (d.isEmpty() ? "" : " " + d));
    };
  }

  private String stamp(Instant at) {
    return style(DIM, "[" + time.format(at) + "]");
  }

  private String room(String room) {
    return style(CYAN, clean(room));
  }

  private String nick(String nick) {
    String clean = clean(nick);
    if (!color) {
      return clean;
    }
    // Same nick, same colour, every time: easy to follow who is talking.
    int index = Math.floorMod(clean.toLowerCase(Locale.ROOT).hashCode(), NICK_COLOURS.length);
    String colour = NICK_COLOURS[index];
    return BOLD + colour + clean + RESET;
  }

  private String style(String code, String text) {
    return color ? code + text + RESET : text;
  }

  /** Removes C0/DEL/C1 control characters (same rule as the server's TextSanitizer). */
  static String clean(String text) {
    StringBuilder out = new StringBuilder(text.length());
    for (int i = 0; i < text.length(); i++) {
      char c = text.charAt(i);
      if (c > '\u001F' && (c < '\u007F' || c > '\u009F')) {
        out.append(c);
      }
    }
    return out.toString();
  }
}
