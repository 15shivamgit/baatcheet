package dev.baatcheet.tcp;

import static org.assertj.core.api.Assertions.assertThat;

import dev.baatcheet.core.event.ChatEvent;
import dev.baatcheet.core.event.ServerNotice;
import dev.baatcheet.core.port.SessionSink;
import dev.baatcheet.core.ratelimit.RateLimit;
import dev.baatcheet.core.service.DefaultChatService;
import dev.baatcheet.core.service.Session;
import dev.baatcheet.protocol.ServerLine;
import dev.baatcheet.protocol.ServerLineCodec;
import dev.baatcheet.protocol.command.CommandType;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * T1.09 — exact line sequences a client sees for each command, without sockets. Uses the real
 * {@link DefaultChatService}; a fake client records both events and direct responses in order.
 */
class CommandHandlerTest {

  private static final Instant NOW = Instant.parse("2026-11-29T10:15:30.123Z");
  private static final String TS = "2026-11-29T10:15:30.123Z";

  private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
  private final DefaultChatService chat =
      new DefaultChatService(clock, RateLimit.UNLIMITED, System::nanoTime);
  private final AtomicLong nanos = new AtomicLong();
  private final ServerStats stats = new ServerStats(nanos::get);
  private final CommandHandler handler = new CommandHandler(chat, clock, stats);

  /** Records what would be written to the socket, in order. */
  private static final class FakeClient implements SessionSink, Responder {
    final List<String> lines = new ArrayList<>();
    String quitReason;
    Session session;

    @Override
    public synchronized boolean deliver(ChatEvent event) {
      lines.add(ServerLineCodec.encode(EventLines.toLine(event)));
      return true;
    }

    @Override
    public void close(String reason) {}

    @Override
    public synchronized void send(ServerLine line) {
      lines.add(ServerLineCodec.encode(line));
    }

    @Override
    public void quit(String reason) {
      quitReason = reason;
    }

    synchronized List<String> drain() {
      List<String> copy = List.copyOf(lines);
      lines.clear();
      return copy;
    }
  }

  private FakeClient client() {
    FakeClient c = new FakeClient();
    c.session = chat.connect(c);
    return c;
  }

  private FakeClient registered(String nick) {
    FakeClient c = client();
    handle(c, "/nick " + nick);
    c.drain();
    return c;
  }

  private void handle(FakeClient c, String line) {
    handler.handle(c.session, line, c);
  }

  @Test
  @DisplayName("FR-102/FR-103: /nick -> OK NICK, then auto-join #general (spec §1.5 order)")
  void nickRegistersAndJoinsGeneral() {
    FakeClient alice = client();
    handle(alice, "/nick alice");
    assertThat(alice.drain()).containsExactly("OK NICK alice", "JOINED #general alice");
  }

  @Test
  @DisplayName("FR-102: commands other than nick/help/ping/quit need registration")
  void requiresRegistration() {
    FakeClient c = client();
    for (String line : List.of("hello?", "/join #java", "/who", "/rooms", "/msg bob hi")) {
      handle(c, line);
    }
    assertThat(c.drain())
        .hasSize(5)
        .allMatch(l -> l.equals("ERR E_NOT_REGISTERED Use /nick <name> first"));

    handle(c, "/ping");
    assertThat(c.drain()).containsExactly("PONG " + TS);
    handle(c, "/quit");
    assertThat(c.quitReason).isEqualTo("quit");
  }

  @Test
  @DisplayName("parse and rule errors become ERR lines")
  void errorsBecomeErrLines() {
    registered("alice");
    FakeClient bob = client();

    handle(bob, "/nick ALICE");
    handle(bob, "/nick x");
    handle(bob, "/foo");
    handle(bob, "/nick");
    assertThat(bob.drain())
        .containsExactly(
            "ERR E_NICK_TAKEN Nickname 'ALICE' is already in use",
            "ERR E_NICK_INVALID Nickname must be 3-20 characters: a letter, then letters, digits or '_'",
            "ERR E_UNKNOWN_COMMAND Unknown command '/foo'. Try /help",
            "ERR E_BAD_ARGS Usage: /nick <name>");
  }

