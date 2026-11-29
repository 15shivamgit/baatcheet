package dev.baatcheet.cli;

import java.time.Duration;
import java.util.Objects;
import java.util.Optional;

/**
 * Command-line options of the CLI client (FR-118). Thread-safe (immutable).
 *
 * @param host server host
 * @param port server port
 * @param nick nickname to register automatically after connecting, if given
 * @param color whether to use ANSI colours
 * @param pingInterval how often to send an automatic {@code /ping} (FR-114)
 */
public record ClientOptions(
    String host, int port, Optional<String> nick, boolean color, Duration pingInterval) {

  public static final String USAGE =
      """
      Usage: java -jar baatcheet-cli-client.jar [options]

        --host=<host>    server host (default: localhost)
        --port=<port>    server port (default: 5555)
        --nick=<name>    register this nickname right after connecting
        --no-color       plain output without ANSI colours
        --color          force colours even when output is not a terminal
        --help           show this help
      """;

  private static final Duration DEFAULT_PING_INTERVAL = Duration.ofSeconds(60);

  public ClientOptions {
    Objects.requireNonNull(host, "host");
    Objects.requireNonNull(nick, "nick");
    Objects.requireNonNull(pingInterval, "pingInterval");
    if (port < 1 || port > 65_535) {
      throw new IllegalArgumentException("port must be 1-65535");
    }
  }

  /**
   * Parses {@code --key=value} arguments.
   *
   * @param terminal whether stdout is an interactive terminal (default for colours)
   * @throws IllegalArgumentException for unknown or malformed arguments
   */
  public static ClientOptions parse(String[] args, boolean terminal) {
    String host = "localhost";
    int port = 5555;
    String nick = null;
    boolean color = terminal;
    for (String arg : args) {
      if (arg.equals("--no-color")) {
        color = false;
      } else if (arg.equals("--color")) {
        color = true;
      } else if (arg.startsWith("--host=")) {
        host = value(arg);
      } else if (arg.startsWith("--port=")) {
        port = parsePort(value(arg));
      } else if (arg.startsWith("--nick=")) {
        nick = value(arg);
      } else {
        throw new IllegalArgumentException("Unknown option '" + arg + "'");
      }
    }
    return new ClientOptions(host, port, Optional.ofNullable(nick), color, DEFAULT_PING_INTERVAL);
  }

  /** True if the user asked for help. */
  public static boolean wantsHelp(String[] args) {
    for (String arg : args) {
      if (arg.equals("--help") || arg.equals("-h")) {
        return true;
      }
    }
    return false;
  }

  /** A copy with a different ping interval (tests). */
  ClientOptions withPingInterval(Duration interval) {
    return new ClientOptions(host, port, nick, color, interval);
  }

  private static String value(String arg) {
    String value = arg.substring(arg.indexOf('=') + 1);
    if (value.isBlank()) {
      throw new IllegalArgumentException("Option '" + arg + "' needs a value");
    }
    return value;
  }

  private static int parsePort(String raw) {
    try {
      return Integer.parseInt(raw);
    } catch (NumberFormatException e) {
      throw new IllegalArgumentException("--port must be a number, got '" + raw + "'");
    }
  }
}
