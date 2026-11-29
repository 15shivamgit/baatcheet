package dev.baatcheet.protocol.command;

import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The commands of Baatcheet Text Protocol v1 with their usage and description.
 *
 * <p>Single source for parser error messages ({@code Usage: ...}) and the {@code /help} output
 * (FR-112), so the two can never disagree. Declaration order is the order shown in {@code /help}.
 * Thread-safe (immutable).
 */
public enum CommandType {
  NICK("nick", "/nick <name>", "Choose or change your nickname"),
  JOIN("join", "/join <#room>", "Join (or create) a room and make it your active room"),
  LEAVE("leave", "/leave [#room]", "Leave a room (default: your active room)"),
  MSG("msg", "/msg <nick> <text>", "Send a private message"),
  ME("me", "/me <action>", "Describe an action in your active room"),
  ROOMS("rooms", "/rooms", "List rooms and their member counts"),
  WHO("who", "/who [#room]", "List members of a room (default: your active room)"),
  HELP("help", "/help", "Show this help"),
  PING("ping", "/ping", "Check that the connection is alive"),
  STATS("stats", "/stats", "Show server statistics"),
  QUIT("quit", "/quit [reason]", "Disconnect");

  private static final Map<String, CommandType> BY_NAME =
      Arrays.stream(values()).collect(Collectors.toMap(t -> t.commandName, Function.identity()));

  private final String commandName;
  private final String usage;
  private final String description;

  CommandType(String commandName, String usage, String description) {
    this.commandName = commandName;
    this.usage = usage;
    this.description = description;
  }

  /** Looks up a command by its exact lowercase name, without the slash ({@code "join"}). */
  public static Optional<CommandType> byName(String name) {
    return Optional.ofNullable(BY_NAME.get(name));
  }

  /** Lowercase name without the slash, e.g. {@code "join"}. */
  public String commandName() {
    return commandName;
  }

  /** Usage line, e.g. {@code "/msg <nick> <text>"}. */
  public String usage() {
    return usage;
  }

  /** One-line description for {@code /help}. */
  public String description() {
    return description;
  }
}
