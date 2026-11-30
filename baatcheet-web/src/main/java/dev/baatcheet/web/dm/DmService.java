package dev.baatcheet.web.dm;

import dev.baatcheet.core.domain.Nickname;
import dev.baatcheet.core.error.ChatException;
import dev.baatcheet.core.error.ErrorCode;
import dev.baatcheet.web.common.Timestamps;
import dev.baatcheet.web.persistence.MemberPeer;
import dev.baatcheet.web.persistence.MemberRole;
import dev.baatcheet.web.persistence.RoomEntity;
import dev.baatcheet.web.persistence.RoomMemberRepository;
import dev.baatcheet.web.persistence.RoomRepository;
import dev.baatcheet.web.persistence.RoomType;
import dev.baatcheet.web.persistence.RoomWriter;
import dev.baatcheet.web.persistence.UnreadCount;
import dev.baatcheet.web.persistence.UserEntity;
import dev.baatcheet.web.persistence.UserRepository;
import dev.baatcheet.web.presence.PresenceService;
import dev.baatcheet.web.room.PeerDto;
import dev.baatcheet.web.room.RoomDto;
import dev.baatcheet.web.room.RoomRef;
import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Direct messages (FR-209, ADR-010): a DM is a {@code DIRECT} room with slug {@code dm-<smaller
 * user id>-<larger user id>} and exactly two members. Opening one is idempotent and safe under
 * concurrency — both users opening the conversation at the same moment get the same room.
 * Membership never changes afterwards (no joining, leaving or adding), so existing room rules keep
 * the conversation private: non-members get 404 everywhere.
 */
@Service
public class DmService {

  static final String PREFIX = "dm-";

  private final UserRepository users;
  private final RoomRepository rooms;
  private final RoomMemberRepository members;
  private final RoomWriter writer;
  private final PresenceService presence;
  private final Clock clock;

  public DmService(
      UserRepository users,
      RoomRepository rooms,
      RoomMemberRepository members,
      RoomWriter writer,
      PresenceService presence,
      Clock clock) {
    this.users = users;
    this.rooms = rooms;
    this.members = members;
    this.writer = writer;
    this.presence = presence;
    this.clock = clock;
  }

  /**
   * Gets or creates the DM between the caller and {@code peerName}.
   *
   * @throws ChatException {@code E_NO_SUCH_USER}, {@code E_BAD_ARGS} (a DM with yourself)
   */
  @Transactional
  public RoomRef open(long userId, String peerName) {
    UserEntity peer = user(peerName);
    if (peer.getId() == userId) {
      throw new ChatException(
          ErrorCode.E_BAD_ARGS, "You cannot open a direct conversation with yourself");
    }
    String slug = slug(userId, peer.getId());
    Instant now = Timestamps.now(clock);
    long roomId = writer.directRoom(slug, now);
    writer.addMember(roomId, Math.min(userId, peer.getId()), MemberRole.MEMBER, now);
    writer.addMember(roomId, Math.max(userId, peer.getId()), MemberRole.MEMBER, now);
    return new RoomRef(roomId, slug, true);
  }

  /** {@code PUT /api/v1/dm/{username}}: the DM as a {@link RoomDto} named after the peer. */
  @Transactional
  public RoomDto openAsDto(long userId, String peerName) {
    RoomRef room = open(userId, peerName);
    UserEntity peer = user(peerName);
    return dto(
        room.slug(),
        unreadIn(userId, room.id()),
        new PeerDto(
            peer.getUsername(),
            displayName(peer.getUsername(), peer.getDisplayName()),
            presence.isOnline(peer.getId()),
            peer.getLastSeenAt()));
  }

  /**
   * {@code GET /api/v1/dm}: the caller's DMs, sorted by the peer's name. Three queries in total.
   */
  @Transactional(readOnly = true)
  public List<RoomDto> list(long userId) {
    List<RoomEntity> found = rooms.findJoined(userId, List.of(RoomType.DIRECT));
    if (found.isEmpty()) {
      return List.of();
    }
    List<Long> ids = found.stream().map(RoomEntity::getId).toList();
    Map<Long, MemberPeer> peers =
        members.findPeers(ids, userId).stream()
            .collect(Collectors.toMap(MemberPeer::roomId, Function.identity(), (a, b) -> a));
    Map<Long, Long> unread =
        members.countUnread(userId, ids).stream()
            .collect(Collectors.toMap(UnreadCount::roomId, UnreadCount::unread));
    Set<Long> online =
        presence.onlineAmong(peers.values().stream().map(MemberPeer::userId).toList());
    return found.stream()
        .map(room -> {
          MemberPeer peer = peers.get(room.getId());
          PeerDto dtoPeer =
              peer == null
                  ? null
                  : new PeerDto(
                      peer.username(),
                      displayName(peer.username(), peer.displayName()),
                      online.contains(peer.userId()),
                      peer.lastSeenAt());
          return dto(room.getSlug(), unread.getOrDefault(room.getId(), 0L), dtoPeer);
        })
        .sorted(
            Comparator.comparing((RoomDto dto) -> dto.name().toLowerCase(Locale.ROOT))
                .thenComparing(RoomDto::slug))
        .toList();
  }

  static String slug(long a, long b) {
    return PREFIX + Math.min(a, b) + "-" + Math.max(a, b);
  }

  /** A DM as a {@link RoomDto}: named after the peer, who is also given as {@code peer}. */
  private static RoomDto dto(String slug, long unread, PeerDto peer) {
    String name = peer != null ? peer.displayName() : slug;
    return new RoomDto(
        slug, name, null, RoomType.DIRECT.name(), 2, true, MemberRole.MEMBER.name(), unread, peer);
  }

  private long unreadIn(long userId, long roomId) {
    return members.countUnread(userId, List.of(roomId)).stream()
        .mapToLong(UnreadCount::unread)
        .sum();
  }

  private static String displayName(String username, String displayName) {
    return displayName != null ? displayName : username;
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
}
