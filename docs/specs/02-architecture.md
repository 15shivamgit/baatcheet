# 02 — Architecture

**Status:** Implemented for Phases 1–2 (v0.2.0); Phase 3 parts Draft · **Last updated:** 2026-11-30

## 1. Architectural principles

1. **Framework-free core (hexagonal / ports & adapters).** Domain rules live in `baatcheet-core`, which knows
   nothing about sockets, Spring, JPA or Redis. Transports and infrastructure are adapters (ADR-006).
2. **Blocking code on virtual threads.** Simple, readable, sequential code per connection; the JVM makes it
   scale (ADR-004).
3. **Never let one slow client hurt others.** Every session has a bounded outbound queue (ADR-005).
4. **Persist, then publish** (Phase 2+). A message is broadcast only after it has a database id (FR-208).
5. **Each phase is shippable.** Later phases add adapters; they do not rewrite the core.

## 2. Maven modules

```
baatcheet/                       (parent POM, packaging=pom)
├── baatcheet-core/              Phase 1+  domain model, validation, ChatService, ports, in-memory adapters
├── baatcheet-protocol/          Phase 1+  TCP text protocol: command parser + server-line codec (no deps)
├── baatcheet-tcp-server/        Phase 1   TCP transport adapter + main class
├── baatcheet-cli-client/        Phase 1   terminal client
├── baatcheet-web/               Phase 2+  Spring Boot app: REST, STOMP, Security, JPA, Redis adapters, static UI
└── baatcheet-load-tests/        Phase 3   Gatling simulations
```

```mermaid
flowchart LR
  protocol[baatcheet-protocol]
  core[baatcheet-core]
  tcp[baatcheet-tcp-server] --> core
  tcp --> protocol
  cli[baatcheet-cli-client] --> protocol
  web[baatcheet-web] --> core
  load[baatcheet-load-tests] -.->|tests over network| web
```

**Dependency rules** (enforced by ArchUnit, T1.13 / T2.14):
- `core` and `protocol` depend on nothing except SLF4J API.
- No module depends on `tcp-server`, `cli-client` or `web`.
- Inside `web`, controllers never call repositories directly — they go through core services.

## 3. Package structure (base package `dev.baatcheet`)

```
dev.baatcheet.core
├── domain/        Nickname, RoomName, ChatMessage, MessageType, RoomSnapshot … (records / value objects)
├── error/         ErrorCode (enum), ChatException
├── service/       ChatService (interface), DefaultChatService (in-memory, Phase 1), Session, Room,
│                  RoomInfo, RoomMembers
├── port/          SessionSink (Phase 1). (Phase 2's EventPublisher lives in web/realtime: envelopes carry DB ids)
├── event/         ChatEvent (sealed) and its record subtypes
└── ratelimit/     TokenBucket, RateLimiter

(Phase 1 keeps the room registry inside `DefaultChatService`; it is extracted behind ports in Phase 2,
when a JPA-backed implementation appears — no speculative abstractions before then.)

dev.baatcheet.protocol
├── command/       Command (sealed) + records: Nick, Join, Leave, Say, Msg, Me, Who, Rooms, Help, Quit, Ping, Stats
├── CommandParser
├── ServerLine (sealed) + records: Welcome, Ok, Err, Msg, Action, Pm, Joined, Left, NickChanged, Rooms, Who, Pong, Sys, Bye
└── ServerLineCodec (encode/decode)

dev.baatcheet.tcp
├── TcpChatServer        accept loop, lifecycle, shutdown hook
├── ClientConnection     one per socket: reader loop + writer loop
├── BoundedLineReader    reads UTF-8 lines with a hard byte limit
├── CommandHandler       Command → ChatService calls → ServerLines
└── ServerConfig         port, limits, timeouts (properties + CLI args)

dev.baatcheet.cli
├── CliClient            connect, stdin loop, receive loop
└── Renderer             ServerLine → coloured terminal text (sanitized)

dev.baatcheet.web                         (Phase 2+)
├── config/      SecurityConfig, WebSocketConfig, JacksonConfig, RedisConfig
├── auth/        AuthController, JwtService, UserDetails adapter
├── room/        RoomController, RoomService (JPA-backed), MembershipChanged (domain event)
├── message/     MessageController (history), MessageService, MessageStored (domain event)
├── dm/          DmController, DmService (DMs as DIRECT rooms, ADR-010)
├── presence/    PresenceService, PresenceEventListener
├── realtime/    ChatStompController, EventPublisher (port) + StompEventPublisher / RedisEventPublisher,
│                RealtimeDispatcher, RedisEventSubscriber, StompAuthInterceptor, SubscriptionGuard,
│                SubscriptionRevoker, SessionMessaging
├── persistence/ entities + Spring Data repositories
├── ratelimit/   RateLimits, RateLimiterFactory → KeyedRateLimiter (core TokenBucket per key, local mode) or
│                RedisRateLimiter (GCRA in Redis, redis mode — T3.06), RateLimitProperties
└── common/      ApiExceptionHandler, ErrorStatus, CurrentUser, RateLimitedException, Timestamps

src/main/resources/static/   (web UI, ADR-012: no build step)
├── index.html, app.html, favicon.svg, css/app.css
├── js/api.js        REST client (Problem Details → ApiError), token in sessionStorage
├── js/realtime.js   STOMP client: CONNECT with token, subscriptions, reconnect backoff + jitter
├── js/ui.js         app state and rendering (textContent only), pending/acked/failed, history, gap fill
├── js/login.js      sign-in / registration
└── vendor/          @stomp/stompjs 7.5.0 (pinned, hash in vendor/README.md)
```

