package dev.baatcheet.web.room;

import dev.baatcheet.core.domain.Nickname;
import dev.baatcheet.core.domain.RoomName;
import dev.baatcheet.core.domain.TextSanitizer;
import dev.baatcheet.core.error.ChatException;
import dev.baatcheet.core.error.ErrorCode;
import dev.baatcheet.web.common.Timestamps;
import dev.baatcheet.web.persistence.MemberCount;
import dev.baatcheet.web.persistence.MemberRole;
import dev.baatcheet.web.persistence.MemberRow;
import dev.baatcheet.web.persistence.RoomEntity;
import dev.baatcheet.web.persistence.RoomMemberEntity;
import dev.baatcheet.web.persistence.RoomMemberId;
import dev.baatcheet.web.persistence.RoomMemberRepository;
import dev.baatcheet.web.persistence.RoomRepository;
import dev.baatcheet.web.persistence.RoomType;
import dev.baatcheet.web.persistence.RoomWriter;
import dev.baatcheet.web.persistence.UnreadCount;
import dev.baatcheet.web.persistence.UserEntity;
import dev.baatcheet.web.persistence.UserRepository;
import dev.baatcheet.web.presence.PresenceService;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Rooms and memberships (FR-204, FR-205, FR-206, FR-211, FR-214; 05-api §2.2).
 *
 * <p>Visibility rule (06-security §3.4): a {@code PRIVATE} or {@code DIRECT} room does not exist
 * for non-members — every endpoint answers {@code 404 E_ROOM_NOT_FOUND}, so even its existence
 * stays hidden. Membership changes by others are owner-only ({@code 403 E_FORBIDDEN}). When the
 * owner leaves, the longest-standing member becomes owner; the last member leaving keeps the room.
 * Room lists cost a fixed number of queries, independent of the number of rooms.
 *
 * <p>Every membership change publishes a {@link MembershipChanged} event inside the transaction
 * (T2.08); it reaches clients only after commit.
 */
@Service
public class RoomService {

  private static final Logger log = LoggerFactory.getLogger(RoomService.class);
  private static final List<RoomType> LISTED_IN_JOINED = List.of(RoomType.PUBLIC, RoomType.PRIVATE);
  private static final String DM_PREFIX = "dm-";

  private final RoomRepository rooms;
  private final RoomMemberRepository members;
  private final RoomWriter writer;
  private final UserRepository users;
  private final ApplicationEventPublisher events;
  private final PresenceService presence;
  private final Clock clock;

  public RoomService(
      RoomRepository rooms,
      RoomMemberRepository members,
      RoomWriter writer,
      UserRepository users,
      ApplicationEventPublisher events,
      PresenceService presence,
      Clock clock) {
    this.rooms = rooms;
    this.members = members;
    this.writer = writer;
    this.users = users;
    this.events = events;
    this.presence = presence;
    this.clock = clock;
  }

  /** Which rooms {@link #list} returns. */
  public enum Scope {
    /** Public and private rooms the caller has joined (DMs have their own endpoint). */
    JOINED,
    /** All public rooms, joined or not. */
    PUBLIC
  }

  /**
   * FR-204: creates a room; the creator becomes its owner.
   *
   * @throws ChatException {@code E_ROOM_INVALID}, {@code E_BAD_ARGS}, {@code E_ROOM_EXISTS}
   */
  @Transactional
  public RoomDto create(long userId, CreateRoomRequest request) {
    String slug = validSlug(request.slug());
    String name = requiredText(request.name(), 60, "Room name");
    String description = optionalText(request.description(), 280, "Description");
    if (rooms.existsBySlug(slug)) {
      throw exists(slug);
    }
    Instant now = Timestamps.now(clock);
    RoomType type = RoomType.valueOf(request.type().name());
    RoomEntity room;
    try {
      room = rooms.saveAndFlush(new RoomEntity(slug, name, description, type, userId, now));
    } catch (DataIntegrityViolationException concurrentCreate) {
      throw exists(slug);
    }
    members.save(new RoomMemberEntity(room.getId(), userId, MemberRole.OWNER, now));
    log.info("Room {} ({}) created by user {}", slug, type, userId);
    return toDto(room, 1, Optional.of(MemberRole.OWNER), 0);
  }

