package dev.baatcheet.web.room;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/**
 * {@code POST /api/v1/rooms} body (FR-204). Slug, name and description rules: 01-requirements §1.
 */
public record CreateRoomRequest(
    @NotBlank String slug,
    @NotBlank String name,
    String description,
    @NotNull RoomVisibility type) {}
