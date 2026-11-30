package dev.baatcheet.web.persistence;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.OptionalLong;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/**
 * Inserts that must be safe under concurrency, written as {@code INSERT … ON CONFLICT DO NOTHING}
 * (same idea as {@link MessageWriter}, ADR-017).
 *
 * <p>Why not "save, catch the unique violation, carry on"? In PostgreSQL any error aborts the whole
 * transaction, and Spring marks it rollback-only as the exception leaves the repository — so the
 * request would fail with a 500 although the outcome (already a member) is fine. {@code ON
 * CONFLICT} never raises the error: a concurrent insert simply waits for the other transaction and
 * then does nothing.
 */
@Repository
public class RoomWriter {

  private final JdbcClient jdbc;

  public RoomWriter(DataSource dataSource) {
    this.jdbc = JdbcClient.create(dataSource);
  }

  /**
   * Adds a membership; returns false if the user was already a member. A new member has read
   * everything that is already in the room (T3.03): joining {@code general} must not show its whole
   * history as unread.
   */
  @Transactional
  public boolean addMember(long roomId, long userId, MemberRole role, Instant joinedAt) {
    return jdbc.sql(
                """
                INSERT INTO room_members (room_id, user_id, role, joined_at, last_read_message_id)
                VALUES (:roomId, :userId, :role, :joinedAt,
                        (SELECT max(id) FROM messages WHERE room_id = :roomId))
                ON CONFLICT (room_id, user_id) DO NOTHING
                """)
            .param("roomId", roomId)
            .param("userId", userId)
            .param("role", role.name())
            .param("joinedAt", utc(joinedAt))
            .update()
        == 1;
  }

  /**
   * Creates the {@code DIRECT} room with this slug unless it exists (ADR-010) and returns its id.
   * The slug doubles as the stored name; clients show the other participant's name instead.
   */
  @Transactional
  public long directRoom(String slug, Instant createdAt) {
    jdbc.sql(
            """
            INSERT INTO rooms (slug, name, type, created_at)
            VALUES (:slug, :slug, 'DIRECT', :createdAt)
            ON CONFLICT (slug) DO NOTHING
            """)
        .param("slug", slug)
        .param("createdAt", utc(createdAt))
        .update();
    return jdbc.sql("SELECT id FROM rooms WHERE slug = :slug")
        .param("slug", slug)
        .query(Long.class)
        .single();
  }

  /**
   * T3.03: moves the member's read marker forward to {@code messageId} — never backwards — and
   * returns the marker afterwards. Empty if {@code messageId} is not a message of this room (a
   * client must not be able to park the marker beyond every future message) or the user is not a
   * member.
   */
  @Transactional
  public OptionalLong markRead(long roomId, long userId, long messageId) {
    return jdbc.sql(
            """
            UPDATE room_members
            SET last_read_message_id = GREATEST(COALESCE(last_read_message_id, 0), :messageId)
            WHERE room_id = :roomId AND user_id = :userId
              AND EXISTS (SELECT 1 FROM messages WHERE id = :messageId AND room_id = :roomId)
            RETURNING last_read_message_id
            """)
        .param("roomId", roomId)
        .param("userId", userId)
        .param("messageId", messageId)
        .query(Long.class)
        .optional()
        .map(OptionalLong::of)
        .orElse(OptionalLong.empty());
  }

  private static OffsetDateTime utc(Instant instant) {
    return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
  }
}
