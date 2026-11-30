# Phase 2 — Spring Boot Web Chat → `v0.2.0`

**Status:** Implemented — released as **v0.2.0** (2026-11-30) · **Milestones:** M5–M7 · **Estimate:** ~20 working days

## Goal

A secure browser-based chat: accounts with JWT auth, persistent rooms and history in PostgreSQL, real-time delivery
over WebSocket/STOMP, direct messages, and a clean plain-JS UI, reusing `baatcheet-core` rules.

## Before starting (refinement checklist)

*Phase 1 gate notes (2026-11-29):* latest stable Spring Boot on Maven Central is **4.2.0** (4.1.3 is the newest
4.1.x) — use 4.2.x unless start.spring.io says otherwise. Carry over from Phase 1: the `ChatService` port design,
`ErrorCode` set, `TextSanitizer`, `RateLimit`/`TokenBucket`, encode-once-per-broadcast, and the habit of running the
real app manually and under load early (several Phase 1 bugs only showed up that way).

- [x] Generate a reference project on [start.spring.io](https://start.spring.io) (Maven, Java 25, latest Spring Boot
      4.x) with: Spring Web MVC, WebSocket, Spring Security, OAuth2 Resource Server, Spring Data JPA, PostgreSQL
      Driver, Flyway, Validation, Actuator, Testcontainers. Copy the **exact starter names and versions** into
      `baatcheet-web/pom.xml` (Spring Boot 4 split several starters into smaller modules — trust the generator).
      *(Done 2026-11-29 for Boot 4.2.0: `spring-boot-starter-webmvc`, `-websocket`, `-security`,
      `-security-oauth2-resource-server`, `-data-jpa`, `-flyway` + `flyway-database-postgresql`, `-validation`,
      `-actuator`, `spring-boot-docker-compose`; tests: one `*-test` starter per feature, `spring-boot-testcontainers`,
      `testcontainers-junit-jupiter`, `testcontainers-postgresql` (Testcontainers 2.0.5). Managed versions: Spring
      Framework 7.1.0, Hibernate 7.4.15, Flyway 12.11.0, PostgreSQL JDBC 42.7.14, Jackson 3.1.8.)*
- [x] Note: Spring Boot 4 uses Jackson 3 (`tools.jackson.*` packages). Check imports in examples you copy.
- [x] Re-read 04-protocol §3, 05-api, 06-security §3; record any changes as ADRs. *(No contract changes needed yet; ADR-016 records the build integration. Re-check per task.)*

## Definition of Done

