# Phase 1 — Pure-Java TCP Chat Server → `v0.1.0`

**Status:** Ready · **Milestones:** M1–M4 ([08-roadmap](../specs/08-roadmap.md)) · **Estimate:** ~19 working days

## Goal

A TCP chat server and terminal client built with the JDK only (plus SLF4J/Logback and test libraries): nicknames,
rooms, private messages, robust limits, graceful shutdown, and a stress test proving NFR-01.

## Definition of Done (applies to every task)

- [ ] Code matches the referenced spec sections; if not, the spec was updated **first** (or an ADR added).
- [ ] Unit tests (and integration tests where listed) written and green: `.\mvnw.cmd verify`.
- [ ] No compiler warnings in core/protocol; `spotless:apply` run.
- [ ] Public classes have a one-line Javadoc explaining *why* they exist.
- [ ] Task checkbox ticked here; commit message references the task (`feat(core): T1.05 in-memory chat service`).

## Progress

| Task | Title | Milestone | Status |
|---|---|---|---|
| T1.01 | Bootstrap the multi-module build | M1 | ✅ 2026-11-29 |
| T1.02 | Core domain types, error model, sanitizer | M2 | ✅ 2026-11-29 |
| T1.03 | Protocol: command parser | M2 | ✅ 2026-11-29 |
| T1.04 | Protocol: server-line codec | M2 | ✅ 2026-11-29 |
| T1.05 | Core: in-memory `ChatService` | M2 | ✅ 2026-11-29 |
| T1.10 | Core: token-bucket rate limiter | M2 | ✅ 2026-11-29 |
| T1.06 | TCP server: accept loop, config, limits, shutdown | M3 | ✅ 2026-11-29 |
| T1.07 | Connection reader: bounded lines, idle timeout, cleanup | M3 | ✅ 2026-11-29 |
| T1.08 | Connection writer: outbound queue, slow-consumer policy | M3 | ✅ 2026-11-29 |
| T1.09 | Command handler: wire all commands | M3 | ✅ 2026-11-29 |
| T1.11 | CLI client | M3 | ✅ 2026-11-29 |
| T1.12 | Logging with MDC + `/stats` | M4 | ✅ 2026-11-29 |
| T1.13 | Integration tests + architecture rules | M4 | ✅ 2026-11-29 |
| T1.14 | Stress test & measurements | M4 | ✅ 2026-11-29 |
| T1.15 | Packaging, README, release `v0.1.0` | M4 | ✅ 2026-11-29 |

Recommended order is the table order (T1.10 is done right after T1.05 because the handler needs it).

---

