# 07 — Testing Strategy

**Status:** Implemented for Phases 1–2 (v0.2.0); Phase 3 parts Draft · **Last updated:** 2026-11-30

## 1. Principles

- **Tests are written from the spec.** Each acceptance criterion in [01-requirements](01-requirements.md) becomes at
  least one test; test names reference the FR id (e.g. `@DisplayName("FR-102: duplicate nickname is rejected")`).
- **Test-first for pure logic** (parser, codec, validation, rate limiter, ChatService): write the failing test, then
  the code.
- **Real networking in integration tests.** Use real sockets on random ports and real databases in containers — no
  mocking of what we are actually trying to test.
- **Deterministic tests.** Inject `Clock`; never `Thread.sleep()` to wait for a result — use `BlockingQueue.poll(timeout)`,
  `CountDownLatch`, or Awaitility.

## 2. Test pyramid

| Level | Share | Scope | Tools | Runs |
|---|---|---|---|---|
| Unit | ~70 % | One class; no I/O | JUnit Jupiter, AssertJ, Mockito (only for ports) | `./mvnw test` (every build, < 10 s) |
| Integration | ~25 % | Several modules with real I/O: sockets, DB, Redis, STOMP | JUnit, Testcontainers, Spring Boot Test, `WebSocketStompClient` | `./mvnw verify` (Failsafe, `*IT.java`) |
| End-to-end / load | ~5 % | Whole deployed system | Gatling, manual browser checklist | On demand / before a release |
| Architecture | always | Dependency rules | ArchUnit | `./mvnw test` |

Naming: unit tests `*Test.java` (Surefire), integration tests `*IT.java` (Failsafe).

## 3. What to test, per module

### baatcheet-core
- Value types: every valid/invalid example in the validation table, incl. boundaries (2, 3, 20, 21 chars),
  reserved names, Unicode, case-insensitivity. Use `@ParameterizedTest` + `@CsvSource`.
