package dev.baatcheet.core.service;

import dev.baatcheet.core.domain.ChatMessage;
import dev.baatcheet.core.domain.MessageText;
import dev.baatcheet.core.domain.MessageType;
import dev.baatcheet.core.domain.Nickname;
import dev.baatcheet.core.domain.RoomName;
import dev.baatcheet.core.domain.TextSanitizer;
import dev.baatcheet.core.error.ChatException;
import dev.baatcheet.core.error.ErrorCode;
import dev.baatcheet.core.event.ChatEvent;
import dev.baatcheet.core.event.MemberJoined;
import dev.baatcheet.core.event.MemberLeft;
import dev.baatcheet.core.event.MessagePosted;
import dev.baatcheet.core.event.NickChanged;
import dev.baatcheet.core.event.PrivateMessage;
import dev.baatcheet.core.port.SessionSink;
import dev.baatcheet.core.ratelimit.RateLimit;
import dev.baatcheet.core.ratelimit.TokenBucket;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

/**
 * In-memory {@link ChatService} for Phase 1 (docs/specs/02-architecture.md §4.2,
 * docs/specs/03-data-model.md §3).
 *
 * <h2>Concurrency design</h2>
 *
 * <ul>
 *   <li>Nicknames: {@code ConcurrentHashMap.putIfAbsent} gives atomic, lock-free uniqueness.
 *   <li>Rooms: {@code computeIfAbsent} creates rooms; empty rooms are marked dead under the room
 *       lock and removed with {@code remove(key, value)}, and joins retry on a dead room (see
 *       {@link Room}).
 *   <li>Lock order: <b>session lock → room lock</b>. Every operation on a session holds that
 *       session's lock, so operations on one session never interleave. A thread never holds two
 *       session locks and never takes a session lock while holding a room lock, so there is no
 *       deadlock.
 *   <li>Slow consumers found during delivery are disconnected only after all locks are released.
 * </ul>
 *
 * Thread-safe.
 */
public final class DefaultChatService implements ChatService {

  private static final int MAX_REASON_CODE_POINTS = 200;

  private final Clock clock;
  private final RateLimit rateLimit;
  private final LongSupplier nanoTime;
  private final AtomicLong sessionIds = new AtomicLong();
  private final ConcurrentMap<String, Session> sessionsByNick = new ConcurrentHashMap<>();
  private final ConcurrentMap<RoomName, Room> rooms = new ConcurrentHashMap<>();

  /** System UTC clock and the default rate limit (5 msg/s, burst 10). */
  public DefaultChatService() {
    this(Clock.systemUTC());
  }

  /** The given clock for message timestamps and the default rate limit. */
  public DefaultChatService(Clock clock) {
    this(clock, RateLimit.DEFAULT, System::nanoTime);
  }

  /**
   * Fully configurable constructor.
   *
   * @param clock source of message timestamps (wall clock)
   * @param rateLimit per-session limit for messages, actions and private messages
   * @param nanoTime monotonic time source for rate limiting, normally {@code System::nanoTime}
   */
  public DefaultChatService(Clock clock, RateLimit rateLimit, LongSupplier nanoTime) {
    this.clock = Objects.requireNonNull(clock, "clock");
    this.rateLimit = Objects.requireNonNull(rateLimit, "rateLimit");
    this.nanoTime = Objects.requireNonNull(nanoTime, "nanoTime");
    rooms.put(RoomName.GENERAL, new Room(RoomName.GENERAL, true)); // FR-116: always exists
  }

  @Override
  public Session connect(SessionSink sink) {
    Objects.requireNonNull(sink, "sink");
    return new Session(sessionIds.incrementAndGet(), sink, new TokenBucket(rateLimit, nanoTime));
  }

  @Override
  public NickResult setNickname(Session session, String rawNickname) {
    Nickname nick = new Nickname(Objects.requireNonNull(rawNickname, "rawNickname"));
    List<Session> slow = new ArrayList<>();
    NickResult result;
    synchronized (session.lock) {
      requireOpen(session);
      Optional<Nickname> current = session.nickname();
      if (current.isPresent() && current.get().equals(nick)) {
        return NickResult.UNCHANGED;
      }
      boolean onlyCaseChanges = current.isPresent() && current.get().key().equals(nick.key());
      if (!onlyCaseChanges) {
        Session holder = sessionsByNick.putIfAbsent(nick.key(), session);
        if (holder != null) {
          throw new ChatException(
              ErrorCode.E_NICK_TAKEN, "Nickname '%s' is already in use".formatted(nick.value()));
        }
        current.ifPresent(old -> sessionsByNick.remove(old.key(), session));
      }
      session.setNickname(nick);
      if (current.isEmpty()) {
        result = NickResult.REGISTERED;
      } else {
        notifyRoomMates(session, new NickChanged(current.get(), nick), slow);
        result = NickResult.CHANGED;
      }
    }
    disconnectSlow(slow);
    return result;
  }

