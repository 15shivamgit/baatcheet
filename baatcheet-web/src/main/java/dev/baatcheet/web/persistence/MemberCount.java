package dev.baatcheet.web.persistence;

/** Number of members of one room (JPQL constructor expression). */
public record MemberCount(Long roomId, Long members) {}
