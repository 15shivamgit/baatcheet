package dev.baatcheet.web.persistence;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Message history with <b>keyset pagination</b> on the message id (FR-208,
 * docs/specs/03-data-model.md §4): stable and index-friendly ({@code idx_messages_room_id_desc}),
 * unlike {@code OFFSET}, which gets slower and skips or repeats rows while new messages arrive.
 */
public interface MessageRepository extends JpaRepository<MessageEntity, Long> {

  /** Newest page: the latest messages of a room, newest first. */
  List<MessageEntity> findByRoomIdOrderByIdDesc(long roomId, Limit limit);

  /** Older page: messages before {@code beforeId}, newest first. */
  List<MessageEntity> findByRoomIdAndIdLessThanOrderByIdDesc(
      long roomId, long beforeId, Limit limit);

  /**
   * Gap fill after a reconnect: messages after {@code afterId}, oldest first (04-protocol §3.4).
   */
  List<MessageEntity> findByRoomIdAndIdGreaterThanOrderByIdAsc(
      long roomId, long afterId, Limit limit);

  /** The message a client already sent with this id, for re-acknowledging a retry (FR-210). */
  Optional<MessageEntity> findBySenderIdAndClientMsgId(long senderId, UUID clientMsgId);
}
