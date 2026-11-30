package dev.baatcheet.web.persistence;

/** Unread messages of one room for one user (T3.03, FR-303). */
public record UnreadCount(Long roomId, Long unread) {}