  @Test
  @DisplayName("FR-104/107/106/111: join, switch, say, /me, // escape")
  void roomFlow() {
    FakeClient alice = registered("alice");
    FakeClient bob = registered("bob");
    alice.drain(); // "JOINED #general bob"

    handle(alice, "/join #Java");
    handle(bob, "/join #java");
    handle(alice, "/join #general"); // already a member -> switch
    handle(alice, "/join #java");
    handle(alice, "hello bob");
    handle(alice, "/me waves");
    handle(alice, "//shrug");

    assertThat(alice.drain())
        .containsExactly(
            "JOINED #java alice",
            "JOINED #java bob",
            "OK JOIN #general",
            "OK JOIN #java",
            "MSG #java alice " + TS + " hello bob",
            "ACTION #java alice " + TS + " waves",
            "MSG #java alice " + TS + " /shrug");
    assertThat(bob.drain()).contains("MSG #java alice " + TS + " hello bob");
  }

  @Test
  @DisplayName("FR-105/108/109: leave, rooms, who")
  void listsAndLeave() {
    FakeClient alice = registered("alice");
    FakeClient bob = registered("Bob");
    handle(alice, "/join #java");
    alice.drain();

    handle(alice, "/rooms");
    handle(alice, "/who #general");
    handle(alice, "/who");
    handle(alice, "/leave");
    handle(alice, "/who #nope");
    assertThat(alice.drain())
        .containsExactly(
            "ROOMS #general=2 #java=1",
            "WHO #general alice Bob",
            "WHO #java alice",
            "LEFT #java alice left",
            "ERR E_ROOM_NOT_FOUND Room #nope does not exist");
    assertThat(bob.drain()).isEmpty();
  }

  @Test
  @DisplayName("FR-110/115: private messages and nickname changes")
  void privateMessagesAndRename() {
    FakeClient alice = registered("alice");
    FakeClient bob = registered("bob");
    alice.drain(); // "JOINED #general bob"

    handle(alice, "/msg BOB want to pair on T1.08?");
    handle(alice, "/nick ally");
    handle(alice, "/msg zed hi");

    assertThat(alice.drain())
        .containsExactly(
            "PM alice bob " + TS + " want to pair on T1.08?",
            "NICK alice ally",
            "OK NICK ally",
            "ERR E_NO_SUCH_USER No such user 'zed'");
    assertThat(bob.drain())
        .containsExactly("PM alice bob " + TS + " want to pair on T1.08?", "NICK alice ally");
  }

  @Test
  @DisplayName("FR-112: /help lists every command, then OK HELP")
  void help() {
    FakeClient c = client(); // allowed before registration
    handle(c, "/help");

    List<String> lines = c.drain();
    assertThat(lines).hasSize(CommandType.values().length + 2);
    assertThat(lines.getFirst())
        .startsWith("SYS /nick <name>")
        .endsWith("Choose or change your nickname");
    assertThat(lines.getLast()).isEqualTo("OK HELP");
  }

  @Test
  @DisplayName("FR-113/119: /quit with reason, /stats")
  void quitAndStats() {
    FakeClient alice = registered("alice");
    nanos.addAndGet(Duration.ofSeconds(3725).toNanos()); // 1h 02m 05s of uptime

    for (int i = 0; i < 4; i++) {
      handle(alice, "hi " + i);
    }
    handle(alice, "/me waves");
    handle(alice, "/msg alice note to self");
    handle(alice, "x".repeat(2001)); // rejected: not counted
    alice.drain();

    handle(alice, "/stats");
    handle(alice, "/quit see you");

    // 6 accepted messages in the last minute -> 0.1/s; no real connections in this unit test
    assertThat(alice.drain())
        .containsExactly("SYS uptime=1h02m05s sessions=0 rooms=1 messages=6 msgRate=0.1/s");
    assertThat(alice.quitReason).isEqualTo("see you");
  }

  @Test
  void blankLinesAreIgnored() {
    FakeClient alice = registered("alice");
    handle(alice, "   ");
    assertThat(alice.drain()).isEmpty();
  }

  @Test
  @DisplayName("T1.14: an event is encoded once per broadcast and reused for every recipient")
  void encodingIsReusedForTheSameEvent() {
    var first = new ServerNotice("one");
    var equalButDifferent = new ServerNotice("one");

    byte[] a = EventLines.wire(first);
    assertThat(EventLines.wire(first)).isSameAs(a); // same object -> cached bytes
    assertThat(EventLines.wire(equalButDifferent)).isEqualTo(a).isNotSameAs(a); // identity only
    assertThat(new String(EventLines.wire(new ServerNotice("two")), StandardCharsets.UTF_8))
        .isEqualTo("SYS two\n");
  }

  @Test
  void serverNoticeMapsToSys() {
    assertThat(EventLines.toLine(new ServerNotice("maintenance soon")))
        .isEqualTo(new ServerLine.Sys("maintenance soon"));
  }
}
