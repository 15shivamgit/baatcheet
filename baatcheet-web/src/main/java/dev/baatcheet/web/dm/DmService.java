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
import dev.baatcheet.web.persistence.UserEntity;
import dev.baatcheet.web.persistence.UserRepository;
import dev.baatcheet.web.room.RoomDto;
import dev.baatcheet.web.room.RoomRef;
import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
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
  private final Clock clock;

  public DmService(
      UserRepository users,
      RoomRepository rooms,
      RoomMemberRepository members,
      RoomWriter writer,
      Clock clock) {
    this.users = users;
    this.rooms = rooms;
    this.members = members;
    this.writer = writer;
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
    return dto(room.slug(), displayName(peer.getUsername(), peer.getDisplayName()));
  }

  /** {@code GET /api/v1/dm}: the caller's DMs, sorted by the peer's name. Two queries in total. */
  @Transactional(readOnly = true)
  public List<RoomDto> list(long userId) {
    List<RoomEntity> found = rooms.findJoined(userId, List.of(RoomType.DIRECT));
    if (found.isEmpty()) {
      return List.of();
    }
    Map<Long, MemberPeer> peers =
        members.findPeers(found.stream().map(RoomEntity::getId).toList(), userId).stream()
            .collect(Collectors.toMap(MemberPeer::roomId, Function.identity(), (a, b) -> a));
    return found.stream()
        .map(room -> {
          MemberPeer peer = peers.get(room.getId());
          String name =
              peer != null ? displayName(peer.username(), peer.displayName()) : room.getSlug();
          return dto(room.getSlug(), name);
        })
        .sorted(
            Comparator.comparing((RoomDto dto) -> dto.name().toLowerCase(Locale.ROOT))
                .thenComparing(RoomDto::slug))
        .toList();
  }

  static String slug(long a, long b) {
    return PREFIX + Math.min(a, b) + "-" + Math.max(a, b);
  }

  private static RoomDto dto(String slug, String peerName) {
    return new RoomDto(
        slug, peerName, null, RoomType.DIRECT.name(), 2, true, MemberRole.MEMBER.name(), 0);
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
