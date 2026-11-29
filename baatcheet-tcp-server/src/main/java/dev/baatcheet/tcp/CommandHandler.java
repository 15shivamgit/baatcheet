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
import java.time.Duration;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

/**
 * Turns one client line into {@link ChatService} calls and direct responses (T1.09,
 * docs/specs/04-protocol.md §1.2).
 *
 * <p>Events caused by a command (e.g. {@code JOINED}, {@code MSG}) reach the client through its
 * {@code SessionSink}; only responses with no natural event ({@code OK}, {@code ERR}, {@code WHO},
 * {@code ROOMS}, {@code PONG}, help, stats) are sent here. Rule violations become {@code ERR <code>
 * <message>}.
 *
 * <p>Logging (NFR-07): registrations, renames, joins and leaves at INFO; the command <em>type</em>
 * at DEBUG. Message text and command arguments are never logged. Thread-safe (stateless apart from
 * its collaborators); called by each connection's reader thread.
 */
final class CommandHandler {

  private static final Logger log = LoggerFactory.getLogger(CommandHandler.class);

  private final ChatService chat;
  private final Clock clock;
  private final ServerStats stats;

  CommandHandler(ChatService chat, Clock clock, ServerStats stats) {
    this.chat = Objects.requireNonNull(chat, "chat");
    this.clock = Objects.requireNonNull(clock, "clock");
    this.stats = Objects.requireNonNull(stats, "stats");
  }

  void handle(Session session, String line, Responder out) {
    try {
      Optional<Command> command = CommandParser.parse(line);
      if (command.isPresent()) {
        log.debug("Command {}", command.get().getClass().getSimpleName());
        dispatch(session, command.get(), out);
      }
    } catch (CommandParseException e) {
      out.send(new ServerLine.Err(e.code(), e.getMessage()));
    } catch (ChatException e) {
      if (e.code() == ErrorCode.E_RATE_LIMITED) {
        log.debug("Rate limited");
      }
      out.send(new ServerLine.Err(e.code().code(), e.getMessage()));
    }
  }

  private void dispatch(Session session, Command command, Responder out) {
    if (!session.isRegistered() && !allowedBeforeRegistration(command)) {
      throw new ChatException(ErrorCode.E_NOT_REGISTERED);
    }
    switch (command) {
      case Command.Nick(var name) -> nick(session, name, out);
      case Command.Join(var room) -> join(session, room, out);
      case Command.Leave(var room) -> {
        // Log the validated name, never the raw argument (log injection).
        String name =
            room.map(r -> RoomName.parse(r).value())
                .orElseGet(() -> session.activeRoom().map(RoomName::value).orElse("-"));
        chat.leave(session, room);
        log.info("Left {}", name);
      }
      case Command.Say(var text) -> {
        chat.say(session, text);
        stats.messageSent();
      }
      case Command.Me(var action) -> {
        chat.action(session, action);
        stats.messageSent();
      }
      case Command.Msg(var to, var text) -> {
        chat.privateMessage(session, to, text);
        stats.messageSent();
      }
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
      case Command.Stats() -> out.send(new ServerLine.Sys(describeStats(session)));
      case Command.Quit(var reason) -> out.quit(reason.orElse("quit"));
    }
  }

  private void nick(Session session, String name, Responder out) {
    Optional<Nickname> before = session.nickname();
    NickResult result = chat.setNickname(session, name);
    Nickname now = session.nickname().orElseThrow();
    MDC.put("user", now.value()); // reader thread: the following log lines carry the new name
    out.send(ok("NICK", now.value()));
    switch (result) {
      case REGISTERED -> {
        log.info("Registered as {}", now.value());
        join(session, RoomName.GENERAL.value(), out); // FR-103, after OK NICK as in §1.5
      }
      case CHANGED -> log.info("Renamed {} -> {}", before.orElseThrow().value(), now.value());
      case UNCHANGED -> {}
    }
  }

  private void join(Session session, String room, Responder out) {
    String name = RoomName.parse(room).value();
    if (chat.join(session, room) == JoinResult.SWITCHED) {
      out.send(ok("JOIN", name));
    } else {
      log.info("Joined {}", name); // JOINED itself arrives as an event
    }
  }

  /** FR-119: {@code uptime=0h05m12s sessions=2 rooms=3 messages=120 msgRate=0.4/s}. */
  private String describeStats(Session session) {
    ServerStats.Snapshot s = stats.snapshot();
    Duration up = s.uptime();
    return String.format(
        Locale.ROOT,
        "uptime=%dh%02dm%02ds sessions=%d rooms=%d messages=%d msgRate=%.1f/s",
        up.toHours(),
        up.toMinutesPart(),
        up.toSecondsPart(),
        s.activeConnections(),
        chat.listRooms(session).size(),
        s.messages(),
        s.messagesPerSecond());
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
