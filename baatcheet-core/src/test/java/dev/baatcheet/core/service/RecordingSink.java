package dev.baatcheet.core.service;

import dev.baatcheet.core.event.ChatEvent;
import dev.baatcheet.core.port.SessionSink;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/** Test double: records delivered events; can simulate a full queue. Thread-safe. */
final class RecordingSink implements SessionSink {

  private final List<ChatEvent> events = new ArrayList<>();
  private final AtomicInteger closeCalls = new AtomicInteger();
  private volatile boolean accepting = true;
  private volatile String closeReason;

  @Override
  public synchronized boolean deliver(ChatEvent event) {
    if (!accepting) {
      return false;
    }
    events.add(event);
    return true;
  }

  @Override
  public void close(String reason) {
    closeCalls.incrementAndGet();
    closeReason = reason;
  }

  /** All events received so far. */
  synchronized List<ChatEvent> events() {
    return List.copyOf(events);
  }

  /** Events received since the last drain, then forgets them. */
  synchronized List<ChatEvent> drain() {
    List<ChatEvent> copy = List.copyOf(events);
    events.clear();
    return copy;
  }

  /** From now on, refuse every event (simulates a full outbound queue). */
  void rejectEverything() {
    accepting = false;
  }

  int closeCalls() {
    return closeCalls.get();
  }

  String closeReason() {
    return closeReason;
  }
}
