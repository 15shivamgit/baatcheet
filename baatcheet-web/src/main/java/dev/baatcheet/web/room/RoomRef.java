package dev.baatcheet.web.room;

/** A room's id and canonical slug, for services that act on a room without owning it. */
public record RoomRef(long id, String slug) {}
