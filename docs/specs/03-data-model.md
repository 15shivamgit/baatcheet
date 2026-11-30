# 03 — Data Model

**Status:** Implemented for Phases 1–2 (v0.2.0); Phase 3 parts Draft · **Last updated:** 2026-11-30

## 1. Domain model (all phases)

```mermaid
classDiagram
  class User {
    long id  (P2+)
    Nickname username
    String displayName
    Instant createdAt
  }
  class Room {
    long id  (P2+)
    RoomName slug
    String name
    RoomType type  PUBLIC|PRIVATE|DIRECT
  }
  class Membership {
    Role role  OWNER|MEMBER
    Instant joinedAt
    Long lastReadMessageId (P3)
  }
  class ChatMessage {
    long id  (P2+)
    MessageType type  TEXT|ACTION|SYSTEM
    String content
    UUID clientMsgId (P2+)
    Instant createdAt
    Instant editedAt (P3)
    Instant deletedAt (P3)
  }
  User "1" -- "*" Membership
  Room "1" -- "*" Membership
  Room "1" -- "*" ChatMessage
  User "1" -- "*" ChatMessage : sender
```

## 2. Core value types (Java sketches)

Value objects validate in their compact constructor, so an invalid instance can never exist.

```java
public record Nickname(String value) {
    private static final Pattern VALID = Pattern.compile("^[A-Za-z][A-Za-z0-9_]{2,19}$");
    private static final Set<String> RESERVED = Set.of("server", "system", "admin", "root", "baatcheet");

    public Nickname {
        Objects.requireNonNull(value, "value");
        if (!VALID.matcher(value).matches() || RESERVED.contains(value.toLowerCase(Locale.ROOT))) {
            throw new ChatException(ErrorCode.E_NICK_INVALID, "Invalid nickname '%s'".formatted(value));
        }
    }

    /** Case-insensitive identity used as map key. */
    public String key() { return value.toLowerCase(Locale.ROOT); }
}

public record RoomName(String value) {          // "#general"
    public static RoomName parse(String raw) { /* lower-case, validate ^#[a-z0-9][a-z0-9-]{1,29}$ */ }
    public String slug() { return value.substring(1); }   // "general" — used in Phase 2+
}

public record MessageText(String value) {      // sanitized, trimmed, 1–2000 code points
    public static MessageText of(String raw) { /* TextSanitizer.strip(raw).strip(), then validate */ }
}

public enum MessageType { TEXT, ACTION, SYSTEM }

public record ChatMessage(RoomName room, Nickname sender, MessageType type, MessageText text, Instant sentAt) {}
```

Events produced by the core (sealed hierarchy, consumed by every transport adapter):

```java
public sealed interface ChatEvent permits
        MessagePosted, PrivateMessage, MemberJoined, MemberLeft, NickChanged, ServerNotice {}

public record MessagePosted(ChatMessage message) implements ChatEvent {}
public record PrivateMessage(Nickname from, Nickname to, MessageText text, Instant sentAt) implements ChatEvent {}
public record MemberJoined(RoomName room, Nickname who) implements ChatEvent {}
public record MemberLeft(RoomName room, Nickname who, String reason) implements ChatEvent {}
public record NickChanged(Nickname oldNick, Nickname newNick) implements ChatEvent {}
public record ServerNotice(String text) implements ChatEvent {}
```

A transport turns events into its own wire format with an exhaustive `switch` (pattern matching — the compiler
errors if a new event type is not handled):

```java
String encode(ChatEvent e) {
    return switch (e) {
        case MessagePosted(var m) when m.type() == MessageType.ACTION -> "ACTION %s %s %s %s".formatted(...);
        case MessagePosted(var m)          -> "MSG %s %s %s %s".formatted(...);
        case PrivateMessage p              -> "PM ...";
        case MemberJoined(var room, var who) -> "JOINED %s %s".formatted(room.value(), who.value());
        case MemberLeft l                  -> "LEFT ...";
        case NickChanged n                 -> "NICK ...";
        case ServerNotice(var text)        -> "SYS " + text;
    };
}
```

## 3. Phase 1 — in-memory structures

