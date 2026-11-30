# 04 — Protocols

**Status:** Implemented for Phases 1–2 (v0.2.0); Phase 3 parts Draft · **Last updated:** 2026-11-30

Two wire contracts:
1. **Baatcheet Text Protocol v1** — line-based TCP protocol for Phase 1 (ADR-003).
2. **WebSocket/STOMP contract** — real-time channel for the web app in Phase 2–3 (ADR-007).

---

## 1. Baatcheet Text Protocol v1 (TCP)

### 1.1 Framing

| Rule | Value |
|---|---|
| Transport | TCP, default port `5555` |
| Encoding | UTF-8 |
| Frame | One message per line, terminated by `\n` (LF). A trailing `\r` is stripped, so CRLF clients (telnet) work. |
| Max line length | 4,096 **bytes** before the terminator. Longer → `ERR E_LINE_TOO_LONG`, the rest of the line is discarded, the connection stays open. |
| Field separator | Single space. The **last** field of a line (message text, reason) is "rest of line" and may contain spaces. |
| Timestamps | ISO-8601 UTC with milliseconds: `2026-11-29T10:15:30.123Z` |
| Case | Commands are case-insensitive (`/JOIN` = `/join`). Server line types are always UPPER-case. |
| Empty lines | Ignored (no response). |
| Byte order mark | A UTF-8 BOM (U+FEFF) at the very start of the stream is dropped by the server; the reference client never sends one. |
| Protocol version | Sent in `WELCOME`. Breaking changes increment it. |

### 1.2 Client → server

A line starting with `/` is a command; any other non-empty line is a chat message to the active room.
To send a message that starts with `/`, prefix it with another slash: `//shrug` is sent as the text `/shrug`.

| Command | Syntax | Allowed before `/nick`? | Success response | Errors | FR |
|---|---|---|---|---|---|
| nick | `/nick <name>` | yes | `OK NICK <name>` (+ `JOINED #general <name>` on first registration) | E_NICK_INVALID, E_NICK_TAKEN | FR-102, 103, 115 |
| join | `/join <#room>` | no | `JOINED #room <nick>` (broadcast) or `OK JOIN #room` if already a member | E_ROOM_INVALID | FR-104, 107 |
| leave | `/leave [#room]` | no | `LEFT #room <nick> left` (broadcast, incl. self) | E_NOT_IN_ROOM, E_NO_ACTIVE_ROOM | FR-105 |
| *(text)* | `<text>` | no | `MSG #room <nick> <ts> <text>` (broadcast, incl. self) | E_NO_ACTIVE_ROOM, E_MESSAGE_INVALID, E_RATE_LIMITED | FR-106 |
| msg | `/msg <nick> <text>` | no | `PM <from> <to> <ts> <text>` to sender and recipient | E_NO_SUCH_USER, E_MESSAGE_INVALID, E_RATE_LIMITED | FR-110 |
| me | `/me <action>` | no | `ACTION #room <nick> <ts> <action>` (broadcast) | as text | FR-111 |
| rooms | `/rooms` | no | `ROOMS #general=5 #java=2` (sorted by name) | — | FR-108 |
| who | `/who [#room]` | no | `WHO #room alice bob carol` (sorted, case-insensitive) | E_ROOM_NOT_FOUND, E_NO_ACTIVE_ROOM | FR-109 |
| help | `/help` | yes | one or more `SYS <usage line>` lines, ending with `OK HELP` | — | FR-112 |
| ping | `/ping` | yes | `PONG <ts>` | — | FR-114 |
| stats | `/stats` | no | `SYS uptime=3h12m05s sessions=42 rooms=7 messages=1830 msgRate=12.5/s` (rate = average over the last 60 s) | — | FR-119 |
| quit | `/quit [reason]` | yes | `BYE <reason or "quit">`, then the server closes the socket | — | FR-113 |

Unknown command → `ERR E_UNKNOWN_COMMAND Unknown command '/foo'. Try /help`.
Missing arguments → `ERR E_BAD_ARGS Usage: /msg <nick> <text>`.

### 1.3 Server → client

