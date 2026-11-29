package dev.baatcheet.cli;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.Duration;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class ClientOptionsTest {

  @Test
  void defaults() {
    ClientOptions o = ClientOptions.parse(new String[0], true);
    assertThat(o)
        .isEqualTo(
            new ClientOptions("localhost", 5555, Optional.empty(), true, Duration.ofSeconds(60)));
  }

  @Test
  void parsesAllOptions() {
    ClientOptions o =
        ClientOptions.parse(new String[] {"--host=chat.lan", "--port=6000", "--nick=alice"}, true);
    assertThat(o.host()).isEqualTo("chat.lan");
    assertThat(o.port()).isEqualTo(6000);
    assertThat(o.nick()).contains("alice");
  }

  @Test
  void colourFollowsTerminalUnlessOverridden() {
    assertThat(ClientOptions.parse(new String[0], false).color()).isFalse();
    assertThat(ClientOptions.parse(new String[] {"--no-color"}, true).color()).isFalse();
    assertThat(ClientOptions.parse(new String[] {"--color"}, false).color()).isTrue();
  }

  @Test
  void rejectsBadArguments() {
    assertThatIllegalArgumentException()
        .isThrownBy(() -> ClientOptions.parse(new String[] {"--colour"}, true))
        .withMessage("Unknown option '--colour'");
    assertThatIllegalArgumentException()
        .isThrownBy(() -> ClientOptions.parse(new String[] {"--port=abc"}, true))
        .withMessageContaining("--port must be a number");
    assertThatIllegalArgumentException()
        .isThrownBy(() -> ClientOptions.parse(new String[] {"--port=0"}, true));
    assertThatIllegalArgumentException()
        .isThrownBy(() -> ClientOptions.parse(new String[] {"--nick="}, true))
        .withMessageContaining("needs a value");
  }

  @Test
  void detectsHelp() {
    assertThat(ClientOptions.wantsHelp(new String[] {"--nick=a", "--help"})).isTrue();
    assertThat(ClientOptions.wantsHelp(new String[] {"-h"})).isTrue();
    assertThat(ClientOptions.wantsHelp(new String[] {"--nick=a"})).isFalse();
    assertThat(ClientOptions.USAGE).contains("--host", "--port", "--nick", "--no-color");
  }
}
