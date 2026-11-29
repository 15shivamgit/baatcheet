package dev.baatcheet.web.persistence;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Message history with <b>keyset pagination</b> on the message id (FR-208,
 * docs/specs/03-data-model.md §4): stable and index-friendly ({@code idx_messages_room_id_desc}),
 * unlike {@code OFFSET}, which gets slower and skips or repeats rows while new messages arrive.
 * History pages are {@link MessageRow} projections that join the sender's username in the same
 * query.
 */
public interface MessageRepository extends JpaRepository<MessageEntity, Long> {

  /** Newest messages of a room as entities, newest first (tests and maintenance). */
  List<MessageEntity> findByRoomIdOrderByIdDesc(long roomId, Limit limit);

  /**
   * Older page: messages with id below {@code beforeId}, newest first. The newest page is {@code
   * beforeId = Long.MAX_VALUE}.
   */
  @Query(
      """
      select new dev.baatcheet.web.persistence.MessageRow(
          m.id, u.username, m.type, m.content, m.createdAt, m.editedAt, m.deletedAt)
      from MessageEntity m left join UserEntity u on u.id = m.senderId
      where m.roomId = :roomId and m.id < :beforeId
      order by m.id desc
      """)
  List<MessageRow> findPageBefore(
      @Param("roomId") long roomId, @Param("beforeId") long beforeId, Limit limit);

  /**
   * Gap fill after a reconnect: messages after {@code afterId}, oldest first (04-protocol §3.4).
   */
  @Query(
      """
      select new dev.baatcheet.web.persistence.MessageRow(
          m.id, u.username, m.type, m.content, m.createdAt, m.editedAt, m.deletedAt)
      from MessageEntity m left join UserEntity u on u.id = m.senderId
      where m.roomId = :roomId and m.id > :afterId
      order by m.id asc
      """)
  List<MessageRow> findPageAfter(
      @Param("roomId") long roomId, @Param("afterId") long afterId, Limit limit);

  /** The message a client already sent with this id, for re-acknowledging a retry (FR-210). */
  Optional<MessageEntity> findBySenderIdAndClientMsgId(long senderId, UUID clientMsgId);
}
