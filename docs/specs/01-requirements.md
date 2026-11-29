# 01 — Requirements

**Status:** Implemented for Phases 1–2 (v0.2.0); Phase 3 parts Draft · **Last updated:** 2026-11-30

Priorities use **MoSCoW**: **MUST** (phase cannot ship without it), **SHOULD** (important, ship if at all possible),
**COULD** (nice to have; first to cut). Each requirement links to the tasks that implement it.

---

## 1. Shared validation rules

These rules are implemented once, in `baatcheet-core` (T1.02), and reused by every phase.

| Field | Rule | Notes |
|---|---|---|
| **Nickname / username** | Regex `^[A-Za-z][A-Za-z0-9_]{2,19}$` (3–20 chars) | Uniqueness is **case-insensitive** (`Alice` = `alice`); display keeps original case. Reserved: `server`, `system`, `admin`, `root`, `baatcheet`. |
| **Room name (Phase 1)** | Regex `^#[a-z0-9][a-z0-9-]{1,29}$` | Always starts with `#`. Input is lower-cased before validation. |
| **Room slug (Phase 2+)** | Regex `^[a-z0-9][a-z0-9-]{1,29}$` | Same as Phase 1 without the `#`. |
| **Message text** | 1–2000 Unicode code points after trimming | Control characters (U+0000–U+001F and U+007F–U+009F) are **stripped** before validation (prevents terminal escape injection — see [06-security](06-security.md)). |
| **Password (Phase 2+)** | 8–128 characters, any characters | No composition rules (NIST SP 800-63B guidance). |
| **Display name (Phase 2+)** | 1–40 code points, control chars stripped | Optional; defaults to username. |
| **Room display name (Phase 2+)** | 1–60 code points | — |
| **Room description (Phase 2+)** | 0–280 code points | — |

---

## 2. Functional requirements — Phase 1 (pure-Java TCP)

| ID | Requirement | Priority | Tasks |
|---|---|---|---|
| FR-101 | A client can connect over TCP (default port `5555`). The server immediately sends `WELCOME baatcheet 1`. | MUST | T1.06 |
| FR-102 | A client registers a nickname with `/nick <name>`. The nickname must pass validation and be unique; otherwise the server replies `ERR E_NICK_INVALID` / `ERR E_NICK_TAKEN`. | MUST | T1.05, T1.09 |
| FR-103 | After successful registration the client automatically joins `#general`, which becomes its active room. (Done by the command handler after `OK NICK`, not inside `ChatService.setNickname`.) | SHOULD | T1.09 |
| FR-104 | `/join #room` joins a room, creating it if it does not exist. All members (including the joiner) receive `JOINED #room <nick>`. The room becomes the active room. | MUST | T1.05, T1.09 |
| FR-105 | `/leave [#room]` leaves the given room (default: active room). Remaining members receive `LEFT #room <nick>`. If the active room was left, the active room becomes the most recently joined remaining room, or none. | MUST | T1.05, T1.09 |
| FR-106 | Any line not starting with `/` is a chat message to the active room; every member of the room (including the sender) receives `MSG #room <nick> <ts> <text>`. With no active room → `ERR E_NO_ACTIVE_ROOM`. | MUST | T1.05, T1.09 |
| FR-107 | `/join` on a room the client is already in only switches the active room (`OK JOIN #room`), with no `JOINED` broadcast. | MUST | T1.09 |
| FR-108 | `/rooms` lists all rooms with member counts. | MUST | T1.09 |
| FR-109 | `/who [#room]` lists members of the room (default: active room). | MUST | T1.09 |
| FR-110 | `/msg <nick> <text>` sends a private message; both sender and recipient receive `PM <from> <to> <ts> <text>`. Unknown nick → `ERR E_NO_SUCH_USER`. | MUST | T1.09 |
| FR-111 | `/me <action>` sends an action to the active room (`ACTION #room <nick> <ts> <text>`). | COULD | T1.09 |
| FR-112 | `/help` lists all commands with one-line usage. | MUST | T1.09 |
| FR-113 | `/quit [reason]` or a dropped connection removes the client from all rooms; members receive `LEFT #room <nick> <reason>`; the nickname becomes available again. | MUST | T1.07, T1.09 |
| FR-114 | `/ping` → `PONG <ts>`. The CLI client sends `/ping` every 60 s so idle connections are not timed out. | SHOULD | T1.07, T1.11 |
| FR-115 | `/nick <new>` after registration changes nickname; members of shared rooms receive `NICK <old> <new>`. | COULD | T1.09 |
| FR-116 | A room with zero members is deleted, except `#general`, which always exists. | SHOULD | T1.05 |
| FR-117 | On server shutdown, every client receives `SYS Server is shutting down` then `BYE shutdown`, and sockets are closed within 5 s. | SHOULD | T1.06 |
| FR-118 | A CLI client (`baatcheet-cli-client`) connects to host/port, sends typed lines, renders server lines in a readable, colourised form, and sanitizes control characters before printing. | MUST | T1.11 |
| FR-119 | `/stats` returns uptime, connected sessions, room count and messages/second (last 60 s). | COULD | T1.12 |

