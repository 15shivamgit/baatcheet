package dev.baatcheet.web.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;

/** Membership of a user in a room (table {@code room_members}). */
@Entity
@Table(name = "room_members")
public class RoomMemberEntity {

  @EmbeddedId private RoomMemberId id;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false, length = 10)
  private MemberRole role;

  @Column(name = "joined_at", nullable = false, updatable = false)
  private Instant joinedAt;

  /** Highest message id the member has read (Phase 3, FR-303). */
  @Column(name = "last_read_message_id")
  private Long lastReadMessageId;

  protected RoomMemberEntity() {} // for JPA

  public RoomMemberEntity(long roomId, long userId, MemberRole role, Instant joinedAt) {
    this.id = new RoomMemberId(roomId, userId);
    this.role = Objects.requireNonNull(role, "role");
    this.joinedAt = Objects.requireNonNull(joinedAt, "joinedAt");
  }

  public RoomMemberId getId() {
    return id;
  }

  public long getRoomId() {
    return id.roomId();
  }

  public long getUserId() {
    return id.userId();
  }

  public MemberRole getRole() {
    return role;
  }

  public void setRole(MemberRole role) {
    this.role = Objects.requireNonNull(role, "role");
  }

  public Instant getJoinedAt() {
    return joinedAt;
  }

  public Long getLastReadMessageId() {
    return lastReadMessageId;
  }
}