Same as Phase 1, plus: every endpoint appears in Swagger UI (dev profile) and every security-relevant behaviour
has a test from [06-security §5](../specs/06-security.md#5-security-test-cases-minimum).

## Progress

| Task | Title | Milestone | Status |
|---|---|---|---|
| T2.01 | `baatcheet-web` module + Postgres via Docker Compose | M5 | ✅ 2026-11-29 |
| T2.02 | Flyway schema, JPA entities, repositories | M5 | ✅ 2026-11-29 |
| T2.03 | Auth: register, login, JWT, security filter chain | M5 | ✅ 2026-11-29 |
| T2.04 | Rooms REST API | M5 | ✅ 2026-11-29 |
| T2.05 | WebSocket + STOMP configuration | M6 | ✅ 2026-11-29 |
| T2.06 | STOMP CONNECT authentication | M6 | ✅ 2026-11-29 |
| T2.07 | Subscription / destination authorization | M6 | ✅ 2026-11-29 |
| T2.08 | Messaging: persist-then-publish, acks, system events | M6 | ✅ 2026-11-29 |
| T2.09 | Direct messages | M6 | ✅ 2026-11-29 |
| T2.10 | Message history API (keyset pagination) | M6 | ✅ 2026-11-29 |
| T2.11 | Web UI | M6 | ✅ 2026-11-29 |
| T2.12 | Error handling (Problem Details + STOMP errors) | M7 | ✅ 2026-11-29 |
| T2.13 | Rate limiting | M7 | ✅ 2026-11-29 |
| T2.14 | Full test suite (STOMP IT, security, ArchUnit) | M7 | ✅ 2026-11-29 |
| T2.15 | Docs update + release `v0.2.0` | M7 | ✅ 2026-11-30 |

---

## T2.01 — `baatcheet-web` module + Postgres via Docker Compose
**Refs:** ADR-009, [02-architecture §5](../specs/02-architecture.md#5-phase-2--spring-boot-web-chat)
- Add module (parent = our parent POM importing the Spring Boot BOM via `dependencyManagement`, or Spring Boot parent
  in this module only — record the choice as an ADR).
- `compose.yaml` at repo root with `postgres:18` (volume, healthcheck). Use Spring Boot Docker Compose support for dev.
- `application.yml` + profiles `dev`, `test`, `prod`; `spring.threads.virtual.enabled=true`; `open-in-view=false`.
- **Accept:** `.\mvnw.cmd -pl baatcheet-web spring-boot:run` starts and connects to Postgres; `/actuator/health` = UP.
  ✅ *(2026-11-29: dev profile started `postgres:18` from `compose.yaml`, Flyway connected, health/liveness/readiness
  UP. `WebApplicationIT` checks the same against Testcontainers PostgreSQL 18.)*

**Notes (done 2026-11-29):**
- ADR-016: Spring Boot BOM imported in `baatcheet-web` only; shared quality gates kept. Only the starters T2.01
  needs (webmvc, actuator, validation, data-jpa, flyway, postgres, docker-compose); security arrives in T2.03,
  websocket in T2.05.
- Profiles: base + `dev` (Docker Compose, `start-only` lifecycle, file `../compose.yaml`) + `prod` (all from env).
  No separate `test` profile was needed: tests use Testcontainers `@ServiceConnection`.
- **Three problems found on day one:** (1) logback-core/classic version mismatch from parent vs BOM →
  `NoSuchMethodError` → parent manages the whole logback family; (2) Failsafe tested the repackaged jar →
  `classesDirectory` set; (3) PostgreSQL 18 rejected the JVM zone `Asia/Calcutta` → the server runs in UTC.
- `spring-boot-docker-compose` is optional, so the executable jar never starts containers (dev-only by design).
- Windows CI cannot run Linux containers: `BAATCHEET_SKIP_LINUX_CONTAINERS=true` on the Windows job skips
  Testcontainers tests; Linux CI runs them.
- Known noise: Maven warns that it cannot read metadata from Flyway's GitHub Packages repository (HTTP 401) —
  harmless; Mockito self-attach warning in tests — to be configured as an agent in T2.14.

## T2.02 — Flyway schema, JPA entities, repositories
**Refs:** [03-data-model §4](../specs/03-data-model.md#4-phase-2--postgresql-schema)
- `V1__init.sql` exactly as specified; entities `UserEntity`, `RoomEntity`, `RoomMemberEntity` (`@EmbeddedId`),
  `MessageEntity`; Spring Data repositories; keyset history query; idempotent insert.
- **Accept:** `@DataJpaTest` + Testcontainers tests for pagination boundaries, unique constraints, `ON CONFLICT`.
  ✅ *(`PersistenceIT`: 13 tests on PostgreSQL 18 — schema + `#general`, case-insensitive username uniqueness,
  slug uniqueness, joined-room query, membership key, `ON DELETE CASCADE`, three keyset pages + empty page, gap fill,
  idempotent insert, per-sender client ids, system messages, 2000-emoji vs 2001-char content check.)*

**Notes (done 2026-11-29):**
- ADR-017: entities reference other aggregates **by id**, no JPA associations; `MessageWriter` does the idempotent
  insert with `JdbcClient`; `MessageEntity` is `@Immutable`.
- Keyset pagination via derived Spring Data queries with `Limit` (no nullable-parameter SQL needed).
- `WebApplicationIT` boots the full app with `ddl-auto=validate`: entity mappings match the Flyway schema.
- Shared `TestcontainersConfiguration` (`@ServiceConnection` bean) so test classes share one PostgreSQL container.
- The database `char_length` check counts code points, matching `MessageText` (an emoji is one character).

## T2.03 — Auth: register, login, JWT, security filter chain
**Refs:** FR-201…FR-203, ADR-008, [05-api §2.1](../specs/05-api.md#21-auth), [06-security §3.1–3.2](../specs/06-security.md#31-passwords)
- `SecurityFilterChain`: stateless, CSRF off for `/api/**`, permit register/login/health, everything else authenticated.
- `JwtService` (issue with `NimbusJwtEncoder`, validate via resource-server `JwtDecoder`), secret from env, fail fast.
- Register uses core `Nickname` validation; BCrypt via `DelegatingPasswordEncoder`; uniform login errors; dummy hash.
- **Accept:** tests for 201/409/400 register, 200/401 login, 401 on protected endpoint without/with tampered token.
  ✅ *(`AuthIT`: 17 tests through the real filter chain on PostgreSQL — plus expired, foreign-issuer, foreign-key
  and `alg: none` tokens; `AuthServiceTest`: dummy-hash check for unknown/invalid users; `JwtPropertiesTest`:
  fail-fast secret rules; `WebApplicationIT`: 401 body over real HTTP.)*

**Notes (done 2026-11-29):**
- Starters added: `spring-boot-starter-security`, `spring-boot-starter-security-oauth2-resource-server` (+ `*-test`).
  Spring Security 7.2.
- `JwtProperties` record: secret ≥ 32 bytes or startup fails; `toString` masks it. Dev profile has a public
  dev-only secret; tests use their own and BCrypt cost 4 (`src/test/resources/application.properties`).
- `ApiExceptionHandler` (`@Order(HIGHEST_PRECEDENCE)`, otherwise Boot's own Problem Details handler answered
  validation errors without `code`); `ProblemAuthenticationEntryPoint` for 401s; `type` is a `urn:` (05-api).
- Password hashing runs outside DB transactions; concurrent duplicate registration is caught via the unique key.
- Found by running the real app: `createdAt` came back with nanoseconds on register but microseconds on read →
  timestamps are truncated to milliseconds. Request/response records mask passwords and tokens in `toString`.
- New ArchUnit rule: `@RestController` classes never depend on `web.persistence`.

## T2.04 — Rooms REST API
**Refs:** FR-204, FR-205, FR-206, FR-211, FR-214, [05-api §2.2](../specs/05-api.md#22-rooms)
- `RoomService` (transactional) + `RoomController`; DTO records; membership/ownership checks in the service.
- **Accept:** `@WebMvcTest` + service tests; private room hidden from non-members.
  ✅ *(`RoomIT`: 16 tests through the real stack on PostgreSQL — create/validation/duplicates, join idempotency,
  joined vs public lists, private rooms 404 for non-members on every endpoint, owner-only membership management,
  ownership transfer, last member keeps the room, `general` has no owner, and a Hibernate-statistics test proving the
  room list runs ≤ 3 SQL statements for 1 or 12 rooms. Full-stack tests replaced the planned `@WebMvcTest` slices.)*

**Notes (done 2026-11-29):**
- Spec fix: private/direct rooms answer **404** (not 403) to non-members everywhere (05-api updated).
- Slugs reuse the core `RoomName` rule; `dm-` prefix reserved; `DIRECT` cannot be created here (`RoomVisibility`
  enum has no such value → 400 from Jackson).
- Room lists: rooms + grouped member counts + caller's memberships = 3 queries regardless of size (no N+1).
- Members list is one JPQL join to `UserEntity` (`MemberRow` projection).
- Helpers: `CurrentUser.id(jwt)`, `Timestamps.now(clock)` (millisecond precision everywhere).
- Milestone **M5** (Spring + DB + auth + rooms) complete.

## T2.05 — WebSocket + STOMP configuration
**Refs:** ADR-007, [04-protocol §3.1–3.2](../specs/04-protocol.md#31-connection)
- `@EnableWebSocketMessageBroker`; endpoint `/ws`; app prefix `/app`; simple broker `/topic`, `/queue` with
  heart-beats (needs a `TaskScheduler`); user prefix `/user`; transport limits (64 KB, 512 KB, 10 s).
- **Accept:** a test STOMP client can connect (with T2.06 stubbed) and subscribe.

## T2.06 — STOMP CONNECT authentication
**Refs:** [06-security §3.3](../specs/06-security.md#33-websocket-authentication)
- `StompAuthInterceptor` on the client inbound channel: on `CONNECT`, read `Authorization`, decode JWT, set
  `accessor.setUser(...)`; otherwise throw → `ERROR` frame.
- **Accept:** connect without token / with expired token fails; with valid token `Principal` is set.

## T2.07 — Subscription / destination authorization
**Refs:** FR-207, [06-security §3.4](../specs/06-security.md#34-authorization)
- `SubscriptionGuard` interceptor: `SUBSCRIBE /topic/rooms/{slug}/**` only for members; `SEND` only to `/app/**`.
- **Accept:** tests from 06-security §5 (subscribe to foreign room, SEND to `/topic`).
  ✅ *(`StompIT`, a real STOMP client over a real WebSocket.)*

**Notes — T2.05 to T2.07 (done together, 2026-11-29):** built on one branch so `main` never had an unauthenticated
real-time endpoint.
- `WebSocketConfig`: `/ws` (native WebSocket), `/app` → `@MessageMapping`, simple broker `/topic` + `/queue`,
  `/user` prefix, heart-beats 10 s/10 s, 64 KB frames, 512 KB send buffer, 10 s send limit, `preservePublishOrder`,
  exact allowed origins (`CorsProperties`, wildcards refused).
- `StompAuthInterceptor`: Bearer JWT in the `CONNECT` frame, same `JwtDecoder` as REST; principal name = username.
  `StompErrorHandler` turns failures into `ERROR` frames with `message: E_UNAUTHORIZED` (or `E_INTERNAL`).
- `SubscriptionGuard`: allow-list of destinations (`StompDestinations`); room topics need membership (checked via
  `RoomService.isMember`, also for public rooms); refusals are dropped + `E_FORBIDDEN` on `/user/queue/errors`,
  connection stays open. The HTTP handshake `/ws` is public; the STOMP layer authenticates.
- `StompIT` (6 tests, 4/4 repeated runs green): valid connect + heart-beat negotiation; missing/garbage/expired
  token → `ERROR E_UNAUTHORIZED`; members receive room events, non-members get `E_FORBIDDEN` and nothing else,
  and are accepted after joining; private/unknown/unlisted destinations and other users' queues refused; `SEND`
  to a topic refused and never delivered; frames > 64 KB close the connection.

## T2.08 — Messaging: persist-then-publish, acks, system events
**Refs:** FR-207, FR-208, FR-210, FR-212, ADR-006, [02-architecture §5.2](../specs/02-architecture.md#52-message-flow-persist-then-publish)
- `ChatStompController` `@MessageMapping("/rooms/{slug}/messages")` → `MessageService.send` (validate with core types,
  membership, insert idempotently) → `EventPublisher.publish(envelope)` → ack to `/user/queue/acks`.
- `StompEventPublisher` implements the core `EventPublisher` port using `SimpMessagingTemplate`.
- Publish **after commit** (`@TransactionalEventListener(phase = AFTER_COMMIT)`) so no one sees a message that was
  rolled back. Join/leave from T2.04 also publish `member.*` events.
- **Accept:** STOMP IT: two users, message delivered to both, ack received, duplicate `clientMsgId` → single row, same ack.
  ✅ *(`MessagingIT`, 9 tests.)*

**Notes (2026-11-29):**
- **Port in the web module, not core:** `EventPublisher` (`toRoom(slug, RealtimeEvent)`) lives in `web/realtime`,
  because the envelope carries database ids; `StompEventPublisher` is the Phase 2 adapter. Spec 02-architecture
  updated.
- **Domain events instead of a direct call:** `MessageService` publishes `MessageStored`, `RoomService` publishes
  `MembershipChanged` (Spring application events). `RealtimeDispatcher` listens `AFTER_COMMIT` (with
  `fallbackExecution` for callers outside a transaction) and builds the `RealtimeEvent` envelope
  (`v, type, eventId, origin, room, occurredAt, data`). This keeps package dependencies one-way
  (`realtime → message → room`); `ChatStompController` therefore lives in `realtime`.
- **Ordering:** `setPreserveReceiveOrder(true)` so one session's frames are handled in arrival order (NFR-04).
  Found by the full test run: in that mode Spring's `OrderedMessageChannelDecorator` logs and **swallows**
  exceptions from inbound interceptors, so a bad token on `CONNECT` no longer produced an `ERROR` frame
  (`StompIT.rejectsBadTokens` timed out). `StompAuthInterceptor` now sends `ERROR E_UNAUTHORIZED` to the
  session through `clientOutboundChannel` and drops the frame; Spring closes the connection after any `ERROR`.
- **Errors carry the `clientMsgId`:** a `ChatException` is wrapped with the message's id, so the client can mark
  exactly that message failed. Validation errors echo the id when it was readable; unreadable payloads (not
  JSON, `type: SYSTEM`, malformed UUID) → `E_BAD_ARGS` without it. Replies (`@SendToUser(broadcast = false)`)
  go to the sending session only.
- `RoomService.memberRoom`: `E_ROOM_NOT_FOUND` for unknown/hidden rooms, `E_NOT_IN_ROOM` for public rooms not
  joined. `member.joined`/`member.left` (`reason: left | removed`) are live-only, not stored.
- `MessageWriter` now writes `created_at` from the application `Clock` (ms precision; `ClockConfig` holds the
  clock bean), so ack, event and history show the same timestamp.
- Known edge: a resend of a known `clientMsgId` to a *different* room acks the original message with the room
  from the request. Clients generate a fresh UUID per message, so this only affects misbehaving clients.
- `MessagingIT`: broadcast to all members + ack only to sender; idempotent resend (same ack, one row, one
  broadcast); non-member / private / unknown room; blank, too long, 2000 emoji (allowed), control characters
  stripped; five malformed payloads → `E_BAD_ARGS` with the connection kept; `ACTION`; join/leave/add/remove
  events; rollback publishes nothing (and commit does); 20 rapid messages arrive in order with increasing ids.

## T2.09 — Direct messages
**Refs:** FR-209, ADR-010, [05-api §2.4](../specs/05-api.md#24-direct-messages)
- `PUT /api/v1/dm/{username}` get-or-create; `@MessageMapping("/dm/{username}/messages")`; deliver with
  `convertAndSendToUser(username, "/queue/dm", envelope)` to both participants.
- **Accept:** third user cannot read DM history (404) nor receive DM events.
  ✅ *(`DmIT`, 6 tests; DM history endpoint itself arrives in T2.10 and reuses the same 404 rule.)*

**Notes (2026-11-29):**
- `DmService.open`: slug `dm-<min id>-<max id>`; room and both memberships written with
  `INSERT … ON CONFLICT DO NOTHING` (`RoomWriter`), so 16 simultaneous opens from both sides give one room
  with two members. Unknown user → `404 E_NO_SUCH_USER`, yourself → `400 E_BAD_ARGS`.
- A DM keeps exactly its two members: leaving → `403 E_FORBIDDEN` (adding was already owner-only and DMs have
  no owner). Third users get 404 on every room endpoint, `E_ROOM_NOT_FOUND` when sending, `E_FORBIDDEN` when
  subscribing to the DM topic.
- Delivery: `MessageStored.directRecipients` (both usernames) → `EventPublisher.toDirect` → each user's
  `/user/queue/dm`, every open tab. `/app/dm/{username}/messages` opens the DM and stores the message in one
  transaction, so an invalid first message creates nothing. Sending by slug (`/app/rooms/dm-…/messages`) is
  routed the same way.
- **Bug found (Spring 7.1.0):** with `setPreserveReceiveOrder(true)`, `UserDestinationMessageHandler` sends the
  same message object to each of a user's sessions through per-session ordered templates; the second send fails
  with "Expected mutable SimpMessageHeaderAccessor" and that tab gets nothing. Seen with a user in two tabs. Not
  found in Spring's issue search. Workaround: `SessionMessaging` sends to `/user/...` one session at a time (a
  session-id header resolves to a single target). `SubscriptionGuard` errors now go only to the refused session,
  which is also more precise. Revisit when upgrading Spring.
- **Latent T2.04 bug fixed:** `addMembership` used "save, catch the unique violation, carry on". In PostgreSQL
  the error aborts the transaction and Spring marks it rollback-only, so two simultaneous joins could answer
  500 (`UnexpectedRollbackException`). Reproduced with the new `RoomIT.concurrentJoins` (16 parallel joins)
  against the old code; fixed with `RoomWriter.addMember` (`ON CONFLICT`).
- Test plumbing: `StompTestClient` shared by `MessagingIT` and `DmIT`.
- Known gap: `GET /api/v1/rooms/{dm-slug}` still returns the stored name (the slug); `GET /api/v1/dm` and
  `PUT /api/v1/dm/{user}` return the peer's name. To revisit with the UI (T2.11).

## T2.10 — Message history API
**Refs:** FR-208, [05-api §2.3](../specs/05-api.md#23-messages-history)
- `before`/`after` cursors, `limit` 1–100; DTO projection query (no N+1); membership check.
- **Accept:** tests for empty room, exact page boundary, `nextCursor = null` on last page, `after` gap fill.
  ✅ *(`MessageHistoryIT`, 10 tests.)*

**Notes (2026-11-29):**
- `GET /api/v1/rooms/{slug}/messages` (`MessageController` → `MessageService.history`), same endpoint for DMs.
  No cursor = newest page; `before` = older, newest first; `after` = gap fill, oldest first.
- Two JPQL keyset queries return `MessageRow` (sender username via `LEFT JOIN users`), so a page costs three
  statements (room, membership, page) whether 1 or 10 people wrote it — asserted with Hibernate statistics.
  They replace the entity-returning derived finders from T2.02; `PersistenceIT` now tests the new queries.
- **Exact boundary:** the service reads `limit + 1` rows; `nextCursor` is set only if the extra row exists. The
  spec's earlier rule ("null if fewer than limit rows") would have sent clients to an empty extra page.
- Validation → `400 E_BAD_ARGS`: both cursors, `limit` outside 1–100, `before < 1`, `after < 0`, non-numeric
  values (new `MethodArgumentTypeMismatchException` handler, before that Spring answered without `code`).
- Members only (06-security checklist item ticked): `403 E_NOT_IN_ROOM` for public rooms, `404` for private
  rooms, DMs of others and unknown rooms. Public history is not readable before joining.
- Deleted messages (Phase 3) will come back with `content: null, deleted: true`.

## T2.11 — Web UI
**Refs:** FR-213, NFR-10, [04-protocol §3.4](../specs/04-protocol.md#34-client-behaviour-rules), ADR-012
- Files in `static/`: `index.html` (login/register), `app.html` (chat), `css/app.css`, `js/api.js`, `js/realtime.js`,
  `js/ui.js`, `vendor/stomp.umd.min.js` (pinned version, note it in `vendor/README.md`).
- Layout: sidebar (joined rooms, DMs, "discover rooms"), main chat pane, composer; pending → acked message states;
  infinite scroll up; reconnect banner with backoff; `textContent` only; `aria-live` on the message list.
- **Accept:** manual checklist in 07-testing §8 (v0.2.0 items) + NFR-10 checks.
  ✅ *(Automated with `scripts/ui-smoke.mjs` in headless Edge: 13/13 steps; `WebUiIT` 3, `StaticUiTest` 3,
  `MessagingIT.formerMembersStopReceiving`.)*

**Notes (2026-11-29):**
- Files as planned plus `js/login.js` (CSP forbids inline scripts) and `favicon.svg`. Vanilla ES modules, no build
  step. `@stomp/stompjs` 7.5.0 vendored after checking the npm `dist.integrity`; its SHA-256 is in
  `vendor/README.md` and `StaticUiTest` compares it on every build.
- **UI:** sidebar (rooms with private tag and unread badges, DMs, start a DM, create a room, discover + join),
  conversation (pending → acked → failed with Retry/Discard, `/me`, member notices, members panel with owner
  add/remove, leave), infinite scroll up, reconnect banner with countdown, sign-out on 401 / `E_UNAUTHORIZED`.
  Light and dark via `prefers-color-scheme`; below 721 px the sidebar is a drawer (hidden drawer is not
  reachable with Tab). `role=log` + `aria-live=polite` on the messages, `aria-busy` while history loads, labels on
  every control, skip link, visible focus.
- **Reconnect:** stompjs keeps a client "active" after the socket closes and ignores a later `activate()`, so the
  backoff (≈1, 2, 4 … 30 s, ±20 % jitter) runs in its async `beforeConnect` hook. After a reconnect: refresh the
  conversation list, re-subscribe, gap fill each loaded conversation with `after=` (up to 10 × 100, else reload).
- **Security gap found and fixed (server):** `SubscriptionGuard` checks membership only at SUBSCRIBE time, so a
  user removed from a private room kept receiving it until reconnecting. `SubscriptionRevoker` now removes the
  user's room subscriptions from the broker after `member.left` is delivered (server-side `UNSUBSCRIBE`);
  `MessagingIT.formerMembersStopReceiving` covers removal and leaving.
- **Headers:** CSP as in 06-security §3.5 plus `base-uri 'none'`, `form-action 'self'`, `object-src 'none'`;
  `Referrer-Policy: no-referrer`; `X-Frame-Options: DENY`. Same-origin `ws:` passes `connect-src 'self'` (no
  violation in the browser run).
- **Layout bug found by the smoke test's screenshots:** the reconnect banner pushed the composer below the screen
  (`.layout` was `100dvh` tall under the banner). The page is now a flex column; the smoke test asserts the
  composer stays visible while the banner shows.
- `crypto.randomUUID` needs a secure context; plain `http://<LAN IP>` falls back to `getRandomValues`.
- Running locally: `java -jar` does not include the optional Docker Compose support, so use
  `mvnw -pl baatcheet-web spring-boot:run -Dspring-boot.run.profiles=dev` after `mvnw install -DskipTests`
  (verified), or pass `SPRING_DATASOURCE_*` to the jar.
- Not covered in the browser run: gap fill after a one-sided disconnect (both clients went offline together);
  the logic is small and reuses the tested history API. Being added to a private room is not pushed (Phase 3
  notifications); the UI refreshes its lists when the tab becomes visible.

## T2.12 — Error handling
**Refs:** [05-api §1](../specs/05-api.md#1-conventions), [04-protocol §3.3](../specs/04-protocol.md#33-payloads-json)
- `@RestControllerAdvice` mapping `ChatException` → `ProblemDetail` with `code`; validation errors → 400 with `errors[]`.
- `@MessageExceptionHandler` + `@SendToUser("/queue/errors")` for STOMP.
- **Accept:** each error code has at least one test asserting status + `code`.
  ✅ *(`ErrorStatusTest`: the status of all 21 codes against the 05-api table, a new code fails it until the
  table is updated; `ErrorHandlingIT` (11): one request per web code with status, `code`, URN `type`, `title`
  and `application/problem+json`; `E_MESSAGE_INVALID` in `MessagingIT`; TCP-only codes in Phase 1 tests;
  `E_RATE_LIMITED` comes with T2.13.)*

**Notes (2026-11-29):**
- Most of this existed since T2.03–T2.08; T2.12 closed the gaps found by testing every path:
  - unknown REST endpoints answered with Spring's own body (no `code`, and the path echoed) → new shared code
    **`E_NOT_FOUND`** (core enum, 04-protocol §1.4, `ErrorCodeTest`);
  - 405/415/missing body had no `code` → `ApiExceptionHandler` now extends `ResponseEntityExceptionHandler`
    and adds `code`/`type`/`title` to every framework error in `createResponseEntity` (Boot's generic handler
    steps back);
  - an unexpected exception gave Boot's default 500 → catch-all `500 E_INTERNAL`, fixed text, logged with
    method and path;
  - STOMP: unexpected exceptions produced nothing → `StompExceptionHandler` (`@ControllerAdvice`) with
    `E_INTERNAL`; a SEND to an unknown `/app` destination was silently dropped → `@MessageMapping("/**")`
    answers `E_NOT_FOUND` (the most specific mapping wins); an undecodable frame got `ERROR E_INTERNAL` →
    `E_BAD_ARGS` (Spring passes no client message when decoding fails).
- The STOMP handlers moved out of `ChatStompController` so future controllers share them; `RejectedMessage`
  became a top-level class. Test-only failing controllers live inside `ErrorHandlingIT` and are `@Import`ed, so
  no other test context sees them.
- Spring logs an undecodable frame at ERROR including its payload (`StompSubProtocolHandler`); that is client
  input in our log. Accepted for now (the frame limit caps it at 64 KB); revisit with log filtering in T2.14.

## T2.13 — Rate limiting
**Refs:** [05-api §3](../specs/05-api.md#3-rate-limits)
- Reuse core `TokenBucket` per user (in-memory map with expiry, e.g. Caffeine or a scheduled cleanup) for STOMP sends;
  login/register limits per IP+username.
- **Accept:** flood tests from 06-security §5.
  ✅ *(`RateLimitIT` with the specified limits: 100 messages in 1 s → 10–16 acked, the rest `E_RATE_LIMITED`
  with their `clientMsgId`, connection open; 6th wrong login → 429 + `Retry-After`; 11th registration → 429;
  61st REST call → 429. `KeyedRateLimiterTest` (6) and new `TokenBucketTest` cases with a fake clock. The
  browser smoke test sends 15 messages at once: 5 refused with Retry, all delivered after retrying.)*

**Notes (2026-11-29):**
- Core `TokenBucket` gained a second constructor (capacity + refill interval) for slow rates like 5/minute,
  `timeUntilNextToken()` for `Retry-After`, and `isFull()`; the Phase 1 constructor is unchanged.
- `ratelimit` package: `KeyedRateLimiter` (one bucket per key, map bounded by forgetting full buckets lazily
  and a hard cap that refuses new keys — keys like "IP + username" are attacker-chosen), `RateLimits` (the four
  limits), `RateLimitedException` (an `E_RATE_LIMITED` `ChatException` carrying the wait),
  `RestRateLimitFilter` (in the security chain after authorization; deliberately not a bean so the servlet
  container does not run it twice).
- Where the checks run: login/register in `AuthController` after body validation (malformed requests do not
  count); chat in `MessageService` before any database work, so both STOMP destinations and any future caller
  are limited; other REST in the filter. Static files and health checks are never limited.
- Every login attempt counts, including successful ones: a correct password from the attacker's address waits
  too, while the owner's own address is unaffected.
- The general test suite raises all limits (`src/test/resources/application.properties`); only `RateLimitIT`
  uses the real values. The smoke test now paces its 55 bulk messages at 4/s.
- Limits are per instance and in memory; Phase 3 (several instances) may move them to Redis.

## T2.14 — Full test suite
**Refs:** [07-testing §3](../specs/07-testing-strategy.md#baatcheet-web-phase-2)
- `StompIT` end-to-end, security tests, ArchUnit rule "controllers don't use repositories", coverage gates.
  ✅ *(See the Phase 2 traceability table in 07-testing §9.)*

**Notes (2026-11-29):**
- **ArchUnit (9 rules):** controllers — REST *and* STOMP — never touch `persistence`; no cycles between feature
  packages; services never depend on `realtime` or Spring messaging; `persistence` depends on nothing above it;
  JDBC/JPA query APIs only in `persistence`. The cycle rule found three real cycles, all fixed by moving code to
  where it belongs: `CurrentUser` (+ the `uid` claim name) `auth` → `common` (cycle `auth ↔ user`, since T2.03);
  `RateLimitedException` `ratelimit` → `common`; `RestRateLimitFilter` `ratelimit` → `config` (cycles from T2.13).
- **Logging (06-security §3.6, NFR-07):** `logback-spring.xml` = Boot's console format with `%replace` masking of
  `Bearer …`, JWT-shaped strings and JSON passwords. `LogMaskingIT` runs the production config at INFO (the rest
  of the suite logs WARN via `logback-test.xml`, which would have hidden any INFO leak). Correction to the T2.12
  note: Spring logs only the first 10 characters of an undecodable frame (`TextMessage.toString()`), so frames do
  not leak tokens; the masking stays as defence in depth.
- **NFR-04:** `MessagingIT.concurrentSendersInOneRoom` — two senders, 15 messages each, at once; all three
  members receive the same 30 messages, each sender's in the order sent with increasing ids. Known limit: ids
  are assigned at insert but delivered at commit, so with concurrent senders a lower id can be delivered after a
  higher one (the UI places messages by id). A client that reconnects exactly in between could then miss that
  message in its `after=<last id>` gap fill — rare; a fix (gap fill from a few ids back) is parking-lot item P-25.
- **Build hygiene:** Mockito runs as a `-javaagent` (no self-attach warning; quoted because the local repository
  path can contain spaces); flyway-parent's private repositories are switched off by id in the root POM (no more
  401 metadata warnings); the unused `mockito-junit-jupiter` in `baatcheet-core` is gone.
- Flakiness: the real-time, DM, rate-limit, error and room ITs (55 tests) ran 3 times in a row: all green.
- `LogMaskingIT` first passed alone and failed in the full suite: Spring Boot initializes Logback once per JVM
  while cached test contexts stay open, so its `logging.config` property was ignored after another IT. The test
  now configures Logback itself before each test and restores `logback-test.xml` afterwards.
- Result: 574 tests; line coverage core 99.1 %, protocol 99.6 %, tcp-server 89.4 %, cli-client 87.5 %, web 96.3 %.
- Still open, by design: `prod` DB user with DML rights only, non-root Docker image, Dependabot — Phase 3 (T3.07).

## T2.15 — Docs update + release `v0.2.0`
- Update specs status → *Implemented* for Phase 2 items; README "Run the web app" section; CHANGELOG; tag; phase gate;
  retrospective.

**Notes (2026-11-30):**
- The gate check found one Definition-of-Done item missing: *every endpoint appears in Swagger UI (dev profile)*.
  Added springdoc-openapi 3.2.1 (built against Boot 4.2.0): off by default, on in `dev`; `OpenApiConfig` adds
  the Bearer JWT scheme. `OpenApiIT` checks all 12 paths; `WebUiIT` checks it is off by default. A headless-
  browser check rendered all 15 operations but logged one CSP violation (Swagger UI applies an inline style),
  so the docs paths got their own security chain whose CSP adds `'unsafe-inline'` to `style-src` only; the rest
  of the app keeps the strict policy. Re-checked: no console problems.
- Specs 01–08 status → *Implemented for Phases 1–2*; README rewritten for the web chat (download-and-run with
  `docker run postgres:18` + environment variables, from-source with the `dev` profile); CHANGELOG `[0.2.0]`
  in the v0.1.0 style (features, issues found during development, known limitations); Phase 3 refined.
- Verifying the README from the fresh clone found a broken instruction: `[RandomNumberGenerator]::GetBytes(48)`
  exists only in PowerShell 7, so in Windows PowerShell 5.1 the secret stayed empty and the app (correctly)
  refused to start. Replaced with a form that works in both.
- Release (2026-11-30): version `0.2.0`; full `verify` (577 tests) locally and in a fresh clone of the release
  commit; README "without building" steps run as written against the fresh-clone jar (health, UI, register,
  login, 401 without token, Swagger off); browser smoke test 14/14 on that jar; CI green on Linux and Windows;
  annotated tag `v0.2.0` (`ebaa541`); [GitHub release](https://github.com/15shivamgit/baatcheet/releases/tag/v0.2.0)
  with `baatcheet-web.jar`, the two Phase 1 jars and `SHA256SUMS.txt` (checksums re-verified after download);
  then `0.3.0-SNAPSHOT`.

---

## Phase gate (08-roadmap §5) — 2026-11-30

- [x] All MUST requirements of the phase are implemented and have tests — FR-201…FR-214 and the Phase 2 NFRs
      ([traceability](../specs/07-testing-strategy.md#phase-2-traceability-t214)); every 06-security §5 test case
      for Phase 2 is automated.
- [x] Spec documents updated to match reality — specs carry "T2.xx" notes; status *Implemented for Phases 1–2*;
      [docs/README](../README.md) updated.
- [x] New decisions recorded in DECISIONS.md — ADR-016 (Boot via BOM import) and ADR-017 (entities by id, SQL
      idempotent insert). Smaller design decisions live in the task notes and specs (domain events for real-time
      delivery, `EventPublisher` in the web module, `E_NOT_FOUND`, `SessionMessaging`, `SubscriptionRevoker`,
      per-instance rate limits).
- [x] Next phase's task file refined — [phase-3.md](phase-3.md) gate notes: versions checked, Phase 2 carry-overs.
- [x] Retrospective — below.

## Retrospective

- **Went well**
  - Integration tests against the real thing — PostgreSQL in Testcontainers, a real STOMP client over a real
    WebSocket, the real security chain — found what unit tests could not: Spring swallowing an auth error
    (T2.08), Spring 7.1 dropping messages to a second tab (T2.09), a 500 on concurrent joins (T2.09).
  - Reading the framework's source when behaviour surprised us (Spring messaging, Logback init, stompjs) gave
    exact causes instead of guesses, and small, documented work-arounds.
  - The phase-1 lesson "run the real app early" turned into an automated browser smoke test; its screenshots
    found a layout bug, and it now also kills and restarts the server.
  - ArchUnit as a design check: the cycle rule found three real dependency cycles in seconds.
- **To change**
  - Write the cross-cutting rules (rate limits, log masking, ArchUnit cycles) earlier: added at the end, they
    forced moves of code that had been written on top of the wrong dependencies.
  - Check the Definition of Done at the *start* of the last task, not at the gate (Swagger UI was nearly missed).
  - Some tests wait for "nothing arrives" (1 s quiet periods); `MessagingIT` takes ~20–50 s. Consider shorter,
    event-driven negative checks in Phase 3.
  - Membership changes that must reach clients who are *not yet* subscribed (being added to a private room) need
    the Phase 3 notification queue.
- **Estimate vs actual:** estimated ~20 working days; built in AI-assisted sessions on 2026-11-29/30. As in
  Phase 1, keep the estimates for solo planning and record actuals again for Phase 3.
