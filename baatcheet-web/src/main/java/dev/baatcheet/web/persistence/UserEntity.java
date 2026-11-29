package dev.baatcheet.web.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Locale;
import java.util.Objects;

/**
 * A registered account (table {@code users}). Never leaves the service layer — controllers return
 * DTOs (docs/specs/03-data-model.md §4, 06-security.md §3.6).
 */
@Entity
@Table(name = "users")
public class UserEntity {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(nullable = false, length = 20)
  private String username;

  /** {@code username} lower-cased: the unique, case-insensitive identity. */
  @Column(name = "username_key", nullable = false, unique = true, length = 20)
  private String usernameKey;

  @Column(name = "display_name", length = 40)
  private String displayName;

  @Column(name = "password_hash", nullable = false, length = 100)
  private String passwordHash;

  @Column(name = "created_at", nullable = false, updatable = false)
  private Instant createdAt;

  @Column(name = "last_seen_at")
  private Instant lastSeenAt;

  protected UserEntity() {} // for JPA

  public UserEntity(String username, String displayName, String passwordHash, Instant createdAt) {
    this.username = Objects.requireNonNull(username, "username");
    this.usernameKey = username.toLowerCase(Locale.ROOT);
    this.displayName = displayName;
    this.passwordHash = Objects.requireNonNull(passwordHash, "passwordHash");
    this.createdAt = Objects.requireNonNull(createdAt, "createdAt");
  }

  public Long getId() {
    return id;
  }

  public String getUsername() {
    return username;
  }

  public String getUsernameKey() {
    return usernameKey;
  }

  public String getDisplayName() {
    return displayName;
  }

  public String getPasswordHash() {
    return passwordHash;
  }

  public Instant getCreatedAt() {
    return createdAt;
  }

  public Instant getLastSeenAt() {
    return lastSeenAt;
  }

  public void setLastSeenAt(Instant lastSeenAt) {
    this.lastSeenAt = lastSeenAt;
  }
}
