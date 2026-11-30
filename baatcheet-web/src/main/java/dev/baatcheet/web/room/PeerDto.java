package dev.baatcheet.web.room;

import java.time.Instant;

/** The other person of a DM (T3.02), so the UI can show their name and presence. */
public record PeerDto(String username, String displayName, boolean online, Instant lastSeenAt) {}
