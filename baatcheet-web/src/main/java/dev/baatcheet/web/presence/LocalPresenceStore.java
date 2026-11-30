package dev.baatcheet.web.presence;

import java.util.Collection;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * {@link PresenceStore} for a single instance (local mode, T3.02): a set of session ids per user in
 * a {@link ConcurrentHashMap}, changed only inside {@code compute}, so each transition and its
 * version are decided atomically.
 */
@Component
@ConditionalOnProperty(name = "baatcheet.events.mode", havingValue = "local", matchIfMissing = true)
public class LocalPresenceStore implements PresenceStore {

  private final ConcurrentHashMap<Long, Set<String>> sessions = new ConcurrentHashMap<>();
  private final ConcurrentHashMap<Long, Long> versions = new ConcurrentHashMap<>();

  @Override
  public long add(long userId, String username, String sessionId) {
    long[] version = {0};
    sessions.compute(
        userId,
        (id, current) -> {
          Set<String> open = current != null ? current : new HashSet<>();
          if (open.add(sessionId) && open.size() == 1) {
            version[0] = versions.merge(userId, 1L, Long::sum);
          }
          return open;
        });
    return version[0];
  }

  @Override
  public long remove(long userId, String username, String sessionId) {
    long[] version = {0};
    sessions.computeIfPresent(
        userId,
        (id, open) -> {
          if (!open.remove(sessionId) || !open.isEmpty()) {
            return open;
          }
          version[0] = versions.merge(userId, 1L, Long::sum);
          return null; // no session left: forget the user
        });
    return version[0];
  }

  @Override
  public long version(long userId) {
    return versions.getOrDefault(userId, 0L);
  }

  @Override
  public boolean isOnline(long userId) {
    return sessions.containsKey(userId);
  }

  @Override
  public Set<Long> onlineAmong(Collection<Long> userIds) {
    return userIds.stream().filter(sessions::containsKey).collect(Collectors.toSet());
  }
}
