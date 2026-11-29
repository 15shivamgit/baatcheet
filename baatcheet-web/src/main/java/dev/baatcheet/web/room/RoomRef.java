package dev.baatcheet.web.room;

/**
 * A room's id and canonical slug, for services that act on a room without owning it. {@code direct}
 * marks a DM (ADR-010), whose events go to the participants' {@code /user/queue/dm}.
 */
public record RoomRef(long id, String slug, boolean direct) {}
