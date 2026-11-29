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
import dev.baatcheet.protocol.ServerLineCodec;
import java.nio.charset.StandardCharsets;

/**
 * Translates core {@link ChatEvent}s into protocol {@link ServerLine}s — the adapter boundary
 * between the framework-free core and the text protocol (ADR-006). Thread-safe.
 */
final class EventLines {

  /** The last event this thread encoded, and its wire bytes. */
  private record Encoded(ChatEvent event, byte[] wire) {}

  /**
   * A broadcast hands the <em>same</em> event object to every member's sink, one after another on
   * the same thread (under the room lock). Remembering the last encoding per thread turns 100
   * encodings for a 100-member room into one (found by the T1.14 stress test, where per-recipient
   * encoding kept ~4 cores busy). Holds two references per thread; identity comparison only.
   */
  private static final ThreadLocal<Encoded> LAST = new ThreadLocal<>();

  private EventLines() {}

  /**
   * The UTF-8 bytes of an event's line, newline included, encoded once per broadcast. The array is
   * shared by every recipient's queue and must never be modified.
   */
  static byte[] wire(ChatEvent event) {
    Encoded last = LAST.get();
    if (last != null && last.event() == event) {
      return last.wire();
    }
    byte[] wire = wire(toLine(event));
    LAST.set(new Encoded(event, wire));
    return wire;
  }

  /** The UTF-8 bytes of a line, newline included. */
  static byte[] wire(ServerLine line) {
    return (ServerLineCodec.encode(line) + "\n").getBytes(StandardCharsets.UTF_8);
  }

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