| Line type | Format | Meaning |
|---|---|---|
| `WELCOME` | `WELCOME <server> <protocolVersion>` | First line after connect. |
| `OK` | `OK <COMMAND> [detail]` | Command succeeded and there is no other natural response. |
| `ERR` | `ERR <CODE> <human-readable message>` | Command failed. Connection stays open unless followed by `BYE`. |
| `MSG` | `MSG <#room> <nick> <ts> <text>` | Room chat message. |
| `ACTION` | `ACTION <#room> <nick> <ts> <text>` | `/me` action. |
| `PM` | `PM <from> <to> <ts> <text>` | Private message. |
| `JOINED` | `JOINED <#room> <nick>` | Someone (possibly you) joined. |
| `LEFT` | `LEFT <#room> <nick> <reason>` | Someone left. Reasons: `left`, `quit`, `connection-lost`, `idle-timeout`, `slow-consumer`, `shutdown`, or the user's `/quit` text (sanitized, max 200 code points; blank → `quit`). |
| `NICK` | `NICK <old> <new>` | Nickname change, sent to everyone sharing a room. |
| `ROOMS` | `ROOMS [#room=count …]` | Room list. |
| `WHO` | `WHO <#room> [nick …]` | Member list. |
| `PONG` | `PONG <ts>` | Reply to `/ping`. |
| `SYS` | `SYS <text>` | Informational server notice. |
| `BYE` | `BYE <reason>` | Server is about to close the connection. |

Clients must ignore unknown line types (forward compatibility). The reference decoder (`ServerLineCodec`)
also ignores malformed lines of known types. No field ever contains CR or LF; single-word fields contain no
whitespace; timestamps always have exactly three fraction digits.

### 1.4 Error codes (shared across all phases)

| Code | When |
|---|---|
| `E_NOT_REGISTERED` | Command requires `/nick` first. |
| `E_NICK_INVALID` | Nickname fails validation or is reserved. |
| `E_NICK_TAKEN` | Nickname already in use (case-insensitive). |
| `E_ROOM_INVALID` | Room name fails validation. |
| `E_ROOM_NOT_FOUND` | Room does not exist. |
| `E_ROOM_EXISTS` | (P2+) Room slug already taken on create. |
| `E_NOT_IN_ROOM` | Action requires membership. |
| `E_NO_ACTIVE_ROOM` | No active room for plain text / default argument. |
| `E_NO_SUCH_USER` | Target user not connected (P1) / does not exist (P2+). |
| `E_MESSAGE_INVALID` | Empty after sanitizing, or longer than 2000 code points. |
| `E_LINE_TOO_LONG` | Line exceeded 4,096 bytes. |
| `E_UNKNOWN_COMMAND` | Not a known command. |
| `E_BAD_ARGS` | Wrong or missing arguments. |
| `E_RATE_LIMITED` | Too many messages (token bucket empty). |
| `E_SLOW_CONSUMER` | Outbound queue full; connection will be closed. |
| `E_IDLE_TIMEOUT` | No data received for the idle timeout; connection will be closed. |
| `E_SERVER_FULL` | Max connections (global or per IP) reached; connection will be closed. |
| `E_FORBIDDEN` | (P2+) Authenticated but not allowed (e.g. private room). |
| `E_NOT_FOUND` | (P2+) Unknown REST endpoint or STOMP `/app` destination, or a resource without a more specific code. Never sent over TCP. |
| `E_UNAUTHORIZED` | (P2+) Missing/invalid/expired token. |
| `E_INTERNAL` | Unexpected server error (details only in server log). |

### 1.5 Example session

```text
S: WELCOME baatcheet 1
C: hello?
S: ERR E_NOT_REGISTERED Use /nick <name> first
C: /nick alice
S: OK NICK alice
S: JOINED #general alice
C: /join #java
S: JOINED #java alice
S: JOINED #java bob                       ← bob joins a bit later
S: MSG #java bob 2026-11-29T10:15:31.004Z hi alice!
C: hey bob, records are great
S: MSG #java alice 2026-11-29T10:15:35.420Z hey bob, records are great
C: /msg bob want to pair on T1.08?
S: PM alice bob 2026-11-29T10:15:40.001Z want to pair on T1.08?
C: /who
S: WHO #java alice bob
C: /quit see you
S: BYE see you
```

