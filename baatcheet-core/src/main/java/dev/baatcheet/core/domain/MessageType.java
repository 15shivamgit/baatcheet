package dev.baatcheet.core.domain;

/** Kind of room message: normal text, a {@code /me} action, or a server-generated message. */
public enum MessageType {
  TEXT,
  ACTION,
  SYSTEM
}
