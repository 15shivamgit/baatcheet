package dev.baatcheet.web.persistence;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Rooms and DM conversations. */
public interface RoomRepository extends JpaRepository<RoomEntity, Long> {

  Optional<RoomEntity> findBySlug(String slug);

  boolean existsBySlug(String slug);

  List<RoomEntity> findByTypeOrderBySlug(RoomType type);

  /** Rooms a user belongs to, of the given types, by slug (FR-205, FR-209). */
  @Query(
      """
      select r from RoomEntity r
      where r.type in :types
        and exists (select 1 from RoomMemberEntity m
                    where m.id.roomId = r.id and m.id.userId = :userId)
      order by r.slug
      """)
  List<RoomEntity> findJoined(@Param("userId") long userId, @Param("types") List<RoomType> types);
}