- Sanitizer: strips each control-char range; keeps emoji and non-Latin scripts (e.g. `नमस्ते 👋`).
- `TokenBucket`: refill over time using a fake `Clock`; burst; never exceeds capacity.
- `DefaultChatService` with fake `SessionSink`s that record events:
  - register / duplicate / release on disconnect,
  - join creates room, leave deletes empty room (except `#general`),
  - fan-out reaches all members, including sender,
  - invariants from [03-data-model §3](03-data-model.md#3-phase-1--in-memory-structures) hold after every operation.

### baatcheet-protocol
- `CommandParser`: every command, every error (`E_UNKNOWN_COMMAND`, `E_BAD_ARGS`), case-insensitivity, `//` escape,
  extra spaces, rest-of-line fields.
- `ServerLineCodec`: **round-trip property** — `decode(encode(x)).equals(x)` for every `ServerLine` type.

### baatcheet-tcp-server
- `BoundedLineReader`: LF, CRLF, exactly-at-limit, over-limit then normal line, invalid UTF-8, EOF mid-line.
- Integration (`TcpServerIT`): start server on port `0` (random), connect real `Socket` test clients
  (`TestClient` helper with `expectLine(prefix, timeout)`), and run every Gherkin scenario from 01-requirements.
- Idle timeout with a 1 s configured timeout; slow consumer with queue capacity 5 and a client that never reads.
- Shutdown: clients receive `SYS` + `BYE` and the server stops within the grace period.

### baatcheet-web (Phase 2+)
- *As built (T2.14):* controller behaviour is tested through the **real** security chain and database
  (`@SpringBootTest` + MockMvc + Testcontainers) instead of `@WebMvcTest` slices — slices would have mocked exactly
  the service and security rules the tests are about. `@DataJpaTest` + Testcontainers PostgreSQL covers repositories
  and queries (`PersistenceIT`: pagination, `ON CONFLICT`). Pure logic has unit tests (`ErrorStatusTest`,
  `KeyedRateLimiterTest`, `StaticUiTest`, `AuthServiceTest` with Mockito).
- Security tests: unauthenticated → 401; non-member → 403/404; JWT expired/tampered.
- STOMP integration (`StompIT`): `@SpringBootTest(webEnvironment = RANDOM_PORT)`, two `WebSocketStompClient`s
  logged in as different users; assert message delivery, ack, history consistency, subscription rejection.
- Flyway: migrations apply cleanly on an empty PostgreSQL container (any `*IT` does this automatically).
- Phase 3: `RedisFanoutIT` starts **two application contexts** on different ports sharing one Redis + Postgres
  container; a client on context A receives messages sent via context B.

## 4. Concurrency testing (Phase 1 focus)

Concurrency bugs do not show up in single-threaded tests. Techniques we use:

1. **Many clients on virtual threads:** spawn 200 test clients with `Executors.newVirtualThreadPerTaskExecutor()`,
   all join one room, each sends 50 messages → assert every client received all 10,000 messages and **in the same
   order** (compare the sequences).
2. **Join/leave storms:** 100 threads repeatedly join/leave random rooms for 5 s; afterwards check invariants
   (no empty non-general rooms, member sets consistent).
3. **Nickname races:** 100 threads try to register the same nickname simultaneously → exactly one succeeds.
4. Use `@RepeatedTest(20)` on race-prone tests locally to shake out flakiness; keep 1 repetition in CI.

## 5. Performance and load tests

| ID | Phase | Scenario | Target | Tool |
|---|---|---|---|---|
| LT-1 | 1 | 1,000 TCP clients connect; 10 rooms × 100 members; each client sends 1 msg/s for 2 min | NFR-01 (p99 < 50 ms), NFR-03 (heap ≤ 512 MB) | Custom Java `StressClient` in test scope (T1.14). **Measured 2026-11-29:** NFR-01 met up to 0.2 msg/s per client (p99 41.6 ms); at 1 msg/s the shared 4-core laptop saturates (p99 > 2 s); NFR-03 met. [Report](../reports/2026-11-29-phase1-stress.md) |
| LT-2 | 3 | Ramp to 2,000 STOMP users over 2 min across 2 instances; 50 rooms; aggregate 200 msg/s for 5 min | NFR-02 (p95 < 250 ms, 0 % loss) | Gatling Java DSL (T3.10) |
| LT-3 | 3 | Kill one app instance during LT-2 | Clients reconnect to the other instance within 30 s; no message persisted twice | Gatling + `docker compose kill` |

Latency measurement: the sender embeds `System.currentTimeMillis()` in the message text (test mode); receivers
compute delta (same machine, so clocks match). Record results in `docs/reports/<date>-<scenario>.md` with
hardware details.

## 6. Coverage and quality gates (CI)

| Gate | Threshold | Tool |
|---|---|---|
| Line coverage core + protocol | ≥ 80 % | JaCoCo (`jacoco:check`) |
| Line coverage overall | ≥ 70 % | JaCoCo |
| Architecture rules | 0 violations | ArchUnit |
| Formatting | 0 diffs | Spotless (`spotless:check`) |
| Compiler warnings | treated as errors in core/protocol (`-Xlint:all -Werror`) | maven-compiler-plugin |

Coverage is a floor, not a goal: a test without meaningful assertions does not count.

## 7. Commands

```powershell
.\mvnw.cmd test                       # unit + architecture tests
.\mvnw.cmd verify                     # + integration tests, coverage, formatting check
.\mvnw.cmd -pl baatcheet-core test    # one module
.\mvnw.cmd -Dtest=CommandParserTest test
.\mvnw.cmd -pl baatcheet-load-tests gatling:test   # Phase 3 load test
```

## 8. Architecture rules (ArchUnit, run with `./mvnw test`)

| Module | Rules |
|---|---|
| core | no `java.net`, Spring, Jakarta, Redis, Logback or other Baatcheet modules; `domain`/`error`/`event`/`ratelimit` never depend on `service`/`port`; packages free of cycles; no standard streams, no `java.util.logging`, no generic exceptions |
| protocol | no `java.io`/`java.net`, SLF4J, Logback, frameworks or other Baatcheet modules; `command` package never depends on the parser/codec; same coding rules as core |
| tcp-server | no dependency on `cli`/`web`; SLF4J API only (no Logback classes); only `Main` may use `System.out/err/in`; coding rules |
| cli-client | only the `protocol` module (no core, tcp, web, SLF4J or Logback); only `Main` may use the terminal; coding rules |

The rules were checked to actually fail by introducing a deliberate violation (a `System.out.println` in the TCP
module, a `domain → service` dependency in core) — each was reported with the class and line.

## 9. Phase 1 traceability (requirement → tests), 2026-11-29

| Req | Verified by |
|---|---|
| FR-101 | `DefaultChatServiceTest`, `TcpServerIT` |
| FR-102 | `NicknameTest`, `DefaultChatServiceTest`, `DefaultChatServiceConcurrencyTest` (race), `CommandHandlerTest`, `TcpServerIT` |
| FR-103 | `CommandHandlerTest`, `RoomNameTest` |
| FR-104 / FR-105 | `DefaultChatServiceTest`, `CommandHandlerTest`, `RoomNameTest` |
| FR-106 | `DefaultChatServiceTest`, `MessageTextTest`, `TcpServerIT` |
| FR-107 – FR-109, FR-111, FR-115 | `DefaultChatServiceTest` (+ `CommandHandlerTest` for the wire format) |
| FR-110 | `DefaultChatServiceTest`, `CommandHandlerTest` |
| FR-112 | `CommandTypeTest`, `CommandHandlerTest` |
| FR-113 | `DefaultChatServiceTest`, `CommandHandlerTest`, `TcpServerIT` |
| FR-114 | `CliClientTest` (auto-ping, hidden PONG) |
| FR-116 | `DefaultChatServiceTest`, `TcpServerIT` |
| FR-117 | `TcpServerIT.gracefulShutdown` |
| FR-118 | `CliClientTest`, `RendererTest`, `CliArchitectureTest` |
| FR-119 | `ServerStatsTest`, `CommandHandlerTest` |
| NFR-01 | [Stress report](../reports/2026-11-29-phase1-stress.md): p99 41.6 ms at 20 k deliveries/s ✅; LT-1's 100 k deliveries/s not reached on the dev laptop (follow-ups P-23, P-24) |
| NFR-03 | Stress report: live heap ≤ 49 MB, peak 158 MB with `-Xmx512m` ✅ |
| NFR-04 | `DefaultChatServiceConcurrencyTest`, `TcpServerIT`, `StressSmokeIT`; stress runs with 13.5 M deliveries: 0 lost, 0 reordered |
| NFR-05 | Security checklist [06-security §2](06-security.md#2-phase-1--tcp-server-controls) — all ticked |
| NFR-06 | `*ArchitectureTest` in every module; JaCoCo gates (core 99 %, protocol 100 %, tcp 87 %, cli 85 % lines) |
| NFR-07 | `LoggingIT` |
| NFR-09 | Measured manually: shaded jar ready in ≈ 0.95 s |

Every Phase 1 FR has at least one automated test; test names/`@DisplayName`s carry the FR id, so this table can
be regenerated with a search for `FR-1` in `src/test`.

### Phase 2 traceability (T2.14)

| Requirement | Tests |
|---|---|
| FR-201 – FR-203 | `AuthIT` (register, login, profile, token attacks), `AuthServiceTest`, `JwtPropertiesTest` |
| FR-204 – FR-206, FR-211, FR-214 | `RoomIT` (incl. concurrent joins, constant query count), `PersistenceIT` |
| FR-207 | `MessagingIT`, `StompIT` (subscription and send authorization), `DmIT` |
| FR-208 | `MessagingIT.rollbackPublishesNothing` (persist, then publish), `MessageHistoryIT`, `PersistenceIT` |
| FR-209 | `DmIT` (incl. 16 concurrent opens, two tabs, third user), `MessageHistoryIT.dmHistory` |
| FR-210 | `MessagingIT.resendIsIdempotent`, `PersistenceIT.idempotentInsert` |
| FR-212 | `MessagingIT.membershipEvents`, `MessagingIT.formerMembersStopReceiving` |
| FR-213 | `WebUiIT`, `StaticUiTest`, browser smoke test `scripts/ui-smoke.mjs` (14 steps) |
| NFR-04 (P2) | `MessagingIT.perSenderOrder`, `MessagingIT.concurrentSendersInOneRoom` |
| NFR-05 (P2) | [06-security §3](06-security.md#3-phase-2--web-application-controls); `ErrorHandlingIT`, `RateLimitIT`, `LogMaskingIT`, `WebUiIT` |
| NFR-06 (P2) | `WebArchitectureTest` (9 rules incl. no package cycles, SQL only in `persistence`); JaCoCo gate 70 % for `baatcheet-web`, measured 96.3 % lines (2026-11-29) |
| NFR-07 (P2) | `LogMaskingIT` (production logging config at INFO, masking of tokens and passwords) |
| NFR-10 | Browser smoke test: 360 px layout, keyboard-reachable drawer, `aria-live` log; manual checklist §10 |
| FR-301 (P3) | `TypingIT` (members only, throttle, DMs, errors); smoke test step "typing" (expiry ~5 s, texts) |
| FR-304 (P3) | `RedisFanoutIT`: two application contexts sharing PostgreSQL and Redis containers |
| FR-303 (P3) | `ReadMarkerIT` (forward only, own messages, join, invalid ids, `read.updated`, DMs); smoke test step "read markers" |
| 05-api §3 (P3, several instances) | `RedisFanoutIT.rateLimitHoldsAcrossInstances`, `RedisRateLimiterIT` |
| FR-302 (P3, several instances) | `RedisFanoutIT.presenceCrossesInstances`, `.crashedInstanceIsRepaired`, `PresenceServiceTest.versions` |
| FR-302 (P3, single instance) | `PresenceIT` (two tabs, dropped socket, DTOs), `PresenceServiceTest` (incl. 200 concurrent tabs); smoke test step "presence" |

## 10. Manual test checklist (before each release)

- [ ] Two CLI clients + one `ncat` client chat in 2 rooms; PMs work; `/quit` cleanup visible. *(v0.1.0)*
- [x] Two browsers (one private window) register, chat, DM, reload page → history intact. *(v0.2.0)*
- [x] Kill the server while browsers are open → UI shows "reconnecting…" and recovers. *(v0.2.0)*

The two v0.2.0 items are automated by [`scripts/ui-smoke.mjs`](../../scripts/ui-smoke.mjs) (Node 22+, a local
Chrome or Edge, PostgreSQL): two users in two tabs of a headless browser, driven through the DevTools protocol;
it also checks infinite scroll, the chat rate limit in the UI (15 messages at once → 5 refused with Retry), a
message sent while offline (failed → Retry), the 360 px layout, and that there are no console errors or CSP
violations. Last run: 2026-11-29 (T2.13), Edge on Windows, 14/14 steps.

```powershell
.\mvnw.cmd package -DskipTests        # the script starts baatcheet-web/target/baatcheet-web.jar itself
docker compose up -d --wait postgres
$env:DB_URL = "jdbc:postgresql://127.0.0.1:$((docker compose port postgres 5432).Split(':')[-1])/baatcheet"
$env:BROWSER = "${env:ProgramFiles(x86)}\Microsoft\Edge\Application\msedge.exe"
node scripts/ui-smoke.mjs
```
- [ ] Two browsers on different instances (check `origin` in envelope) chat in real time; typing + presence work. *(v1.0.0)*