Packages are organised **by feature** inside `web`, and **by concept** inside `core`. Dependencies between
`web` packages point one way: `realtime → message → dm → room → persistence`, all of them may use `common` and
`ratelimit`, and `config` wires everything (nothing depends on it). `WebArchitectureTest` enforces this: no package
cycles, persistence at the bottom, services never touch STOMP, SQL only in `persistence`. Services never call STOMP code; they
publish domain events that `realtime` turns into wire events (T2.08).

---

## 4. Phase 1 — Pure-Java TCP server

### 4.1 Container view

```mermaid
flowchart LR
  subgraph clients[Clients]
    c1[CLI client]
    c2[ncat / telnet]
  end
  subgraph jvm[baatcheet-tcp-server JVM]
    acc[Accept loop<br/>platform thread]
    conn[ClientConnection x N<br/>2 virtual threads each]
    handler[CommandHandler]
    svc[DefaultChatService]
    reg[(InMemoryRoomRegistry<br/>ConcurrentHashMaps)]
  end
  c1 -- TCP :5555 text lines --> acc
  c2 -- TCP --> acc
  acc --> conn --> handler --> svc --> reg
  svc -- ServerLine via SessionSink --> conn
```

### 4.2 Threading model (the heart of Phase 1)

| Thread | Count | Type | Responsibility |
|---|---|---|---|
| `accept` | 1 | platform | Only `serverSocket.accept()` in a loop, so the OS accept queue drains fast (Windows client editions cap the backlog at 200 and refuse the rest). Each socket goes straight to an `admit` virtual thread. |
| `admit` | 1 per new socket, short-lived | virtual | Enforces max connections (Semaphore) and per-IP limits, creates the `ClientConnection`, starts its threads, logs. *(Split out of `accept` in T1.14 after the stress test showed ~230 ms accept stalls.)* |
| `reader-<sessionId>` | 1 per client | virtual | Reads bounded lines → `CommandParser` → `CommandHandler`. Blocks on socket read; cheap because it is virtual. |
| `writer-<sessionId>` | 1 per client | virtual | `take()`s lines from the session's **outbound queue** and writes them to the socket; flushes when the queue is empty (natural batching). |
| `shutdown-hook` | 1 | platform | Stops accepting, notifies clients (FR-117), waits ≤ 5 s, closes everything. |

Created with `Executors.newVirtualThreadPerTaskExecutor()` (or `Thread.ofVirtual().name("reader-", 0).factory()`).

**Why a separate writer per client?** If the thread that broadcasts a message wrote directly to every member's
socket, a single client with a full TCP buffer would block the broadcaster — and everyone else in the room
would stop receiving messages. Instead, broadcasting only does a **non-blocking `offer()`** into each member's
bounded queue (ADR-005).

```mermaid
flowchart LR
  R[reader VT<br/>alice] -->|Say 'hi'| S[ChatService.say]
  S -->|lock room, offer line| QA[(queue alice)]
  S -->|offer| QB[(queue bob)]
  S -->|offer| QC[(queue carol)]
  QA --> WA[writer VT alice] --> SA((socket))
  QB --> WB[writer VT bob] --> SB((socket))
  QC --> WC[writer VT carol] --> SC((socket))
```

