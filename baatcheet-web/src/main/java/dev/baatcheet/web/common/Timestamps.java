package dev.baatcheet.web.common;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

/**
 * "Now" with millisecond precision, like every timestamp on the wire (02-architecture §7). Without
 * truncation a freshly created row showed Java's nanoseconds while later reads showed PostgreSQL's
 * microseconds (found in T2.03).
 */
public final class Timestamps {

  private Timestamps() {}

  public static Instant now(Clock clock) {
    return clock.instant().truncatedTo(ChronoUnit.MILLIS);
  }
}
