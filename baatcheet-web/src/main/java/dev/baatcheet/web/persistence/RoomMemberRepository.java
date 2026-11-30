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

  /** The longest-standing member: the next owner when the owner leaves. */
  Optional<RoomMemberEntity> findFirstByIdRoomIdOrderByJoinedAtAscIdUserIdAsc(long roomId);
}
