package dev.baatcheet.web.realtime;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * The event envelope sent to STOMP clients — and, in Phase 3, through Redis
 * (docs/specs/03-data-model.md §5, 04-protocol §3.3).
 *
 * <pre>{@code {"v":1,"type":"message.created","eventId":"…","origin":"app-1","room":"java",
 *  "occurredAt":"…","data":{…}}}</pre>
 *
 * @param v envelope version
 * @param type event type, e.g. {@code message.created}, {@code member.joined}
 * @param eventId unique id, lets clients drop duplicates after reconnects
 * @param origin instance that produced the event (Phase 3: several instances)
 * @param room room slug; null for events that belong to no room ({@code presence.*})
 * @param occurredAt when the event happened
 * @param data type-specific payload
 */
public record RealtimeEvent(
    int v,
    String type,
    String eventId,
    String origin,
    String room,
    Instant occurredAt,
    Object data) {

  public static final int VERSION = 1;

  public RealtimeEvent {
    Objects.requireNonNull(type, "type");
    Objects.requireNonNull(eventId, "eventId");
    Objects.requireNonNull(occurredAt, "occurredAt");
    Objects.requireNonNull(data, "data");
  }

  /** {@code data} of {@code message.created}. */
  public record MessageCreated(
      long id, String sender, String type, String content, Instant createdAt) {}

  /** {@code data} of {@code member.joined}. */
  public record MemberJoined(String username, String displayName) {}

  /** {@code data} of {@code member.left}; reason is {@code left} or {@code removed}. */
  public record MemberLeft(String username, String reason) {}

  /** {@code data} of {@code typing} (T3.01). */
  public record Typing(String username, boolean typing) {}

  /** {@code data} of {@code read.updated} (T3.03). */
  public record ReadUpdated(String room, long lastReadMessageId) {}

  /** {@code data} of {@code presence.online} (T3.02). */
  public record PresenceOnline(String username, long version) {}

  /** {@code data} of {@code presence.offline} (T3.02). */
  public record PresenceOffline(String username, Instant lastSeenAt, long version) {}

  public static RealtimeEvent of(
      String type, String origin, String room, Instant occurredAt, Object data) {
    return new RealtimeEvent(
        VERSION, type, UUID.randomUUID().toString(), origin, room, occurredAt, data);
  }
}
