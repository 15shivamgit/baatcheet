package dev.baatcheet.web.presence;

import dev.baatcheet.web.common.Timestamps;
import dev.baatcheet.web.persistence.UserRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

/**
 * Who is online (T3.02, FR-302), for this instance (Phase 3 moves it to Redis, T3.05).
 *
 * <p>A user is online while at least one STOMP session (browser tab) is open. Sessions are kept as
 * a <em>set</em> of ids per user, not a counter: Spring may report the disconnect of one session
 * more than once, and a set makes both events idempotent. The transitions "no session → one" and
 * "last session gone" publish {@link PresenceChanged}; going offline also stores {@code
 * last_seen_at}.
 *
 * <p>Thread-safe: each user's set is only changed inside {@link ConcurrentHashMap#compute}. Going
 * offline happens in three steps — remove the last session, store {@code last_seen_at}, then
 * publish "offline" inside a {@code compute} on the same key, and only if the user is still offline
 * and no newer offline transition happened — so a client that reacts to the event already reads the
 * new last-seen time (found by {@code PresenceIT}), an "offline" never overtakes the "online" of a
 * quick reconnect, and there are never two "offline" in a row (found by {@code
 * PresenceServiceTest}). A quick reconnect may repeat "online", which is harmless.
 */
@Service
public class PresenceService {

  private static final Logger log = LoggerFactory.getLogger(PresenceService.class);

  private final ConcurrentHashMap<Long, Set<String>> sessions = new ConcurrentHashMap<>();

  /** Counts each user's "went offline" transitions; only the newest may publish (see below). */
  private final ConcurrentHashMap<Long, Long> offlineGeneration = new ConcurrentHashMap<>();

  private final UserRepository users;
  private final ApplicationEventPublisher events;
  private final Clock clock;

  public PresenceService(UserRepository users, ApplicationEventPublisher events, Clock clock) {
    this.users = users;
    this.events = events;
    this.clock = clock;
  }

  /** A session of this user is now connected. */
  public void connected(long userId, String username, String sessionId) {
    sessions.compute(
        userId,
        (id, current) -> {
          Set<String> open = current != null ? current : new HashSet<>();
          boolean wasOffline = open.isEmpty();
          if (open.add(sessionId) && wasOffline) {
            events.publishEvent(new PresenceChanged(username, true, null, Timestamps.now(clock)));
          }
          return open;
        });
  }

  /** A session of this user has closed (may be reported more than once). */
  public void disconnected(long userId, String username, String sessionId) {
    long[] generation = {0};
    sessions.computeIfPresent(
        userId,
        (id, open) -> {
          if (!open.remove(sessionId) || !open.isEmpty()) {
            return open;
          }
          generation[0] = offlineGeneration.merge(userId, 1L, Long::sum);
          return null; // no session left: forget the user
        });
    if (generation[0] == 0) {
      return;
    }
    Instant now = Timestamps.now(clock);
    try {
      users.updateLastSeen(userId, now);
    } catch (RuntimeException e) {
      // e.g. during shutdown: presence is best effort
      log.warn("Could not store last-seen time for user {}: {}", userId, e.toString());
    }
    sessions.compute(
        userId,
        (id, open) -> {
          // Still offline, and no newer offline transition happened meanwhile (a reconnect and a
          // second disconnect would otherwise publish two "offline", the older one last).
          if (open == null && offlineGeneration.get(userId) == generation[0]) {
            events.publishEvent(new PresenceChanged(username, false, now, now));
          }
          return open;
        });
  }

  public boolean isOnline(long userId) {
    return sessions.containsKey(userId);
  }
}
