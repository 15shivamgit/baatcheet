# Architecture Decision Records

Format: lightweight [ADR](https://adr.github.io/) (Context → Decision → Consequences). ADRs are **append-only**:
to change a decision, add a new ADR that *supersedes* the old one and update the old one's status.

| ADR | Title | Status | Date |
|---|---|---|---|
| ADR-001 | Java 25 LTS, no preview features | Accepted | 2026-11-29 |
| ADR-002 | Maven multi-module build with Maven Wrapper | Accepted | 2026-11-29 |
| ADR-003 | Line-based text protocol for Phase 1 | Accepted | 2026-11-29 |
| ADR-004 | Blocking I/O with one virtual thread per connection (no NIO/Netty) | Accepted | 2026-11-29 |
| ADR-005 | Bounded per-session outbound queue + dedicated writer; disconnect slow consumers | Accepted | 2026-11-29 |
| ADR-006 | Hexagonal architecture with a framework-free core | Accepted | 2026-11-29 |
| ADR-007 | STOMP over WebSocket with Spring's simple broker | Accepted | 2026-11-29 |
| ADR-008 | Stateless JWT access tokens | Accepted | 2026-11-29 |
| ADR-009 | PostgreSQL + Spring Data JPA + Flyway | Accepted | 2026-11-29 |
| ADR-010 | Direct messages modelled as `DIRECT` rooms | Accepted | 2026-11-29 |
| ADR-011 | Redis Pub/Sub for cross-instance fan-out | Accepted | 2026-11-29 |
| ADR-012 | Plain HTML/CSS/JS frontend served by Spring Boot | Accepted | 2026-11-29 |
| ADR-013 | `BIGINT` identity ids; message order = id order | Accepted | 2026-11-29 |
| ADR-014 | SLF4J + Logback for logging | Accepted | 2026-11-29 |
| ADR-015 | The accept loop only accepts; admission runs on virtual threads | Accepted | 2026-11-29 |
| ADR-016 | Spring Boot via BOM import in `baatcheet-web` (not the starter parent) | Accepted | 2026-11-29 |
| ADR-017 | JPA entities reference other aggregates by id; idempotent insert in SQL | Accepted | 2026-11-29 |

Template for new ADRs:

```markdown
## ADR-0XX: <title>
**Status:** Proposed | Accepted | Superseded by ADR-0YY · **Date:** YYYY-MM-DD
**Context:** what forces are at play?
**Options considered:** A, B, C (with 1-line pros/cons)
**Decision:** what we chose.
**Consequences:** what becomes easier/harder; follow-up tasks.
```

---

## ADR-001: Java 25 LTS, no preview features
**Status:** Accepted · **Date:** 2026-11-29

**Context:** Java 25 (Sept 2025) is the current LTS and includes virtual threads (final since 21), synchronization
without pinning (JEP 491, since 24), records, sealed types, pattern matching for `switch`, and scoped values
(final in 25). Newer non-LTS releases exist but get only six months of updates.

**Options:** Java 21 LTS (older, `synchronized` pins virtual threads) · **Java 25 LTS** · latest non-LTS.

**Decision:** Target Java 25 (`maven.compiler.release=25`), Eclipse Temurin distribution. No `--enable-preview`
features (e.g. structured concurrency is still preview in 25).

**Consequences:** Modern language features without preview flags. Spring Boot 4.x supports Java 25. Revisit at
the next LTS.

## ADR-002: Maven multi-module build with Maven Wrapper
**Status:** Accepted · **Date:** 2026-11-29

**Context:** Need a build that enforces module boundaries and works on a machine without Maven installed.

**Options:** **Maven** (declarative, most common in Java jobs and tutorials, excellent Spring support) ·
Gradle (faster, flexible, but Kotlin/Groovy DSL adds a second thing to learn).

**Decision:** Maven multi-module with a parent POM (`dependencyManagement`, `pluginManagement`) and the Maven
Wrapper (`mvnw`/`mvnw.cmd`, `only-script` type, Maven 3.10.2 pinned with a SHA-256 checksum) so only a JDK is required.

**Consequences:** Module dependencies are explicit and checkable. Slightly more XML. Wrapper pins the Maven version.

## ADR-003: Line-based text protocol for Phase 1
**Status:** Accepted · **Date:** 2026-11-29

**Context:** Phase 1 needs a wire format between TCP server and clients.

**Options:** **Line-based text** (IRC-like; testable with telnet/ncat; simple parser) · JSON lines (structured, but
needs a JSON library and is awkward to type) · binary length-prefixed frames (efficient, not human-friendly).

**Decision:** UTF-8 text, one message per line, space-separated fields with a final rest-of-line field
(spec: [04-protocol §1](04-protocol.md#1-baatcheet-text-protocol-v1-tcp)).

**Consequences:** Easy to debug by hand; writing the parser teaches string handling and sealed types. Messages cannot
contain newlines (acceptable for chat). Phase 2 uses STOMP + JSON instead.

## ADR-004: Blocking I/O with one virtual thread per connection
**Status:** Accepted · **Date:** 2026-11-29

**Context:** The server must handle thousands of mostly-idle connections.

**Options:** Platform thread per connection (simple, but ~1 MB stack each, does not scale to 10k) · NIO `Selector`
event loop (scales, but callback/state-machine code is complex) · Netty (powerful, but hides the fundamentals) ·
**virtual thread per connection** (simple blocking code that scales).

**Decision:** `ServerSocket` + blocking streams, two virtual threads per connection (reader + writer, ADR-005).

**Consequences:** Code reads top-to-bottom like a single-user program. Scales to NFR-01 easily. Learner sees the
"thread-per-request is back" story of modern Java. Avoid caching heavy objects in `ThreadLocal`s.

## ADR-005: Bounded per-session outbound queue + dedicated writer; disconnect slow consumers
**Status:** Accepted · **Date:** 2026-11-29

**Context:** If broadcasters write directly to sockets, one client with a full TCP buffer blocks fan-out for a whole
room. Unbounded queues instead turn a slow client into an `OutOfMemoryError`.

**Options:** Write directly (head-of-line blocking) · unbounded queue (memory risk) · bounded queue + drop oldest
messages (silent message loss) · **bounded queue + disconnect when full**.

**Decision:** `ArrayBlockingQueue<String>` (capacity 1,000) per session, filled with non-blocking `offer()`, drained
by a writer virtual thread. When full → `E_SLOW_CONSUMER` and disconnect.

**Consequences:** Healthy clients are never affected by slow ones; message loss is visible (the client is told and
can reconnect) instead of silent. Spring's `ConcurrentWebSocketSessionDecorator` applies the same idea in Phase 2.

## ADR-006: Hexagonal architecture with a framework-free core
**Status:** Accepted · **Date:** 2026-11-29

**Context:** The same chat rules (validation, membership, rate limits, events) are needed by the TCP server and the
Spring web app.

**Decision:** `baatcheet-core` contains domain types, `ChatService`, `ChatEvent`s and **ports** (`SessionSink`,
`EventPublisher`, `MessageStore` …). Adapters live in other modules: TCP sessions, STOMP publisher, JPA store,
Redis publisher. ArchUnit enforces that core imports no Spring/Jakarta/Redis classes.

**Consequences:** Core is unit-testable without any infrastructure; Phase 3 scale-out is "just another
`EventPublisher`". Requires discipline: some mapping code between core types and JPA entities/DTOs.

## ADR-007: STOMP over WebSocket with Spring's simple broker
**Status:** Accepted · **Date:** 2026-11-29

**Context:** The browser needs bidirectional real-time messaging with per-room subscriptions.

**Options:** Raw `WebSocketHandler` (full control, but we would invent routing/subscriptions) · **STOMP + simple
broker** (destinations, subscriptions, user queues, heart-beats built in) · STOMP broker relay to RabbitMQ
(scales, but needs another server) · Server-Sent Events + REST (one-way only).

**Decision:** STOMP 1.2 over native WebSocket, Spring's in-memory simple broker. Clients send to `/app/**` only;
the server publishes to `/topic/**` and `/user/queue/**`.

**Consequences:** Little custom protocol code; good browser library (`@stomp/stompjs`). The simple broker is
per-instance, so Phase 3 needs ADR-011 for cross-instance delivery.

## ADR-008: Stateless JWT access tokens
**Status:** Accepted · **Date:** 2026-11-29

**Context:** Both REST and STOMP need authentication; Phase 3 runs several instances.

**Options:** Server sessions + cookie (simple; needs shared session store across instances and CSRF protection) ·
**JWT bearer tokens** (stateless, works the same for REST and the STOMP `CONNECT` frame) · external IdP/OAuth2
(Keycloak — realistic but heavy for v1).

**Decision:** HS256 JWT issued by our login endpoint, validated by Spring Security's OAuth2 Resource Server support.
60-minute lifetime, no refresh tokens in v1 (details in [06-security §3.2](06-security.md#32-jwt-access-tokens-adr-008)).

**Consequences:** No session store needed for scale-out. Tokens cannot be revoked before expiry (accepted;
short lifetime). Token lives in `sessionStorage` → XSS hardening is mandatory.

## ADR-009: PostgreSQL + Spring Data JPA + Flyway
**Status:** Accepted · **Date:** 2026-11-29

**Context:** Need durable storage for users, rooms, memberships and messages with transactional guarantees.

**Options:** **PostgreSQL** (robust, free, great with JSON/full-text later) · MySQL (fine, less feature-rich) ·
MongoDB (flexible, but relational data fits SQL better). Access: **JPA/Hibernate** (industry standard, worth
learning) · jOOQ/JdbcClient (more SQL control).

**Decision:** PostgreSQL 18 via Docker, Spring Data JPA for CRUD, native/JPQL queries where needed (keyset
pagination, `ON CONFLICT`), Flyway for schema migrations, `ddl-auto=validate`.

**Consequences:** Learner meets JPA and its pitfalls (N+1, lazy loading, open-in-view) deliberately. Schema
history is versioned in git.

## ADR-010: Direct messages modelled as `DIRECT` rooms
**Status:** Accepted · **Date:** 2026-11-29

**Context:** DMs need persistence, history, unread counts and real-time delivery — exactly what rooms already have.

**Options:** Separate `direct_messages` table with `recipient_id` (duplicates all room logic) · **room with
`type = DIRECT` and two members** (reuses everything).

**Decision:** A DM is a `DIRECT` room with slug `dm-<minUserId>-<maxUserId>`; get-or-create is idempotent via the
unique slug. DM events are delivered on `/user/queue/dm` rather than a topic.

**Consequences:** One message table and one history/unread implementation. Room listing must filter by type.

## ADR-011: Redis Pub/Sub for cross-instance fan-out
**Status:** Accepted · **Date:** 2026-11-29

**Context:** With ≥ 2 instances, each simple broker knows only its own WebSocket sessions (FR-304).

**Options:** **Redis Pub/Sub** (simple, also serves presence and rate limits) · STOMP broker relay to RabbitMQ
(standard Spring approach; another server and less learning of the mechanism) · Kafka (durable log; heavy for this
scale) · sticky sessions only (does not solve fan-out between users on different instances).

**Decision:** Every instance publishes events to the Redis channel `baatcheet:events` and subscribes to it, then
forwards events to its local broker. Selected by `baatcheet.events.mode=redis`.

**Consequences:** Small, understandable code. Pub/Sub is at-most-once: a disconnected instance misses events;
mitigated by clients re-fetching history after reconnect (messages are already in PostgreSQL). Single channel is
fine at our scale; per-room channels are a later optimisation. Valkey is a drop-in alternative to Redis.

## ADR-012: Plain HTML/CSS/JS frontend served by Spring Boot
**Status:** Accepted · **Date:** 2026-11-29

**Context:** The goal of the project is Java; the UI only needs to be clean and functional.

**Options:** React/Vue SPA (separate build, Node toolchain) · **plain HTML/CSS/ES modules** in
`src/main/resources/static` · server-side templates (Thymeleaf — awkward for a real-time UI).

**Decision:** Vanilla JS (ES modules), no build step, `@stomp/stompjs` vendored under `static/vendor/`.

**Consequences:** One deployable; no Node needed. UI code must stay small and organised (`api.js`, `stomp.js`,
`ui.js`). A framework rewrite is in PARKING-LOT if ever needed.

## ADR-013: `BIGINT` identity ids; message order = id order
**Status:** Accepted · **Date:** 2026-11-29

**Context:** Messages need a stable, total order per room across instances, plus efficient pagination.

**Options:** UUIDv4 (random, no ordering) · UUIDv7 / Snowflake (time-ordered, but no JDK built-in and adds a
generator) · **database `IDENTITY`** (ordered, compact, simple).

**Decision:** `BIGINT GENERATED ALWAYS AS IDENTITY` for all tables. Clients order messages by `id`; keyset
pagination uses `id`. Public APIs use slugs/usernames for rooms/users.

**Consequences:** Ordering is defined by commit-time id assignment (good enough for chat). Ids are guessable, so
authorization checks on every message/room access are mandatory (they are anyway).

## ADR-014: SLF4J + Logback for logging
**Status:** Accepted · **Date:** 2026-11-29

**Context:** Need logging from Phase 1 onward that carries over to Spring Boot unchanged.

**Options:** `java.util.logging` / `System.Logger` (no deps, awkward config) · Log4j2 (fine) · **SLF4J + Logback**
(Spring Boot default).

**Decision:** Code against the SLF4J API; Logback as the backend in runnable modules only (`tcp-server`,
`cli-client`, `web`). Libraries (`core`, `protocol`) depend only on `slf4j-api`.

**Consequences:** Same logging style in every phase; MDC for session/user context.

## ADR-015: The accept loop only accepts; admission runs on virtual threads
**Status:** Accepted · **Date:** 2026-11-29

**Context:** The T1.14 stress test (1,000 clients connecting in ~8 s) aborted with `Connection refused`. A probe
showed that Windows client editions cap the listen backlog at 200 and *refuse* (RST) further connections instead of
dropping the SYN as Linux does. The accept loop did the whole admission itself — limits, session creation, thread
start, logging — and stalled for ~230 ms under load, long enough to overflow the backlog.

**Options considered:** larger backlog only (capped by the OS, does not help) · several accept threads (more
complexity, same per-socket work) · **minimal accept loop + one short-lived virtual thread per socket for
admission** · NIO selector for accepting (out of scope, ADR-004).

**Decision:** The platform `accept` thread only calls `accept()` and starts an `admit` virtual thread per socket;
limit checks, `ClientConnection` creation and logging happen there. Backlog requested: 1,024.

**Consequences:** The OS queue drains as fast as `accept()` returns; admission work scales with virtual threads.
Clients may still see refusals during extreme bursts on Windows (the 200 cap), so the load generator retries
connects with backoff and reports the count. Limits are still enforced exactly (semaphore + per-IP counters).

## ADR-016: Spring Boot via BOM import in `baatcheet-web` (not the starter parent)
**Status:** Accepted · **Date:** 2026-11-29

**Context:** Phase 2 adds a Spring Boot 4.2 module to the existing multi-module build. The usual setup makes
`spring-boot-starter-parent` the module's parent, but `baatcheet-web` already inherits from `baatcheet-parent`,
which carries the shared quality gates (enforcer, Spotless, JaCoCo merge and thresholds, compiler flags,
Failsafe).

**Options considered:** **import `spring-boot-dependencies` as a BOM in `baatcheet-web`'s
`dependencyManagement`** · make `spring-boot-starter-parent` the parent of `baatcheet-parent` (Boot versions would
then govern core/protocol too) · `starter-parent` for the web module only (loses the shared build).

**Decision:** Import the BOM in `baatcheet-web` only; manage `spring-boot-maven-plugin` in the parent's
`pluginManagement` with `${spring-boot.version}`; take starter names from start.spring.io for the Boot version in
use (Boot 4 renamed several: `spring-boot-starter-webmvc`, `spring-boot-starter-security-oauth2-resource-server`,
per-feature `*-test` starters; Testcontainers 2 artifacts are `testcontainers-*`).

**Consequences:** One build for all modules; core and protocol stay free of Spring's version choices.
Versions managed directly by the parent win over the imported BOM — so the parent must manage **whole library
families**. Learned on day one: managing only `logback-classic` (1.6.8) let the BOM pick `logback-core` 1.6.6 and the
app failed with `NoSuchMethodError`; the parent now manages both. The web module also needs Failsafe's
`classesDirectory` set (the repackaged jar hides classes under `BOOT-INF/classes`).

## ADR-017: JPA entities reference other aggregates by id; idempotent insert in SQL
**Status:** Accepted · **Date:** 2026-11-29

**Context:** T2.02 maps users, rooms, memberships and messages. The data-model draft suggested lazy JPA
associations with fetch joins. With `open-in-view=false`, lazy associations cause `LazyInitializationException`
outside transactions, and every list endpoint risks N+1 queries unless each query is tuned. The message insert must
also be idempotent per `(sender_id, client_msg_id)` (FR-210), which JPA cannot express portably.

**Options considered:** lazy `@ManyToOne`/`@OneToMany` associations + fetch joins/entity graphs · **plain id
columns (`Long roomId`, `Long senderId`, embedded `(roomId, userId)` key) and explicit queries** · Spring Data JDBC
instead of JPA (simpler model, but ADR-009 chose JPA as a learning goal).

**Decision:** Entities hold ids of other aggregates, not object references (the DDD "reference other aggregates by
identity" rule). Queries that need data from several tables are written explicitly (JPQL `exists`/joins or DTO
projections). Messages are inserted by `MessageWriter` with `INSERT … ON CONFLICT (sender_id, client_msg_id) DO
NOTHING RETURNING id, created_at` via `JdbcClient`, and read through JPA; `MessageEntity` is `@Immutable` until edits
arrive (FR-305).

**Consequences:** No lazy-loading surprises, no hidden N+1, each query states what it loads. Joins are spelled out
where needed (a little more code). Referential integrity stays in the database (foreign keys, `ON DELETE CASCADE`).