### 1.6 Parsing notes for implementers

- Split a command line with `line.split(" ", n)` using a per-command limit, e.g. `/msg` → limit 3, so the text
  keeps its spaces.
- Parser output is a sealed `Command` type. Parsing never touches the `ChatService`; it is a pure function and
  is unit-tested exhaustively (T1.03). Parse failures throw `CommandParseException` (protocol module) carrying
  `E_UNKNOWN_COMMAND` or `E_BAD_ARGS`.
- The command name is read **immediately** after `/` (so `/ join` is an unknown command), then arguments are
  separated by one or more whitespace characters. A line starting with whitespace is chat text.
- Unknown command names are echoed in the error only if they match `[A-Za-z0-9_-]{1,20}`.
- The server sanitizes text **before** validation (strip control chars, trim). The client sanitizes again before
  printing (defence in depth).

---

## 2. Choosing STOMP for Phase 2

Raw WebSocket gives only "send bytes"; we would have to invent subscriptions, routing and acks ourselves.
STOMP over WebSocket gives destinations, `SUBSCRIBE`, headers and heart-beats, and Spring supports it natively.
See ADR-007 for the trade-off.

---

## 3. WebSocket / STOMP contract (Phase 2–3)

### 3.1 Connection

| Item | Value |
|---|---|
| Endpoint | `ws(s)://<host>/ws` (native WebSocket, no SockJS fallback) |
| Sub-protocol | STOMP 1.2 |
| Authentication | `CONNECT` frame header `Authorization: Bearer <jwt>`. Invalid/missing → `ERROR` frame with `message: E_UNAUTHORIZED`, then close. |
| Heart-beats | `10000,10000` (client and server every 10 s) |
| Max frame size | 64 KB (`setMessageSizeLimit`), send buffer 512 KB, send time limit 10 s (Spring's built-in slow-consumer protection, same idea as ADR-005) |
| Allowed origins | Configured list (`baatcheet.cors.allowed-origins`, default `http://localhost:8080`); wildcards are refused at startup |
| Errors before close | `ERROR` frame whose `message` header is the error code (e.g. `E_UNAUTHORIZED`), body = short explanation |
| Order | Messages to one client keep their publish order (`preservePublishOrder`) |

### 3.2 Destinations

Application prefix `/app` (client → server, handled by `@MessageMapping`). Broker prefixes `/topic`, `/queue`.
User prefix `/user`.

**Client SEND (client → server)**

| Destination | Payload | Effect | FR |
|---|---|---|---|
| `/app/rooms/{slug}/messages` | `SendMessage` | Persist + broadcast `message.created`; ack to sender | FR-207, 208, 210 |
| `/app/dm/{username}/messages` | `SendMessage` | Get-or-create DM room, then as above; the event goes to both participants' `/user/queue/dm` (all their sessions). A refused message creates no DM. `/app/rooms/{dm-slug}/messages` works too. | FR-209 |
| `/app/rooms/{slug}/typing` | `{ "typing": true }` | Broadcast `typing` to `/topic/rooms/{slug}/typing` (not persisted). Rooms and DMs; members only (`E_NOT_IN_ROOM` / `E_ROOM_NOT_FOUND`); throttled per user and room (burst 3, then 1 per 2 s) — extra events are dropped silently. The sender's own subscription receives the event too; clients ignore their own `username`. | FR-301 |
| `/app/rooms/{slug}/read` | `{ "lastReadMessageId": 2001 }` | Update read marker (forward only, must be a message of the room); `read.updated` to all the user's sessions. Throttled per user (burst 10, then 1/s; extras dropped) | FR-303 |
| `/app/messages/{id}/edit` | `{ "content": "fixed text" }` | Edit own message (≤ 15 min) | FR-305 |
| `/app/messages/{id}/delete` | `{}` | Soft-delete own message | FR-305 |

**Client SUBSCRIBE**

| Destination | Receives | Authorization |
|---|---|---|
| `/topic/rooms/{slug}` | `message.*`, `member.*` events for the room | Must be a member (checked in `SubscriptionGuard`) |
| `/topic/rooms/{slug}/typing` | `typing` events | Must be a member |
| `/topic/presence` | `presence.online` / `presence.offline` | Any authenticated user |
| `/user/queue/dm` | `message.*` events of the user's DM rooms | Own queue only (Spring resolves per user) |
| `/user/queue/acks` | `MessageAck` | Own queue only |
| `/user/queue/errors` | `ErrorEvent` (only to the session whose frame was refused) | Own queue only |
| `/user/queue/notifications` | `read.updated`, membership changes (added to private room) | Own queue only |

Clients may **not** SEND to `/topic/**` or `/queue/**` directly — rejected with `E_FORBIDDEN`.

### 3.3 Payloads (JSON)

```jsonc
// SendMessage (client → server)
{ "clientMsgId": "7c1e6f0a-3c8a-4f0e-9a1c-2f9d6b8e1a22", "content": "hello", "type": "TEXT" }   // type: TEXT | ACTION

// MessageAck (→ /user/queue/acks)
{ "clientMsgId": "7c1e6f0a-…", "messageId": 2001, "room": "java", "createdAt": "2026-11-29T10:15:30.120Z" }

// ErrorEvent (→ /user/queue/errors)
{ "code": "E_RATE_LIMITED", "message": "Slow down: max 5 messages per second", "clientMsgId": "7c1e6f0a-…" }
```

**STOMP errors (T2.12).** Two kinds, always with a code from §1.4:

| Situation | Client receives | Connection |
|---|---|---|
| A frame is refused (subscription/send not allowed) or an `/app` handler fails | `ErrorEvent` on `/user/queue/errors` of the sending session: the rule's code (with `clientMsgId` for a refused message), `E_BAD_ARGS` for missing fields or unreadable JSON, `E_NOT_FOUND` for an unknown `/app` destination, `E_INTERNAL` (fixed text) for anything unexpected | stays open |
| `CONNECT` without a valid token, or a frame that cannot be decoded | STOMP `ERROR` frame, header `message: <code>` (`E_UNAUTHORIZED`, `E_BAD_ARGS`; `E_INTERNAL` otherwise), short text body | closed by the server |

All server → client events use the **event envelope** from
[03-data-model §5](03-data-model.md#event-envelope-used-on-redis-and-as-stomp-payload). `data` by type:

| `type` | `data` |
|---|---|
| `message.created` | `{ id, sender, type, content, createdAt }` |
| `message.edited` | `{ id, content, editedAt }` |
| `message.deleted` | `{ id, deletedAt }` |
| `member.joined` | `{ username, displayName }` |
| `member.left` | `{ username, reason }` |
| `typing` | `{ username, typing }` (`typing:false` sent explicitly on message send) |
| `presence.online` | `{ username, version }` — first open session of the user (T3.02); envelope `room` is `null`; ignore a `version` lower than the last one seen for that user (T3.05) |
| `presence.offline` | `{ username, lastSeenAt, version }` — last session closed (also when the socket just drops); `last_seen_at` is stored before the event is sent |
| `read.updated` | `{ room, lastReadMessageId }` |

### 3.4 Client behaviour rules

1. On connect/reconnect: subscribe to all joined rooms + user queues **with a `receipt` header**, wait until the
   server has confirmed them (`RECEIPT` frames, T3.05; at most 5 s), then fetch history **newer than** the last
   message id the UI has (`GET /api/v1/rooms/{slug}/messages?after=<id>`) to fill any gap. Without the wait, a
   message committed while the subscriptions were still being registered was missed entirely (seen under load).
2. Insert messages in ascending `id` order; drop duplicates by `id` (events can arrive twice after reconnect).
3. Show a sent message immediately as *pending* (keyed by `clientMsgId`); replace it on ack; mark failed after
   10 s with no ack and offer *retry* (same `clientMsgId` → no duplicate).
4. Reconnect with exponential backoff + jitter: 1 s, 2 s, 4 s … max 30 s.
5. Render all user content with `textContent`, never `innerHTML` (XSS — see 06-security).
