package dev.baatcheet.core.service;

import dev.baatcheet.core.domain.RoomName;
import dev.baatcheet.core.event.ChatEvent;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * An in-memory room: its member set, protected by one lock per room.
 *
 * <p>Membership changes and broadcasts happen under the same lock, so every member observes the
 * room's events in the same order (NFR-04). Delivery only calls {@link
 * dev.baatcheet.core.port.SessionSink#deliver}, which never blocks, so the critical section stays
 * tiny. Members whose sink refuses an event are collected into a {@code slow} list; the caller
 * disconnects them <em>after</em> releasing all locks.
 *
 * <p>A non-permanent room that becomes empty is marked <b>dead</b> under the lock and then removed
 * from the registry. A concurrent join that still holds a reference to a dead room gets {@code
 * false} from {@link #tryAdd} and retries with a fresh room, so a join can never be lost in a room
 * that is no longer registered. Thread-safe.
 */
final class Room {

  private final RoomName name;
  private final boolean permanent;
  private final Object lock = new Object();
  private final Set<Session> members = new LinkedHashSet<>(); // guarded by lock
  private boolean dead; // guarded by lock

  Room(RoomName name, boolean permanent) {
    this.name = name;
    this.permanent = permanent;
  }

  RoomName name() {
    return name;
  }

  /** Adds a member and delivers {@code joined} to everyone, joiner included; false if dead. */
  boolean tryAdd(Session session, ChatEvent joined, List<Session> slow) {
    synchronized (lock) {
      if (dead) {
        return false;
      }
      members.add(session);
      deliverToAll(joined, slow);
      return true;
    }
  }

  /** Delivers an event to every member in room order. */
  void broadcast(ChatEvent event, List<Session> slow) {
    synchronized (lock) {
      deliverToAll(event, slow);
    }
  }

  /**
   * Removes a member and delivers {@code left} to the remaining members, plus to the leaver if
   * {@code notifyLeaver} is true.
   *
   * @return true if the room is now dead (empty and not permanent) and must be unregistered
   */
  boolean remove(Session session, ChatEvent left, boolean notifyLeaver, List<Session> slow) {
    synchronized (lock) {
      if (!members.contains(session)) {
        return false;
      }
      if (notifyLeaver) {
        deliverToAll(left, slow);
        members.remove(session);
      } else {
        members.remove(session);
        deliverToAll(left, slow);
      }
      if (members.isEmpty() && !permanent) {
        dead = true;
      }
      return dead;
    }
  }

  /** Snapshot of the members in join order. */
  List<Session> members() {
    synchronized (lock) {
      return List.copyOf(members);
    }
  }

  int size() {
    synchronized (lock) {
      return members.size();
    }
  }

  private void deliverToAll(ChatEvent event, List<Session> slow) {
    for (Session member : members) {
      if (!member.sink().deliver(event)) {
        slow.add(member);
      }
    }
  }
}
