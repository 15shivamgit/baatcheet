# Phase 3 — Scale & Polish → `v1.0.0`

**Status:** Ready (refined at the Phase 2 gate, 2026-11-30) · **Milestones:** M8–M9 · **Estimate:** ~16 working days

## Goal

Make the chat feel complete (typing, presence, unread counts) and prove it scales horizontally: multiple instances
behind Nginx sharing Redis and PostgreSQL, observable with metrics, load-tested with Gatling, deployable with one
`docker compose up`.

## Before starting (refinement checklist)

*Phase 2 gate notes (2026-11-30):* versions on Maven Central / Docker Hub — `spring-boot-starter-data-redis`
**4.2.0** (managed by the Boot BOM), images `redis:8.12` and `valkey/valkey:9.2`, Gatling `gatling-maven-plugin`
**4.22.3** with `gatling-charts-highcharts` **3.16.1**, Redis Testcontainers module `com.redis:testcontainers-redis`
**3.0.1**. Carry over from Phase 2:
- per-instance pieces that must become cluster-wide: `RateLimits` (T3.06), `SubscriptionRevoker` (every instance
  revokes for its own sessions), the user registry used by `SessionMessaging`;
- `EventPublisher` is the seam for Redis fan-out (T3.04): only `StompEventPublisher` should change;
- parking-lot P-25 (gap fill margin) becomes more likely with several instances — decide in T3.04;
- behind Nginx, the client IP for rate limits must come from a trusted `X-Forwarded-For` (T3.08);
- keep the browser smoke test (`scripts/ui-smoke.mjs`) green and extend it for typing/presence.

- [ ] Confirm Redis/Valkey image version and Spring Data Redis starter name on start.spring.io. *(Versions above;
      Redis vs Valkey still to decide in T3.04.)*
- [ ] Decide whether Prometheus/Grafana run by default or under a compose profile `observability` (default: profile).
- [ ] Re-read ADR-011 and 02-architecture §6.

## Progress

| Task | Title | Milestone | Status |
|---|---|---|---|
| T3.01 | Typing indicators | M8 | ☐ |
| T3.02 | Presence (single instance) | M8 | ☐ |
| T3.03 | Read markers + unread counts | M8 | ☐ |
| T3.04 | Redis cross-instance fan-out | M8 | ☐ |
| T3.05 | Presence in Redis (multi-instance) | M8 | ☐ |
| T3.06 | Distributed rate limiting | M8 | ☐ |
| T3.07 | Dockerfile + Docker Compose stack | M9 | ☐ |
| T3.08 | Nginx reverse proxy (WebSocket + TLS) | M9 | ☐ |
| T3.09 | Observability: health, metrics, dashboards | M9 | ☐ |
| T3.10 | Gatling load tests + report | M9 | ☐ |
| T3.11 | Resilience: Redis outage, reconnect, graceful drain | M9 | ☐ |
| T3.12 | Edit / delete own messages *(COULD)* | M9 | ☐ |
| T3.13 | Final polish + release `v1.0.0` | M9 | ☐ |

---

