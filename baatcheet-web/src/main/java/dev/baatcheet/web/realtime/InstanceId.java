package dev.baatcheet.web.realtime;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Name of this server instance, written into every event's {@code origin} (useful in Phase 3, when
 * several instances share Redis). {@code baatcheet.instance-id}, else {@code HOSTNAME} (set by
 * Docker), else {@code local}.
 */
@Component
public class InstanceId {

  private final String value;

  public InstanceId(@Value("${baatcheet.instance-id:${HOSTNAME:local}}") String value) {
    this.value = value;
  }

  public String value() {
    return value;
  }
}
