package dev.baatcheet.core.event;

/**
 * Something that happened in the chat and must be delivered to one or more sessions.
 *
 * <p>Sealed, so every transport adapter can turn events into its wire format with an exhaustive
 * {@code switch}: adding a new event type is a compile error until every adapter handles it
 * (docs/specs/03-data-model.md §2). All implementations are immutable records.
 */
public sealed interface ChatEvent
    permits MessagePosted, PrivateMessage, MemberJoined, MemberLeft, NickChanged, ServerNotice {}
