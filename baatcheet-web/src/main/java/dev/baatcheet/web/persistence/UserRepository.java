package dev.baatcheet.web.persistence;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

/** Accounts. Look-ups go through the lower-cased key (case-insensitive usernames). */
public interface UserRepository extends JpaRepository<UserEntity, Long> {

  Optional<UserEntity> findByUsernameKey(String usernameKey);

  boolean existsByUsernameKey(String usernameKey);
}
