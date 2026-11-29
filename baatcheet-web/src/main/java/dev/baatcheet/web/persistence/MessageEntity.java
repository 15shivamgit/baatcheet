package dev.baatcheet.web.persistence;

import dev.baatcheet.core.domain.MessageType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.Immutable;

/**
 * A stored chat message (table {@code messages}). Read through JPA; written through {@link
 * MessageWriter}, because the idempotent insert ({@code ON CONFLICT … RETURNING}) is plain SQL.
 * Order within a room is the id order (ADR-013).
 */
@Entity
@Immutable // read-only for JPA; Phase 3 edit/delete (FR-305) will revisit this
@Table(name = "messages")
public class MessageEntity {

  @Id private Long id;

  @Column(name = "room_id", nullable = false)
  private Long roomId;

  /** Null for SYSTEM messages and for senders whose account was deleted. */
  @Column(name = "sender_id")
  private Long senderId;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false, length = 10)
  private MessageType type;

  @Column(nullable = false, columnDefinition = "text")
  private String content;

  @Column(name = "client_msg_id")
  private UUID clientMsgId;

  @Column(name = "created_at", nullable = false)
  private Instant createdAt;

  @Column(name = "edited_at")
  private Instant editedAt;

  @Column(name = "deleted_at")
  private Instant deletedAt;

  protected MessageEntity() {} // for JPA

  public Long getId() {
    return id;
  }

  public Long getRoomId() {
    return roomId;
  }

  public Long getSenderId() {
    return senderId;
  }

  public MessageType getType() {
    return type;
  }

  public String getContent() {
    return content;
  }

  public UUID getClientMsgId() {
    return clientMsgId;
  }

  public Instant getCreatedAt() {
    return createdAt;
  }

  public Instant getEditedAt() {
    return editedAt;
  }

  public Instant getDeletedAt() {
    return deletedAt;
  }

  public boolean isDeleted() {
    return deletedAt != null;
  }
}
