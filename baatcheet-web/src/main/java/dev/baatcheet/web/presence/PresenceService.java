package dev.baatcheet.web.presence;

import dev.baatcheet.web.common.Timestamps;
import dev.baatcheet.web.persistence.UserRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

/**
 * Who is online (T3.02 single instance, T3.05 several): a user is online while at least one STOMP
 * session (browser tab) is open anywhere. Sessions are counted by a {@link PresenceStore} — in
 * memory, or in Redis for several instances.
 *
 * <p>Transitions publish {@link PresenceChanged} with the store's version. Going offline: the store
 * removes the last session → {@code last_seen_at} is written → the event is published only if no
 * newer transition happened meanwhile, so a client reacting to it already reads the new last-seen
 * time and an "offline" never wins over a quicker reconnect (both found by tests in T3.02). Across
 * instances the delivery order is not guaranteed; the version lets clients drop stale events.
 *
 * <p>Presence is best effort: if the store is unavailable (Redis down), the failure is logged and
 * the connection itself is not affected.
 */
@Service
public class PresenceService {

  private static final Logger log = LoggerFactory.getLogger(PresenceService.class);

  private final PresenceStore store;
  private final UserRepository users;
  private final ApplicationEventPublisher events;
  private final Clock clock;

  public PresenceService(
      PresenceStore store, UserRepository users, ApplicationEventPublisher events, Clock clock) {
    this.store = store;
    this.users = users;
    this.events = events;
    this.clock = clock;
    store.onOrphanedOffline(
        offline -> wentOffline(offline.userId(), offline.username(), offline.version()));
  }

  /** A session of this user is now connected. */
  public void connected(long userId, String username, String sessionId) {
    try {
      long version = store.add(userId, username, sessionId);
      if (version > 0 && store.version(userId) == version) {
        events.publishEvent(
            new PresenceChanged(username, true, null, Timestamps.now(clock), version));
      }
    } catch (RuntimeException e) {
      log.warn("Presence unavailable, user {} not marked online: {}", userId, e.toString());
    }
  }

  /** A session of this user has closed (may be reported more than once). */
  public void disconnected(long userId, String username, String sessionId) {
    try {
      long version = store.remove(userId, username, sessionId);
      if (version > 0) {
        wentOffline(userId, username, version);
      }
    } catch (RuntimeException e) {
      log.warn("Presence unavailable, user {} not marked offline: {}", userId, e.toString());
    }
  }

  private void wentOffline(long userId, String username, long version) {
    Instant now = Timestamps.now(clock);
    try {
      users.updateLastSeen(userId, now);
    } catch (RuntimeException e) {
      // e.g. during shutdown: presence is best effort
      log.warn("Could not store last-seen time for user {}: {}", userId, e.toString());
    }
    if (store.version(userId) == version) { // no newer transition (e.g. a quick reconnect)
      events.publishEvent(new PresenceChanged(username, false, now, now, version));
    }
  }

  public boolean isOnline(long userId) {
    try {
      return store.isOnline(userId);
    } catch (RuntimeException e) {
      return false;
    }
  }

  /** Which of these users are online (one store round trip). */
  public Set<Long> onlineAmong(Collection<Long> userIds) {
    try {
      return store.onlineAmong(userIds);
    } catch (RuntimeException e) {
      return Set.of();
    }
  }
}