## T3.01 — Typing indicators
**Refs:** FR-301, [04-protocol §3.2](../specs/04-protocol.md#32-destinations)
- `@MessageMapping("/rooms/{slug}/typing")` → membership check → publish `typing` event (not persisted).
- Client: send at most every 2 s while typing; hide indicator after 5 s without refresh; send `typing:false` on send.
- **Accept:** STOMP IT verifies delivery to other members only; UI shows "alice is typing…", "alice and bob are typing…".

## T3.02 — Presence (single instance)
**Refs:** FR-302, [02-architecture §6.3](../specs/02-architecture.md#63-presence-fr-302)
- `PresenceService` listening to `SessionConnectedEvent` / `SessionDisconnectEvent`; per-user session counter (a user
  may have several tabs); publish `presence.online/offline`; persist `last_seen_at`.
- Expose `online` / `lastSeenAt` in `UserDto` and `MemberDto`.
- **Accept:** two tabs of the same user → closing one keeps them online.

## T3.03 — Read markers + unread counts
**Refs:** FR-303, [03-data-model §4 (unread query)](../specs/03-data-model.md#key-queries), [05-api §2.5](../specs/05-api.md#25-read-markers-phase-3)
- `PUT /rooms/{slug}/read` and STOMP `/app/rooms/{slug}/read`; marker only moves forward
  (`UPDATE … SET last_read_message_id = GREATEST(COALESCE(last_read_message_id,0), :id)`).
- `unreadCount` in `RoomDto`; `read.updated` to the user's other sessions.
- **Accept:** tests for forward-only marker; UI badge updates live.

## T3.04 — Redis cross-instance fan-out
**Refs:** FR-304, ADR-011, [02-architecture §6.2](../specs/02-architecture.md#62-cross-instance-fan-out-adr-011)
- `RedisEventPublisher` (publish JSON envelope to `baatcheet:events`) and `RedisEventSubscriber`
  (`RedisMessageListenerContainer` → local `SimpMessagingTemplate`); `@ConditionalOnProperty(baatcheet.events.mode=redis)`.
- `instanceId` from env (`HOSTNAME` fallback) set in envelope `origin`.
- **Accept:** `RedisFanoutIT` — two app contexts on random ports, shared Redis + Postgres containers; user on A receives
  message sent via B, room and DM.

## T3.05 — Presence in Redis
**Refs:** FR-302, [03-data-model §5](../specs/03-data-model.md#5-phase-3--redis-keys-and-channels)
- Replace in-memory counters with `presence:conn:*` + `presence:inst:*` keys; heartbeat refresh every 30 s; repair job
  that DECRs users whose instance keys expired (crashed instance).
- **Accept:** IT kills one context → its users go offline within ~90 s.

## T3.06 — Distributed rate limiting
**Refs:** [03-data-model §5](../specs/03-data-model.md#5-phase-3--redis-keys-and-channels), [05-api §3](../specs/05-api.md#3-rate-limits)
- Fixed-window counter in Redis (`INCR` + `EXPIRE` in one Lua script or `MULTI`), used when `events.mode=redis`;
  in-memory bucket otherwise (interface `RateLimiter` in core, two adapters).
- **Accept:** limit holds when a user's messages alternate between two instances.

## T3.07 — Dockerfile + Docker Compose stack
**Refs:** FR-306, [06-security §4](../specs/06-security.md#4-secrets-and-supply-chain)
- Multi-stage `Dockerfile`: build with `eclipse-temurin:25-jdk` + Maven wrapper, run on `eclipse-temurin:25-jre`,
  Spring Boot layered jar (`java -Djarmode=tools …`), non-root user, `HEALTHCHECK`.
- `compose.yaml`: `postgres`, `redis`, `app-1`, `app-2`, `nginx`; profile `observability` adds `prometheus`, `grafana`.
  Env from `.env` (`.env.example` committed).
- **Accept:** clean clone → `docker compose up --build` → app reachable at `https://localhost`.

## T3.08 — Nginx reverse proxy
**Refs:** [02-architecture §6.1](../specs/02-architecture.md#61-deployment-view)
- Round-robin upstream to `app-1`, `app-2`; WebSocket upgrade for `/ws`
  (`proxy_http_version 1.1; proxy_set_header Upgrade $http_upgrade; proxy_set_header Connection "upgrade";`,
  `proxy_read_timeout 3600s`); block `/actuator/prometheus` externally; security headers; TLS with a mkcert dev cert.
- **Accept:** two browsers end up on different instances (check `origin` in events) and chat normally.

## T3.09 — Observability
**Refs:** FR-307, NFR-07
- Actuator liveness/readiness probes; Micrometer + Prometheus registry; custom metrics:
  `baatcheet.sessions.active` (gauge), `baatcheet.messages.sent` (counter, tag `type`),
  `baatcheet.message.publish.latency` (timer), `baatcheet.redis.events.received` (counter).
- Grafana dashboard JSON committed under `ops/grafana/`.
- **Accept:** dashboard shows live sessions and message rate during a load test.

## T3.10 — Gatling load tests + report
**Refs:** FR-308, NFR-02, [07-testing §5 LT-2, LT-3](../specs/07-testing-strategy.md#5-performance-and-load-tests)
- Module `baatcheet-load-tests` (Gatling Java DSL): feeder registers/logs in users via REST, then WebSocket + STOMP
  frames (CONNECT, SUBSCRIBE, SEND) with checks on received messages.
- Run LT-2 and LT-3; write `docs/reports/<date>-phase3-load.md` (hardware, settings, charts, findings).
- **Accept:** report committed; NFR-02 met or gap analysed with follow-up items.

## T3.11 — Resilience
**Refs:** NFR-11, [02-architecture §6.2](../specs/02-architecture.md#62-cross-instance-fan-out-adr-011)
- Redis down: publishing falls back to local delivery + error log + `redis.up` health indicator DOWN for readiness
  (decide: keep READY but degraded — record ADR); auto-reconnect.
- Clients re-fetch `after=<lastId>` on reconnect (already in T2.11 — verify under failure).
- Graceful shutdown: instance stops accepting, sends STOMP `ERROR`/close to clients so they reconnect elsewhere.
- **Accept:** LT-3 passes; manual `docker compose stop redis` / `start redis` test documented.

## T3.12 — Edit / delete own messages *(COULD)*
**Refs:** FR-305, [04-protocol §3.2](../specs/04-protocol.md#32-destinations), [05-api §2.3](../specs/05-api.md#23-messages-history)
- 15-minute window; soft delete; `message.edited` / `message.deleted` events; UI shows "(edited)".

## T3.13 — Final polish + release `v1.0.0`
- README: architecture diagram, features, 1-command quick start, demo GIF, link to load-test report.
- All spec docs status → *Implemented*; CHANGELOG; tag `v1.0.0`; final retrospective.

## Retrospective (fill in at the end of the phase)

- Went well:
- To change:
- Estimate vs actual:
