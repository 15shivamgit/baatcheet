package dev.baatcheet.web.realtime;

import dev.baatcheet.web.message.MessageStored;
import dev.baatcheet.web.message.ReadMarkerMoved;
import dev.baatcheet.web.message.TypingChanged;
import dev.baatcheet.web.presence.PresenceChanged;
import dev.baatcheet.web.room.MembershipChanged;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * <b>Persist, then publish</b> (02-architecture §5.2, FR-208): turns domain events into {@link
 * RealtimeEvent} envelopes and delivers them only after the transaction that produced them has
 * committed. If it rolls back, nobody ever sees an event about data that does not exist. Events
 * published outside a transaction are delivered immediately.
 *
 * <p>Services know nothing about STOMP: they publish {@link MessageStored} and {@link
 * MembershipChanged}, and dependencies point one way ({@code realtime → message → room}).
 */
@Component
public class RealtimeDispatcher {

  static final String MESSAGE_CREATED = "message.created";
  static final String MEMBER_JOINED = "member.joined";
  static final String MEMBER_LEFT = "member.left";
  static final String TYPING = "typing";
  static final String PRESENCE_ONLINE = "presence.online";
  static final String PRESENCE_OFFLINE = "presence.offline";
  static final String READ_UPDATED = "read.updated";

  private final EventPublisher publisher;
  private final InstanceId instance;

  public RealtimeDispatcher(EventPublisher publisher, InstanceId instance) {
    this.publisher = publisher;
    this.instance = instance;
  }

  @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
  public void messageStored(MessageStored m) {
    var data =
        new RealtimeEvent.MessageCreated(
            m.id(), m.sender(), m.type().name(), m.content(), m.createdAt());
    RealtimeEvent event =
        RealtimeEvent.of(MESSAGE_CREATED, instance.value(), m.slug(), m.createdAt(), data);
    if (m.direct()) {
      m.directRecipients().forEach(username -> publisher.toDirect(username, event));
    } else {
      publisher.toRoom(m.slug(), event);
    }
  }

  /** T3.03: the user's other sessions clear the badge of that room. */
  @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
  public void readMarkerMoved(ReadMarkerMoved r) {
    publisher.toNotifications(
        r.username(),
        RealtimeEvent.of(
            READ_UPDATED,
            instance.value(),
            r.slug(),
            r.at(),
            new RealtimeEvent.ReadUpdated(r.slug(), r.lastReadMessageId())));
  }

  /** T3.02: presence of one user, for everyone (04-protocol §3.2: any authenticated user). */
  @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
  public void presenceChanged(PresenceChanged p) {
    publisher.toPresence(
        p.online()
            ? RealtimeEvent.of(
                PRESENCE_ONLINE,
                instance.value(),
                null,
                p.at(),
                new RealtimeEvent.PresenceOnline(p.username(), p.version()))
            : RealtimeEvent.of(
                PRESENCE_OFFLINE,
                instance.value(),
                null,
                p.at(),
                new RealtimeEvent.PresenceOffline(p.username(), p.lastSeenAt(), p.version())));
  }

  /** T3.01: typing is never stored and never part of a transaction: delivered at once. */
  @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
  public void typingChanged(TypingChanged t) {
    publisher.toRoomTyping(
        t.slug(),
        RealtimeEvent.of(
            TYPING,
            instance.value(),
            t.slug(),
            t.at(),
            new RealtimeEvent.Typing(t.username(), t.typing())));
  }

  @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
  public void membershipChanged(MembershipChanged c) {
    RealtimeEvent event =
        switch (c.change()) {
          case JOINED ->
              RealtimeEvent.of(
                  MEMBER_JOINED,
                  instance.value(),
                  c.slug(),
                  c.at(),
                  new RealtimeEvent.MemberJoined(c.username(), c.displayName()));
          case LEFT, REMOVED ->
              RealtimeEvent.of(
                  MEMBER_LEFT,
                  instance.value(),
                  c.slug(),
                  c.at(),
                  new RealtimeEvent.MemberLeft(
                      c.username(),
                      c.change() == MembershipChanged.Change.LEFT ? "left" : "removed"));
        };
    publisher.toRoom(c.slug(), event);
    if (c.change() != MembershipChanged.Change.JOINED) {
      // After member.left went out: the former member stops receiving this room's events — on
      // every instance in the redis mode (the revocation travels the same channel, in order).
      publisher.revokeRoomSubscriptions(c.username(), c.slug());
    }
  }
}
