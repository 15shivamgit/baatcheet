# Changelog

All notable changes to this project are documented here.
Format: [Keep a Changelog](https://keepachangelog.com/en/1.1.0/); versioning: [SemVer](https://semver.org/).

## [Unreleased]

Phase 3 (scale and polish) — see [docs/tasks/phase-3.md](docs/tasks/phase-3.md).

### Added
- T3.01: typing indicators — "alice is typing…", "alice and bob are typing…" in rooms and DMs; members
  only; throttled on the server (burst 3, then one per 2 s per user and room); indicators expire after 5 s and
  clear when the message arrives.
- T3.02: presence — green dots and "last seen" for DM partners and room members, live via
  `/topic/presence`; online while any tab is connected; `online` / `lastSeenAt` in user and member DTOs, `peer`
  in DM entries.
- T3.03: read markers and unread counts — badges come from the server (survive reloads, same on every
  device), opening a conversation marks it read, other tabs clear the badge live (`read.updated`); joining a
  room marks its history as read; the marker only moves forward and only to a message of that room.
- T3.04: several instances — with the Spring profile `redis`, every real-time event travels through the Redis
  channel `baatcheet:events` to all instances (rooms, DMs, typing, read markers, presence, revocations), in order.
- T3.05: presence across instances — kept in Redis (atomic Lua scripts, a session set per user), users of a
  crashed instance go offline within 90 s, events carry versions so late ones are ignored.
- T3.06: rate limits shared by all instances in redis mode — a token bucket per key in Redis (GCRA, one Lua
  script); falls back to per-instance limits while Redis is unreachable.

### Fixed
- After a reconnect (or on the first connect) a message sent while the subscriptions were still being registered
  could be missed entirely; the client now waits for subscription receipts before fetching what it missed.

## [0.2.0] - 2026-11-30

**Phase 2 — Spring Boot web chat:** accounts, persistent rooms and history, real-time messaging over
WebSocket/STOMP, direct messages and a browser UI, reusing the Phase 1 core rules. Details per task in
[docs/tasks/phase-2.md](docs/tasks/phase-2.md).

### Added
- **Web app** (`baatcheet-web.jar`, Spring Boot 4.2, Java 25, virtual threads) with PostgreSQL 18; schema
  managed by Flyway; `compose.yaml` and a `dev` profile that starts the database automatically.
- **Accounts:** register and log in (`/api/v1/auth/*`), JWT access tokens (HS256, 60 min), BCrypt passwords,
  identical errors for unknown users and wrong passwords, profile endpoints.
- **Rooms:** create public or private rooms, discover and join public ones, leave, list members; owners add
  and remove members of private rooms; private rooms and DMs are invisible (404) to everyone else.
- **Real-time messaging** over STOMP at `/ws`: the token travels in the `CONNECT` frame; every subscription
  and send is authorized (deny by default); messages are stored **before** they are broadcast (never for a
  rolled-back transaction); the sender gets an ack, and a resend with the same `clientMsgId` never creates a
  duplicate; `member.joined` / `member.left` events; per-sender ordering; a member who leaves or is removed
  stops receiving the room at once.
- **Direct messages:** opened on first use (`PUT /api/v1/dm/{user}` or the first message), delivered to every
  open tab of both people.
- **History:** `GET /api/v1/rooms/{slug}/messages` with `before` / `after` keyset cursors (older pages,
  gap fill after reconnecting), sender names in the same query.
- **Browser UI** at `http://localhost:8080`: sign in / register, rooms, DMs, unread badges, pending → sent →
  failed with Retry, `/me`, infinite scroll, reconnect banner with backoff and automatic gap fill,
  light/dark, usable at 360 px, keyboard and screen-reader friendly. Plain HTML/CSS/JS, no build step.
- **Errors:** RFC 9457 Problem Details with a shared `code` for every REST error (new code `E_NOT_FOUND`),
  `ErrorEvent`s for STOMP; internal details never reach clients.
- **Rate limits:** login 5/min per IP + username, registration 10/hour per IP, chat 5/s (burst 10) per user,
  other REST 60/min per user; `429` with `Retry-After`.
- **Security:** strict Content-Security-Policy and security headers, vendored `@stomp/stompjs` with a
  checked hash, tokens and passwords masked in logs, message content never logged.
- **API docs:** OpenAPI document and Swagger UI in the `dev` profile (`/swagger-ui.html`).
- **Quality:** 577 tests — PostgreSQL and STOMP integration tests on Testcontainers, security and flood
  tests, 9 ArchUnit rules for the web module, web line coverage 96 %; a headless-browser smoke test
  (`scripts/ui-smoke.mjs`) that also kills and restarts the server; CI on Linux and Windows.
- MIT license; GitHub release page for v0.1.0.

### Found and fixed during development
Never released, each with a regression test and described in the task notes:
- With ordered inbound STOMP handling, Spring swallowed the authentication error, so a client with a bad
  token waited forever instead of getting `ERROR` (T2.08).
- Spring 7.1 delivered `/user/...` messages only to a user's first open tab (T2.09; work-around in
  `SessionMessaging`).
- Two simultaneous joins of a room could fail with HTTP 500: a caught unique violation still aborted the
  PostgreSQL transaction (T2.09).
- A member removed from a private room kept receiving it until reconnecting (T2.11).
- The reconnect banner pushed the message box off the screen (T2.11, found by the smoke test's screenshots).
- Three package dependency cycles (T2.14, found by ArchUnit).

### Known limitations
- Single instance: rate limits and real-time delivery are in memory (Redis fan-out comes in Phase 3).
- Plain HTTP/WS in the jar; put a TLS-terminating proxy in front for anything beyond localhost (Phase 3).
- Being added to a private room is not pushed to an open browser (the list refreshes when the tab
  becomes visible); typing indicators, presence and unread counts across devices come in Phase 3.
- With two people sending at the same moment, a client that reconnects in between can miss one message
  in its gap fill (rare; parking-lot P-25).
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