  /** FR-205: rooms for the caller, sorted by slug. */
  @Transactional(readOnly = true)
  public List<RoomDto> list(long userId, Scope scope) {
    List<RoomEntity> found =
        switch (scope) {
          case JOINED -> rooms.findJoined(userId, LISTED_IN_JOINED);
          case PUBLIC -> rooms.findByTypeOrderBySlug(RoomType.PUBLIC);
        };
    if (found.isEmpty()) {
      return List.of();
    }
    List<Long> ids = found.stream().map(RoomEntity::getId).toList();
    Map<Long, Long> counts =
        members.countMembers(ids).stream()
            .collect(Collectors.toMap(MemberCount::roomId, MemberCount::members));
    Map<Long, MemberRole> roles =
        members.findByIdUserIdAndIdRoomIdIn(userId, ids).stream()
            .collect(Collectors.toMap(RoomMemberEntity::getRoomId, RoomMemberEntity::getRole));
    Map<Long, Long> unread = unread(userId, ids);
    return found.stream()
        .map(room ->
            toDto(
                room,
                counts.getOrDefault(room.getId(), 0L),
                Optional.ofNullable(roles.get(room.getId())),
                unread.getOrDefault(room.getId(), 0L)))
        .toList();
  }

  /** A single room the caller may see. */
  @Transactional(readOnly = true)
  public RoomDto get(long userId, String slug) {
    RoomEntity room = visibleRoom(userId, slug);
    return toDto(
        room,
        members.countByIdRoomId(room.getId()),
        role(room, userId),
        unread(userId, List.of(room.getId())).getOrDefault(room.getId(), 0L));
  }

  /** T3.03: unread messages per room for this user, one query (rooms they are not in: absent). */
  public Map<Long, Long> unread(long userId, List<Long> roomIds) {
    return members.countUnread(userId, roomIds).stream()
        .collect(Collectors.toMap(UnreadCount::roomId, UnreadCount::unread));
  }

  /** T2.07: may this user receive the room's real-time events? Unknown rooms: no. */
  @Transactional(readOnly = true)
  public boolean isMember(long userId, String slug) {
    return rooms
        .findBySlug(slug.toLowerCase(Locale.ROOT))
        .map(room -> members.isMember(room.getId(), userId))
        .orElse(false);
  }

  /**
   * T2.08: the room a member acts in (e.g. sends a message to).
   *
   * @throws ChatException {@code E_ROOM_NOT_FOUND} (unknown, or private and not a member), {@code
   *     E_NOT_IN_ROOM} (a public room the caller has not joined)
   */
  @Transactional(readOnly = true)
  public RoomRef memberRoom(long userId, String slug) {
    RoomEntity room = visibleRoom(userId, slug);
    if (!members.isMember(room.getId(), userId)) {
      throw new ChatException(ErrorCode.E_NOT_IN_ROOM, "Join " + room.getSlug() + " first");
    }
    return new RoomRef(room.getId(), room.getSlug(), room.getType() == RoomType.DIRECT);
  }

  /** T2.09: usernames of a room's members (the two participants of a DM). */
  @Transactional(readOnly = true)
  public List<String> memberNames(RoomRef room) {
    return members.findMemberRows(room.id()).stream().map(MemberRow::username).toList();
  }

  /** FR-206: joins a public room. Idempotent. Private rooms need the owner (FR-214). */
  @Transactional
  public void join(long userId, String slug) {
    RoomEntity room = visibleRoom(userId, slug);
    if (members.isMember(room.getId(), userId)) {
      return;
    }
    // A visible room the caller is not in is public: private/direct ones are 404 above.
    if (addMembership(room, userId)) {
      log.info("User {} joined room {}", userId, room.getSlug());
      publish(room, user(userId), MembershipChanged.Change.JOINED);
    }
  }

