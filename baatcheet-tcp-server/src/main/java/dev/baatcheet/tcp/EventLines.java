package dev.baatcheet.tcp;

import dev.baatcheet.core.domain.ChatMessage;
import dev.baatcheet.core.domain.MessageType;
import dev.baatcheet.core.event.ChatEvent;
import dev.baatcheet.core.event.MemberJoined;
import dev.baatcheet.core.event.MemberLeft;
import dev.baatcheet.core.event.MessagePosted;
import dev.baatcheet.core.event.NickChanged;
import dev.baatcheet.core.event.PrivateMessage;
import dev.baatcheet.core.event.ServerNotice;
import dev.baatcheet.protocol.ServerLine;

/**
 * Translates core {@link ChatEvent}s into protocol {@link ServerLine}s — the adapter boundary
 * between the framework-free core and the text protocol (ADR-006). Thread-safe (stateless).
 */
final class EventLines {

  private EventLines() {}

  static ServerLine toLine(ChatEvent event) {
    return switch (event) {
      case MessagePosted(ChatMessage m) when m.type() == MessageType.ACTION ->
          new ServerLine.Action(m.room().value(), m.sender().value(), m.sentAt(), m.text().value());
      case MessagePosted(ChatMessage m) ->
          new ServerLine.Msg(m.room().value(), m.sender().value(), m.sentAt(), m.text().value());
      case PrivateMessage(var from, var to, var text, var at) ->
          new ServerLine.Pm(from.value(), to.value(), at, text.value());
      case MemberJoined(var room, var who) -> new ServerLine.Joined(room.value(), who.value());
      case MemberLeft(var room, var who, var reason) ->
          new ServerLine.Left(room.value(), who.value(), reason);
      case NickChanged(var oldNick, var newNick) ->
          new ServerLine.NickChanged(oldNick.value(), newNick.value());
      case ServerNotice(var text) -> new ServerLine.Sys(text);
    };
  }
}
