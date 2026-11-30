package dev.baatcheet.web.message;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

/** Body of {@code PUT /rooms/{slug}/read} and {@code SEND /app/rooms/{slug}/read} (T3.03). */
public record ReadRequest(@NotNull @Positive Long lastReadMessageId) {}