  @Override
  public JoinResult join(Session session, String rawRoom) {
    Objects.requireNonNull(rawRoom, "rawRoom");
    List<Session> slow = new ArrayList<>();
    JoinResult result;
    synchronized (session.lock) {
      Nickname nick = requireRegistered(session);
      RoomName name = RoomName.parse(rawRoom);
      if (session.isMemberOf(name)) {
        session.setActiveRoom(name);
        result = JoinResult.SWITCHED;
      } else {
        ChatEvent joined = new MemberJoined(name, nick);
        while (true) {
          Room room = rooms.computeIfAbsent(name, n -> new Room(n, false));
          if (room.tryAdd(session, joined, slow)) {
            break;
          }
          rooms.remove(name, room); // it died after we looked it up: drop it and retry
        }
        session.joined(name);
        result = JoinResult.JOINED;
      }
    }
    disconnectSlow(slow);
    return result;
  }

  @Override
  public void leave(Session session, Optional<String> rawRoom) {
    Objects.requireNonNull(rawRoom, "rawRoom");
    List<Session> slow = new ArrayList<>();
    synchronized (session.lock) {
      Nickname nick = requireRegistered(session);
      RoomName name = roomOrActive(session, rawRoom);
      if (!session.isMemberOf(name)) {
        throw new ChatException(ErrorCode.E_NOT_IN_ROOM, "You are not in " + name);
      }
      removeFromRoom(session, name, new MemberLeft(name, nick, MemberLeft.LEFT), true, slow);
      session.left(name);
    }
    disconnectSlow(slow);
  }

  @Override
  public void say(Session session, String rawText) {
    post(session, MessageType.TEXT, rawText);
  }

  @Override
  public void action(Session session, String rawText) {
    post(session, MessageType.ACTION, rawText);
  }

  private void post(Session session, MessageType type, String rawText) {
    Objects.requireNonNull(rawText, "rawText");
    List<Session> slow = new ArrayList<>();
    synchronized (session.lock) {
      Nickname nick = requireRegistered(session);
      RoomName roomName =
          session.activeRoom().orElseThrow(() -> new ChatException(ErrorCode.E_NO_ACTIVE_ROOM));
      MessageText text = MessageText.of(rawText);
      requireWithinRateLimit(session);
      ChatMessage message = new ChatMessage(roomName, nick, type, text, clock.instant());
      registeredRoom(roomName).broadcast(new MessagePosted(message), slow);
    }
    disconnectSlow(slow);
  }

  @Override
  public void privateMessage(Session session, String rawRecipient, String rawText) {
    Objects.requireNonNull(rawRecipient, "rawRecipient");
    Objects.requireNonNull(rawText, "rawText");
    List<Session> slow = new ArrayList<>();
    synchronized (session.lock) {
      Nickname from = requireRegistered(session);
      Session recipient = findSession(rawRecipient);
      Nickname to = recipient.nickname().orElseThrow(() -> noSuchUser(rawRecipient));
      MessageText text = MessageText.of(rawText);
      requireWithinRateLimit(session);
      ChatEvent pm = new PrivateMessage(from, to, text, clock.instant());
      deliver(recipient, pm, slow);
      if (recipient != session) {
        deliver(session, pm, slow); // echo to the sender
      }
    }
    disconnectSlow(slow);
  }

  @Override
  public List<RoomInfo> listRooms(Session session) {
    requireRegistered(session);
    return rooms.values().stream()
        .map(room -> new RoomInfo(room.name(), room.size()))
        .sorted(Comparator.comparing(info -> info.room().value()))
        .toList();
  }

  @Override
  public RoomMembers listMembers(Session session, Optional<String> rawRoom) {
    Objects.requireNonNull(rawRoom, "rawRoom");
    requireRegistered(session);
    RoomName name = roomOrActive(session, rawRoom);
    Room room = rooms.get(name);
    if (room == null) {
      throw new ChatException(ErrorCode.E_ROOM_NOT_FOUND, "Room " + name + " does not exist");
    }
    List<Nickname> members =
        room.members().stream()
            .flatMap(member -> member.nickname().stream())
            .sorted(Comparator.comparing(Nickname::key).thenComparing(Nickname::value))
            .toList();
    return new RoomMembers(name, members);
  }