| Structure | Type | Purpose / concurrency notes |
|---|---|---|
| Sessions by nickname | `ConcurrentHashMap<String, Session>` (key = `Nickname.key()`) | Registration uses `putIfAbsent` → atomic uniqueness check, no lock needed. |
| Rooms by name | `ConcurrentHashMap<RoomName, Room>` | `computeIfAbsent` creates rooms atomically. A room that becomes empty is marked **dead** under its own lock, then removed with `remove(name, room)`. A join that still holds a dead room gets `false` from `tryAdd` and retries. *(Revised in T1.05: the original `computeIfPresent` idea could lose a join — see note below.)* |
| Room members | inside `Room`: `LinkedHashSet<Session>` guarded by the room's lock | One lock per room protects membership changes **and** broadcast, which gives per-room total order (NFR-04). |
| Session lock | `Session.lock` (one per session) | Every `ChatService` operation on a session holds it, so a session's own commands and a slow-consumer disconnect from another thread never interleave. **Lock order: session → room.** Never two session locks at once; slow consumers are disconnected only after all locks are released. |
| Session's rooms | inside `Session`: `CopyOnWriteArrayList<RoomName>` (join order) | Read often (cleanup, `/leave` default), written rarely. Last element = most recently joined. |
| Active room | `Session.activeRoom` — `volatile RoomName` | Only that session's reader thread writes it. |
| Outbound queue | `ArrayBlockingQueue<String>` (capacity 1,000) per session | `offer()` from any thread (non-blocking); `take()` by the writer thread. |
| Rate limiter | `TokenBucket` per session | Accessed only by that session's reader thread → no synchronization needed. |
| Stats | `LongAdder` counters + `AtomicLong` session-id sequence | `LongAdder` is faster than `AtomicLong` under contention. |

**Why not `computeIfPresent` for empty-room removal?** Join does `room = computeIfAbsent(...)` and *then*
`room.add(session)`. If the last member leaves in between, `computeIfPresent` removes the (still empty) room
and the joiner is added to a room that is no longer registered — a lost join. The dead flag closes that gap:
"empty → dead" and "add member" both happen under the room lock, so one of them always sees the other.

Invariants (asserted in tests):
1. A session is in room R's member set ⇔ R is in the session's room list.
2. A nickname key is in the session map ⇔ that session is open and registered.
3. A room exists in the room map ⇔ it has ≥ 1 member, or it is `#general`.

## 4. Phase 2 — PostgreSQL schema

File: `baatcheet-web/src/main/resources/db/migration/V1__init.sql` (Flyway). **Never edit an applied migration** —
add `V2__...sql` instead.

```sql
CREATE TABLE users (
    id             BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    username       VARCHAR(20)  NOT NULL,
    username_key   VARCHAR(20)  NOT NULL UNIQUE,          -- lower(username), case-insensitive uniqueness
    display_name   VARCHAR(40),
    password_hash  VARCHAR(100) NOT NULL,                 -- BCrypt, with {bcrypt} prefix
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    last_seen_at   TIMESTAMPTZ
);

CREATE TABLE rooms (
    id           BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    slug         VARCHAR(80)  NOT NULL UNIQUE,            -- 'general', or 'dm-12-57' for DIRECT
    name         VARCHAR(60)  NOT NULL,
    description  VARCHAR(280),
    type         VARCHAR(10)  NOT NULL CHECK (type IN ('PUBLIC','PRIVATE','DIRECT')),
    created_by   BIGINT       REFERENCES users(id),
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE TABLE room_members (
    room_id               BIGINT      NOT NULL REFERENCES rooms(id) ON DELETE CASCADE,
    user_id               BIGINT      NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    role                  VARCHAR(10) NOT NULL CHECK (role IN ('OWNER','MEMBER')),
    joined_at             TIMESTAMPTZ NOT NULL DEFAULT now(),
    last_read_message_id  BIGINT,                         -- Phase 3 (FR-303); nullable
    PRIMARY KEY (room_id, user_id)
);
CREATE INDEX idx_room_members_user ON room_members (user_id);

CREATE TABLE messages (
    id             BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    room_id        BIGINT       NOT NULL REFERENCES rooms(id) ON DELETE CASCADE,
    sender_id      BIGINT       REFERENCES users(id) ON DELETE SET NULL,   -- NULL for SYSTEM messages
    type           VARCHAR(10)  NOT NULL CHECK (type IN ('TEXT','ACTION','SYSTEM')),
    content        TEXT         NOT NULL CHECK (char_length(content) BETWEEN 1 AND 2000),
    client_msg_id  UUID,
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    edited_at      TIMESTAMPTZ,                          -- Phase 3 (FR-305)
    deleted_at     TIMESTAMPTZ,                          -- Phase 3 (FR-305), soft delete
    CONSTRAINT uq_messages_client_id UNIQUE (sender_id, client_msg_id)
);
CREATE INDEX idx_messages_room_id_desc ON messages (room_id, id DESC);

INSERT INTO rooms (slug, name, description, type) VALUES ('general', 'General', 'Everyone is here', 'PUBLIC');
```

**Direct messages (ADR-010):** a DM is a `DIRECT` room with exactly two members and slug
`dm-<smallerUserId>-<largerUserId>`, which makes "get or create" idempotent via the unique slug.

### Key queries

