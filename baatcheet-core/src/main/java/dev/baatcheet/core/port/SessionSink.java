package dev.baatcheet.core.port;

import dev.baatcheet.core.event.ChatEvent;

/**
 * Port through which the core delivers events to one connected client (ADR-006).
 *
 * <p>Implemented by transport adapters, e.g. the TCP connection's bounded outbound queue (ADR-005).
 * Implementations must be thread-safe: any thread may call them.
 */
public interface SessionSink {

  /**
   * Hands an event to the client. <b>Must never block</b> and <b>must never call back into the
   * {@code ChatService}</b>: the core calls this while holding a room lock, so every member of a
   * room observes the same order (NFR-04).
   *
   * @return {@code false} if the client cannot accept the event (e.g. its queue is full); the core
   *     then disconnects it as a slow consumer
   */
  boolean deliver(ChatEvent event);

  /**
   * Asks the transport to close the connection. Called once by the core after it has removed the
   * session from all rooms; implementations should still be idempotent. Never called while the core
   * holds a lock.
   */
  void close(String reason);
}