## T1.01 — Bootstrap the multi-module build
**Refs:** ADR-001, ADR-002, ADR-014, [02-architecture §2](../specs/02-architecture.md#2-maven-modules), [guides/setup](../guides/setup.md)

**Steps**
1. Install JDK 25 (see setup guide); `git init`; add `.gitignore` (target/, .idea/, *.iml, .vscode/ except
   settings you want to share, .env, logs/).
2. Create the parent `pom.xml` (`groupId dev.baatcheet`, `artifactId baatcheet-parent`, `version 0.1.0-SNAPSHOT`,
   `packaging pom`) with modules `baatcheet-core`, `baatcheet-protocol`, `baatcheet-tcp-server`, `baatcheet-cli-client`.
3. Parent `<properties>`: `maven.compiler.release=25`, `project.build.sourceEncoding=UTF-8`, library versions.
4. `dependencyManagement`: JUnit BOM, AssertJ, Mockito, ArchUnit, SLF4J, Logback.
5. `pluginManagement`: compiler (`-Xlint:all`, `-Werror` in core/protocol), Surefire, Failsafe, JaCoCo (check rules
   from 07-testing §6), Spotless (google-java-format), Enforcer (`requireJavaVersion [25,)`, `requireMavenVersion`).
6. Add the Maven Wrapper (`mvnw`, `mvnw.cmd`, `.mvn/wrapper/maven-wrapper.properties`, distribution type
   `only-script`, Maven 3.10.2 + `distributionSha256Sum`).
7. Each module: `pom.xml`, `src/main/java/dev/baatcheet/<module>/package-info.java`, one trivial test
   (core/protocol got their ArchUnit dependency rules early instead of a trivial test).
8. Add `CHANGELOG.md` and a short root `README.md` pointing to `docs/`.

**Acceptance**
- [x] `.\mvnw.cmd -v` shows Java 25; `.\mvnw.cmd verify` succeeds from a clean clone.
- [x] Introducing a formatting violation makes `verify` fail.

**Notes (done 2026-11-29):** The overall 70 % coverage gate is currently enforced *per module* (core/protocol 80 %);
a true aggregate report can be added later with `jacoco:report-aggregate` if needed.

**Java concepts:** Maven lifecycle (`compile → test → package → verify`), BOMs, multi-module reactor.

---

## T1.02 — Core domain types, error model, sanitizer
**Refs:** [01-requirements §1](../specs/01-requirements.md#1-shared-validation-rules), [03-data-model §2](../specs/03-data-model.md#2-core-value-types-java-sketches), [04-protocol §1.4](../specs/04-protocol.md#14-error-codes-shared-across-all-phases)

**Steps**
1. `ErrorCode` enum with every code from 04-protocol §1.4 (each with a default message).
2. `ChatException extends RuntimeException` carrying `ErrorCode`.
3. Records with validating compact constructors: `Nickname` (+ `key()`), `RoomName` (+ `parse`, `slug()`),
   `MessageText` (sanitize → trim → 1–2000 code points via `codePointCount`).
4. `TextSanitizer.strip(String)` removing U+0000–U+001F and U+007F–U+009F.
5. `MessageType` enum, `ChatMessage` record, sealed `ChatEvent` hierarchy (03-data-model §2).

**Acceptance**
- [x] Parameterized tests for every boundary (2/3/20/21 chars, reserved names, uppercase room input, emoji, Hindi text,
      ESC sequences, 2000 vs 2001 code points).
- [x] Core coverage ≥ 90 % for these classes. *(Actual: 100 % lines, 100 % branches, 120 tests.)*

**Notes (done 2026-11-29):**
- `ChatMessage` and `PrivateMessage` hold a validated `MessageText` (not a raw `String`), so unsanitized text
  cannot reach an event. `MemberLeft` sanitizes its free-text `reason` itself.
- `MessageText`'s canonical constructor accepts only canonical text; user input goes through `MessageText.of(raw)`.
- Validation messages never echo invalid user input back (except reserved nicknames, which are known-safe).
- Lesson learned: static fields initialise top-to-bottom. `RoomName.GENERAL` must be declared after the `VALID`
  pattern, or class initialisation fails with a `NullPointerException`.

**Java concepts:** records, compact constructors, `enum` with fields, sealed interfaces, `Pattern`, Unicode code
points vs `char`, `Locale.ROOT` for case conversion.

---

## T1.03 — Protocol: command parser
**Refs:** FR-102…FR-119, [04-protocol §1.2, §1.6](../specs/04-protocol.md#12-client--server)

**Steps**
1. Sealed `Command` interface with records: `Nick(String)`, `Join(String)`, `Leave(Optional<String>)`,
   `Say(String)`, `Msg(String to, String text)`, `Me(String)`, `Rooms()`, `Who(Optional<String>)`, `Help()`,
   `Ping()`, `Stats()`, `Quit(Optional<String>)`.
2. `CommandParser.parse(String line)` → `Optional<Command>`, or throws `CommandParseException` with wire code
   `E_UNKNOWN_COMMAND` / `E_BAD_ARGS`. Handles case-insensitive names, `//` escape, extra whitespace,
   rest-of-line arguments.
3. The parser does **not** validate nicknames/rooms (that is core's job) — it only checks shape.

**Acceptance**
- [x] Table-driven tests for every command, every usage error, and `//hello` → `Say("/hello")`.
- [x] Empty/blank line → parser returns `Optional.empty()` (ignored by caller).

**Notes (done 2026-11-29):**
- Spec fix: the parser throws its own `CommandParseException` instead of core's `ChatException`, because
  `baatcheet-protocol` must not depend on `baatcheet-core` (ADR-006, ArchUnit rule). `code()` returns the same
  wire codes, so T1.09 maps it with `ErrorCode.valueOf(e.code())`.
- Command records are nested in the sealed `Command` interface (`Command.Join` …); `permits` is inferred.
- `CommandType` enum holds name, usage and description for every command: the single source for
  `Usage: …` errors and for the `/help` output in T1.09.
- Unknown command names are echoed only if they match `[A-Za-z0-9_-]{1,20}`; otherwise the message is generic
  (no control characters or huge strings reflected back).
- A line starting with whitespace (` /join #x`) is chat text, not a command, matching "a line starting with `/`".
- Result: 68 tests, 100 % line and branch coverage in `baatcheet-protocol`.

**Java concepts:** sealed types + records as algebraic data types, `String.split(regex, limit)`, `Optional`.

---

## T1.04 — Protocol: server-line codec
**Refs:** [04-protocol §1.3](../specs/04-protocol.md#13-server--client)

**Steps**
1. Sealed `ServerLine` with one record per line type (`Welcome`, `Ok`, `Err`, `Msg`, `Action`, `Pm`, `Joined`,
   `Left`, `NickChanged`, `RoomsList`, `WhoList`, `Pong`, `Sys`, `Bye`).
2. `ServerLineCodec.encode(ServerLine) → String` using an exhaustive `switch`.
3. `ServerLineCodec.decode(String) → Optional<ServerLine>` (used by the CLI client and tests; unknown types →
   `Optional.empty()`).
4. Timestamps via `DateTimeFormatter.ISO_INSTANT` with millisecond precision (truncate `Instant` to millis).

**Acceptance**
- [x] Round-trip test: `decode(encode(x)).equals(Optional.of(x))` for a sample of every type, including text with spaces.
- [x] Encoding output matches the examples in 04-protocol §1.5 exactly.

**Notes (done 2026-11-29):**
- `ServerLine` records are nested in the sealed interface; `RoomCount` is a helper record (not a line).
- Every record validates its fields: single-word fields have no whitespace; rest-of-line fields are non-blank and
  contain **no CR/LF**, so no field can forge a second line on the wire. Instants are truncated to millis in the
  constructor, which keeps round trips exact.
- Timestamps use a fixed `uuuu-MM-dd'T'HH:mm:ss.SSS'Z'` formatter in UTC; `ISO_INSTANT` was not used because it
  drops trailing zero fractions (`…:30Z` instead of `…:30.000Z`).
- `decode` is lenient: unknown types **and** malformed lines return `Optional.empty()` (client never crashes).
- A test checks the round-trip samples cover every class in `ServerLine.getPermittedSubclasses()`.
- Result: 66 new tests (134 in the module); 100 % lines, 96/97 branches.

**Java concepts:** pattern matching `switch` with record deconstruction, exhaustiveness checking, `java.time`.

---

## T1.05 — Core: in-memory `ChatService`
**Refs:** FR-102…FR-110, FR-113, FR-115, FR-116, NFR-04, [02-architecture §4.2](../specs/02-architecture.md#42-threading-model-the-heart-of-phase-1), [03-data-model §3](../specs/03-data-model.md#3-phase-1--in-memory-structures)

**Steps**
1. Port `SessionSink` — `boolean deliver(ChatEvent event)` (returns `false` if the session could not accept it) and
   `void close(String reason)`.
2. `Session` (core object): id, `SessionSink`, nickname (nullable until registered), joined rooms, active room,
   rate limiter slot.
3. `Room`: name, member set guarded by its own lock; `broadcast(ChatEvent)` offers to each member's sink under the lock.
4. `ChatService` interface + `DefaultChatService` implementing: `register`, `changeNick`, `join`, `leave`, `say`,
   `action`, `privateMessage`, `listRooms`, `listMembers`, `disconnect(session, reason)`.
5. `#general` is created at startup and never removed; empty rooms are removed with `computeIfPresent`.
6. If `deliver` returns `false` for a member during broadcast → schedule that member's disconnect with reason
   `slow-consumer` (do not disconnect while holding the room lock).

**Acceptance**
- [x] Unit tests with recording fake sinks for every FR listed above.
- [x] Concurrency tests from 07-testing §4 (nickname race → exactly one winner; join/leave storm → invariants hold;
      concurrent senders → identical order at all members).

**Notes (done 2026-11-29):**
- **Spec fix (race):** empty rooms are not removed with `computeIfPresent`; that could lose a concurrent join.
  Rooms are marked *dead* under their lock and joins retry (03-data-model §3).
- **Lock order** session → room; never two session locks; slow consumers disconnected after locks are released.
  An extra test (`slowConsumersDoNotDeadlock`: 40 clients, half of them refusing every event, room messages +
  PMs in parallel) proves there is no deadlock.
- One method `setNickname` covers register and rename (`NickResult.REGISTERED / CHANGED / UNCHANGED`).
  A case-only rename (`alice` → `Alice`) is allowed.
- **FR-103 moved to T1.09:** `setNickname` does not auto-join `#general`, so the handler can send `OK NICK alice`
  *before* `JOINED #general alice`, as in the spec example.
- `/leave` notifies the leaver too; a disconnect does not (its connection is closing).
- `listRooms` takes the session and requires registration (defence in depth).
- Calls on a closed session throw `IllegalStateException` (transport stops reading after close, so this is rare).
- Quit reasons are sanitized and capped at 200 code points; blank becomes `quit`.
- Result: 38 new tests (158 in core), concurrency tests passed 15/15 repeated runs; core coverage
  378/380 lines, 104/108 branches (uncovered: defensive "should never happen" paths and the dead-room retry,
  which only a real race reaches).

**Java concepts:** `ConcurrentHashMap` atomic ops (`putIfAbsent`, `computeIfAbsent`, `computeIfPresent`), locks,
`CopyOnWriteArrayList`, `volatile`, happens-before, avoiding calls to foreign code while holding a lock.

---

## T1.10 — Core: token-bucket rate limiter
**Refs:** [06-security §2.1](../specs/06-security.md#21-resource-limits-all-in-02-architecture-45), FR-106, FR-110

**Steps**
1. `TokenBucket(RateLimit, LongSupplier nanoTime)` with `tryConsume()`; refill computed lazily from elapsed nanos.
2. `ChatService.say/privateMessage/action` call it; empty bucket → `ChatException(E_RATE_LIMITED)`.

**Acceptance**
- [x] Tests with a controllable time source: burst of 10 allowed, 11th rejected, 1 token after 200 ms at 5/s.

**Notes (done 2026-11-29):**
- Time source is a `LongSupplier` of **monotonic nanoseconds** (`System::nanoTime`), not `java.time.Clock`:
  the wall clock can jump backwards on NTP adjustments. Tests pass an `AtomicLong::get` and move time by hand.
- Exact integer maths: one token per `1e9 / perSecond` ns, remainder carried over; idle time while full is not
  banked; a time source going backwards adds nothing.
- `RateLimit(burst, perSecond)` record with `DEFAULT` (10, 5) and `UNLIMITED` (used by concurrency/load tests).
  `DefaultChatService(Clock, RateLimit, LongSupplier)` is the full constructor; the others use the defaults.
- One bucket per session, shared by messages, actions and PMs, checked **after** validation (invalid input does not
  use up the allowance), under the session lock (the bucket itself is not thread-safe).
- Result: 12 new tests (170 in core); `TokenBucket` 100 % lines and branches.

**Java concepts:** `Clock` injection, `System.nanoTime()` vs wall clock, integer vs floating-point arithmetic.

---

## T1.06 — TCP server: accept loop, config, limits, shutdown
**Refs:** FR-101, FR-117, [02-architecture §4.5](../specs/02-architecture.md#45-limits-and-timeouts-defaults-all-configurable), ADR-004

**Steps**
1. `ServerConfig` record loaded from `baatcheet.properties` → external file → system properties → CLI args.
2. `TcpChatServer.start()`: bind `ServerSocket` (`setReuseAddress(true)`), accept loop on a platform thread.
3. Max connections via `Semaphore.tryAcquire()`; per-IP counts in `ConcurrentHashMap<InetAddress, AtomicInteger>`.
   Over limit → write `ERR E_SERVER_FULL …` + `BYE server-full`, close.
4. For each accepted socket: `socket.setTcpNoDelay(true)`, create `ClientConnection`, start it on virtual threads,
   send `WELCOME baatcheet 1`.
5. `stop()` + JVM shutdown hook: close server socket, send `SYS Server is shutting down` + `BYE shutdown` to all,
   wait up to the grace period, force-close.
6. `Main` class: parse args, start server, log `Listening on port 5555`.

**Acceptance**
- [x] Server starts in < 1 s (NFR-09); `ncat localhost 5555` shows `WELCOME`. *(JVM launch to "listening" ≈ 0.95 s
      on the dev laptop, measured with the shaded jar.)*
- [x] Ctrl+C notifies connected clients (manual + `TcpServerIT`). *(`gracefulShutdown` IT.)*

**Notes — T1.06 to T1.09 (done together, 2026-11-29):**
These four tasks were built on one branch because none is runnable without the others.
- Classes: `ServerConfig`, `TcpChatServer` (accept loop on a platform thread, `Semaphore` + per-IP `merge` counts),
  `ClientConnection` (reader + writer virtual threads, bounded queue; implements `SessionSink` and `Responder`),
  `BoundedLineReader`, `EventLines` (core event → `ServerLine`), `CommandHandler`, `Responder`, `Main`.
- Config: durations in **millis** (`idle-timeout-millis`, `shutdown-grace-millis`), default host **localhost**,
  unknown keys fail fast; no classpath properties file (02-architecture §4.5 updated).
- Closing: every path goes through `ChatService.disconnect` → `SessionSink.close` (once) → queue `BYE` → the
  writer stops after `BYE` and closes the socket; a closer thread force-closes after 2 s if the peer stopped
  reading. Slow consumers get their queue cleared, then `ERR E_SLOW_CONSUMER` + `BYE slow-consumer`.
- Shutdown sends `SYS` to everyone first, then ends each session, then waits up to the grace period.
- `/stats` returns `uptime=… sessions=…` (FR-119 basic version; msg/s rate comes with T1.12).
- T1.15 partly pulled forward: the Shade plugin builds a runnable `baatcheet-tcp-server-<version>.jar`.
- Build: JaCoCo now merges unit + integration coverage; `-DskipTests` also skips JaCoCo.
- Result: 27 unit + 12 integration tests (8/8 repeated IT runs green); module line coverage 87 %
  (`Main` untested). Manual smoke test with two raw clients: Hindi + emoji, PM, `/who`, `/rooms`, `/quit` all OK.

**Java concepts:** `ServerSocket`, virtual-thread executors, `Semaphore`, `Runtime.addShutdownHook`, try-with-resources.

---

## T1.07 — Connection reader: bounded lines, idle timeout, cleanup
**Refs:** FR-113, FR-114, [04-protocol §1.1](../specs/04-protocol.md#11-framing), [06-security §2.1](../specs/06-security.md#21-resource-limits-all-in-02-architecture-45)

**Steps**
1. `BoundedLineReader(InputStream, maxBytes)`: reads bytes until `\n`, strips trailing `\r`, decodes UTF-8 with
   `REPLACE`; if the limit is exceeded, discards until the next `\n` and returns a "too long" marker.
2. Reader loop: `socket.setSoTimeout(idleTimeout)`; read line → parse → `CommandHandler.handle` → repeat.
   `SocketTimeoutException` → `ERR E_IDLE_TIMEOUT`, close with reason `idle-timeout`. EOF/`IOException` → reason
   `connection-lost`.
3. `ClientConnection.close(reason)`: idempotent via `AtomicBoolean`; calls `chatService.disconnect`, stops writer,
   closes socket, releases semaphore/IP count. Always called from `finally`.

**Acceptance**
- [x] Unit tests for `BoundedLineReader` (07-testing §3).
- [x] Integration: client sending 10 MB without newline gets `E_LINE_TOO_LONG` and server heap stays flat.
      *(10 MB stream in the unit test, 1 MB line over a real socket in `TcpServerIT.lineTooLong`; the reader never
      buffers more than the limit by construction. A `CR` before `LF` counts towards the limit.)*

**Java concepts:** byte streams vs character streams, `CharsetDecoder`, socket timeouts, idempotent cleanup.

---

## T1.08 — Connection writer: outbound queue, slow-consumer policy
**Refs:** ADR-005, [02-architecture §4.2](../specs/02-architecture.md#42-threading-model-the-heart-of-phase-1)

**Steps**
1. `ClientConnection` implements `SessionSink`: `deliver(event)` encodes to a line and `offer()`s into an
   `ArrayBlockingQueue<String>`; returns the `offer` result.
2. Writer virtual thread: `take()` → write to a `BufferedWriter` (UTF-8); `flush()` only when the queue is empty
   (batching). Stops on a poison-pill line or interruption.
3. Direct responses to the client (`OK`, `ERR`, `WHO` …) also go through the same queue to keep ordering.
4. When `deliver` fails, ChatService triggers disconnect with `slow-consumer` (T1.05 step 6); best-effort
   `ERR E_SLOW_CONSUMER` is written directly before closing.

**Acceptance**
- [x] Integration test: capacity 5, a client that never reads, 1,000 room messages → that client is disconnected,
      other members still receive everything promptly. *(`slowConsumerIsDisconnected`: capacity 8, 4 KB receive
      buffer, ~2 KB messages until `LEFT #general lazy slow-consumer`.)*

**Java concepts:** producer/consumer with `BlockingQueue`, poison pill, buffered I/O, thread interruption.

---

## T1.09 — Command handler: wire all commands
**Refs:** FR-102…FR-115, [04-protocol §1.2](../specs/04-protocol.md#12-client--server)

**Steps**
1. `CommandHandler.handle(Session, Command)` with an exhaustive `switch` over `Command`.
2. Enforce "registered first" (only `Nick`, `Help`, `Ping`, `Quit` allowed before) → `E_NOT_REGISTERED`.
3. Map `ChatException` to `ERR <code> <message>`; any other exception → `ERR E_INTERNAL …` and log with stack trace.
4. Implement `/help` text from the table in 04-protocol §1.2.

**Acceptance**
- [x] Unit tests with a fake `ChatService` for permission rules and error mapping. *(Uses the real
      `DefaultChatService` with a fake client instead — it checks the exact line sequence a client sees.)*
- [x] The example session in 04-protocol §1.5 can be reproduced manually with two clients. *(Also automated:
      `TcpServerIT.specExampleSession`.)*

**Java concepts:** exhaustive pattern matching, exception translation at boundaries.

---

## T1.11 — CLI client
**Refs:** FR-114, FR-118, [06-security §2.3](../specs/06-security.md#23-output-safety-terminal-injection)

**Steps**
1. `CliClient --host=localhost --port=5555 [--nick=alice]`; if `--nick` is given, send `/nick` automatically.
2. Two virtual threads: stdin → socket; socket → `ServerLineCodec.decode` → `Renderer` → stdout.
3. `Renderer`: `[10:15] #java <alice> hello`, PMs in magenta, errors in red, system lines dimmed. Disable colours
   with `--no-color` or when `System.console() == null`.
4. Sanitize received text before printing; send `/ping` every 60 s; on `BYE` or EOF print a message and exit 0.

**Acceptance**
- [ ] Manual: 3 terminals chatting; colours readable in Windows Terminal; `--no-color` works.
      *(Automated: `CliClientTest` runs full sessions against a scripted server; `RendererTest` checks every line
      type plain and coloured; an end-to-end run of both jars with piped input passed. Still to do by a human:
      look at the colours in Windows Terminal with 3 interactive clients.)*

**Notes (done 2026-11-29):**
- Classes: `ClientOptions` (`--host`, `--port`, `--nick`, `--no-color`, `--color`, `--help`), `Renderer`, `CliClient`.
- Three virtual threads: input, receiver, pinger. The main thread waits for `BYE` or EOF. End of keyboard input
  sends `/quit`. `PONG` replies to automatic pings are hidden; a manual `/ping` still shows `* pong`.
- Colours default to on only when `System.console().isTerminal()` (JDK 22+ API); unknown/malformed server lines are
  shown as `? <raw>`; all network text is stripped of control characters before printing.
- The client depends only on `baatcheet-protocol` (no core, no logging framework) and builds a runnable shaded jar.
- **Bug found in manual testing:** Windows PowerShell 5.1 puts a byte order mark (U+FEFF) before piped input, so
  the first `/join` arrived as plain text. Fixed twice: the client strips a leading BOM from typed lines, and the
  server's `BoundedLineReader` drops a BOM at the start of the stream. Both have tests.
- **Flaky test fixed:** `TcpServerIT.slowConsumerIsDisconnected` sometimes disconnected the *flooder* as a slow
  consumer (queue capacity 8 applies to everyone). The flooder now waits for its own echo before sending again.
  10/10 repeated runs green afterwards.
- Result: 33 tests in `baatcheet-cli-client`; module line coverage ≈ 85 % (`main` not unit-tested).

**Java concepts:** `Scanner`/`BufferedReader` on `System.in`, ANSI escape codes, `ScheduledExecutorService`.

---

## T1.12 — Logging with MDC + `/stats`
**Refs:** NFR-07, FR-119

**Steps**
1. `logback.xml` in tcp-server: console pattern with `%X{session} %X{user}`; rolling file appender in `logs/`.
2. Set MDC at the start of each reader loop iteration (virtual threads → MDC is per thread, which is per connection).
3. `ServerStats` with `LongAdder`s (connections, messages) and a 60-slot ring buffer for msg/s; `/stats` command.

**Acceptance**
- [x] Log lines show session id and nickname; no message content at INFO. *(Stricter than asked: `LoggingIT`
      captures every event, DEBUG included, and asserts that room messages, PMs and `/quit` texts never appear.)*

**Notes (done 2026-11-29):**
- `ServerStats`: `LongAdder` totals (connections, rejected, messages), active-connection gauge, and a 60-slot
  ring buffer for the message rate (each slot remembers its second, so stale slots need no cleaner; guarded by a
  small lock → exact counts, tested with 100 threads × 1,000 messages). Monotonic `LongSupplier` time source.
- `/stats` → `uptime=1h02m05s sessions=2 rooms=3 messages=120 msgRate=0.4/s`. Only accepted messages count
  (rejected or rate-limited ones do not).
- Logging: INFO for register/rename/join/leave and a shutdown summary; WARN for slow consumers; DEBUG for the
  command type. `/leave` logs the *validated* room name, never the raw argument (log injection). MDC `user` is
  updated right after `/nick`, so the auto-join line already carries the name. Writer threads set MDC too.
- `logback.xml`: console + rolling file `logs/baatcheet-tcp.log` (daily and 10 MB, 7 days, 100 MB cap),
  directory via `-Dbaatcheet.log.dir`.
- **Bug found in manual testing:** `-Dbaatcheet.log.dir=…` made the server refuse to start, because
  `ServerConfig` treated every `baatcheet.*` system property as a server setting. `baatcheet.log.*` is now
  reserved for logging (test added).
- Result: 6 `ServerStatsTest` + 1 `LoggingIT` + updated `CommandHandlerTest`; 5/5 repeated IT runs green.

---

## T1.13 — Integration tests + architecture rules
**Refs:** [07-testing §3–4](../specs/07-testing-strategy.md), all Phase 1 Gherkin scenarios, NFR-06

**Steps**
1. `TestClient` helper (socket + `expectLine(prefix, Duration)` + `send(line)`).
2. `TcpServerIT`: one test per Gherkin scenario in 01-requirements §2, plus idle timeout, server full, shutdown.
3. ArchUnit test in each module: core/protocol import no `org.springframework..`, `jakarta..`, `java.net..`
   (core is transport-agnostic).

**Acceptance**
- [x] `.\mvnw.cmd verify` green; coverage gates pass.

**Notes (done 2026-11-29):**
- Steps 1–2 (`TestClient`, `TcpServerIT` with every Gherkin scenario, idle timeout, server full, shutdown) were
  already delivered with T1.06–T1.09; `LoggingIT` came with T1.12.
- Architecture rules now exist in **all four modules** (20 rules, listed in 07-testing §8): module boundaries,
  core layering (`domain/error/event/ratelimit` ↛ `service/port`), no package cycles, SLF4J-only logging in the
  server, protocol-only client, "only `Main` touches the terminal", no `java.util.logging`, no generic exceptions.
  Two rules were broken on purpose to prove they fail with the exact class and line.
- Refactor for the terminal rule: the CLI entry point moved from `CliClient.main` to a new `cli.Main`
  (`CliClient` is now package-private and fully injectable); the shaded jar's main class changed accordingly.
- Removed the placeholder `BuildSmokeTest`s (the enforcer already checks the JDK) and the unused Mockito
  dependency of the TCP module.
- Traceability table FR/NFR → tests added (07-testing §9): every Phase 1 FR is covered; NFR-01/03 wait for T1.14.
- Phase 1 security checklist (06-security §2) ticked, with the tests that cover each item.

---

## T1.14 — Stress test & measurements
**Refs:** NFR-01, NFR-03, NFR-04, [07-testing §5 LT-1](../specs/07-testing-strategy.md#5-performance-and-load-tests)

**Steps**
1. `StressClient` (test scope or separate `main`): N clients on virtual threads, R rooms, M msg/s each, embedding
   send time; receivers record latency into an `HdrHistogram`-style array (or simple sorted list).
2. Run with the server at `-Xmx512m`; capture p50/p95/p99, heap (JDK Mission Control or `jcmd <pid> GC.heap_info`).
3. Write `docs/reports/2026-xx-xx-phase1-stress.md` with hardware, settings and results.

**Acceptance**
- [x] Report committed; NFR-01 and NFR-03 met, or gap explained with a follow-up task.
      *([docs/reports/2026-11-29-phase1-stress.md](../reports/2026-11-29-phase1-stress.md): NFR-01 met at 20 k
      deliveries/s (p99 41.6 ms); LT-1's 100 k deliveries/s not met on the shared 4-core laptop → follow-ups
      P-23, P-24; NFR-03 met; NFR-04 0 lost / 0 reordered.)*

**Notes (done 2026-11-29):**
- `StressClient` (test scope, JDK only, runnable with `java -cp target/test-classes`) + `StressSmokeIT` (small
  version in every build). Measures end-to-end latency via embedded `nanoTime`, detects loss and reordering via
  per-sender sequence numbers, counts connect retries and server `ERR` lines.
- **Server fixes found by the stress test:** (1) accept loop only accepts and hands sockets to virtual threads
  (it stalled ~230 ms under load; Windows refuses connections once its 200-entry backlog is full), backlog 1,024;
  (2) each broadcast is encoded once and the UTF-8 bytes are shared by all members' queues; (3) the writer drains
  all waiting lines and flushes once.
- Measured with JFR (`jfr view hot-methods`) before changing the writer — the first guess (encoding) did not
  reduce CPU on its own; the profile pointed at the writer path.
- Rate limiter: under CPU starvation the generator's sends bunch up and the default burst (10) rejects some
  (`E_RATE_LIMITED`), as designed; measurements use `--rate.burst=100` and say so.

**Java concepts:** JVM memory flags, GC basics, `jcmd`, JFR (`-XX:StartFlightRecording`).

---

## T1.15 — Packaging, README, release `v0.1.0`
**Refs:** [08-roadmap §4–5](../specs/08-roadmap.md#4-release-versioning)

**Steps**
1. Maven Shade plugin → `target/baatcheet-tcp-server.jar` and `target/baatcheet-cli-client.jar` (version-free `finalName`) runnable with `java -jar`.
2. Root README: what it is, how to run (2 commands), protocol summary, link to docs, screenshot.
3. `CHANGELOG.md` entry; bump version to `0.1.0`; tag `v0.1.0`; then bump to `0.2.0-SNAPSHOT`.
4. Phase gate checklist (08-roadmap §5) + retrospective below.

**Acceptance**
- [x] From a clean clone: `.\mvnw.cmd package` then `java -jar …server.jar` and `java -jar …client.jar --nick=alice` work.
      *(Verified on a fresh `git clone` of the release commit before tagging: build with all tests, then server and
      client jars chatting.)*

**Notes (done 2026-11-29):** version-free jar names via `finalName`; README rewritten (quick start, example
session, features, quality numbers, architecture); CHANGELOG reorganised for the first release (features, issues
found during development, known limitations); ADR-015; phase gate and retrospective below; tag `v0.1.0`, then
`0.2.0-SNAPSHOT`.

---

## Phase gate (08-roadmap §5) — 2026-11-29

- [x] All MUST requirements of the phase are implemented and have tests — every FR-101…FR-119 has automated tests
      ([traceability](../specs/07-testing-strategy.md#9-phase-1-traceability-requirement--tests-2026-11-29)).
- [x] Spec documents updated to match reality — specs carry "changed in T1.xx" notes; [docs/README](../README.md)
      status set to *Implemented* for Phase 1.
- [x] New decisions recorded in DECISIONS.md — ADR-015 (accept loop only accepts). Smaller design changes are
      recorded in the task notes and specs (dead-room flag, `CommandParseException`, millisecond config keys,
      encode-once broadcasts).
- [x] Next phase's task file refined — [phase-2.md](phase-2.md) gate notes: Spring Boot 4.2.0 is the latest stable.
- [x] Retrospective — below.

## Retrospective

- **Went well**
  - Spec first paid off: design review caught a lost-join race (T1.05) and a module-dependency conflict (T1.03)
    before any code relied on them.
  - Tests at every level — unit, concurrency (races, ordering, deadlock), socket integration, logging, stress —
    with each new kind of test finding something the previous kind missed.
  - Measuring before optimising: JFR showed the writer path after the first guess (encoding) did not help alone.
- **To change**
  - Run the real jars manually and under load *earlier*: the PowerShell byte-order-mark bug, the `baatcheet.log.*`
    startup failure and the Windows accept-backlog issue only appeared outside unit tests.
  - Set performance targets after a quick baseline on the target machine; LT-1 (100 k deliveries/s with a
    co-located generator) was too ambitious for a 4-core laptop.
  - Treat Windows specifics as first-class (shell encodings, backlog cap, paths with spaces in scripts).
  - Add CI (P-22) so every push runs `verify`, now that the repository is on GitHub.
- **Estimate vs actual:** estimated ~19 working days; built in one AI-assisted session on 2026-11-29. The estimates
  assumed solo part-time work; keep them for planning Phase 2 solo, and record actuals again.
