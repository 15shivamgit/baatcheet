package dev.baatcheet.protocol;

import java.util.Objects;

/**
 * A client line could not be parsed into a command.
 *
 * <p>The protocol module has no dependency on the core (ADR-006, NFR-06), so it has its own
 * exception. {@link #code()} returns the shared wire code ({@code E_UNKNOWN_COMMAND} or {@code
 * E_BAD_ARGS}, docs/specs/04-protocol.md §1.4), which the TCP command handler sends as {@code ERR
 * <code> <message>}. The message is safe to send to the client.
 */
public class CommandParseException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  /** Why parsing failed. */
  public enum Reason {
    UNKNOWN_COMMAND,
    BAD_ARGS
  }

  private final Reason reason;

  public CommandParseException(Reason reason, String message) {
    super(Objects.requireNonNull(message, "message"));
    this.reason = Objects.requireNonNull(reason, "reason");
  }

  public Reason reason() {
    return reason;
  }

  /** The wire error code, e.g. {@code E_BAD_ARGS}. */
  public String code() {
    return "E_" + reason.name();
  }
}
