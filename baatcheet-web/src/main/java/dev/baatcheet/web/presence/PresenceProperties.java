package dev.baatcheet.web.presence;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Presence in Redis (T3.05, 02-architecture §6.3): each instance refreshes its heartbeat every
 * {@code heartbeatInterval}; an instance whose heartbeat is older than {@code instanceTtl} counts
 * as crashed and its sessions are removed by the others.
 */
@ConfigurationProperties("baatcheet.presence")
public record PresenceProperties(
    @DefaultValue("30s") Duration heartbeatInterval, @DefaultValue("90s") Duration instanceTtl) {

  public PresenceProperties {
    if (heartbeatInterval.isNegative()
        || heartbeatInterval.isZero()
        || instanceTtl.compareTo(heartbeatInterval) <= 0) {
      throw new IllegalStateException(
          "baatcheet.presence: heartbeat-interval must be positive and shorter than instance-ttl");
    }
  }
}
