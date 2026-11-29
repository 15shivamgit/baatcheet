package dev.baatcheet.protocol;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.baatcheet.protocol.command.Command;
import dev.baatcheet.protocol.command.Command.Help;
import dev.baatcheet.protocol.command.Command.Join;
import dev.baatcheet.protocol.command.Command.Leave;
import dev.baatcheet.protocol.command.Command.Me;
import dev.baatcheet.protocol.command.Command.Msg;
import dev.baatcheet.protocol.command.Command.Nick;
import dev.baatcheet.protocol.command.Command.Ping;
import dev.baatcheet.protocol.command.Command.Quit;
import dev.baatcheet.protocol.command.Command.Rooms;
import dev.baatcheet.protocol.command.Command.Say;
import dev.baatcheet.protocol.command.Command.Stats;
import dev.baatcheet.protocol.command.Command.Who;
import dev.baatcheet.protocol.command.CommandType;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/** T1.03 — table-driven tests for docs/specs/04-protocol.md §1.2 and §1.6. */
class CommandParserTest {

  static Stream<Arguments> validLines() {
    return Stream.of(
        // plain text -> Say, passed through unchanged (core sanitizes and trims later)
        Arguments.of("hello world", new Say("hello world")),
        Arguments.of("  spaced  ", new Say("  spaced  ")),
        Arguments.of("नमस्ते 👋", new Say("नमस्ते 👋")),
        // '//' escape sends text that starts with '/'
        Arguments.of("//shrug", new Say("/shrug")),
        Arguments.of("// two slashes", new Say("/ two slashes")),
        // nick
        Arguments.of("/nick alice", new Nick("alice")),
        Arguments.of("/NICK Alice", new Nick("Alice")),
        Arguments.of("/nick   alice  ", new Nick("alice")),
        // join
        Arguments.of("/join #java", new Join("#java")),
        Arguments.of("/Join #Java", new Join("#Java")),
        // leave
        Arguments.of("/leave", new Leave(Optional.empty())),
        Arguments.of("/leave #java", new Leave(Optional.of("#java"))),
        Arguments.of("/leave   ", new Leave(Optional.empty())),
        // msg: text is rest of line, internal spacing kept
        Arguments.of("/msg bob hi there", new Msg("bob", "hi there")),
        Arguments.of("/msg  bob   hi  there ", new Msg("bob", "hi  there ")),
        Arguments.of("/MSG bob //not a command", new Msg("bob", "//not a command")),
        // me
        Arguments.of("/me waves at everyone", new Me("waves at everyone")),
        // no-argument commands
        Arguments.of("/rooms", new Rooms()),
        Arguments.of("/help", new Help()),
        Arguments.of("/HELP  ", new Help()),
        Arguments.of("/ping", new Ping()),
        Arguments.of("/stats", new Stats()),
        // who
        Arguments.of("/who", new Who(Optional.empty())),
        Arguments.of("/who #java", new Who(Optional.of("#java"))),
        // quit: optional rest-of-line reason
        Arguments.of("/quit", new Quit(Optional.empty())),
        Arguments.of("/quit see you", new Quit(Optional.of("see you"))),
        Arguments.of("/quit    ", new Quit(Optional.empty())));
  }

  @ParameterizedTest(name = "[{index}] \"{0}\" -> {1}")
  @MethodSource("validLines")
  @DisplayName("04-protocol §1.2: valid lines parse into the expected command")
  void parsesValidLines(String line, Command expected) {
    assertThat(CommandParser.parse(line)).contains(expected);
  }

  @ParameterizedTest
  @ValueSource(strings = {"", " ", "   ", "\t"})
  @DisplayName("04-protocol §1.1: blank lines are ignored")
  void blankLinesAreIgnored(String line) {
    assertThat(CommandParser.parse(line)).isEmpty();
  }

  static Stream<Arguments> badArgs() {
    return Stream.of(
        Arguments.of("/nick", CommandType.NICK),
        Arguments.of("/nick alice bob", CommandType.NICK),
        Arguments.of("/join", CommandType.JOIN),
        Arguments.of("/join #a #b", CommandType.JOIN),
        Arguments.of("/leave #a #b", CommandType.LEAVE),
        Arguments.of("/msg", CommandType.MSG),
        Arguments.of("/msg bob", CommandType.MSG),
        Arguments.of("/msg bob    ", CommandType.MSG),
        Arguments.of("/me", CommandType.ME),
        Arguments.of("/me   ", CommandType.ME),
        Arguments.of("/rooms all", CommandType.ROOMS),
        Arguments.of("/help join", CommandType.HELP),
        Arguments.of("/ping now", CommandType.PING),
        Arguments.of("/stats x", CommandType.STATS),
        Arguments.of("/who #a #b", CommandType.WHO));
  }

  @ParameterizedTest(name = "[{index}] \"{0}\"")
  @MethodSource("badArgs")
  @DisplayName("04-protocol §1.2: wrong or missing arguments -> E_BAD_ARGS with usage")
  void rejectsBadArguments(String line, CommandType type) {
    assertThatThrownBy(() -> CommandParser.parse(line))
        .isInstanceOfSatisfying(
            CommandParseException.class,
            e -> {
              assertThat(e.code()).isEqualTo("E_BAD_ARGS");
              assertThat(e.reason()).isEqualTo(CommandParseException.Reason.BAD_ARGS);
              assertThat(e).hasMessage("Usage: " + type.usage());
            });
  }

  @Test
  @DisplayName("04-protocol §1.2: unknown command -> E_UNKNOWN_COMMAND naming the command")
  void rejectsUnknownCommand() {
    assertThatThrownBy(() -> CommandParser.parse("/foo bar"))
        .isInstanceOfSatisfying(
            CommandParseException.class,
            e -> {
              assertThat(e.code()).isEqualTo("E_UNKNOWN_COMMAND");
              assertThat(e).hasMessage("Unknown command '/foo'. Try /help");
            });
  }

  @ParameterizedTest
  @ValueSource(strings = {"/", "/ hello", "/\u001B[2J", "/averyveryverylongcommandname", "/jöin"})
  @DisplayName("06-security: unknown command names that are unsafe to echo are not echoed")
  void doesNotEchoUnsafeCommandNames(String line) {
    assertThatThrownBy(() -> CommandParser.parse(line))
        .isInstanceOfSatisfying(
            CommandParseException.class,
            e -> {
              assertThat(e.code()).isEqualTo("E_UNKNOWN_COMMAND");
              assertThat(e).hasMessage("Unknown command. Try /help");
            });
  }

  @Test
  @DisplayName("lines that start with whitespace are chat text, not commands")
  void leadingWhitespaceMeansText() {
    assertThat(CommandParser.parse(" /join #java")).contains(new Say(" /join #java"));
  }

  @Test
  void rejectsNull() {
    assertThatNullPointerException().isThrownBy(() -> CommandParser.parse(null));
  }
}