**Encode once, share the bytes:** a broadcast hands the same event object to every member's sink on one thread;
`EventLines.wire()` remembers the last encoding per thread, so a 100-member room encodes the line once and every
queue holds the same UTF-8 `byte[]`. The writer drains all waiting lines (`drainTo`) and flushes once
(T1.14 stress-test findings).

**Slow-consumer policy:** queue capacity = 1,000 lines (configurable). If `offer()` returns `false`, the session is
marked *slow*, receives `ERR E_SLOW_CONSUMER` (best effort) and is disconnected. Members see
`LEFT #room <nick> slow-consumer`.

**Per-room ordering (NFR-04):** `Room.broadcast(line)` holds the room's lock while offering the line to all
members. Because `offer()` never blocks, the critical section is tiny, and every member's queue receives
the room's messages in the same order. (On Java 24+ `synchronized` no longer pins virtual threads — JEP 491 — so
either `synchronized` or `ReentrantLock` is fine.)

### 4.3 Sequence — join a room and chat

```mermaid
sequenceDiagram
  participant A as alice (reader VT)
  participant H as CommandHandler
  participant S as ChatService
  participant R as Room #java
  participant Qa as alice queue
  participant Qb as bob queue
  A->>H: "/join #java"
  H->>S: join(aliceSession, "#java")
  S->>R: computeIfAbsent + add member
  R->>Qa: offer "JOINED #java alice"
  R->>Qb: offer "JOINED #java alice"
  A->>H: "hello everyone"
  H->>S: say(aliceSession, "hello everyone")
  S->>S: sanitize, validate, rate-limit
  S->>R: broadcast(MSG …)
  R->>Qa: offer "MSG #java alice <ts> hello everyone"
  R->>Qb: offer "MSG #java alice <ts> hello everyone"
```

### 4.4 Connection lifecycle

```mermaid
stateDiagram-v2
  [*] --> Connected: accept()
  Connected --> Registered: /nick ok
  Connected --> Closed: /quit, EOF, idle timeout, error
  Registered --> Registered: commands / messages
  Registered --> Closing: /quit, EOF, idle timeout, slow consumer, shutdown
  Closing --> Closed: leave all rooms, release nick, close socket
  Closed --> [*]
```

Cleanup is in **one place** (`ClientConnection.close()`), idempotent (guarded by an `AtomicBoolean`), and always
runs from a `finally` block of the reader loop.

### 4.5 Limits and timeouts (defaults, all configurable)

| Setting | Default | Property |
|---|---|---|
| Bind address | `localhost` (use `0.0.0.0` for LAN; Phase 1 has no TLS/auth) | `baatcheet.host` |
| Port | 5555 | `baatcheet.port` |
| Max concurrent connections | 10,000 | `baatcheet.max-connections` |
| Max connections per IP | 20 | `baatcheet.max-connections-per-ip` |
| Max line length (bytes, incl. command) | 4,096 | `baatcheet.max-line-bytes` |
| Idle timeout (no bytes received) | 300,000 ms | `baatcheet.idle-timeout-millis` |
| Outbound queue capacity | 1,000 lines | `baatcheet.outbound-queue-capacity` |
| Rate limit | 5 msg/s, burst 10 | `baatcheet.rate.per-second`, `baatcheet.rate.burst` |
| Shutdown grace period | 5,000 ms | `baatcheet.shutdown-grace-millis` |

Configuration layers (later wins): built-in defaults → optional file `--config=path` (keys with or without the
`baatcheet.` prefix) → `-Dbaatcheet.*` system properties → CLI args `--port=6000`. Unknown keys and invalid values
fail at startup with a message listing the known settings. Durations are in milliseconds so tests can use short
timeouts. *(Changed in T1.06: seconds → millis; no classpath properties file — the defaults live in `ServerConfig`.)*

Each connection's writer gets a 2 s grace period to flush `BYE` after the core closes the session; then the socket
is closed forcibly (covers peers that stopped reading).

---

## 5. Phase 2 — Spring Boot web chat

### 5.1 Container view

```mermaid
flowchart LR
  B[Browser<br/>HTML/JS + stomp.js] -- HTTPS REST /api/v1 --> W
  B -- WebSocket /ws STOMP --> W
  subgraph W[baatcheet-web Spring Boot]
    REST[REST controllers]
    STOMP[STOMP controllers<br/>+ interceptors]
    CORE[core services]
    BROKER[Simple in-memory broker]
    JPA[JPA repositories]
  end
  REST --> CORE
  STOMP --> CORE
  CORE --> JPA --> PG[(PostgreSQL 18)]
  CORE -- EventPublisher --> BROKER --> B
```

