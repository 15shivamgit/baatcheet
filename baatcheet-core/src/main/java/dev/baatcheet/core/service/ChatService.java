package dev.baatcheet.core.service;

import dev.baatcheet.core.error.ChatException;
import dev.baatcheet.core.port.SessionSink;
import java.util.List;
import java.util.Optional;

/**
 * The chat rules, independent of any transport (ADR-006). Transport adapters translate client
 * commands into these calls and deliver the resulting events through each session's {@link
 * SessionSink}.
 *
 * <p>Raw user input is passed as {@code String}s; the service validates and sanitizes it with the
 * core value types and throws {@link ChatException} (with an {@code ErrorCode}) when a rule is
 * broken. Calling any method other than {@link #disconnect} on a closed session throws {@link
 * IllegalStateException}. Implementations are thread-safe.
 */
public interface ChatService {

  /** Result of {@link #setNickname}. */
  enum NickResult {
    /** First nickname for this session. */
    REGISTERED,
    /** Nickname changed; members of shared rooms were notified (FR-115). */
    CHANGED,
    /** Same nickname as before; nothing happened. */
    UNCHANGED
  }

  /** Result of {@link #join}. */
  enum JoinResult {
    /** Newly joined; {@code JOINED} was broadcast (FR-104). */
    JOINED,
    /** Already a member; only the active room changed (FR-107). */
    SWITCHED
  }

  /** Registers a new, unregistered session for a freshly connected client (FR-101). */
  Session connect(SessionSink sink);

  /**
   * Registers or changes the session's nickname (FR-102, FR-115). Uniqueness is case-insensitive.
   *
   * @throws ChatException {@code E_NICK_INVALID}, {@code E_NICK_TAKEN}
   */
  NickResult setNickname(Session session, String rawNickname);

  /**
   * Joins a room, creating it if needed, and makes it the active room (FR-104, FR-107).
   *
   * @throws ChatException {@code E_NOT_REGISTERED}, {@code E_ROOM_INVALID}
   */
  JoinResult join(Session session, String rawRoom);

  /**
   * Leaves the given room, or the active room if empty (FR-105). Everyone in the room, including
   * the leaver, receives {@code MemberLeft}. Empty rooms other than {@code #general} are deleted
   * (FR-116).
   *
   * @throws ChatException {@code E_NOT_REGISTERED}, {@code E_ROOM_INVALID}, {@code
   *     E_NO_ACTIVE_ROOM}, {@code E_NOT_IN_ROOM}
   */
  void leave(Session session, Optional<String> rawRoom);

  /**
   * Posts a text message to the active room; every member, sender included, receives it (FR-106).
   *
   * @throws ChatException {@code E_NOT_REGISTERED}, {@code E_NO_ACTIVE_ROOM}, {@code
   *     E_MESSAGE_INVALID}
   */
  void say(Session session, String rawText);

  /** Like {@link #say} but posts a {@code /me} action (FR-111). */
  void action(Session session, String rawText);

  /**
   * Sends a private message; sender and recipient both receive it (FR-110).
   *
   * @throws ChatException {@code E_NOT_REGISTERED}, {@code E_NO_SUCH_USER}, {@code
   *     E_MESSAGE_INVALID}
   */
  void privateMessage(Session session, String rawRecipient, String rawText);

  /**
   * All rooms with member counts, sorted by name (FR-108).
   *
   * @throws ChatException {@code E_NOT_REGISTERED}
   */
  List<RoomInfo> listRooms(Session session);

  /**
   * Members of the given room, or of the active room if empty, sorted case-insensitively (FR-109).
   *
   * @throws ChatException {@code E_NOT_REGISTERED}, {@code E_ROOM_INVALID}, {@code
   *     E_NO_ACTIVE_ROOM}, {@code E_ROOM_NOT_FOUND}
   */
  RoomMembers listMembers(Session session, Optional<String> rawRoom);

  /**
   * Removes the session from every room (remaining members receive {@code MemberLeft} with the
   * reason), releases its nickname, then calls {@link SessionSink#close}. Idempotent; safe to call
   * from any thread (FR-113).
   */
  void disconnect(Session session, String reason);
}
