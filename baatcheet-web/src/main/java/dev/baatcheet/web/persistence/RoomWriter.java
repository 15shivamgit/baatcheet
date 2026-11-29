package dev.baatcheet.web.persistence;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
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

  /** Adds a membership; returns false if the user was already a member. */
  @Transactional
  public boolean addMember(long roomId, long userId, MemberRole role, Instant joinedAt) {
    return jdbc.sql(
                """
                INSERT INTO room_members (room_id, user_id, role, joined_at)
                VALUES (:roomId, :userId, :role, :joinedAt)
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

  private static OffsetDateTime utc(Instant instant) {
    return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
  }
}
