package dev.baatcheet.protocol.command;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class CommandTypeTest {

  @ParameterizedTest
  @EnumSource(CommandType.class)
  @DisplayName("FR-112: every command has a usage line and a description for /help")
  void everyCommandIsDocumented(CommandType type) {
    assertThat(type.usage()).startsWith("/" + type.commandName());
    assertThat(type.description()).isNotBlank();
    assertThat(CommandType.byName(type.commandName())).contains(type);
  }

  @Test
  void lookupIsExactLowercase() {
    assertThat(CommandType.byName("join")).contains(CommandType.JOIN);
    assertThat(CommandType.byName("JOIN")).isEmpty(); // the parser lower-cases first
    assertThat(CommandType.byName("nope")).isEmpty();
  }

  @Test
  @DisplayName("04-protocol §1.2: the command set matches the spec")
  void commandSetMatchesSpec() {
    assertThat(CommandType.values())
        .extracting(CommandType::commandName)
        .containsExactly(
            "nick", "join", "leave", "msg", "me", "rooms", "who", "help", "ping", "stats", "quit");
  }
}