### 5.2 Message flow (persist, then publish)

```mermaid
sequenceDiagram
  participant B as Browser (alice)
  participant I as StompAuthInterceptor / SubscriptionGuard
  participant C as ChatStompController
  participant M as MessageService
  participant DB as PostgreSQL
  participant P as StompEventPublisher
  participant Br as Simple broker
  B->>I: SEND /app/rooms/java/messages {clientMsgId, content}
  I->>C: authenticated Principal "alice"
  participant D as RealtimeDispatcher
  C->>M: send(alice, "java", content, clientMsgId)
  M->>M: check membership, validate (MessageText), rate-limit
  M->>DB: INSERT … ON CONFLICT (sender_id, client_msg_id) DO NOTHING
  DB-->>M: message id 1042
  M->>M: publishEvent(MessageStored) — held until commit
  M-->>C: MessageAck
  Note over M,DB: COMMIT
  D->>P: AFTER_COMMIT: toRoom("java", message.created envelope)
  P->>Br: convertAndSend("/topic/rooms/java", event)
  Br-->>B: MESSAGE (to all subscribers)
  C-->>B: /user/queue/acks {clientMsgId, messageId: 1042}
```

Key points:
- Clients **never** publish directly to `/topic/**`; only the server does (enforced in `SubscriptionGuard`).
- Events are delivered **after commit** (`@TransactionalEventListener(AFTER_COMMIT)`): a rolled-back message is
  never seen. A resend with a known `clientMsgId` returns the original ack and broadcasts nothing.
- Frames of one session are handled in arrival order (`setPreserveReceiveOrder(true)`), so one sender's messages
  get increasing ids and arrive in the order sent (NFR-04). Side effect: Spring swallows inbound interceptor
  exceptions in this mode, so `StompAuthInterceptor` sends its `ERROR` frame explicitly.
- `member.joined` / `member.left` are live-only; history contains conversation only.
- Messages to `/user/...` go out **one session at a time** (`SessionMessaging`): with ordered inbound handling,
  Spring 7.1 fails to deliver a user-destination message to a user's second session (T2.09 notes).
- Inserts that may race (memberships, DM rooms, messages) use `INSERT … ON CONFLICT DO NOTHING`; catching a
  unique violation would abort the PostgreSQL transaction and turn a harmless race into a 500.
- Spring Boot property `spring.threads.virtual.enabled=true` runs request handling on virtual threads.
- REST handles everything that is request/response (auth, rooms, history); STOMP handles only real-time
  delivery (send, typing, read markers).

---

## 6. Phase 3 — Horizontal scale-out

### 6.1 Deployment view

```mermaid
flowchart LR
  B1[Browser 1] --> N
  B2[Browser 2] --> N
  N[Nginx<br/>reverse proxy + WS upgrade] --> A1[app-1]
  N --> A2[app-2]
  A1 <--> R[(Redis<br/>Pub/Sub + presence)]
  A2 <--> R
  A1 --> PG[(PostgreSQL)]
  A2 --> PG
  A1 -.metrics.-> PR[Prometheus] --> G[Grafana]
  A2 -.metrics.-> PR
```

### 6.2 Cross-instance fan-out (ADR-011)

The only change from Phase 2 is the `EventPublisher` adapter, selected by `baatcheet.events.mode`:

| Mode | Adapter | Behaviour |
|---|---|---|
| `local` (default, Phase 2) | `StompEventPublisher` | `SimpMessagingTemplate.convertAndSend(...)` directly. |
| `redis` (Phase 3) | `RedisEventPublisher` + `RedisEventSubscriber` | Publish JSON envelope to Redis channel `baatcheet:events`. **Every** instance (including the sender's) subscribes and forwards to its *local* STOMP broker. Instances with no local subscribers simply deliver to nobody. |

```mermaid
sequenceDiagram
  participant A as app-1 (alice connected)
  participant R as Redis channel baatcheet:events
  participant B as app-2 (bob connected)
  A->>A: persist message (id 2001)
  A->>R: PUBLISH envelope{type: message.created, room: java, …}
  R-->>A: envelope
  R-->>B: envelope
  A->>A: local broker → alice (and other local members)
  B->>B: local broker → bob
```

*As built (T3.04):* the channel carries a `FanoutMessage` `{kind, target, event}` — the envelope plus where to
deliver it locally (`room`, `typing`, `direct`, `notification`, `presence`), and one non-event kind, `revoke`, so a
member removed through instance A also loses the room's subscriptions on instance B (sent after `member.left`, same
channel, same order). `StompEventPublisher` stays the local delivery; `RedisEventSubscriber` calls it on every
instance. The listener container runs on **one thread**, otherwise two events of a room could be delivered out of
order. Switch on with the Spring profile `redis` (sets `baatcheet.events.mode=redis` and the Redis health check).

