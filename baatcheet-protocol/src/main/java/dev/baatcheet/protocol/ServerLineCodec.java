package dev.baatcheet.protocol;

import dev.baatcheet.protocol.ServerLine.Action;
import dev.baatcheet.protocol.ServerLine.Bye;
import dev.baatcheet.protocol.ServerLine.Err;
import dev.baatcheet.protocol.ServerLine.Joined;
import dev.baatcheet.protocol.ServerLine.Left;
import dev.baatcheet.protocol.ServerLine.Msg;
import dev.baatcheet.protocol.ServerLine.NickChanged;
import dev.baatcheet.protocol.ServerLine.Ok;
import dev.baatcheet.protocol.ServerLine.Pm;
import dev.baatcheet.protocol.ServerLine.Pong;
import dev.baatcheet.protocol.ServerLine.RoomCount;
import dev.baatcheet.protocol.ServerLine.RoomsList;
import dev.baatcheet.protocol.ServerLine.Sys;
import dev.baatcheet.protocol.ServerLine.Welcome;
import dev.baatcheet.protocol.ServerLine.WhoList;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Encodes {@link ServerLine}s to wire text and decodes them back (docs/specs/04-protocol.md §1.3).
 *
 * <p>Encoded lines have no line terminator; the writer adds {@code \n}. Fields are separated by
 * exactly one space; the last field of {@code MSG}, {@code ERR}, {@code SYS} … is the rest of the
 * line. Decoding is lenient: unknown line types (forward compatibility) and malformed lines return
 * {@code Optional.empty()} so a client never crashes on unexpected input. Thread-safe (stateless).
 */
public final class ServerLineCodec {

  /** ISO-8601 UTC with exactly three fraction digits, e.g. {@code 2026-11-29T10:15:30.123Z}. */
  private static final DateTimeFormatter TIMESTAMP =
      DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC);

  private ServerLineCodec() {}

  /** Encodes a line, without a line terminator. */
  public static String encode(ServerLine line) {
    Objects.requireNonNull(line, "line");
    return switch (line) {
      case Welcome(var server, var version) -> join("WELCOME", server, Integer.toString(version));
      case Ok(var command, var detail) ->
          detail.map(d -> join("OK", command, d)).orElse(join("OK", command));
      case Err(var code, var message) -> join("ERR", code, message);
      case Msg(var room, var nick, var at, var text) -> join("MSG", room, nick, ts(at), text);
      case Action(var room, var nick, var at, var text) -> join("ACTION", room, nick, ts(at), text);
      case Pm(var from, var to, var at, var text) -> join("PM", from, to, ts(at), text);
      case Joined(var room, var nick) -> join("JOINED", room, nick);
      case Left(var room, var nick, var reason) -> join("LEFT", room, nick, reason);
      case NickChanged(var oldNick, var newNick) -> join("NICK", oldNick, newNick);
      case RoomsList(var rooms) ->
          rooms.stream()
              .map(r -> r.room() + "=" + r.members())
              .collect(Collectors.joining(" ", rooms.isEmpty() ? "ROOMS" : "ROOMS ", ""));
      case WhoList(var room, var members) ->
          members.isEmpty() ? join("WHO", room) : join("WHO", room, String.join(" ", members));
      case Pong(var at) -> join("PONG", ts(at));
      case Sys(var text) -> join("SYS", text);
      case Bye(var reason) -> join("BYE", reason);
    };
  }

  /**
   * Decodes a line (without its terminator).
   *
   * @return the line, or empty if the type is unknown or the line is malformed
   */
  public static Optional<ServerLine> decode(String line) {
    Objects.requireNonNull(line, "line");
    int space = line.indexOf(' ');
    String type = space < 0 ? line : line.substring(0, space);
    try {
      return Optional.ofNullable(decode(type, line));
    } catch (IllegalArgumentException | DateTimeException e) {
      // Malformed field (bad number, bad timestamp, invalid token/text): ignore the line.
      return Optional.empty();
    }
  }

  /** Returns null when the line does not have the shape its type requires. */
  private static ServerLine decode(String type, String line) {
    return switch (type) {
      case "WELCOME" -> fields(line, 3, p -> new Welcome(p[1], Integer.parseInt(p[2])));
      case "OK" -> decodeOk(line);
      case "ERR" -> fields(line, 3, p -> new Err(p[1], p[2]));
      case "MSG" -> fields(line, 5, p -> new Msg(p[1], p[2], Instant.parse(p[3]), p[4]));
      case "ACTION" -> fields(line, 5, p -> new Action(p[1], p[2], Instant.parse(p[3]), p[4]));
      case "PM" -> fields(line, 5, p -> new Pm(p[1], p[2], Instant.parse(p[3]), p[4]));
      case "JOINED" -> fields(line, 3, p -> new Joined(p[1], p[2]));
      case "LEFT" -> fields(line, 4, p -> new Left(p[1], p[2], p[3]));
      case "NICK" -> fields(line, 3, p -> new NickChanged(p[1], p[2]));
      case "ROOMS" -> decodeRooms(line);
      case "WHO" -> decodeWho(line);
      case "PONG" -> fields(line, 2, p -> new Pong(Instant.parse(p[1])));
      case "SYS" -> fields(line, 2, p -> new Sys(p[1]));
      case "BYE" -> fields(line, 2, p -> new Bye(p[1]));
      default -> null; // unknown type: clients must ignore it (§1.3)
    };
  }

  private static ServerLine decodeOk(String line) {
    String[] p = line.split(" ", 3);
    return switch (p.length) {
      case 2 -> new Ok(p[1], Optional.empty());
      case 3 -> new Ok(p[1], Optional.of(p[2]));
      default -> null;
    };
  }

  private static ServerLine decodeRooms(String line) {
    String[] p = line.split(" ");
    List<RoomCount> rooms = new ArrayList<>(p.length - 1);
    for (String entry : Arrays.asList(p).subList(1, p.length)) {
      int eq = entry.lastIndexOf('=');
      if (eq < 0) {
        return null;
      }
      rooms.add(new RoomCount(entry.substring(0, eq), Integer.parseInt(entry.substring(eq + 1))));
    }
    return new RoomsList(rooms);
  }

  private static ServerLine decodeWho(String line) {
    String[] p = line.split(" ");
    if (p.length < 2) {
      return null;
    }
    return new WhoList(p[1], Arrays.asList(p).subList(2, p.length));
  }

  /** Splits into exactly {@code count} fields (the last is rest-of-line), or returns null. */
  private static ServerLine fields(String line, int count, Function<String[], ServerLine> factory) {
    String[] parts = line.split(" ", count);
    return parts.length == count ? factory.apply(parts) : null;
  }

  private static String join(String... fields) {
    return String.join(" ", fields);
  }

  private static String ts(Instant at) {
    return TIMESTAMP.format(at);
  }
}
