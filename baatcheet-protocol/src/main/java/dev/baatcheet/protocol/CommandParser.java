package dev.baatcheet.protocol;

import dev.baatcheet.protocol.CommandParseException.Reason;
import dev.baatcheet.protocol.command.Command;
import dev.baatcheet.protocol.command.CommandType;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Parses one client line into a {@link Command} (docs/specs/04-protocol.md §1.2, §1.6).
 *
 * <p>A pure function: it never touches chat state, so it is exhaustively unit-tested. Rules:
 *
 * <ul>
 *   <li>Blank line: ignored ({@code Optional.empty()}).
 *   <li>Line not starting with {@code /}: chat text, passed through unchanged.
 *   <li>Line starting with {@code //}: chat text without the first slash.
 *   <li>Otherwise a command; its name is case-insensitive and arguments are separated by one or
 *       more whitespace characters. The last argument of {@code /msg}, {@code /me} and {@code
 *       /quit} is the rest of the line, internal spacing kept.
 * </ul>
 *
 * Thread-safe (stateless).
 */
public final class CommandParser {

  /** Unknown command names are echoed back only if they look like this (no control chars etc.). */
  private static final Pattern SAFE_TO_ECHO = Pattern.compile("[A-Za-z0-9_-]{1,20}");

  private CommandParser() {}

  /**
   * Parses a line (without its line terminator).
   *
   * @return the command, or empty for a blank line
   * @throws CommandParseException for an unknown command or wrong arguments
   */
  public static Optional<Command> parse(String line) {
    Objects.requireNonNull(line, "line");
    if (line.isBlank()) {
      return Optional.empty();
    }
    if (!line.startsWith("/")) {
      return Optional.of(new Command.Say(line));
    }
    if (line.startsWith("//")) {
      return Optional.of(new Command.Say(line.substring(1)));
    }

    Cursor cursor = new Cursor(line, 1);
    String name = cursor.word(); // read directly after '/', no whitespace skipped
    CommandType type =
        CommandType.byName(name.toLowerCase(Locale.ROOT)).orElseThrow(() -> unknownCommand(name));
    return Optional.of(parseArguments(type, cursor));
  }

  private static Command parseArguments(CommandType type, Cursor args) {
    return switch (type) {
      case NICK -> new Command.Nick(exactlyOne(type, args));
      case JOIN -> new Command.Join(exactlyOne(type, args));
      case LEAVE -> new Command.Leave(atMostOne(type, args));
      case MSG -> {
        String to = args.nextToken().orElseThrow(() -> badArgs(type));
        yield new Command.Msg(to, requiredRest(type, args));
      }
      case ME -> new Command.Me(requiredRest(type, args));
      case ROOMS -> noArgs(type, args, new Command.Rooms());
      case WHO -> new Command.Who(atMostOne(type, args));
      case HELP -> noArgs(type, args, new Command.Help());
      case PING -> noArgs(type, args, new Command.Ping());
      case STATS -> noArgs(type, args, new Command.Stats());
      case QUIT -> new Command.Quit(args.rest());
    };
  }

  private static String exactlyOne(CommandType type, Cursor args) {
    String value = args.nextToken().orElseThrow(() -> badArgs(type));
    requireEnd(type, args);
    return value;
  }

  private static Optional<String> atMostOne(CommandType type, Cursor args) {
    Optional<String> value = args.nextToken();
    requireEnd(type, args);
    return value;
  }

  private static String requiredRest(CommandType type, Cursor args) {
    return args.rest().orElseThrow(() -> badArgs(type));
  }

  private static Command noArgs(CommandType type, Cursor args, Command command) {
    requireEnd(type, args);
    return command;
  }

  private static void requireEnd(CommandType type, Cursor args) {
    if (args.nextToken().isPresent()) {
      throw badArgs(type);
    }
  }

  private static CommandParseException badArgs(CommandType type) {
    return new CommandParseException(Reason.BAD_ARGS, "Usage: " + type.usage());
  }

  private static CommandParseException unknownCommand(String name) {
    String message =
        SAFE_TO_ECHO.matcher(name).matches()
            ? "Unknown command '/%s'. Try /help".formatted(name)
            : "Unknown command. Try /help";
    return new CommandParseException(Reason.UNKNOWN_COMMAND, message);
  }

  /** Minimal left-to-right tokenizer over one line. Not thread-safe; used by one call only. */
  private static final class Cursor {
    private final String line;
    private int pos;

    Cursor(String line, int start) {
      this.line = line;
      this.pos = start;
    }

    /** Characters from the current position up to the next whitespace (may be empty). */
    String word() {
      int start = pos;
      while (pos < line.length() && !Character.isWhitespace(line.charAt(pos))) {
        pos++;
      }
      return line.substring(start, pos);
    }

    /** Skips whitespace, then returns the next word, or empty at end of line. */
    Optional<String> nextToken() {
      skipWhitespace();
      return pos < line.length() ? Optional.of(word()) : Optional.empty();
    }

    /** Skips whitespace, then returns everything left, or empty at end of line. */
    Optional<String> rest() {
      skipWhitespace();
      if (pos >= line.length()) {
        return Optional.empty();
      }
      String rest = line.substring(pos);
      pos = line.length();
      return Optional.of(rest);
    }

    private void skipWhitespace() {
      while (pos < line.length() && Character.isWhitespace(line.charAt(pos))) {
        pos++;
      }
    }
  }
}