Redis Pub/Sub is fire-and-forget: if an instance is disconnected from Redis it misses events. This is acceptable
because history is in PostgreSQL — on reconnect the client re-fetches messages newer than its last seen id
(T3.11). Ordering across instances is defined by `message.id`; the UI inserts messages sorted by id.

### 6.3 Presence (FR-302)

- On STOMP `SessionConnectedEvent`: `INCR presence:conn:{username}` and `SET presence:inst:{instanceId}:{sessionId}`
  with TTL; on `SessionDisconnectEvent`: `DECR`. A count going 0→1 publishes `presence.online`, 1→0 publishes
  `presence.offline` and stores `last_seen_at`.
- Each instance refreshes its keys every 30 s (TTL 90 s), so a crashed instance's users time out automatically.
  Details in [03-data-model §5](03-data-model.md#5-phase-3--redis-keys-and-channels).
- *Several instances (T3.05, implemented):* `PresenceService` sits on a `PresenceStore` port — `LocalPresenceStore`
  (local mode) or `RedisPresenceStore` (redis mode). Redis keeps a **set** of sessions per user; add/remove and the
  "first/last session" decision run in one Lua script, which also bumps a per-user `version`. Each instance writes
  its heartbeat every 30 s (TTL 90 s) and repairs: sessions of instances without a heartbeat are removed and their
  users reported offline. Events carry the `version`; clients ignore older ones, since transitions decided on
  different instances can be delivered out of order.
- *Single instance (T3.02, implemented):* `PresenceTracker` (realtime) turns `SessionConnectedEvent` /
  `SessionDisconnectEvent` into calls to `PresenceService`, which keeps a **set of session ids per user** (Spring
  may report one disconnect twice) in memory. Going offline: remove the last session → store `last_seen_at` →
  publish `presence.offline` only if the user is still offline and no newer offline transition happened. T3.05
  replaces the in-memory map with the Redis keys above.

---

## 7. Cross-cutting concerns

| Concern | Approach |
|---|---|
| **Errors** | Core throws `ChatException(ErrorCode, message)`. TCP maps to `ERR <code> <message>`; REST maps to RFC 9457 Problem Details with `code`; STOMP sends to `/user/queue/errors`. One `ErrorCode` enum, three renderings. |
| **Logging** | SLF4J; MDC keys `session`, `user` (set on each connection's reader and writer threads). INFO: connect/disconnect, register/rename, join/leave, startup/shutdown summary. WARN: slow consumer. DEBUG: command *type* only. Message content, command arguments, `/quit` texts, passwords and tokens are never logged (verified by `LoggingIT`). Phase 1 writes to the console and to `logs/baatcheet-tcp.log` (rolls daily and at 10 MB, 7 days, 100 MB cap; directory via `-Dbaatcheet.log.dir`; `baatcheet.log.*` properties are reserved for logging and ignored by `ServerConfig`). |
| **Time** | All timestamps are `Instant` in UTC, rendered ISO-8601 with milliseconds (`2026-11-29T10:15:30.123Z`). Inject `java.time.Clock` for testability. The web app's JVM runs in UTC (`main()` sets it; tests get `-Duser.timezone=UTC`): the PostgreSQL driver sends the JVM zone to the server, and PostgreSQL 18 rejects legacy IDs such as `Asia/Calcutta` (found in T2.01). |
| **IDs** | Phase 1 session ids: monotonic `long` from `AtomicLong`. Phase 2+ database ids: `BIGINT GENERATED ALWAYS AS IDENTITY` (ADR-013). |
| **Configuration** | Phase 1: properties file + CLI args. Phase 2+: Spring `application.yml` + env vars; secrets only via env vars. |
| **Graceful shutdown** | Phase 1: shutdown hook (FR-117). Phase 2+: `server.shutdown=graceful`, `spring.lifecycle.timeout-per-shutdown-phase=30s`. |
