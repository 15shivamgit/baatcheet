package dev.baatcheet.web.presence;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.SmartLifecycle;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

/**
 * {@link PresenceStore} shared by all instances (T3.05, 02-architecture §6.3). Keys:
 *
 * <ul>
 *   <li>{@code presence:user:{userId}} — set of {@code instance|sessionId}: online while not empty;
 *   <li>{@code presence:version:{userId}} — transition counter;
 *   <li>{@code presence:inst:{instance}} — heartbeat, TTL {@code instance-ttl} (90 s), refreshed
 *       every {@code heartbeat-interval} (30 s);
 *   <li>{@code presence:inst-sessions:{instance}} — set of {@code userId|username|sessionId}, so a
 *       crashed instance's sessions can be found;
 *   <li>{@code presence:instances} — set of instance ids that ever registered.
 * </ul>
 *
 * Adding and removing a session and deciding the transition happen in one Lua script, so two
 * instances can never both see "first session" or "last session". A set instead of the specified
 * INCR/DECR counter keeps a repeated disconnect report harmless (as in T3.02). Every heartbeat each
 * instance also <b>repairs</b>: sessions of instances without a heartbeat are removed, and users
 * who lose their last session that way are reported to {@link PresenceService} as gone offline.
 */
@Component
@ConditionalOnProperty(name = "baatcheet.events.mode", havingValue = "redis")
@EnableConfigurationProperties(PresenceProperties.class)
public class RedisPresenceStore implements PresenceStore, SmartLifecycle {

  private static final Logger log = LoggerFactory.getLogger(RedisPresenceStore.class);
  private static final String INSTANCES = "presence:instances";

  /** KEYS: user set, version, instance sessions. ARGV: user-set member, instance-set member. */
  private static final DefaultRedisScript<Long> ADD =
      new DefaultRedisScript<>(
          """
          local added = redis.call('SADD', KEYS[1], ARGV[1])
          redis.call('SADD', KEYS[3], ARGV[2])
          if added == 1 and redis.call('SCARD', KEYS[1]) == 1 then
            return redis.call('INCR', KEYS[2])
          end
          return 0
          """,
          Long.class);

  private static final DefaultRedisScript<Long> REMOVE =
      new DefaultRedisScript<>(
          """
          local removed = redis.call('SREM', KEYS[1], ARGV[1])
          redis.call('SREM', KEYS[3], ARGV[2])
          if removed == 1 and redis.call('SCARD', KEYS[1]) == 0 then
            return redis.call('INCR', KEYS[2])
          end
          return 0
          """,
          Long.class);

  private final StringRedisTemplate redis;
  private final PresenceProperties properties;
  private final String instance;
  private volatile Consumer<WentOffline> orphanListener = offline -> {};
  private volatile ScheduledExecutorService scheduler;

  public RedisPresenceStore(
      StringRedisTemplate redis,
      PresenceProperties properties,
      @Value("${baatcheet.instance-id:${HOSTNAME:local}}") String instance) {
    this.redis = redis;
    this.properties = properties;
    this.instance = instance;
  }

  private static String userKey(long userId) {
    return "presence:user:" + userId;
  }

  private static String versionKey(long userId) {
    return "presence:version:" + userId;
  }

  private static String heartbeatKey(String instance) {
    return "presence:inst:" + instance;
  }

  private static String instanceSessionsKey(String instance) {
    return "presence:inst-sessions:" + instance;
  }

  @Override
  public long add(long userId, String username, String sessionId) {
    return run(ADD, instance, userId, username, sessionId);
  }

  @Override
  public long remove(long userId, String username, String sessionId) {
    return run(REMOVE, instance, userId, username, sessionId);
  }

  private long run(
      DefaultRedisScript<Long> script,
      String owner,
      long userId,
      String username,
      String sessionId) {
    Long version =
        redis.execute(
            script,
            List.of(userKey(userId), versionKey(userId), instanceSessionsKey(owner)),
            owner + "|" + sessionId,
            userId + "|" + username + "|" + sessionId);
    return version == null ? 0 : version;
  }

