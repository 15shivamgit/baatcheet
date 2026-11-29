package dev.baatcheet.tcp;

import dev.baatcheet.protocol.ServerLine;

/**
 * What the {@link CommandHandler} needs from a connection: send a direct response, or end the
 * session. Keeps the handler testable without sockets.
 */
interface Responder {

  /** Queues a line for this client, in order with the events it receives. */
  void send(ServerLine line);

  /** Ends the session after {@code /quit}; the client receives {@code BYE <reason>}. */
  void quit(String reason);
}
