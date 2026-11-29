package dev.baatcheet.web.realtime;

/**
 * Sent to {@code /user/queue/errors} when a frame is refused but the connection stays open
 * (04-protocol §3.3). {@code clientMsgId} links the error to a message the client sent, if any.
 */
public record ErrorEvent(String code, String message, String clientMsgId) {}