  /**
   * FR-206: leaves a room. Idempotent; transfers ownership if the owner leaves. A DM always keeps
   * both participants ({@code E_FORBIDDEN}).
   */
  @Transactional
  public void leave(long userId, String slug) {
    RoomEntity room = visibleRoom(userId, slug);
    if (room.getType() == RoomType.DIRECT) {
      throw new ChatException(ErrorCode.E_FORBIDDEN, "Direct conversations cannot be left");
    }
    if (removeMembership(room, userId)) {
      publish(room, user(userId), MembershipChanged.Change.LEFT);
    }
  }

  /** FR-211: members in join order. Only members may list them. */
  @Transactional(readOnly = true)
  public List<MemberDto> members(long userId, String slug) {
    RoomEntity room = visibleRoom(userId, slug);
    if (!members.isMember(room.getId(), userId)) {
      throw new ChatException(ErrorCode.E_NOT_IN_ROOM, "You are not a member of " + room.getSlug());
    }
    List<MemberRow> rows = members.findMemberRows(room.getId());
    Set<Long> online = presence.onlineAmong(rows.stream().map(MemberRow::userId).toList());
    return rows.stream()
        .map(row ->
            new MemberDto(
                row.username(),
                row.displayName() != null ? row.displayName() : row.username(),
                row.role().name(),
                row.joinedAt(),
                online.contains(row.userId()),
                row.lastSeenAt()))
        .toList();
  }

  /** FR-214: the owner adds a user. Idempotent. */
  @Transactional
  public void addMember(long ownerId, String slug, String username) {
    RoomEntity room = ownedRoom(ownerId, slug);
    UserEntity target = user(username);
    if (!members.isMember(room.getId(), target.getId()) && addMembership(room, target.getId())) {
      log.info("User {} added to room {} by its owner", target.getId(), room.getSlug());
      publish(room, target, MembershipChanged.Change.JOINED);
    }
  }

  /** FR-214: the owner removes a user. Removing yourself is the same as leaving. */
  @Transactional
  public void removeMember(long ownerId, String slug, String username) {
    RoomEntity room = ownedRoom(ownerId, slug);
    UserEntity target = user(username);
    if (removeMembership(room, target.getId())) {
      boolean self = target.getId() == ownerId;
      publish(
          room, target, self ? MembershipChanged.Change.LEFT : MembershipChanged.Change.REMOVED);
    }
  }

  // ---- helpers ----

  /** The room, if the caller may know it exists; otherwise 404 (never 403: existence is secret). */
  private RoomEntity visibleRoom(long userId, String slug) {
    RoomEntity room =
        rooms.findBySlug(slug.toLowerCase(Locale.ROOT)).orElseThrow(() -> notFound(slug));
    if (room.getType() != RoomType.PUBLIC && !members.isMember(room.getId(), userId)) {
      throw notFound(slug);
    }
    return room;
  }

  private RoomEntity ownedRoom(long ownerId, String slug) {
    RoomEntity room = visibleRoom(ownerId, slug);
    if (room.getType() == RoomType.DIRECT || role(room, ownerId).orElse(null) != MemberRole.OWNER) {
      throw new ChatException(
          ErrorCode.E_FORBIDDEN, "Only the room owner can manage members of " + room.getSlug());
    }
    return room;
  }

  /** Adds a membership; false if a concurrent request added it first (same outcome). */
  private boolean addMembership(RoomEntity room, long userId) {
    return writer.addMember(room.getId(), userId, MemberRole.MEMBER, Timestamps.now(clock));
  }

  /** Removes a membership; false if there was none. */
  private boolean removeMembership(RoomEntity room, long userId) {
    Optional<RoomMemberEntity> membership =
        members.findById(new RoomMemberId(room.getId(), userId));
    if (membership.isEmpty()) {
      return false;
    }
    members.delete(membership.get());
    members.flush();
    log.info("User {} left room {}", userId, room.getSlug());
    if (membership.get().getRole() == MemberRole.OWNER) {
      members
          .findFirstByIdRoomIdOrderByJoinedAtAscIdUserIdAsc(room.getId())
          .ifPresent(next -> {
            next.setRole(MemberRole.OWNER);
            log.info("Ownership of room {} passed to user {}", room.getSlug(), next.getUserId());
          });
    }
    return true;
  }

