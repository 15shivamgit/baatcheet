package dev.baatcheet.core.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import dev.baatcheet.core.domain.ChatMessage;
import dev.baatcheet.core.domain.MessageText;
import dev.baatcheet.core.domain.MessageType;
import dev.baatcheet.core.domain.Nickname;
import dev.baatcheet.core.domain.RoomName;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ChatEventTest {

  private static final Instant T = Instant.parse("2026-11-29T10:15:30.123Z");
  private static final Nickname ALICE = new Nickname("alice");
  private static final Nickname BOB = new Nickname("bob");
  private static final RoomName JAVA = RoomName.parse("#java");

  /**
   * Mirrors how transport adapters render events. There is no {@code default} branch: if a new
   * event type is added to the sealed interface, this stops compiling (that is the point).
   */
  private static String render(ChatEvent event) {
    return switch (event) {
      case MessagePosted(var m) when m.type() == MessageType.ACTION ->
          "ACTION %s %s %s".formatted(m.room(), m.sender(), m.text());
      case MessagePosted(var m) -> "MSG %s %s %s".formatted(m.room(), m.sender(), m.text());
      case PrivateMessage(var from, var to, var text, _) -> "PM %s %s %s".formatted(from, to, text);
      case MemberJoined(var room, var who) -> "JOINED %s %s".formatted(room, who);
      case MemberLeft(var room, var who, var reason) ->
          "LEFT %s %s %s".formatted(room, who, reason);
      case NickChanged(var oldNick, var newNick) -> "NICK %s %s".formatted(oldNick, newNick);
      case ServerNotice(var text) -> "SYS " + text;
    };
  }

  @Test
  @DisplayName("every event type can be handled by an exhaustive switch")
  void exhaustiveSwitchCoversAllEvents() {
    List<ChatEvent> events =
        List.of(
            new MessagePosted(message(MessageType.TEXT, "hello")),
            new MessagePosted(message(MessageType.ACTION, "waves")),
            new PrivateMessage(ALICE, BOB, MessageText.of("psst"), T),
            new MemberJoined(JAVA, ALICE),
            new MemberLeft(JAVA, ALICE, MemberLeft.QUIT),
            new NickChanged(ALICE, BOB),
            new ServerNotice("Server is shutting down"));

    assertThat(events.stream().map(ChatEventTest::render))
        .containsExactly(
            "MSG #java alice hello",
            "ACTION #java alice waves",
            "PM alice bob psst",
            "JOINED #java alice",
            "LEFT #java alice quit",
            "NICK alice bob",
            "SYS Server is shutting down");
  }

  @Test
  @DisplayName("06-security §2.3: user-supplied quit reasons are sanitized")
  void memberLeftSanitizesReason() {
    MemberLeft left = new MemberLeft(JAVA, ALICE, "  bye\u001B[2J  ");
    assertThat(left.reason()).isEqualTo("bye[2J");
  }

  @Test
  void memberLeftRejectsBlankReason() {
    assertThatIllegalArgumentException().isThrownBy(() -> new MemberLeft(JAVA, ALICE, " \u0007 "));
  }

  @Test
  void serverNoticeRejectsBlankText() {
    assertThatIllegalArgumentException().isThrownBy(() -> new ServerNotice("  "));
  }

  @Test
  @DisplayName("all event and message fields are required")
  void rejectsNullFields() {
    MessageText text = MessageText.of("x");
    assertThatNullPointerException()
        .isThrownBy(() -> new ChatMessage(null, ALICE, MessageType.TEXT, text, T));
    assertThatNullPointerException()
        .isThrownBy(() -> new ChatMessage(JAVA, null, MessageType.TEXT, text, T));
    assertThatNullPointerException().isThrownBy(() -> new ChatMessage(JAVA, ALICE, null, text, T));
    assertThatNullPointerException()
        .isThrownBy(() -> new ChatMessage(JAVA, ALICE, MessageType.TEXT, null, T));
    assertThatNullPointerException()
        .isThrownBy(() -> new ChatMessage(JAVA, ALICE, MessageType.TEXT, text, null));
    assertThatNullPointerException().isThrownBy(() -> new MessagePosted(null));
    assertThatNullPointerException().isThrownBy(() -> new PrivateMessage(null, BOB, text, T));
    assertThatNullPointerException().isThrownBy(() -> new PrivateMessage(ALICE, null, text, T));
    assertThatNullPointerException().isThrownBy(() -> new PrivateMessage(ALICE, BOB, null, T));
    assertThatNullPointerException().isThrownBy(() -> new PrivateMessage(ALICE, BOB, text, null));
    assertThatNullPointerException().isThrownBy(() -> new MemberJoined(null, ALICE));
    assertThatNullPointerException().isThrownBy(() -> new MemberJoined(JAVA, null));
    assertThatNullPointerException().isThrownBy(() -> new MemberLeft(null, ALICE, "left"));
    assertThatNullPointerException().isThrownBy(() -> new MemberLeft(JAVA, null, "left"));
    assertThatNullPointerException().isThrownBy(() -> new MemberLeft(JAVA, ALICE, null));
    assertThatNullPointerException().isThrownBy(() -> new NickChanged(null, BOB));
    assertThatNullPointerException().isThrownBy(() -> new NickChanged(ALICE, null));
    assertThatNullPointerException().isThrownBy(() -> new ServerNotice(null));
  }

  private static ChatMessage message(MessageType type, String text) {
    return new ChatMessage(JAVA, ALICE, type, MessageText.of(text), T);
  }
}
