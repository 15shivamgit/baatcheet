# Phase 3 — Scale & Polish → `v1.0.0`

**Status:** In progress (started 2026-11-30; refined at the Phase 2 gate) · **Milestones:** M8–M9 · **Estimate:** ~16 working days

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
| T3.01 | Typing indicators | M8 | ✅ 2026-11-30 |
| T3.02 | Presence (single instance) | M8 | ✅ 2026-11-30 |
| T3.03 | Read markers + unread counts | M8 | ✅ 2026-11-30 |
| T3.04 | Redis cross-instance fan-out | M8 | ✅ 2026-11-30 |
| T3.05 | Presence in Redis (multi-instance) | M8 | ✅ 2026-11-30 |
| T3.06 | Distributed rate limiting | M8 | ✅ 2026-11-30 |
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
  ✅ *(`TypingIT` (5); browser smoke test step "typing"; texts for 1–4 people checked in the browser.)*

**Notes (2026-11-30):**
- `TypingService` (in `message`): membership check via `RoomService.memberRoom`, server-side throttle
  (`RateLimits.tryTyping`: burst 3, then one per 2 s per user and room, `baatcheet.rate-limits.typing-*`), then a
  `TypingChanged` domain event; `RealtimeDispatcher` sends the `typing` envelope to
  `/topic/rooms/{slug}/typing` via the new `EventPublisher.toRoomTyping` (the Phase 3 Redis seam stays the
  same). Nothing is stored.
- **"Other members only":** the simple broker cannot exclude the sender from a topic, so the sender's own
  subscription gets its event too; the event names the user and the UI ignores its own. Non-members can neither
  subscribe (`SubscriptionGuard`, unchanged) nor send. Per-recipient sends would cost one message per member.
- Works for DMs as well: both participants pass the topic's membership check.
- UI: `typing.js` (pure text function + the 5 s / 2 s constants, imported by the smoke test in the browser);
  `realtime.js` subscribes every conversation's typing topic (message topics only for rooms); `ui.js` sends
  "typing" at most every 2 s while the box has text, "stopped" on send, on emptying the box and on switching
  conversation; an incoming message clears its sender's indicator. The indicator is `aria-hidden` — announcing
  every change would be noise for screen readers.
