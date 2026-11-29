package dev.baatcheet.web.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.io.Serializable;

/** Composite key of {@code room_members}: (room_id, user_id). Immutable. */
@Embeddable
public record RoomMemberId(
    @Column(name = "room_id", nullable = false) Long roomId,
    @Column(name = "user_id", nullable = false) Long userId)
    implements Serializable {}
