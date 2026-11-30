package dev.baatcheet.web.persistence;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Room memberships, keyed by (roomId, userId). */
public interface RoomMemberRepository extends JpaRepository<RoomMemberEntity, RoomMemberId> {

  List<RoomMemberEntity> findByIdRoomIdOrderByJoinedAtAsc(long roomId);

  long countByIdRoomId(long roomId);

  default boolean isMember(long roomId, long userId) {
    return existsById(new RoomMemberId(roomId, userId));
  }

  /** Member counts for many rooms in one query (room lists without N+1). */
  @Query(
      """
      select new dev.baatcheet.web.persistence.MemberCount(m.id.roomId, count(m))
      from RoomMemberEntity m
      where m.id.roomId in :roomIds
      group by m.id.roomId
      """)
  List<MemberCount> countMembers(@Param("roomIds") Collection<Long> roomIds);

  /** The caller's memberships among the given rooms (for {@code joined} and {@code role}). */
  List<RoomMemberEntity> findByIdUserIdAndIdRoomIdIn(long userId, Collection<Long> roomIds);

  /** Members with their public user fields, in join order. */
  @Query(
      """
      select new dev.baatcheet.web.persistence.MemberRow(
          u.id, u.username, u.displayName, m.role, m.joinedAt, u.lastSeenAt)
      from RoomMemberEntity m join UserEntity u on u.id = m.id.userId
      where m.id.roomId = :roomId
      order by m.joinedAt, u.id
      """)
  List<MemberRow> findMemberRows(@Param("roomId") long roomId);

  /** Members of the given rooms other than {@code userId}: DM peers in one query (FR-209). */
  @Query(
      """
      select new dev.baatcheet.web.persistence.MemberPeer(
          m.id.roomId, u.id, u.username, u.displayName, u.lastSeenAt)
      from RoomMemberEntity m join UserEntity u on u.id = m.id.userId
      where m.id.roomId in :roomIds and m.id.userId <> :userId
      """)
  List<MemberPeer> findPeers(
      @Param("roomIds") Collection<Long> roomIds, @Param("userId") long userId);

  /**
   * T3.03 (FR-303, 03-data-model "Unread count"): per room, the messages after the user's read
   * marker that others sent and that are not deleted. One query for any number of rooms; rooms the
   * user is not in yield no row.
   */
  @Query(
      """
      select new dev.baatcheet.web.persistence.UnreadCount(rm.id.roomId, count(m.id))
      from RoomMemberEntity rm
      left join MessageEntity m
        on m.roomId = rm.id.roomId
        and m.id > coalesce(rm.lastReadMessageId, 0)
        and (m.senderId is null or m.senderId <> rm.id.userId)
        and m.deletedAt is null
      where rm.id.userId = :userId and rm.id.roomId in :roomIds
      group by rm.id.roomId
      """)
  List<UnreadCount> countUnread(
      @Param("userId") long userId, @Param("roomIds") Collection<Long> roomIds);

  /** The longest-standing member: the next owner when the owner leaves. */
  Optional<RoomMemberEntity> findFirstByIdRoomIdOrderByJoinedAtAscIdUserIdAsc(long roomId);
}
