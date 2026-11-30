package dev.baatcheet.web.realtime;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The STOMP destinations of 04-protocol §3.2, in one place. Anything not listed here is refused
 * (deny by default).
 */
public final class StompDestinations {

  /** Client → server prefix, handled by {@code @MessageMapping}. */
  public static final String APP_PREFIX = "/app";

  /** Server → client broadcast prefixes (simple broker). */
  public static final String TOPIC = "/topic";

  public static final String QUEUE = "/queue";

  /** Per-user destinations; Spring rewrites {@code /user/queue/x} to the user's own session. */
  public static final String USER_PREFIX = "/user";

  public static final String PRESENCE = "/topic/presence";

  public static final String USER_ERRORS = "/queue/errors";

  /** DM events (ADR-010): delivered per user, not on a topic. */
  public static final String USER_DM = "/queue/dm";

  /** Per-user notifications, e.g. {@code read.updated} (T3.03). */
  public static final String USER_NOTIFICATIONS = "/queue/notifications";

  private static final Pattern ROOM_TOPIC =
      Pattern.compile("/topic/rooms/([a-z0-9][a-z0-9-]{1,79})(/typing)?");

  private static final Pattern OWN_QUEUE =
      Pattern.compile("/user/queue/(dm|acks|errors|notifications)");

  private StompDestinations() {}

  /** The room slug of {@code /topic/rooms/{slug}} or {@code /topic/rooms/{slug}/typing}. */
  public static Optional<String> roomOf(String destination) {
    Matcher m = ROOM_TOPIC.matcher(destination);
    return m.matches() ? Optional.of(m.group(1)) : Optional.empty();
  }

  /** {@code /user/queue/dm|acks|errors|notifications}: always the caller's own queue. */
  public static boolean isOwnQueue(String destination) {
    return OWN_QUEUE.matcher(destination).matches();
  }

  public static String roomTopic(String slug) {
    return "/topic/rooms/" + slug;
  }

  /** T3.01: typing events of a room (members only, like the room topic). */
  public static String roomTypingTopic(String slug) {
    return roomTopic(slug) + "/typing";
  }
}
