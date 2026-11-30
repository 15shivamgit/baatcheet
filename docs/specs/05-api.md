# 05 — REST API (Phase 2–3)

**Status:** Implemented for Phases 1–2 (v0.2.0); Phase 3 parts Draft · **Last updated:** 2026-11-30

## 1. Conventions

| Topic | Rule |
|---|---|
| Base path | `/api/v1` |
| Format | JSON (`application/json`), UTF-8, `camelCase` fields |
| Auth | `Authorization: Bearer <jwt>` on every endpoint except `/auth/register`, `/auth/login`, `/actuator/health/**` |
| Timestamps | ISO-8601 UTC strings (`2026-11-29T10:15:30.120Z`) |
| IDs in URLs | Public identifiers: room `slug`, `username`, numeric message `id` |
| Errors | **RFC 9457 Problem Details** (`application/problem+json`) with an extra `code` field from the shared error-code list ([04-protocol §1.4](04-protocol.md#14-error-codes-shared-across-all-phases)). `type` is `urn:baatcheet:error:<CODE>` (a URN, so it never points at a domain we do not own); `title` is the HTTP reason phrase. Validation failures add `errors: [{field, message}]`. |
| Validation | Jakarta Bean Validation on request records; failures → 400 with `errors[]` |
| Pagination | Keyset (cursor) pagination on message ids; never `OFFSET` for messages |
| Documentation | springdoc-openapi generates `/v3/api-docs` and Swagger UI at `/swagger-ui.html` (dev profile only) |

### Error example

```json
HTTP/1.1 409 Conflict
Content-Type: application/problem+json

{
  "type": "urn:baatcheet:error:E_NICK_TAKEN",
  "title": "Conflict",
  "status": 409,
  "detail": "Username 'alice' is already in use",
  "instance": "/api/v1/auth/register",
  "code": "E_NICK_TAKEN"
}
```

### Error code → HTTP status

| Code | Status |
|---|---|
| `E_BAD_ARGS`, `E_NICK_INVALID`, `E_ROOM_INVALID`, `E_MESSAGE_INVALID` | 400 |
| `E_UNAUTHORIZED` | 401 |
| `E_FORBIDDEN`, `E_NOT_IN_ROOM` | 403 |
| `E_ROOM_NOT_FOUND`, `E_NO_SUCH_USER`, `E_NOT_FOUND` (unknown endpoint) | 404 |
| `E_NICK_TAKEN`, room slug taken (`E_ROOM_EXISTS`) | 409 |
| `E_RATE_LIMITED` | 429 (+ `Retry-After` header) |
| `E_INTERNAL` | 500 — `detail` is always "Internal server error"; the cause is only in the server log |

Spring MVC's own errors keep their status and get a code from it (T2.12): 404 → `E_NOT_FOUND`, 405 (with
`Allow`), 406, 413 and 415 → `E_BAD_ARGS`, 5xx → `E_INTERNAL`. Without a valid token every `/api/**` request is
401 first, so unknown endpoints reveal nothing to anonymous callers. The full table, including the TCP-only codes,
is tested in `ErrorStatusTest`; `ErrorHandlingIT` sends one request per code.

## 2. Endpoints

### 2.1 Auth

| Method & path | Request | Response | FR |
|---|---|---|---|
| `POST /api/v1/auth/register` | `{ "username": "alice", "password": "…", "displayName": "Alice" }` | `201` `UserDto`, `Location: /api/v1/users/alice` | FR-201 |
| `POST /api/v1/auth/login` | `{ "username": "alice", "password": "…" }` | `200` `{ "accessToken": "eyJ…", "tokenType": "Bearer", "expiresIn": 3600, "user": UserDto }` | FR-202 |
| `GET /api/v1/users/me` | — | `200` `UserDto` | FR-203 |
| `GET /api/v1/users/{username}` | — | `200` `UserDto` (public fields only) | FR-209 |

Login failure always returns `401 E_UNAUTHORIZED` with the same message for unknown user and wrong password
(prevents username enumeration).

```jsonc
// UserDto
{ "username": "alice", "displayName": "Alice", "createdAt": "…", "online": true, "lastSeenAt": null }
// online: has an open real-time connection now; lastSeenAt: when the last one closed, null if never (T3.02).
// The login/register responses always say online:false (no connection yet).
```

### 2.2 Rooms

| Method & path | Request / query | Response | FR |
|---|---|---|---|
| `GET /api/v1/rooms?scope=joined` | `scope` = `joined` (default) or `public` | `200` `RoomDto[]` | FR-205 |
| `POST /api/v1/rooms` | `{ "slug": "java", "name": "Java", "description": "…", "type": "PUBLIC" }` | `201` `RoomDto` | FR-204 |
| `GET /api/v1/rooms/{slug}` | — | `200` `RoomDto`; **404** if private/direct and not a member (existence stays hidden) | FR-205 |
| `PUT /api/v1/rooms/{slug}/members/me` | — | `204` (idempotent join; 404 for private rooms you are not in) | FR-206 |
| `DELETE /api/v1/rooms/{slug}/members/me` | — | `204`, idempotent (owner leaving transfers ownership to the longest-standing member; last member leaving keeps the room) | FR-206 |
| `GET /api/v1/rooms/{slug}/members` | — | `200` `MemberDto[]` in join order; members only (`403 E_NOT_IN_ROOM` for public rooms, 404 for private) | FR-211 |
| `PUT /api/v1/rooms/{slug}/members/{username}` | — | `204` owner adds a member (idempotent); `403 E_FORBIDDEN` for non-owners and for rooms without an owner such as `general` | FR-214 |
| `DELETE /api/v1/rooms/{slug}/members/{username}` | — | `204` owner removes a member (removing yourself = leaving) | FR-214 |

```jsonc
// RoomDto
{
  "slug": "java", "name": "Java", "description": "All things JVM", "type": "PUBLIC",
  "memberCount": 12, "joined": true, "role": "MEMBER",
  "unreadCount": 3,                 // messages by others after the read marker (T3.03); joining marks history as read
  "lastMessage": { "id": 2001, "sender": "bob", "preview": "see you", "createdAt": "…" },  // planned; not returned yet
  "peer": null                      // DMs only: { "username", "displayName", "online", "lastSeenAt" } (T3.02)
}
// Slugs follow the room-name rule without '#'; input is lower-cased; 'dm-…' is reserved (ADR-010).
// "role" is null when the caller is not a member.
// MemberDto
{ "username": "bob", "displayName": "Bob", "role": "OWNER", "joinedAt": "…", "online": true, "lastSeenAt": "…" }
```

### 2.3 Messages (history)

| Method & path | Query | Response | FR |
|---|---|---|---|
| `GET /api/v1/rooms/{slug}/messages` | no cursor (newest page), `before=<id>` (older page, ≥ 1) **or** `after=<id>` (gap fill, ≥ 0), `limit` 1–100 (default 50); both cursors, a bad limit or a non-numeric value → `400 E_BAD_ARGS`. Members only: `403 E_NOT_IN_ROOM` (public), `404` (private, DM, unknown) | `200` `MessagePage` | FR-208 |
| `PATCH /api/v1/messages/{id}` | `{ "content": "…" }` | `200` `MessageDto` (REST alternative to the STOMP edit) | FR-305 |
| `DELETE /api/v1/messages/{id}` | — | `204` | FR-305 |

```jsonc
// MessagePage — items newest-first for "before", oldest-first for "after"
{
  "items": [
    { "id": 2001, "room": "java", "sender": "bob", "type": "TEXT", "content": "see you",
      "createdAt": "…", "editedAt": null, "deleted": false }
  ],
  "nextCursor": 1951        // pass as before= (or after=) to get the next page; null when no more
}                            // (also null when the last page is exactly full: the server reads limit + 1 rows)
// sender: null for system messages and deleted accounts; content: null when deleted (Phase 3)
```

### 2.4 Direct messages

| Method & path | Response | FR |
|---|---|---|
| `PUT /api/v1/dm/{username}` | `200` `RoomDto` of the `DIRECT` room (created if missing; idempotent, also when both users open it at once; username case-insensitive), `name` = the other user's display name; `404 E_NO_SUCH_USER`; `400 E_BAD_ARGS` for yourself | FR-209 |
| `GET /api/v1/dm` | `200` `RoomDto[]` of the user's DM rooms, with `name` = the other user's display name, sorted by name | FR-209 |

DM history uses the normal messages endpoint with the DM room's slug. A DM always has exactly its two
participants: room endpoints answer `404` to anyone else, and `DELETE …/members/me` or adding members is
`403 E_FORBIDDEN`. DMs do not appear in `GET /api/v1/rooms`.

### 2.5 Read markers (Phase 3)

| Method & path | Request | Response | FR |
|---|---|---|---|
| `PUT /api/v1/rooms/{slug}/read` | `{ "lastReadMessageId": 2001 }` | `204` (marker only moves forward); `400 E_BAD_ARGS` if the id is not a message of this room; members only | FR-303 |

### 2.6 Operations

| Path | Purpose | Exposure |
|---|---|---|
| `/actuator/health/liveness`, `/actuator/health/readiness` | Container health checks | public (no details) |
| `/actuator/prometheus` | Metrics scrape | internal network only (blocked in Nginx) |
| `/actuator/info` | Version / git info | authenticated |

## 3. Rate limits

| Scope | Limit | Response |
|---|---|---|
| `POST /auth/login` per IP + username | 5 / minute | 429 `E_RATE_LIMITED`, `Retry-After` |
| `POST /auth/register` per IP | 10 / hour | 429 |
| Chat messages per user (STOMP) | 5 / s, burst 10 | `ErrorEvent` `E_RATE_LIMITED` (with the `clientMsgId`) on `/user/queue/errors` |
| Other REST per user | 60 / minute | 429 `E_RATE_LIMITED`, `Retry-After` |
| Typing events per user and room (STOMP, T3.01) | burst 3, then 1 / 2 s | dropped silently (the indicator expires on clients) |

Implemented in T2.13 with the core token bucket ("5 / minute" = 5 at once, one back every 12 s). Every login
attempt counts, successful or not; the username is compared case-insensitively. In the default local mode limits are
per instance, in memory; idle buckets are forgotten and at most `baatcheet.rate-limits.max-tracked-keys` (100,000) buckets are
kept per limit — beyond that new keys are refused. In redis mode (several instances, T3.06) every limit is
shared by all instances: the same token bucket kept in Redis (GCRA, one Lua script per request, Redis's clock);
while Redis is unreachable each instance falls back to its in-memory limiter. All values are configurable under `baatcheet.rate-limits.*`.
The client address is the socket's remote address (Phase 3 behind Nginx: trusted `X-Forwarded-For`).