  @Override
  public void disconnect(Session session, String reason) {
    String cleanReason = cleanReason(reason);
    List<Session> slow = new ArrayList<>();
    synchronized (session.lock) {
      if (session.isClosed()) {
        return; // idempotent
      }
      session.markClosed();
      Optional<Nickname> nick = session.nickname();
      if (nick.isPresent()) {
        for (RoomName name : session.rooms()) {
          ChatEvent left = new MemberLeft(name, nick.get(), cleanReason);
          removeFromRoom(session, name, left, false, slow);
        }
        sessionsByNick.remove(nick.get().key(), session);
      }
      session.clearRooms();
    }
    session.sink().close(cleanReason); // outside all locks
    disconnectSlow(slow);
  }

  // ---- helpers ----

  private void removeFromRoom(
      Session session, RoomName name, ChatEvent left, boolean notifyLeaver, List<Session> slow) {
    Room room = rooms.get(name);
    if (room != null && room.remove(session, left, notifyLeaver, slow)) {
      rooms.remove(name, room); // FR-116: room is empty and dead
    }
  }

  /** Delivers to each distinct member of every room the session is in, and to the session. */
  private void notifyRoomMates(Session session, ChatEvent event, List<Session> slow) {
    Set<Session> recipients = new LinkedHashSet<>();
    recipients.add(session);
    for (RoomName name : session.rooms()) {
      recipients.addAll(registeredRoom(name).members());
    }
    recipients.forEach(recipient -> deliver(recipient, event, slow));
  }

  private static void deliver(Session recipient, ChatEvent event, List<Session> slow) {
    if (!recipient.sink().deliver(event)) {
      slow.add(recipient);
    }
  }

  /** Called with no locks held (lock-order rule). Each disconnect may find more slow sessions. */
  private void disconnectSlow(List<Session> slow) {
    for (Session s : new LinkedHashSet<>(slow)) {
      disconnect(s, MemberLeft.SLOW_CONSUMER);
    }
  }

  private Session findSession(String rawNickname) {
    Nickname nick;
    try {
      nick = new Nickname(rawNickname);
    } catch (ChatException invalid) {
      throw new ChatException(ErrorCode.E_NO_SUCH_USER); // an invalid name can't be connected
    }
    Session session = sessionsByNick.get(nick.key());
    if (session == null) {
      throw noSuchUser(rawNickname);
    }
    return session;
  }

  private static ChatException noSuchUser(String validNickname) {
    return new ChatException(ErrorCode.E_NO_SUCH_USER, "No such user '" + validNickname + "'");
  }

  /** A room the session is a member of; it cannot be unregistered while the member is in it. */
  private Room registeredRoom(RoomName name) {
    Room room = rooms.get(name);
    if (room == null) {
      throw new IllegalStateException("Room " + name + " missing although a member is in it");
    }
    return room;
  }

  private static RoomName roomOrActive(Session session, Optional<String> rawRoom) {
    return rawRoom
        .map(RoomName::parse)
        .orElseGet(() ->
            session.activeRoom().orElseThrow(() -> new ChatException(ErrorCode.E_NO_ACTIVE_ROOM)));
  }

  /**
   * Messages, actions and private messages share one bucket per session (06-security §2.1). Checked
   * after validation, so rejected input does not use up the allowance. Caller holds the session
   * lock (the bucket is not thread-safe).
   */
  private void requireWithinRateLimit(Session session) {
    if (!session.rateLimiter().tryConsume()) {
      throw new ChatException(
          ErrorCode.E_RATE_LIMITED,
          "Slow down: max %d messages per second".formatted(rateLimit.perSecond()));
    }
  }

  private static void requireOpen(Session session) {
    if (session.isClosed()) {
      throw new IllegalStateException(session + " is closed");
    }
  }

  private static Nickname requireRegistered(Session session) {
    requireOpen(session);
    return session.nickname().orElseThrow(() -> new ChatException(ErrorCode.E_NOT_REGISTERED));
  }

  /** Sanitized, trimmed, at most 200 code points; blank becomes {@code quit}. */
  private static String cleanReason(String reason) {
    String clean = reason == null ? "" : TextSanitizer.strip(reason).strip();
    if (clean.codePointCount(0, clean.length()) > MAX_REASON_CODE_POINTS) {
      clean = clean.substring(0, clean.offsetByCodePoints(0, MAX_REASON_CODE_POINTS)).strip();
    }
    return clean.isEmpty() ? MemberLeft.QUIT : clean;
  }
}