- Smoke test: the server sometimes needed ~30 s to start on the loaded laptop → startup wait 60 → 120 s. One run
  failed at the "retry after restart" step (alice did not get bob's retried message within 15 s); the next three
  runs passed. Not reproduced, so no fix guessed: the script now dumps both pages' state on that failure.
  Suspected cause recorded as parking-lot P-26 (gap fill can run before the server has registered the new
  subscriptions after a reconnect).

## T3.02 — Presence (single instance)
**Refs:** FR-302, [02-architecture §6.3](../specs/02-architecture.md#63-presence-fr-302)
- `PresenceService` listening to `SessionConnectedEvent` / `SessionDisconnectEvent`; per-user session counter (a user
  may have several tabs); publish `presence.online/offline`; persist `last_seen_at`.
- Expose `online` / `lastSeenAt` in `UserDto` and `MemberDto`.
- **Accept:** two tabs of the same user → closing one keeps them online.
  ✅ *(`PresenceIT` (3) with real STOMP sessions, `PresenceServiceTest` (5); browser smoke test step "presence"
  opens and closes a second tab of alice.)*

**Notes (2026-11-30):**
- `presence.PresenceService` (rules, no STOMP types) + `realtime.PresenceTracker` (listens to Spring's session
  events; `presence` joined the ArchUnit "services never touch STOMP" list). Sessions per user are a set, so a
  repeated disconnect is harmless. Events go to `/topic/presence` (any signed-in user, as 04-protocol says);
  `RealtimeEvent.room` may now be `null` for such global events.
- **Two races found by the tests and fixed:**
  - `PresenceIT`: the offline event went out before `last_seen_at` was written, so a client reacting to it read
    `lastSeenAt: null`. Now: remove the last session → write `last_seen_at` → publish.
  - `PresenceServiceTest` (200 tabs connecting and closing at once): publishing after the write allowed two
    "offline" in a row, the older one last. Each offline transition now has a generation number; only the newest
    publishes, and only if the user is still offline. A quick reconnect may repeat "online" — harmless.
- API: `UserDto` and `MemberDto` gained `online` / `lastSeenAt`; `RoomDto` gained `peer` for DMs (the client
  needs the other person's username to show presence). Login/register responses say `online: false`.
- UI: green/grey dot in the DM list and members panel (with a text label for screen readers), "online" /
  "last seen today at 10:15" in the DM header and member list; state from the DTOs, kept current by
  `presence.*` events and re-read after every reconnect.
- Smoke test: one run failed because the restarted server did not answer within 120 s on the loaded laptop; the
  rerun passed. The script now writes the server's output to a log file and prints its tail when that happens.

## T3.03 — Read markers + unread counts
**Refs:** FR-303, [03-data-model §4 (unread query)](../specs/03-data-model.md#key-queries), [05-api §2.5](../specs/05-api.md#25-read-markers-phase-3)
- `PUT /rooms/{slug}/read` and STOMP `/app/rooms/{slug}/read`; marker only moves forward
  (`UPDATE … SET last_read_message_id = GREATEST(COALESCE(last_read_message_id,0), :id)`).
- `unreadCount` in `RoomDto`; `read.updated` to the user's other sessions.
- **Accept:** tests for forward-only marker; UI badge updates live.
  ✅ *(`ReadMarkerIT` (5); smoke test step "read markers": badge survives a reload, reading clears it for good.)*

**Notes (2026-11-30):**
- `RoomWriter.markRead`: one `UPDATE … GREATEST(…) … RETURNING` that also requires the id to be **a message of
  that room** (`EXISTS`): otherwise a client could park its marker at 999999999 and never see an unread count
  again. Unknown id → `400 E_BAD_ARGS`. `read.updated` goes out when the marker reaches the given id.
- **Joining marks existing history as read** (`addMember` sets the marker to the room's newest message), so
  joining `general` does not show its whole history as unread. Room creators and new DMs start at 0 anyway.
- Unread counts: the 03-data-model query as JPQL (`RoomMemberRepository.countUnread`), one query for any number
  of rooms; room lists now cost 4 statements (`RoomIT` updated, still constant).
- `read.updated` → `/user/queue/notifications` of all the user's sessions (`EventPublisher.toNotifications`;
  the sending tab simply ignores it). STOMP read updates are throttled per user (burst 10, then 1/s, dropped
  silently); REST ones count against the REST limit.
- UI: unread badges now come from the server on every list refresh (reload, reconnect, other device); live
  messages still increment them. The open conversation is marked read about a second after its newest message
  is seen — only while the tab is visible and scrolled to the bottom.
- **Double counting found by the smoke test:** a new DM refreshed the list (server count already 1) and then
  the live message added 1 more; gap fill after a reconnect would do the same. Both now trust the server count.
  The smoke test also showed that a background tab never marks anything read — correct behaviour; the test
  brings the tab to the front first.

## T3.04 — Redis cross-instance fan-out
**Refs:** FR-304, ADR-011, [02-architecture §6.2](../specs/02-architecture.md#62-cross-instance-fan-out-adr-011)
- `RedisEventPublisher` (publish JSON envelope to `baatcheet:events`) and `RedisEventSubscriber`
  (`RedisMessageListenerContainer` → local `SimpMessagingTemplate`); `@ConditionalOnProperty(baatcheet.events.mode=redis)`.
- `instanceId` from env (`HOSTNAME` fallback) set in envelope `origin`.
- **Accept:** `RedisFanoutIT` — two app contexts on random ports, shared Redis + Postgres containers; user on A receives
  message sent via B, room and DM.
  ✅ *(`RedisFanoutIT` (5): room, DM, typing + read marker, removal on A revokes on B, 20 messages in order.)*

**Notes (2026-11-30):**
- `RedisEventPublisher` (`@Primary`, only when `baatcheet.events.mode=redis`) publishes a `FanoutMessage`
  `{kind, target, event}` to `baatcheet:events`; `RedisEventSubscriber` hands each one to the local
  `StompEventPublisher` on **every** instance, the sender's included — one path, the same order everywhere.
  Services and `RealtimeDispatcher` did not change except for one new port method.
- The envelope alone was not enough: events go to different places (room topic, a user's queues, presence), and
  one message is not an event: `revokeRoomSubscriptions` — without it a member removed through A kept the room on B.
  It travels right after `member.left` on the same channel.
- **Order:** `RedisMessageListenerContainer` would start a task per message; a single-threaded executor keeps
  channel order (`orderSurvivesTheChannel`: 20 messages through B, in order on A).
- Profile `redis` switches the mode and the Redis health check on; in the default local mode the Redis client is
  on the classpath but never connects. Locally: `docker run -d -p 6379:6379 redis:8.12` and
  `-Dspring-boot.run.profiles=dev,redis` (compose gets Redis in T3.07).
- The test starts the second context with `SpringApplicationBuilder`; its settings must be command-line
  arguments — builder "properties" are defaults and lost against `application.yml` (`server.port: 8080`).
- Still per instance (next tasks): presence (T3.05) and rate limits (T3.06) — both done since.

## T3.05 — Presence in Redis
**Refs:** FR-302, [03-data-model §5](../specs/03-data-model.md#5-phase-3--redis-keys-and-channels)
- Replace in-memory counters with `presence:conn:*` + `presence:inst:*` keys; heartbeat refresh every 30 s; repair job
  that DECRs users whose instance keys expired (crashed instance).
- **Accept:** IT kills one context → its users go offline within ~90 s.

  ✅ *(`RedisFanoutIT` presence tests: online on A seen by B, one tab per instance, crashed instance repaired;
  `PresenceServiceTest` incl. versions and 200 concurrent tabs.)*

**Notes (2026-11-30):**
- `PresenceStore` port: `LocalPresenceStore` (local mode, the T3.02 logic) and `RedisPresenceStore` (redis
  mode). Keys in 03-data-model §5. A **set** per user instead of the planned INCR/DECR counter (a repeated
  disconnect must not count twice — T3.02's lesson); the add/remove + "first/last session" decision is one Lua
  script, so two instances can never both decide.
- **Versions:** every transition bumps `presence:version:{userId}`; the event is published only if that version is
  still current, and carries it. Across instances events can still arrive out of order; the UI ignores a version
  lower than the newest seen. `PresenceServiceTest` now checks what a client ends up with: the newest event says
  offline.
- **Crashed instances:** heartbeat key per instance (TTL 90 s, refresh 30 s, `baatcheet.presence.*`); on each
  heartbeat every instance removes the sessions of instances without one and publishes their users' offline
  events (`crashedInstanceIsRepaired` writes such orphaned keys and waits for the repair). *Deviation from the
  accept line:* the test does not kill a context — closing one in the same JVM is a graceful shutdown that sends
  every disconnect, not a crash; writing the keys a crashed instance leaves behind tests the repair exactly. The
  real "kill an instance" check belongs to the Docker stack (T3.07/T3.11).
- Member and DM lists ask the store once per list (`onlineAmong`, a Redis pipeline), not once per row.
- Presence is best effort: if Redis is down, the failure is logged and the connection works on.
- **P-26 done — the flaky smoke step explained and fixed.** The state dump added in T3.01 showed it: after the
  restart bob's retried message was stored, but alice had it neither live nor from her gap fill. Her
  subscriptions had not been registered yet when it was broadcast, and her gap fill had already run. Now the
  client subscribes with `receipt` headers, `SubscriptionReceipts` answers each one once the broker (or the
  user-destination handler) has registered it, and the gap fill runs only after all receipts (5 s fallback) — also
  on the first connect, which had the same window. `StompIT.subscriptionReceipts` checks receipts for a room topic
  and a user queue, and none for a refused subscription.
- Two test races fixed on the way: the crash test listened only after writing the orphaned keys, and registered
  the crashed instance before its sessions (a repair in between dropped it).
## T3.06 — Distributed rate limiting
**Refs:** [03-data-model §5](../specs/03-data-model.md#5-phase-3--redis-keys-and-channels), [05-api §3](../specs/05-api.md#3-rate-limits)
- Fixed-window counter in Redis (`INCR` + `EXPIRE` in one Lua script or `MULTI`), used when `events.mode=redis`;
  in-memory bucket otherwise (interface `RateLimiter` in core, two adapters).
- **Accept:** limit holds when a user's messages alternate between two instances.
  ✅ *(`RedisFanoutIT.rateLimitHoldsAcrossInstances`: 30 messages alternating A/B with a burst of 25 — each
  instance alone would let all 15 of its own through; `RedisRateLimiterIT`: two limiter objects on one Redis.)*

**Notes (2026-11-30):**
- `RateLimiter` interface in core; `RateLimits` gets its limiters from a `RateLimiterFactory`:
  `LocalRateLimiters` (the T2.13 in-memory `KeyedRateLimiter`) or `RedisRateLimiters` (redis mode). All six
  limits (login, register, chat, REST, typing, read) are shared, not only chat.
- **Deviation:** not a fixed-window counter but a token bucket stored as GCRA — one value per key (the
  "theoretical arrival time"), one Lua script, Redis's own clock (`TIME`). A fixed window cannot express "burst 10,
  then 5/s" and lets twice the limit through around a window boundary; GCRA costs the same and both modes now
  behave alike. Key `ratelimit:{limit}:{key}`, expiring when the bucket is full again (03-data-model §5).
- Keys longer than 100 characters are hashed (the login key contains whatever username was typed).
- Redis unreachable → that instance's in-memory limiter decides (warning at most once a minute): limits per
  instance for the moment, but never none, and logins keep working.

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
