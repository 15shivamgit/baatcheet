package dev.baatcheet.web.persistence;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

/** Room memberships, keyed by (roomId, userId). */
public interface RoomMemberRepository extends JpaRepository<RoomMemberEntity, RoomMemberId> {

  List<RoomMemberEntity> findByIdRoomIdOrderByJoinedAtAsc(long roomId);

  long countByIdRoomId(long roomId);

  default boolean isMember(long roomId, long userId) {
    return existsById(new RoomMemberId(roomId, userId));
  }
}
