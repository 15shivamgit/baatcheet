package dev.baatcheet.protocol;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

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
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/** T1.04 — docs/specs/04-protocol.md §1.3 and §1.5. */
class ServerLineCodecTest {

  private static final Instant T1 = Instant.parse("2026-11-29T10:15:31.004Z");
  private static final Instant T2 = Instant.parse("2026-11-29T10:15:40.001Z");

  /** One or more samples of every line type, including awkward text. */
  static Stream<ServerLine> samples() {
    return Stream.of(
        new Welcome("baatcheet", 1),
        new Ok("NICK", Optional.of("alice")),
        new Ok("HELP", Optional.empty()),
        new Ok("JOIN", Optional.of("#java")),
        new Err("E_NOT_REGISTERED", "Use /nick <name> first"),
        new Msg("#java", "bob", T1, "hi alice!"),
        new Msg("#java", "bob", T1, "  leading and  double  spaces"),
        new Msg("#general", "amit", T2, "नमस्ते 👋 = hello"),
        new Action("#java", "alice", T1, "waves at everyone"),
        new Pm("alice", "bob", T2, "want to pair on T1.08?"),
        new Joined("#general", "alice"),
        new Left("#java", "bob", "connection-lost"),
        new Left("#java", "bob", "see you all tomorrow"),
        new NickChanged("alice", "alice2"),
        new RoomsList(List.of(new RoomCount("#general", 5), new RoomCount("#java", 2))),
        new RoomsList(List.of()),
        new WhoList("#java", List.of("alice", "bob")),
        new WhoList("#empty", List.of()),
        new Pong(T1),
        new Sys("Server is shutting down"),
        new Bye("see you"));
  }

  @ParameterizedTest
  @MethodSource("samples")
  @DisplayName("round trip: decode(encode(x)) == x for every line type")
  void roundTrips(ServerLine line) {
    String encoded = ServerLineCodec.encode(line);

    assertThat(encoded).doesNotContain("\n", "\r");
    assertThat(ServerLineCodec.decode(encoded)).contains(line);
  }

  @Test
  @DisplayName("samples cover every permitted ServerLine type")
  void samplesCoverEveryType() {
    var sampled = samples().map(Object::getClass).collect(Collectors.toSet());
    var permitted =
        Arrays.stream(ServerLine.class.getPermittedSubclasses()).collect(Collectors.toSet());

    assertThat(sampled).isEqualTo(permitted);
  }

  static Stream<Arguments> specExamples() {
    return Stream.of(
        Arguments.of(new Welcome("baatcheet", 1), "WELCOME baatcheet 1"),
        Arguments.of(
            new Err("E_NOT_REGISTERED", "Use /nick <name> first"),
            "ERR E_NOT_REGISTERED Use /nick <name> first"),
        Arguments.of(new Ok("NICK", Optional.of("alice")), "OK NICK alice"),
        Arguments.of(new Ok("HELP", Optional.empty()), "OK HELP"),
        Arguments.of(new Joined("#general", "alice"), "JOINED #general alice"),
        Arguments.of(
            new Msg("#java", "bob", T1, "hi alice!"),
            "MSG #java bob 2026-11-29T10:15:31.004Z hi alice!"),
        Arguments.of(
            new Action("#java", "alice", T1, "waves"),
            "ACTION #java alice 2026-11-29T10:15:31.004Z waves"),
        Arguments.of(
            new Pm("alice", "bob", T2, "want to pair on T1.08?"),
            "PM alice bob 2026-11-29T10:15:40.001Z want to pair on T1.08?"),
        Arguments.of(new Left("#java", "bob", "slow-consumer"), "LEFT #java bob slow-consumer"),
        Arguments.of(new NickChanged("alice", "ally"), "NICK alice ally"),
        Arguments.of(
            new RoomsList(List.of(new RoomCount("#general", 5), new RoomCount("#java", 2))),
            "ROOMS #general=5 #java=2"),
        Arguments.of(new RoomsList(List.of()), "ROOMS"),
        Arguments.of(new WhoList("#java", List.of("alice", "bob")), "WHO #java alice bob"),
        Arguments.of(new WhoList("#java", List.of()), "WHO #java"),
        Arguments.of(new Pong(T1), "PONG 2026-11-29T10:15:31.004Z"),
        Arguments.of(new Sys("Server is shutting down"), "SYS Server is shutting down"),
        Arguments.of(new Bye("see you"), "BYE see you"));
  }

  @ParameterizedTest(name = "[{index}] {1}")
  @MethodSource("specExamples")
  @DisplayName("04-protocol §1.3/§1.5: encoding matches the spec text exactly")
  void encodesExactlyAsSpecified(ServerLine line, String expected) {
    assertThat(ServerLineCodec.encode(line)).isEqualTo(expected);
  }

