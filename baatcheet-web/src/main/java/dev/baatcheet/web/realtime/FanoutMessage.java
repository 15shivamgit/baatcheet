package dev.baatcheet.web.realtime;

/**
 * What travels on the Redis channel {@code baatcheet:events} (T3.04): the event envelope plus where
 * each instance must deliver it locally. The envelope alone is not enough because events go to
 * different places — a room topic, a user's queues, the presence topic — and one message is not an
 * event at all: "end this user's subscriptions to this room".
 *
 * @param kind one of the constants below
 * @param target room slug or username, depending on {@code kind} (null for presence)
 * @param event the envelope; null for {@link #REVOKE}
 */
public record FanoutMessage(String kind, String target, RealtimeEvent event) {

  public static final String ROOM = "room";
  public static final String TYPING = "typing";
  public static final String DIRECT = "direct";
  public static final String NOTIFICATION = "notification";
  public static final String PRESENCE = "presence";

  /** {@code target} is "username\nslug". */
  public static final String REVOKE = "revoke";
}
