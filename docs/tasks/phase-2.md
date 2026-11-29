# Phase 2 — Spring Boot Web Chat → `v0.2.0`

**Status:** Planned (refine at the Phase 1 gate) · **Milestones:** M5–M7 · **Estimate:** ~20 working days

## Goal

A secure browser-based chat: accounts with JWT auth, persistent rooms and history in PostgreSQL, real-time delivery
over WebSocket/STOMP, direct messages, and a clean plain-JS UI, reusing `baatcheet-core` rules.

## Before starting (refinement checklist)

*Phase 1 gate notes (2026-11-29):* latest stable Spring Boot on Maven Central is **4.2.0** (4.1.3 is the newest
4.1.x) — use 4.2.x unless start.spring.io says otherwise. Carry over from Phase 1: the `ChatService` port design,
`ErrorCode` set, `TextSanitizer`, `RateLimit`/`TokenBucket`, encode-once-per-broadcast, and the habit of running the
real app manually and under load early (several Phase 1 bugs only showed up that way).

- [ ] Generate a reference project on [start.spring.io](https://start.spring.io) (Maven, Java 25, latest Spring Boot
      4.x) with: Spring Web MVC, WebSocket, Spring Security, OAuth2 Resource Server, Spring Data JPA, PostgreSQL
      Driver, Flyway, Validation, Actuator, Testcontainers. Copy the **exact starter names and versions** into
      `baatcheet-web/pom.xml` (Spring Boot 4 split several starters into smaller modules — trust the generator).
- [ ] Note: Spring Boot 4 uses Jackson 3 (`tools.jackson.*` packages). Check imports in examples you copy.
- [ ] Re-read 04-protocol §3, 05-api, 06-security §3; record any changes as ADRs.

## Definition of Done

