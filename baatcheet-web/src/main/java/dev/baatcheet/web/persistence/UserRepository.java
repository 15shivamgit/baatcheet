package dev.baatcheet.web.persistence;

import java.time.Instant;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

/** Accounts. Look-ups go through the lower-cased key (case-insensitive usernames). */
public interface UserRepository extends JpaRepository<UserEntity, Long> {

  Optional<UserEntity> findByUsernameKey(String usernameKey);

  boolean existsByUsernameKey(String usernameKey);

  /** T3.02: stores when the user went offline; never moves the time backwards. */
  @Transactional
  @Modifying
  @Query(
      """
      update UserEntity u set u.lastSeenAt = :at
      where u.id = :id and (u.lastSeenAt is null or u.lastSeenAt < :at)
      """)
  int updateLastSeen(@Param("id") long id, @Param("at") Instant at);
}
