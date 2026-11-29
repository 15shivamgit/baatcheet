package dev.baatcheet.cli;

import static org.assertj.core.api.Assertions.assertThat;

import dev.baatcheet.protocol.ServerLine;
import dev.baatcheet.protocol.ServerLine.RoomCount;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** T1.11 — FR-118 rendering, plain (no colour) and coloured. */
class RendererTest {

  private static final Instant T = Instant.parse("2026-11-29T10:15:30.123Z");
  private final Renderer plain = new Renderer(false, ZoneOffset.UTC);
  private final Renderer coloured = new Renderer(true, ZoneOffset.UTC);

  static Stream<Arguments> plainRendering() {
    return Stream.of(
        Arguments.of(
            new ServerLine.Welcome("baatcheet", 1),
            "* Connected to baatcheet (protocol 1). Type /nick <name> to start, /help for commands."),
        Arguments.of(
            new ServerLine.Ok("NICK", Optional.of("alice")), "* You are now known as alice"),
        Arguments.of(new ServerLine.Ok("JOIN", Optional.of("#java")), "* Active room: #java"),
        Arguments.of(new ServerLine.Ok("OTHER", Optional.empty()), "* OK OTHER"),
        Arguments.of(new ServerLine.Ok("OTHER", Optional.of("x")), "* OK OTHER x"),
        Arguments.of(
            new ServerLine.Err("E_NICK_TAKEN", "Nickname 'bob' is already in use"),
            "! Nickname 'bob' is already in use (E_NICK_TAKEN)"),
        Arguments.of(
            new ServerLine.Msg("#java", "bob", T, "hi alice!"), "[10:15] #java <bob> hi alice!"),
        Arguments.of(
            new ServerLine.Action("#java", "bob", T, "waves"), "[10:15] #java * bob waves"),
        Arguments.of(
            new ServerLine.Pm("alice", "bob", T, "chai?"), "[10:15] [PM alice -> bob] chai?"),
        Arguments.of(new ServerLine.Joined("#java", "bob"), "--> bob joined #java"),
        Arguments.of(
            new ServerLine.Left("#java", "bob", "see you"), "<-- bob left #java (see you)"),
        Arguments.of(new ServerLine.NickChanged("alice", "ally"), "* alice is now known as ally"),
        Arguments.of(
            new ServerLine.RoomsList(
                List.of(new RoomCount("#general", 5), new RoomCount("#java", 2))),
            "* Rooms: #general (5), #java (2)"),
        Arguments.of(new ServerLine.RoomsList(List.of()), "* No rooms"),
        Arguments.of(
            new ServerLine.WhoList("#java", List.of("alice", "bob")), "* #java: alice, bob"),
        Arguments.of(new ServerLine.WhoList("#java", List.of()), "* #java is empty"),
        Arguments.of(new ServerLine.Pong(T), "* pong"),
        Arguments.of(
            new ServerLine.Sys("/nick <name>   Choose a nickname"),
            "* /nick <name>   Choose a nickname"),
        Arguments.of(new ServerLine.Bye("quit"), "* Disconnected: quit"));
  }

  @ParameterizedTest(name = "[{index}] {1}")
  @MethodSource("plainRendering")
  @DisplayName("FR-118: every line type renders readably without colours")
  void rendersPlain(ServerLine line, String expected) {
    assertThat(plain.render(line)).contains(expected);
  }

  @Test
  @DisplayName("OK HELP prints nothing (the help lines were already shown)")
  void okHelpIsHidden() {
    assertThat(plain.render(new ServerLine.Ok("HELP", Optional.empty()))).isEmpty();
  }

  @Test
  @DisplayName("06-security §2.3: control characters from the network are never printed")
  void stripsControlCharacters() {
    String rendered =
        plain
            .render(new ServerLine.Msg("#java", "bob", T, "hi \u001B[2J\u0007there\u009B"))
            .orElseThrow();
    assertThat(rendered).isEqualTo("[10:15] #java <bob> hi [2Jthere");
    assertThat(plain.unknown("WHAT\u001B[31m is this")).isEqualTo("? WHAT[31m is this");
  }

  @Test
  @DisplayName("colours: errors red, PMs magenta, rooms cyan, nicks bold and stable")
  void addsColoursWhenEnabled() {
    String err = coloured.render(new ServerLine.Err("E_X", "bad")).orElseThrow();
    assertThat(err).startsWith("\u001B[31m").endsWith("\u001B[0m");

    String pm = coloured.render(new ServerLine.Pm("a_a", "b_b", T, "x")).orElseThrow();
    assertThat(pm).contains("\u001B[35m[PM a_a -> b_b] x");

    String first = coloured.render(new ServerLine.Msg("#java", "bob", T, "1")).orElseThrow();
    String second = coloured.render(new ServerLine.Msg("#java", "BOB", T, "2")).orElseThrow();
    assertThat(first).contains("\u001B[36m#java", "\u001B[1m");
    String bobColour = first.substring(first.indexOf("<") + 1, first.indexOf("bob"));
    assertThat(second).contains(bobColour + "BOB"); // same nick (any case) -> same colour
  }

  @Test
  void clientSideNoticesAndErrors() {
    assertThat(plain.notice("Connection lost")).isEqualTo("* Connection lost");
    assertThat(plain.error("Cannot connect")).isEqualTo("! Cannot connect");
    assertThat(coloured.notice("x")).isEqualTo("\u001B[2m* x\u001B[0m");
  }
}
