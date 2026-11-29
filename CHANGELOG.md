# Changelog

All notable changes to this project are documented here.
Format: [Keep a Changelog](https://keepachangelog.com/en/1.1.0/); versioning: [SemVer](https://semver.org/).

## [Unreleased]

### Added
- Spec-driven documentation under `docs/` (specs, ADRs, task lists, guides).
- T1.01: Maven multi-module build (`core`, `protocol`, `tcp-server`, `cli-client`), Maven Wrapper,
  Java 25 enforcement, Spotless formatting, JaCoCo coverage gates, ArchUnit dependency rules.
- T1.02: core domain types (`Nickname`, `RoomName`, `MessageText`, `ChatMessage`), `ErrorCode` +
  `ChatException`, control-character `TextSanitizer`, sealed `ChatEvent` hierarchy.
- T1.03: `CommandParser` for Baatcheet Text Protocol v1, sealed `Command` records, `CommandType`
  (usage/help source), `CommandParseException` with `E_UNKNOWN_COMMAND` / `E_BAD_ARGS`.
- T1.04: sealed `ServerLine` records for all 14 server line types and `ServerLineCodec`
  (exact spec encoding, millisecond UTC timestamps, lenient decoding, CR/LF injection guard).
- T1.05: thread-safe in-memory `ChatService` (`DefaultChatService`): nicknames, rooms, active room,
  messages, actions, private messages, member/room lists, disconnect cleanup and slow-consumer
  handling, with the `SessionSink` port. Concurrency tests for races, ordering and deadlock freedom.
- T1.10: per-session token-bucket rate limiting (`RateLimit`, `TokenBucket`; default 5 msg/s,
  burst 10) shared by messages, actions and private messages → `E_RATE_LIMITED`.
- T1.06–T1.09: working TCP chat server — `TcpChatServer` (global and per-IP limits, graceful
  shutdown), `ClientConnection` (reader/writer virtual threads, bounded queue, slow-consumer
  handling, idle timeout), `BoundedLineReader`, `CommandHandler` for every command, layered
  `ServerConfig`, runnable shaded jar. Unit tests plus 12 socket-level integration tests.
- T1.11: terminal client (`baatcheet-cli-client`): readable, colourised output with sanitized
  network text, auto-ping with hidden replies, `/quit` on end of input, runnable shaded jar.
- T1.12: `ServerStats` (connections, messages, 60-second message rate) and a full `/stats`
  reply; INFO/WARN/DEBUG logging with session and nickname MDC that never contains message
  content; rolling log file `logs/baatcheet-tcp.log`.
- T1.13: ArchUnit rules in every module (boundaries, layering, cycles, logging and terminal
  rules); requirement → test traceability table; Phase 1 security checklist completed.

- T1.14: `StressClient` load generator and `StressSmokeIT`; stress report
  `docs/reports/2026-11-29-phase1-stress.md` (1,000 clients: p99 41.6 ms at 20 k deliveries/s,
  0 lost / 0 reordered up to 13.5 M deliveries, live heap ≤ 49 MB).

### Changed
- CLI entry point is now `dev.baatcheet.cli.Main` (was `CliClient.main`).
- Performance: a broadcast is encoded once and its bytes are shared by all recipients; the
  connection writer drains all waiting lines and flushes once.

### Fixed
- A UTF-8 byte order mark before the first line (sent by Windows PowerShell pipes) no longer
  turns the first command into chat text (client and server).
- Flaky slow-consumer integration test: the flooding client now paces itself.
- `-Dbaatcheet.log.dir=…` no longer stops the server from starting (`baatcheet.log.*` is
  reserved for logging).
- Connection bursts were refused on Windows: the accept loop now only accepts and hands
  sockets to virtual threads; accept backlog raised to 1,024.