  @Test
  @DisplayName("timestamps always have exactly three fraction digits, in UTC")
  void timestampsAlwaysHaveMillis() {
    Instant wholeSecond = Instant.parse("2026-11-29T10:15:30Z");
    Instant tenthOfSecond = Instant.parse("2026-11-29T10:15:30.100Z");

    assertThat(ServerLineCodec.encode(new Pong(wholeSecond)))
        .isEqualTo("PONG 2026-11-29T10:15:30.000Z");
    assertThat(ServerLineCodec.encode(new Pong(tenthOfSecond)))
        .isEqualTo("PONG 2026-11-29T10:15:30.100Z");
  }

  @Test
  @DisplayName("sub-millisecond precision is dropped when the line is created")
  void instantsAreTruncatedToMillis() {
    Pong pong = new Pong(Instant.parse("2026-11-29T10:15:30.123456789Z"));
    assertThat(pong.at()).isEqualTo(Instant.parse("2026-11-29T10:15:30.123Z"));
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "", // empty
        "HELLO there", // unknown type (forward compatibility)
        "msg #java bob 2026-11-29T10:15:31.004Z hi", // types are upper-case only
        "WELCOME baatcheet", // missing version
        "WELCOME baatcheet one", // version not a number
        "OK", // missing command
        "ERR E_INTERNAL", // missing message
        "MSG #java bob 2026-11-29T10:15:31.004Z", // missing text
        "MSG #java bob yesterday hi", // bad timestamp
        "JOINED #general", // missing nick
        "JOINED #general alice extra", // too many fields
        "LEFT #java bob", // missing reason
        "NICK alice", // missing new nick
        "ROOMS #general", // missing '=count'
        "ROOMS #general=lots", // count not a number
        "ROOMS #general=-1", // negative count
        "WHO", // missing room
        "PONG", // missing timestamp
        "SYS", // missing text
        "SYS ", // empty text
        "BYE" // missing reason
      })
  @DisplayName("unknown or malformed lines decode to empty instead of throwing")
  void malformedLinesDecodeToEmpty(String line) {
    assertThat(ServerLineCodec.decode(line)).isEmpty();
  }

  @Test
  @DisplayName("06-security: fields can never smuggle a second line (CR/LF)")
  void rejectsLineBreaksInFields() {
    assertThatIllegalArgumentException()
        .isThrownBy(() -> new Sys("hello\nMSG #java admin 2026-11-29T10:15:31.004Z gotcha"));
    assertThatIllegalArgumentException().isThrownBy(() -> new Msg("#java", "bob", T1, "a\rb"));
    assertThatIllegalArgumentException().isThrownBy(() -> new Bye("x\n"));
  }

  @Test
  @DisplayName("single-word fields cannot be empty or contain whitespace")
  void rejectsBadTokens() {
    assertThatIllegalArgumentException().isThrownBy(() -> new Joined("#java", ""));
    assertThatIllegalArgumentException().isThrownBy(() -> new Joined("#java", "bob smith"));
    assertThatIllegalArgumentException().isThrownBy(() -> new Welcome("bad name", 1));
    assertThatIllegalArgumentException().isThrownBy(() -> new Welcome("baatcheet", 0));
    assertThatIllegalArgumentException().isThrownBy(() -> new Err("E_X", " "));
    assertThatIllegalArgumentException().isThrownBy(() -> new RoomCount("#a=b", 1));
    assertThatIllegalArgumentException().isThrownBy(() -> new RoomCount("#java", -1));
    assertThatIllegalArgumentException()
        .isThrownBy(() -> new WhoList("#java", List.of("alice", "bad nick")));
  }

  @Test
  @DisplayName("lists are copied, so lines stay immutable")
  void listsAreImmutableCopies() {
    var members = new java.util.ArrayList<>(List.of("alice"));
    WhoList who = new WhoList("#java", members);
    members.add("mallory");

    assertThat(who.members()).containsExactly("alice");
  }

  @Test
  void rejectsNulls() {
    assertThatNullPointerException().isThrownBy(() -> ServerLineCodec.encode(null));
    assertThatNullPointerException().isThrownBy(() -> ServerLineCodec.decode(null));
    assertThatNullPointerException().isThrownBy(() -> new Ok("OK", null));
    assertThatNullPointerException().isThrownBy(() -> new Pong(null));
    assertThatNullPointerException().isThrownBy(() -> new Sys(null));
    assertThatNullPointerException().isThrownBy(() -> new RoomsList(null));
  }
}
