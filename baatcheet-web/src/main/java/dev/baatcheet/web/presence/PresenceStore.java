package dev.baatcheet.web.presence;

import java.util.Collection;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Where open sessions are counted (T3.05): in memory for one instance ({@link LocalPresenceStore}),
 * in Redis for several ({@link RedisPresenceStore}). Both keep a <em>set</em> of sessions per user,
 * so a repeated report of the same session changes nothing.
 *
 * <p>Every transition (first session opened, last session closed) increments a per-user
 * <b>version</b> and returns it. {@link PresenceService} publishes an event only if that version is
 * still the current one, and clients ignore events older than the last one they saw — so the final
 * state is right even when transitions decided on different instances are delivered out of order.
 */
public interface PresenceStore {

  /**
   * @return the new version if the user just came online (first session), else 0
   */
  long add(long userId, String username, String sessionId);

  /**
   * @return the new version if this was the user's last session (now offline), else 0
   */
  long remove(long userId, String username, String sessionId);

  /** The user's current transition version (0 if never seen). */
  long version(long userId);

  boolean isOnline(long userId);

  /** Which of these users are online — one round trip for a whole member list. */
  Set<Long> onlineAmong(Collection<Long> userIds);

  /**
   * Sessions can also end without a disconnect event — an instance crashes. The Redis store finds
   * such sessions and reports each user that went offline this way here.
   */
  default void onOrphanedOffline(Consumer<WentOffline> listener) {}

  /** A user whose last session belonged to a crashed instance. */
  record WentOffline(long userId, String username, long version) {}
}
