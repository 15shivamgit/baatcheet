package dev.baatcheet.web.message;

import jakarta.validation.constraints.NotNull;

/** Body of {@code SEND /app/rooms/{slug}/typing} (04-protocol §3.2): {@code {"typing": true}}. */
public record TypingRequest(@NotNull Boolean typing) {}
