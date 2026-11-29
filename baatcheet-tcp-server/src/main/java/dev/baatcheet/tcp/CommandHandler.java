package dev.baatcheet.tcp;

import dev.baatcheet.core.domain.Nickname;
import dev.baatcheet.core.domain.RoomName;
import dev.baatcheet.core.error.ChatException;
import dev.baatcheet.core.error.ErrorCode;
import dev.baatcheet.core.service.ChatService;
import dev.baatcheet.core.service.ChatService.JoinResult;
import dev.baatcheet.core.service.ChatService.NickResult;
import dev.baatcheet.core.service.RoomMembers;
import dev.baatcheet.core.service.Session;
import dev.baatcheet.protocol.CommandParseException;
import dev.baatcheet.protocol.CommandParser;
import dev.baatcheet.protocol.ServerLine;
import dev.baatcheet.protocol.command.Command;
import dev.baatcheet.protocol.command.CommandType;
import java.time.Clock;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Turns one client line into {@link ChatService} calls and direct responses (T1.09,
 * docs/specs/04-protocol.md §1.2).
 *
 * <p>Events caused by a command (e.g. {@code JOINED}, {@code MSG}) reach the client through its
 * {@code SessionSink}; only responses with no natural event ({@code OK}, {@code ERR}, {@code WHO},
 * {@code ROOMS}, {@code PONG}, help) are sent here. Rule violations become {@code ERR <code>
 * <message>}. Thread-safe (stateless apart from its collaborators); called by each connection's
 * reader thread.
 */
final class CommandHandler {

  private final ChatService chat;
  private final Clock clock;
  private final Supplier<String> stats;

  /**
   * @param stats produces the text of the {@code /stats} reply
   */
  CommandHandler(ChatService chat, Clock clock, Supplier<String> stats) {
    this.chat = Objects.requireNonNull(chat, "chat");
    this.clock = Objects.requireNonNull(clock, "clock");
    this.stats = Objects.requireNonNull(stats, "stats");
  }

  void handle(Session session, String line, Responder out) {
    try {
      Optional<Command> command = CommandParser.parse(line);
      if (command.isPresent()) {
        dispatch(session, command.get(), out);
      }
    } catch (CommandParseException e) {
      out.send(new ServerLine.Err(e.code(), e.getMessage()));
    } catch (ChatException e) {
      out.send(new ServerLine.Err(e.code().code(), e.getMessage()));
    }
  }

  private void dispatch(Session session, Command command, Responder out) {
    if (!session.isRegistered() && !allowedBeforeRegistration(command)) {
      throw new ChatException(ErrorCode.E_NOT_REGISTERED);
    }
    switch (command) {
      case Command.Nick(var name) -> nick(session, name, out);
      case Command.Join(var room) -> {
        if (chat.join(session, room) == JoinResult.SWITCHED) {
          out.send(ok("JOIN", RoomName.parse(room).value()));
        } // JOINED arrives as an event otherwise
      }
      case Command.Leave(var room) -> chat.leave(session, room);
      case Command.Say(var text) -> chat.say(session, text);
      case Command.Me(var action) -> chat.action(session, action);
      case Command.Msg(var to, var text) -> chat.privateMessage(session, to, text);
      case Command.Rooms() ->
          out.send(
              new ServerLine.RoomsList(
                  chat.listRooms(session).stream()
                      .map(r -> new ServerLine.RoomCount(r.room().value(), r.members()))
                      .toList()));
      case Command.Who(var room) -> {
        RoomMembers members = chat.listMembers(session, room);
        out.send(
            new ServerLine.WhoList(
                members.room().value(), members.members().stream().map(Nickname::value).toList()));
      }
      case Command.Help() -> help(out);
      case Command.Ping() -> out.send(new ServerLine.Pong(clock.instant()));
      case Command.Stats() -> out.send(new ServerLine.Sys(stats.get()));
      case Command.Quit(var reason) -> out.quit(reason.orElse("quit"));
    }
  }

  private void nick(Session session, String name, Responder out) {
    NickResult result = chat.setNickname(session, name);
    out.send(ok("NICK", session.nickname().orElseThrow().value()));
    if (result == NickResult.REGISTERED) {
      chat.join(session, RoomName.GENERAL.value()); // FR-103, after OK NICK as in §1.5
    }
  }

  private static void help(Responder out) {
    for (CommandType type : CommandType.values()) {
      out.send(new ServerLine.Sys("%-20s %s".formatted(type.usage(), type.description())));
    }
    out.send(new ServerLine.Sys("%-20s %s".formatted("<text>", "Send text to your active room")));
    out.send(ok("HELP", null));
  }

  private static boolean allowedBeforeRegistration(Command command) {
    return command instanceof Command.Nick
        || command instanceof Command.Help
        || command instanceof Command.Ping
        || command instanceof Command.Quit;
  }

  private static ServerLine.Ok ok(String command, String detail) {
    return new ServerLine.Ok(command, Optional.ofNullable(detail));
  }
}