  private void publish(RoomEntity room, UserEntity user, MembershipChanged.Change change) {
    String displayName = user.getDisplayName() != null ? user.getDisplayName() : user.getUsername();
    events.publishEvent(
        new MembershipChanged(
            room.getSlug(), user.getUsername(), displayName, change, Timestamps.now(clock)));
  }

  private UserEntity user(long userId) {
    return users.findById(userId).orElseThrow(() -> new ChatException(ErrorCode.E_NO_SUCH_USER));
  }

  private Optional<MemberRole> role(RoomEntity room, long userId) {
    return members.findById(new RoomMemberId(room.getId(), userId)).map(RoomMemberEntity::getRole);
  }

  private UserEntity user(String rawUsername) {
    Nickname name;
    try {
      name = new Nickname(rawUsername);
    } catch (ChatException invalidName) {
      throw new ChatException(ErrorCode.E_NO_SUCH_USER); // an invalid name cannot exist
    }
    return users
        .findByUsernameKey(name.key())
        .orElseThrow(() ->
            new ChatException(ErrorCode.E_NO_SUCH_USER, "No such user '" + name.value() + "'"));
  }

  /** Same rules as Phase 1 room names without the '#'; 'dm-' is reserved for DMs (ADR-010). */
  private static String validSlug(String raw) {
    String slug = raw.strip().toLowerCase(Locale.ROOT);
    try {
      RoomName.parse("#" + slug);
    } catch (ChatException invalid) {
      throw new ChatException(
          ErrorCode.E_ROOM_INVALID,
          "Slug must be 2-30 characters: lowercase letters, digits or '-', not starting with '-'");
    }
    if (slug.startsWith(DM_PREFIX)) {
      throw new ChatException(ErrorCode.E_ROOM_INVALID, "Slugs starting with 'dm-' are reserved");
    }
    return slug;
  }

  private static String requiredText(String raw, int maxCodePoints, String what) {
    String clean = TextSanitizer.strip(raw).strip();
    if (clean.isEmpty() || clean.codePointCount(0, clean.length()) > maxCodePoints) {
      throw new ChatException(
          ErrorCode.E_BAD_ARGS, what + " must be 1-" + maxCodePoints + " characters");
    }
    return clean;
  }

  private static String optionalText(String raw, int maxCodePoints, String what) {
    if (raw == null || TextSanitizer.strip(raw).isBlank()) {
      return null;
    }
    String clean = TextSanitizer.strip(raw).strip();
    if (clean.codePointCount(0, clean.length()) > maxCodePoints) {
      throw new ChatException(
          ErrorCode.E_BAD_ARGS, what + " must be at most " + maxCodePoints + " characters");
    }
    return clean;
  }

  private static RoomDto toDto(
      RoomEntity room, long memberCount, Optional<MemberRole> role, long unreadCount) {
    return new RoomDto(
        room.getSlug(),
        room.getName(),
        room.getDescription(),
        room.getType().name(),
        memberCount,
        role.isPresent(),
        role.map(Enum::name).orElse(null),
        unreadCount,
        null);
  }

  private static ChatException notFound(String slug) {
    return new ChatException(
        ErrorCode.E_ROOM_NOT_FOUND, "Room '" + safe(slug) + "' does not exist");
  }

  private static ChatException exists(String slug) {
    return new ChatException(ErrorCode.E_ROOM_EXISTS, "Room '" + slug + "' already exists");
  }

  /** Echo a path value only if it looks like a slug (no control characters or long junk). */
  private static String safe(String raw) {
    return raw.matches("[A-Za-z0-9-]{1,40}") ? raw.toLowerCase(Locale.ROOT) : "?";
  }
}
