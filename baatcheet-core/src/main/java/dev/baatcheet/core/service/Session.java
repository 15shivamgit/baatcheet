package dev.baatcheet.core.service;

import dev.baatcheet.core.domain.Nickname;
import dev.baatcheet.core.domain.RoomName;
import dev.baatcheet.core.port.SessionSink;
import dev.baatcheet.core.ratelimit.TokenBucket;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * One connected client as seen by the core. Created by {@link ChatService#connect}.
 *
 * <p>Thread-safety: public getters may be called from any thread. All state changes happen inside
 * {@link DefaultChatService} while holding {@link #lock}, so operations on one session are
 * serialized even when triggered from different threads (e.g. the session's own reader thread and a
 * broadcaster disconnecting it as a slow consumer). Equality is identity.
 */
public final class Session {

  /** Guards state changes; held by {@link DefaultChatService}, never by other code. */
  final Object lock = new Object();

  private final long id;
  private final SessionSink sink;
  private final TokenBucket rateLimiter; // used only while holding `lock`
  private final List<RoomName> rooms = new CopyOnWriteArrayList<>(); // join order
  private volatile Nickname nickname; // null until registered
  private volatile RoomName activeRoom; // null when not in any room
  private volatile boolean closed;

  Session(long id, SessionSink sink, TokenBucket rateLimiter) {
    this.id = id;
    this.sink = sink;
    this.rateLimiter = rateLimiter;
  }

  /** Unique, increasing id (useful for logs). */
  public long id() {
    return id;
  }

  public Optional<Nickname> nickname() {
    return Optional.ofNullable(nickname);
  }

  public boolean isRegistered() {
    return nickname != null;
  }

  /** The room plain text goes to (FR-106), if any. */
  public Optional<RoomName> activeRoom() {
    return Optional.ofNullable(activeRoom);
  }

  /** Rooms this session is in, in join order (snapshot). */
  public List<RoomName> rooms() {
    return List.copyOf(rooms);
  }

  public boolean isClosed() {
    return closed;
  }

  @Override
  public String toString() {
    return "Session[id=" + id + ", nick=" + nickname + "]";
  }

  // ---- state changes: only called by DefaultChatService while holding `lock` ----

  SessionSink sink() {
    return sink;
  }

  TokenBucket rateLimiter() {
    return rateLimiter;
  }

  boolean isMemberOf(RoomName room) {
    return rooms.contains(room);
  }

  void setNickname(Nickname nickname) {
    this.nickname = nickname;
  }

  void markClosed() {
    closed = true;
  }

  void setActiveRoom(RoomName room) {
    activeRoom = room;
  }

  void joined(RoomName room) {
    rooms.add(room);
    activeRoom = room;
  }

  /** FR-105: if the active room was left, fall back to the most recently joined remaining room. */
  void left(RoomName room) {
    rooms.remove(room);
    if (room.equals(activeRoom)) {
      activeRoom = rooms.isEmpty() ? null : rooms.getLast();
    }
  }

  void clearRooms() {
    rooms.clear();
    activeRoom = null;
  }
}