### Key acceptance criteria (Gherkin)

```gherkin
Scenario: Nickname already taken (FR-102)
  Given client A is registered as "alice"
  When client B sends "/nick ALICE"
  Then client B receives "ERR E_NICK_TAKEN Nickname 'ALICE' is already in use"
  And client B is still unregistered

Scenario: Unregistered client tries to chat (FR-102, FR-106)
  Given a connected client that has not sent /nick
  When it sends "hello"
  Then it receives "ERR E_NOT_REGISTERED Use /nick <name> first"

Scenario: Room message fan-out with per-room ordering (FR-106, NFR-04)
  Given alice, bob and carol are in "#java"
  When alice sends "m1" and bob sends "m2" concurrently
  Then alice, bob and carol all receive "m1" and "m2"
  And all three receive them in the same order

Scenario: Disconnect cleans up (FR-113, FR-116)
  Given alice is the only member of "#rust" and is also in "#general" with bob
  When alice's socket is closed without /quit
  Then bob receives "LEFT #general alice connection-lost"
  And "#rust" no longer appears in "/rooms"
  And a new client can register as "alice"
```

---

## 3. Functional requirements — Phase 2 (Spring Boot web chat)

| ID | Requirement | Priority | Tasks |
|---|---|---|---|
| FR-201 | A visitor registers with username, password and optional display name (`POST /api/v1/auth/register`). | MUST | T2.03 |
| FR-202 | A user logs in (`POST /api/v1/auth/login`) and receives a JWT access token (60 min). | MUST | T2.03 |
| FR-203 | A user can view their own profile (`GET /api/v1/users/me`). | SHOULD | T2.03 |
| FR-204 | A user can create a room (slug, name, description, `PUBLIC`/`PRIVATE`); the creator becomes `OWNER`. | MUST | T2.04 |
| FR-205 | A user can list public rooms and the rooms they have joined. | MUST | T2.04 |
| FR-206 | A user can join and leave public rooms. Joining a private room requires being added by its owner (FR-214). | MUST | T2.04 |
| FR-207 | Room members send and receive messages in real time over WebSocket/STOMP. Non-members cannot subscribe to or send to a room. | MUST | T2.05–T2.08 |
| FR-208 | Every message is persisted **before** it is broadcast. Members can load history newest-first with cursor pagination (`before=<messageId>&limit≤100`). | MUST | T2.08, T2.10 |
| FR-209 | Users can exchange direct messages; a DM conversation is created on first use (ADR-010). | MUST | T2.09 |
| FR-210 | The sender receives an ack `{clientMsgId, messageId, createdAt}`; resending the same `clientMsgId` does not create a duplicate. | SHOULD | T2.08 |
| FR-211 | Room members can list the room's members. | SHOULD | T2.04 |
| FR-212 | Join/leave events are broadcast to the room as system events. | SHOULD | T2.08 |
| FR-213 | Web UI: register/login, room list (joined + discover), chat view, load older history on scroll-up, DM list, automatic reconnect with exponential backoff (1 s → 30 s max). | MUST | T2.11 |
| FR-214 | The owner of a private room can add and remove members. | COULD | T2.04 |