  @Override
  public long version(long userId) {
    String value = redis.opsForValue().get(versionKey(userId));
    return value == null ? 0 : Long.parseLong(value);
  }

  @Override
  public boolean isOnline(long userId) {
    Long size = redis.opsForSet().size(userKey(userId));
    return size != null && size > 0;
  }

  @Override
  public Set<Long> onlineAmong(Collection<Long> userIds) {
    List<Long> ids = List.copyOf(userIds);
    if (ids.isEmpty()) {
      return Set.of();
    }
    List<Object> sizes =
        redis.executePipelined(
            (RedisCallback<Object>)
                connection -> {
                  for (Long id : ids) {
                    connection.setCommands().sCard(bytes(userKey(id)));
                  }
                  return null;
                });
    Set<Long> online = new HashSet<>();
    for (int i = 0; i < ids.size(); i++) {
      if (sizes.get(i) instanceof Long size && size > 0) {
        online.add(ids.get(i));
      }
    }
    return online;
  }

  @Override
  public void onOrphanedOffline(Consumer<WentOffline> listener) {
    this.orphanListener = listener;
  }

  // ---- heartbeat and repair ----

  @Override
  public void start() {
    redis.opsForSet().add(INSTANCES, instance);
    heartbeat();
    ScheduledExecutorService executor =
        Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name("presence-heartbeat").daemon().factory());
    long period = properties.heartbeatInterval().toMillis();
    executor.scheduleAtFixedRate(this::heartbeatAndRepair, period, period, TimeUnit.MILLISECONDS);
    scheduler = executor;
    log.info(
        "Presence heartbeat of instance {} every {}", instance, properties.heartbeatInterval());
  }

  @Override
  public void stop() {
    ScheduledExecutorService executor = scheduler;
    scheduler = null;
    if (executor != null) {
      executor.shutdownNow();
    }
  }

  @Override
  public boolean isRunning() {
    return scheduler != null;
  }

  private void heartbeat() {
    redis.opsForValue().set(heartbeatKey(instance), "1", properties.instanceTtl());
  }

  private void heartbeatAndRepair() {
    try {
      heartbeat();
      repair();
    } catch (RuntimeException e) {
      // Redis briefly unavailable: try again next time, never let the schedule die.
      log.warn("Presence heartbeat/repair failed: {}", e.toString());
    }
  }

  /** Removes the sessions of instances whose heartbeat expired (they crashed). */
  void repair() {
    Set<String> instances = redis.opsForSet().members(INSTANCES);
    for (String other : instances == null ? Set.<String>of() : instances) {
      if (other.equals(instance) || Boolean.TRUE.equals(redis.hasKey(heartbeatKey(other)))) {
        continue;
      }
      Set<String> orphans = redis.opsForSet().members(instanceSessionsKey(other));
      List<WentOffline> offline = new ArrayList<>();
      for (String member : orphans == null ? Set.<String>of() : orphans) {
        String[] parts = member.split("\\|", 3); // userId|username|sessionId
        long userId = Long.parseLong(parts[0]);
        long version = run(REMOVE, other, userId, parts[1], parts[2]);
        if (version > 0) {
          offline.add(new WentOffline(userId, parts[1], version));
        }
      }
      Long left = redis.opsForSet().size(instanceSessionsKey(other));
      if (left == null || left == 0) {
        redis.opsForSet().remove(INSTANCES, other);
      }
      if (!offline.isEmpty()) {
        log.info("Instance {} has no heartbeat: {} user(s) now offline", other, offline.size());
      }
      offline.forEach(orphanListener);
    }
  }

  private static byte[] bytes(String key) {
    return key.getBytes(StandardCharsets.UTF_8);
  }
}
