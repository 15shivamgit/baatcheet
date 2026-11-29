package dev.baatcheet.web.persistence;

import dev.baatcheet.core.domain.MessageType;
import dev.baatcheet.web.common.Timestamps;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/**
 * Writes messages with one SQL statement that is safe to retry (FR-210):
 *
 * <pre>{@code
 * INSERT ... ON CONFLICT (sender_id, client_msg_id) DO NOTHING RETURNING id, created_at
 * }</pre>
 *
 * <p>If the client resends a message with the same {@code clientMsgId} (e.g. after a reconnect), no
 * duplicate row is created and the original id is returned, so the client gets the same ack. JPA
 * has no portable way to say this; plain SQL through {@link JdbcClient} keeps it explicit. Messages
 * without a client id (system messages) are always inserted — in PostgreSQL, NULLs never collide in
 * a unique constraint.
 *
 * <p>{@code created_at} comes from the application {@link Clock} with millisecond precision, the
 * same precision as every timestamp on the wire (02-architecture §7).
 */
@Repository
public class MessageWriter {

  /** The stored message's id and time; {@code created} is false for a de-duplicated retry. */
  public record Stored(long id, Instant createdAt, boolean created) {}

  private final JdbcClient jdbc;
  private final Clock clock;

  public MessageWriter(DataSource dataSource, Clock clock) {
    this.jdbc = JdbcClient.create(dataSource);
    this.clock = clock;
  }

  @Transactional
  public Stored insert(
      long roomId, Long senderId, MessageType type, String content, UUID clientMsgId) {
    Objects.requireNonNull(type, "type");
    Objects.requireNonNull(content, "content");
    Optional<Stored> inserted =
        jdbc.sql(
                """
                INSERT INTO messages (room_id, sender_id, type, content, client_msg_id, created_at)
                VALUES (:roomId, :senderId, :type, :content, :clientMsgId, :createdAt)
                ON CONFLICT (sender_id, client_msg_id) DO NOTHING
                RETURNING id, created_at
                """)
            .param("roomId", roomId)
            .param("senderId", senderId)
            .param("type", type.name())
            .param("content", content)
            .param("clientMsgId", clientMsgId)
            .param("createdAt", OffsetDateTime.ofInstant(Timestamps.now(clock), ZoneOffset.UTC))
            .query((rs, row) ->
                new Stored(
                    rs.getLong("id"),
                    rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                    true))
            .optional();
    if (inserted.isPresent()) {
      return inserted.get();
    }
    // Conflict: this sender already stored this clientMsgId. Return the original row.
    return jdbc.sql(
            "SELECT id, created_at FROM messages WHERE sender_id = :senderId"
                + " AND client_msg_id = :clientMsgId")
        .param("senderId", senderId)
        .param("clientMsgId", clientMsgId)
        .query((rs, row) ->
            new Stored(
                rs.getLong("id"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                false))
        .single();
  }
}