```sql
-- History page (FR-208): newest first, keyset pagination (stable and fast, unlike OFFSET)
SELECT m.id, m.type, m.content, m.created_at, m.edited_at, m.deleted_at, u.username
FROM messages m LEFT JOIN users u ON u.id = m.sender_id
WHERE m.room_id = :roomId AND (:before IS NULL OR m.id < :before)
ORDER BY m.id DESC
LIMIT :limit + 1;      -- limit ≤ 100; the extra row only says "there is more": nextCursor = smallest id in the page, else null

-- Idempotent insert (FR-210)
INSERT INTO messages (room_id, sender_id, type, content, client_msg_id)
VALUES (:roomId, :senderId, 'TEXT', :content, :clientMsgId)
ON CONFLICT (sender_id, client_msg_id) DO NOTHING
RETURNING id, created_at;   -- if no row returned, SELECT the existing one and re-ack it

-- Unread count (FR-303)
SELECT rm.room_id, COUNT(m.id) AS unread
FROM room_members rm
LEFT JOIN messages m ON m.room_id = rm.room_id
                    AND m.id > COALESCE(rm.last_read_message_id, 0)
                    AND m.sender_id IS DISTINCT FROM rm.user_id
                    AND m.deleted_at IS NULL
WHERE rm.user_id = :userId
GROUP BY rm.room_id;
```

### JPA mapping notes

- Use `@GeneratedValue(strategy = GenerationType.IDENTITY)` (matches `GENERATED ALWAYS AS IDENTITY`).
- **No JPA associations** (ADR-017): entities hold ids (`roomId`, `senderId`, `createdBy`; `room_members` uses an
  embedded record key `RoomMemberId(roomId, userId)`). Cross-table reads are explicit JPQL or DTO projections.
- Messages are written by `MessageWriter` (`INSERT … ON CONFLICT … RETURNING` via `JdbcClient`) and read through
  JPA; `MessageEntity` is `@Immutable`. History uses two JPQL keyset queries returning a `MessageRow` DTO with
  the sender's username joined in (`findPageBefore`, `findPageAfter`, Spring Data `Limit`) instead of the
  nullable-parameter SQL sketched above; the newest page is `before = Long.MAX_VALUE`. The service asks for
  `limit + 1` rows to know whether a next page exists.
- `created_at` values are set by the application (from a `Clock`, millisecond precision), also for
  `MessageWriter` inserts (since T2.08).
- `spring.jpa.open-in-view=false`; transactions live in services (`@Transactional`), never in controllers.
- `spring.jpa.hibernate.ddl-auto=validate` — Flyway owns the schema, Hibernate only checks it.
- Map enums with `@Enumerated(EnumType.STRING)`.
- Never expose entities in API responses; map to record DTOs.

## 5. Phase 3 — Redis keys and channels

| Key / channel | Type | Value | TTL | Purpose |
|---|---|---|---|---|
| `baatcheet:events` | Pub/Sub channel | JSON event envelope (below) | — | Cross-instance fan-out (FR-304) |
| `presence:user:{userId}` | Set | `instanceId\|sessionId` of every open session | none | Online while not empty (FR-302). *As built in T3.05: a set instead of the planned INCR/DECR counter, so a repeated disconnect report is harmless.* |
| `presence:version:{userId}` | String (integer) | transition counter, sent as `version` in `presence.*` events | none | Clients drop stale presence events |
| `presence:inst:{instanceId}` | String | `1` | 90 s, refreshed every 30 s | Heartbeat; missing = instance crashed |
| `presence:inst-sessions:{instanceId}` | Set | `userId\|username\|sessionId` | none | Find a crashed instance's sessions; every live instance repairs them on its heartbeat |
| `presence:instances` | Set | instance ids | none | Instances to check during repair |
| `typing:{roomSlug}:{username}` | String | `1` | 5 s | Optional server-side typing throttle (FR-301) |
| `ratelimit:{limit}:{key}` | String (integer) | GCRA "theoretical arrival time" in µs (Redis clock); `limit` is `login`, `register`, `chat`, `rest`, `typing` or `read`, `key` as in 05-api §3 (keys over 100 characters are SHA-256 hashed) | until the bucket is full again (≤ capacity × refill interval) | Distributed rate limit (T3.06). *As built: a token bucket via GCRA instead of the planned per-second counter, so redis mode enforces the same "burst, then rate" rule as local mode.* |

### Event envelope (used on Redis and as STOMP payload)

```json
{
  "v": 1,
  "type": "message.created",
  "eventId": "0b6f3f4e-2b1f-4a77-9a39-5a3c0f2d9f11",
  "origin": "app-1",
  "room": "java",
  "occurredAt": "2026-11-29T10:15:30.123Z",
  "data": {
    "id": 2001,
    "sender": "alice",
    "type": "TEXT",
    "content": "hello",
    "createdAt": "2026-11-29T10:15:30.120Z"
  }
}
```

Event `type` values: `message.created`, `message.edited`, `message.deleted`, `member.joined`, `member.left`,
`typing`, `presence.online`, `presence.offline`, `read.updated`. Full payload definitions are in
[04-protocol §3](04-protocol.md#3-websocket--stomp-contract-phase-23).

## 6. Data retention

- Phase 1: nothing is persisted; all state disappears on restart.
- Phase 2+: messages kept indefinitely (learning project). Soft-deleted messages keep their row, but API and
  STOMP responses return `"content": null, "deleted": true` for them. A retention job is in [PARKING-LOT](PARKING-LOT.md).