---

## 4. Functional requirements — Phase 3 (scale & polish)

| ID | Requirement | Priority | Tasks |
|---|---|---|---|
| FR-301 | Room members see "*alice is typing…*" indicators; indicators expire after 5 s without a refresh; clients send at most 1 typing event per 2 s. | SHOULD | T3.01 |
| FR-302 | Users see online/offline status of room members and DM partners, and "last seen" for offline users. | MUST | T3.02, T3.05 |
| FR-303 | Each joined room/DM shows an unread count; opening a conversation marks it read (`last_read_message_id`). | SHOULD | T3.03 |
| FR-304 | With N ≥ 2 instances behind a load balancer, a message sent by a user on instance A is delivered to members connected to any instance. | MUST | T3.04 |
| FR-305 | A user can edit or delete their own messages within 15 minutes; members see the change in real time. | COULD | T3.12 |
| FR-306 | `docker compose up` starts PostgreSQL, Redis, 2 app instances and Nginx with no manual steps. | MUST | T3.07, T3.08 |
| FR-307 | Each instance exposes health (liveness/readiness) and Prometheus metrics, including custom chat metrics. | MUST | T3.09 |
| FR-308 | A Gatling load test exists, can be run with one command, and its results are documented. | MUST | T3.10 |

---

## 5. Non-functional requirements

| ID | Category | Requirement | Verified by |
|---|---|---|---|
| NFR-01 | Performance (P1) | 1,000 concurrent TCP clients on a dev laptop; p99 fan-out latency < 50 ms for a 100-member room on localhost. | T1.14 stress test |
| NFR-02 | Performance (P3) | 2,000 concurrent WebSocket clients across 2 instances; aggregate 200 msg/s; p95 send→receive < 250 ms; 0 % message loss for healthy clients. | T3.10 Gatling |
| NFR-03 | Resource usage | Phase 1 server runs 1,000 clients within `-Xmx512m`. | T1.14 |
| NFR-04 | Correctness | No message loss for connected, non-slow clients. Per-room **total order**: all members of a room observe that room's messages in the same order. Phase 2+: order = ascending `message.id`. | T1.13, T1.14, T2.14 |
| NFR-05 | Security | All controls in [06-security](06-security.md) for the current phase are implemented. | Security checklist per phase |
| NFR-06 | Maintainability | `baatcheet-core` and `baatcheet-protocol` depend on no framework (ArchUnit). Line coverage ≥ 80 % for core and protocol, ≥ 70 % overall. | CI (JaCoCo, ArchUnit) |
| NFR-07 | Observability | Logs include session id / username via MDC; key events logged at INFO; message *content* never logged at INFO or above. Phase 3: metrics per FR-307. | Code review, T3.09 |
| NFR-08 | Portability | Phase 1 runs on Windows/macOS/Linux with only JDK 25. Phase 2/3 additionally need only Docker. | Manual check on Windows (dev machine) |
| NFR-09 | Startup | Phase 1 server ready < 1 s; Spring Boot instance ready < 10 s (excluding DB start). | Manual / logs |
| NFR-10 | Usability & accessibility | CLI has `/help` and clear errors. Web UI works on latest Chrome, Firefox, Edge; usable at 360 px width; keyboard-navigable; new messages announced via `aria-live="polite"`. | Manual checklist T2.11 |
| NFR-11 | Resilience (P3) | If Redis is unavailable, an instance keeps serving locally connected users and logs/alerts; it reconnects automatically. Graceful shutdown drains connections within 30 s. | T3.11 |

---

## 6. Constraints

- Java 25 LTS only; **no preview features** (ADR-001).
- Phase 1 may use only the JDK plus SLF4J/Logback and test libraries — no networking frameworks (ADR-004).
- Everything must run locally on a single Windows 11 laptop (Docker Desktop available).
- No paid services or cloud accounts required.

## 7. Assumptions

- Scale targets are for learning/portfolio purposes (thousands of users, not millions).
- Phase 1 is used on localhost/LAN only, so it has no TLS or authentication (see PARKING-LOT for TLS).
- One developer; phases are done sequentially.
