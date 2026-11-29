# Changelog

All notable changes to this project are documented here.
Format: [Keep a Changelog](https://keepachangelog.com/en/1.1.0/); versioning: [SemVer](https://semver.org/).

## [Unreleased]

Phase 2 (Spring Boot web chat) — see [docs/tasks/phase-2.md](docs/tasks/phase-2.md).

### Added
- MIT license.
- GitHub Actions CI: `./mvnw verify` on Linux and Windows for every push and pull request.
- GitHub release page for v0.1.0 with the runnable jars and SHA-256 checksums.
- T2.01: `baatcheet-web` Spring Boot 4.2 module (BOM import, ADR-016), `compose.yaml` with PostgreSQL 18
  for the `dev` profile, actuator health/liveness/readiness, Testcontainers integration test.
- T2.02: Flyway `V1__init.sql` (users, rooms, room_members, messages), JPA entities that reference
  each other by id (ADR-017), Spring Data repositories with keyset pagination, idempotent message
  insert (`ON CONFLICT … RETURNING`), 13 persistence tests on PostgreSQL 18.
- T2.03: accounts — `POST /api/v1/auth/register`, `POST /api/v1/auth/login` (HS256 JWT, 60 min),
  `GET /api/v1/users/me`, `GET /api/v1/users/{username}`; BCrypt (cost 12), uniform login errors with a
  dummy-hash check, fail-fast JWT secret, RFC 9457 errors with `code`; 26 new tests incl. token attacks.
- T2.04: rooms REST API — create, list (joined/public), get, join/leave, members, owner-managed
  membership, ownership transfer; private rooms hidden (404) from non-members; constant-query room lists.
- T2.05–T2.07: STOMP over WebSocket at `/ws` (heart-beats, 64 KB frames, ordered delivery), JWT
  authentication in the `CONNECT` frame, deny-by-default subscription and send authorization with
  `E_FORBIDDEN` error events; 6 end-to-end STOMP tests.
- T2.08: chat messages over STOMP — `SEND /app/rooms/{slug}/messages` stores the message idempotently,
  broadcasts `message.created` to the room only after the transaction commits, and acks the sender on
  `/user/queue/acks`; `member.joined` / `member.left` events; per-sender ordering; errors carry the
  `clientMsgId`; 9 end-to-end tests.
- T2.09: direct messages — `PUT /api/v1/dm/{username}` (idempotent get-or-create, safe under
  concurrency), `GET /api/v1/dm`, `SEND /app/dm/{username}/messages`; DM events on `/user/queue/dm` to
  every tab of both participants; DMs are invisible to third users; 6 end-to-end tests.
- T2.10: message history — `GET /api/v1/rooms/{slug}/messages` with `before` / `after` keyset cursors
  and `limit` 1–100; sender names joined in one query (constant SQL count per page); exact-boundary
  safe `nextCursor`; members only; 10 tests.
- T2.11: web UI at `http://localhost:8080/` — sign in / register, rooms (create, discover, join, leave,
  members), DMs, real-time chat with pending/failed states and retry, infinite scroll, reconnect with
  backoff and gap fill, light/dark, usable at 360 px, keyboard and screen-reader friendly. Strict CSP and
  security headers; `@stomp/stompjs` 7.5.0 vendored with a checked hash. Browser smoke test
  `scripts/ui-smoke.mjs`.
- T2.12: every REST and STOMP error in the documented format — new shared code `E_NOT_FOUND` for unknown
  endpoints and STOMP destinations; Spring's own errors (405, 415, unreadable body …) and unexpected
  failures (`500 E_INTERNAL`, no internal details) now carry `code`/`type`; STOMP handler failures and
  undecodable frames answered with the right code; the status of every error code is tested.
- T2.13: rate limits from 05-api §3 — login 5/min per IP + username, registration 10/hour per IP, chat
  5/s (burst 10) per user, other REST 60/min per user; `429` with `Retry-After` or an `E_RATE_LIMITED`
  error event; memory-bounded; the core token bucket now supports slow rates.
- T2.14: test suite completed — Phase 2 requirement→test traceability (07-testing §9), 9 ArchUnit rules for
  the web module (no package cycles, SQL only in `persistence`, services never touch STOMP), log masking of
  tokens and passwords with a test on the real output, a concurrent-senders ordering test; builds no longer
  print the Mockito self-attach and Flyway repository warnings.

### Fixed
- A member removed from a room (or leaving it) kept receiving its real-time events until reconnecting;
  the server now ends those subscriptions.
- Two simultaneous joins of the same room could fail with HTTP 500 (unique violation aborted the
  PostgreSQL transaction); memberships are now inserted with `ON CONFLICT DO NOTHING`.
- Messages to a user's `/user/...` queues now reach every open session, not just the first one
  (work-around for a Spring 7.1 issue with ordered inbound handling).

## [0.1.0] - 2026-11-29

First release: **Phase 1 — pure-Java TCP chat server and terminal client.**

### Added
- **TCP chat server** (`baatcheet-tcp-server`): nicknames, rooms with an active room, room messages,
  `/me` actions, private messages, `/who`, `/rooms`, `/help`, `/ping`, `/stats`, `/quit`
  ([Baatcheet Text Protocol v1](docs/specs/04-protocol.md)).
- **Terminal client** (`baatcheet-cli-client`): readable, colour-coded output (`[10:15] #java <bob> hi`),
  automatic keep-alive pings, `/quit` on end of input.
- **Concurrency model:** one reader and one writer virtual thread per connection; bounded per-client queues;
  per-room locks so every member sees the same order; documented lock ordering (no deadlocks).
- **Limits and safety:** 4 KB line limit, idle timeout, global and per-IP connection limits, token-bucket rate
  limiting (5 msg/s, burst 10), slow-consumer disconnects, graceful shutdown, server binds to `localhost` by
  default, control characters stripped on server and client (no terminal escape injection).
- **Operations:** `/stats` with a 60-second message rate; logs with session and nickname context that never
  contain message content; daily-rolling log files (`logs/baatcheet-tcp.log`); layered configuration
  (defaults → `--config` file → `-Dbaatcheet.*` → `--key=value`), unknown settings rejected at startup.
- **Runnable jars** with stable names: `baatcheet-tcp-server.jar`, `baatcheet-cli-client.jar`.
- **Quality:** 404 tests (unit, concurrency, socket-level integration, logging, stress smoke), JaCoCo gates
  (core 99 %, protocol 100 %, tcp-server 89 %, cli-client 88 % line coverage), ArchUnit rules in every module,
  `StressClient` load generator and [stress report](docs/reports/2026-11-29-phase1-stress.md).
- **Documentation:** spec-driven docs under `docs/` — requirements, architecture, data model, protocol,
  security, testing strategy, roadmap, 15 ADRs, task lists, guides.

### Found and fixed during development
These never reached a release, but each one has a regression test and is described in the task notes:
- Lost-join race in empty-room removal (design review, T1.05).
- Byte order mark from Windows PowerShell pipes turned the first command into chat text (manual testing, T1.11).
- `-Dbaatcheet.log.dir` stopped the server from starting (manual testing, T1.12).
- Accept-loop stalls made Windows refuse connection bursts; per-recipient re-encoding of broadcasts
  (stress test, T1.14).

### Known limitations
- Plaintext TCP, no accounts or authentication — for localhost/LAN use (TLS and login come with Phase 2/3).
- Nothing is persisted; all state is lost on restart.
- On the 4-core dev laptop, with the load generator on the same machine, latency targets hold up to about
  20,000 deliveries/s; the 100,000 deliveries/s scenario saturates the CPU (follow-ups P-23, P-24).

[Unreleased]: https://github.com/15shivamgit/baatcheet/compare/v0.1.0...HEAD
[0.1.0]: https://github.com/15shivamgit/baatcheet/releases/tag/v0.1.0