Same as Phase 1, plus: every endpoint appears in Swagger UI (dev profile) and every security-relevant behaviour
has a test from [06-security §5](../specs/06-security.md#5-security-test-cases-minimum).

## Progress

| Task | Title | Milestone | Status |
|---|---|---|---|
| T2.01 | `baatcheet-web` module + Postgres via Docker Compose | M5 | ☐ |
| T2.02 | Flyway schema, JPA entities, repositories | M5 | ☐ |
| T2.03 | Auth: register, login, JWT, security filter chain | M5 | ☐ |
| T2.04 | Rooms REST API | M5 | ☐ |
| T2.05 | WebSocket + STOMP configuration | M6 | ☐ |
| T2.06 | STOMP CONNECT authentication | M6 | ☐ |
| T2.07 | Subscription / destination authorization | M6 | ☐ |
| T2.08 | Messaging: persist-then-publish, acks, system events | M6 | ☐ |
| T2.09 | Direct messages | M6 | ☐ |
| T2.10 | Message history API (keyset pagination) | M6 | ☐ |
| T2.11 | Web UI | M6 | ☐ |
| T2.12 | Error handling (Problem Details + STOMP errors) | M7 | ☐ |
| T2.13 | Rate limiting | M7 | ☐ |
| T2.14 | Full test suite (STOMP IT, security, ArchUnit) | M7 | ☐ |
| T2.15 | Docs update + release `v0.2.0` | M7 | ☐ |

---

## T2.01 — `baatcheet-web` module + Postgres via Docker Compose
**Refs:** ADR-009, [02-architecture §5](../specs/02-architecture.md#5-phase-2--spring-boot-web-chat)
- Add module (parent = our parent POM importing the Spring Boot BOM via `dependencyManagement`, or Spring Boot parent
  in this module only — record the choice as an ADR).
- `compose.yaml` at repo root with `postgres:18` (volume, healthcheck). Use Spring Boot Docker Compose support for dev.
- `application.yml` + profiles `dev`, `test`, `prod`; `spring.threads.virtual.enabled=true`; `open-in-view=false`.
- **Accept:** `.\mvnw.cmd -pl baatcheet-web spring-boot:run` starts and connects to Postgres; `/actuator/health` = UP.

## T2.02 — Flyway schema, JPA entities, repositories
**Refs:** [03-data-model §4](../specs/03-data-model.md#4-phase-2--postgresql-schema)
- `V1__init.sql` exactly as specified; entities `UserEntity`, `RoomEntity`, `RoomMemberEntity` (`@EmbeddedId`),
  `MessageEntity`; Spring Data repositories; keyset history query; idempotent insert.
- **Accept:** `@DataJpaTest` + Testcontainers tests for pagination boundaries, unique constraints, `ON CONFLICT`.

## T2.03 — Auth: register, login, JWT, security filter chain
**Refs:** FR-201…FR-203, ADR-008, [05-api §2.1](../specs/05-api.md#21-auth), [06-security §3.1–3.2](../specs/06-security.md#31-passwords)
- `SecurityFilterChain`: stateless, CSRF off for `/api/**`, permit register/login/health, everything else authenticated.
- `JwtService` (issue with `NimbusJwtEncoder`, validate via resource-server `JwtDecoder`), secret from env, fail fast.
- Register uses core `Nickname` validation; BCrypt via `DelegatingPasswordEncoder`; uniform login errors; dummy hash.
- **Accept:** tests for 201/409/400 register, 200/401 login, 401 on protected endpoint without/with tampered token.

## T2.04 — Rooms REST API
**Refs:** FR-204, FR-205, FR-206, FR-211, FR-214, [05-api §2.2](../specs/05-api.md#22-rooms)
- `RoomService` (transactional) + `RoomController`; DTO records; membership/ownership checks in the service.
- **Accept:** `@WebMvcTest` + service tests; private room hidden from non-members.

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

## T2.08 — Messaging: persist-then-publish, acks, system events
**Refs:** FR-207, FR-208, FR-210, FR-212, ADR-006, [02-architecture §5.2](../specs/02-architecture.md#52-message-flow-persist-then-publish)
- `ChatStompController` `@MessageMapping("/rooms/{slug}/messages")` → `MessageService.send` (validate with core types,
  membership, insert idempotently) → `EventPublisher.publish(envelope)` → ack to `/user/queue/acks`.
- `StompEventPublisher` implements the core `EventPublisher` port using `SimpMessagingTemplate`.
- Publish **after commit** (`@TransactionalEventListener(phase = AFTER_COMMIT)`) so no one sees a message that was
  rolled back. Join/leave from T2.04 also publish `member.*` events.
- **Accept:** STOMP IT: two users, message delivered to both, ack received, duplicate `clientMsgId` → single row, same ack.

## T2.09 — Direct messages
**Refs:** FR-209, ADR-010, [05-api §2.4](../specs/05-api.md#24-direct-messages)
- `PUT /api/v1/dm/{username}` get-or-create; `@MessageMapping("/dm/{username}/messages")`; deliver with
  `convertAndSendToUser(username, "/queue/dm", envelope)` to both participants.
- **Accept:** third user cannot read DM history (404) nor receive DM events.

## T2.10 — Message history API
**Refs:** FR-208, [05-api §2.3](../specs/05-api.md#23-messages-history)
- `before`/`after` cursors, `limit` 1–100; DTO projection query (no N+1); membership check.
- **Accept:** tests for empty room, exact page boundary, `nextCursor = null` on last page, `after` gap fill.

## T2.11 — Web UI
**Refs:** FR-213, NFR-10, [04-protocol §3.4](../specs/04-protocol.md#34-client-behaviour-rules), ADR-012
- Files in `static/`: `index.html` (login/register), `app.html` (chat), `css/app.css`, `js/api.js`, `js/realtime.js`,
  `js/ui.js`, `vendor/stomp.umd.min.js` (pinned version, note it in `vendor/README.md`).
- Layout: sidebar (joined rooms, DMs, "discover rooms"), main chat pane, composer; pending → acked message states;
  infinite scroll up; reconnect banner with backoff; `textContent` only; `aria-live` on the message list.
- **Accept:** manual checklist in 07-testing §8 (v0.2.0 items) + NFR-10 checks.

## T2.12 — Error handling
**Refs:** [05-api §1](../specs/05-api.md#1-conventions), [04-protocol §3.3](../specs/04-protocol.md#33-payloads-json)
- `@RestControllerAdvice` mapping `ChatException` → `ProblemDetail` with `code`; validation errors → 400 with `errors[]`.
- `@MessageExceptionHandler` + `@SendToUser("/queue/errors")` for STOMP.
- **Accept:** each error code has at least one test asserting status + `code`.

## T2.13 — Rate limiting
**Refs:** [05-api §3](../specs/05-api.md#3-rate-limits)
- Reuse core `TokenBucket` per user (in-memory map with expiry, e.g. Caffeine or a scheduled cleanup) for STOMP sends;
  login/register limits per IP+username.
- **Accept:** flood tests from 06-security §5.

## T2.14 — Full test suite
**Refs:** [07-testing §3](../specs/07-testing-strategy.md#baatcheet-web-phase-2)
- `StompIT` end-to-end, security tests, ArchUnit rule "controllers don't use repositories", coverage gates.

## T2.15 — Docs update + release `v0.2.0`
- Update specs status → *Implemented* for Phase 2 items; README "Run the web app" section; CHANGELOG; tag; phase gate;
  retrospective.

## Retrospective (fill in at the end of the phase)

- Went well:
- To change:
- Estimate vs actual:
