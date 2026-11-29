# Baatcheet

[![CI](https://github.com/15shivamgit/baatcheet/actions/workflows/ci.yml/badge.svg)](https://github.com/15shivamgit/baatcheet/actions/workflows/ci.yml)
[![Release](https://img.shields.io/github/v/release/15shivamgit/baatcheet)](https://github.com/15shivamgit/baatcheet/releases)
[![License: MIT](https://img.shields.io/badge/license-MIT-blue.svg)](LICENSE)

**A real-time chat server in Java 25, built in three phases — from a raw socket to a horizontally scalable system.**

*Baatcheet* (बातचीत) is Hindi for *conversation*.

| Phase | What | Status |
|---|---|---|
| **1** | Pure-Java TCP chat server + terminal client (virtual threads, rooms, private messages) | ✅ **v0.1.0** |
| **2** | Web chat: Spring Boot, WebSocket/STOMP, JWT auth, PostgreSQL history, browser UI | 🚧 on `main`, release v0.2.0 next |
| 3 | Presence, typing, Redis fan-out across instances, Docker Compose, Gatling load tests | planned |

The project is **spec-driven**: requirements, architecture, protocol, decisions (ADRs) and task lists live in
[`docs/`](docs/README.md) and are kept in sync with the code.

## Quick start

**Without building:** download `baatcheet-tcp-server.jar` and `baatcheet-cli-client.jar` from the
[latest release](https://github.com/15shivamgit/baatcheet/releases/latest) and run them with JDK 25 as below.

**From source:** requires **JDK 25** ([setup guide](docs/guides/setup.md)). Maven is not needed — the wrapper
downloads it.

```powershell
.\mvnw.cmd package                                         # build + run all tests (./mvnw on macOS/Linux)
java -jar baatcheet-tcp-server\target\baatcheet-tcp-server.jar                     # terminal 1: server on :5555
java -jar baatcheet-cli-client\target\baatcheet-cli-client.jar --nick=alice        # terminal 2
java -jar baatcheet-cli-client\target\baatcheet-cli-client.jar --nick=bob          # terminal 3
```

On Windows, run `chcp 65001` first for Hindi and emoji. The server listens on `localhost` only; add
`--host=0.0.0.0` to allow your LAN (Phase 1 has no TLS or login).

### Web chat (Phase 2, on `main`)

Needs JDK 25 and Docker (PostgreSQL 18 is started from [`compose.yaml`](compose.yaml) automatically):

```powershell
.\mvnw.cmd install -DskipTests
.\mvnw.cmd -pl baatcheet-web spring-boot:run "-Dspring-boot.run.profiles=dev"
```

Open <http://localhost:8080>, create an account, and open a second browser (or a private window) for a second
user. Rooms, direct messages, history and reconnecting all work in the browser; the API is described in
[05-api](docs/specs/05-api.md).

### Example session in the CLI client

Lines you type are shown without a prefix; everything else comes from the server.

```text
* Connected to baatcheet (protocol 1). Type /nick <name> to start, /help for commands.
* You are now known as alice
--> alice joined #general
/join #java
--> alice joined #java
--> bob joined #java
[12:35] #java <bob> नमस्ते alice! 👋
hey bob, records are great
[12:35] #java <alice> hey bob, records are great
/msg bob chai break?
[12:36] [PM alice -> bob] chai break?
/stats
* uptime=0h04m10s sessions=2 rooms=2 messages=5 msgRate=0.1/s
```

## Features (v0.1.0)

- **Commands:** `/nick` `/join` `/leave` `/msg` `/me` `/who` `/rooms` `/help` `/ping` `/stats` `/quit`; plain text goes
  to your active room ([protocol spec](docs/specs/04-protocol.md)).
- **Concurrency:** one reader and one writer **virtual thread** per connection; per-room locks give every member
  the same message order; lock ordering rules out deadlocks.
- **Robustness:** bounded per-client queues (slow clients are dropped, never block others), 4 KB line limit,
  idle timeout, global and per-IP connection limits, token-bucket rate limiting, graceful shutdown.
- **Security:** all user text sanitized against terminal escape injection (server and client); message content is
  never logged.
- **Operations:** `/stats` (uptime, sessions, rooms, 60-second message rate), structured logs with session/user
  context and daily-rolling files, layered configuration (`--port=…`, `-Dbaatcheet.*`, config file).

## Quality

| | |
|---|---|
| Tests | **574** — unit, concurrency (nickname races, ordering, deadlock), socket-level integration, logging, stress smoke; Phase 2: PostgreSQL integration (Testcontainers), REST security, end-to-end STOMP messaging and DMs, history pagination, web UI security headers, every error code's status and format, rate-limit floods; plus a headless-browser smoke test (`scripts/ui-smoke.mjs`) |
| Line coverage | core 99 % · protocol 100 % · tcp-server 89 % · cli-client 88 % · web 96 % (JaCoCo gates in the build) |
| Architecture | ArchUnit rules in every module: module boundaries, layering, no cycles, SLF4J-only logging; in the web app also SQL only in `persistence` and services that never touch STOMP |
| Load | 1,000 clients in 100-member rooms: **p99 41.6 ms** at 20,000 deliveries/s; 0 lost / 0 reordered in 13.5 M deliveries; live heap ≤ 49 MB — [stress report](docs/reports/2026-11-29-phase1-stress.md) |

## Architecture

```mermaid
flowchart LR
  cli[baatcheet-cli-client] --> protocol[baatcheet-protocol]
  tcp[baatcheet-tcp-server] --> protocol
  tcp --> core[baatcheet-core]
```

| Module | Purpose |
|---|---|
| `baatcheet-core` | Framework-free domain model, validation, `ChatService`, rate limiter — reused by every phase |
| `baatcheet-protocol` | Baatcheet Text Protocol v1: command parser and server-line codec (pure functions) |
| `baatcheet-tcp-server` | TCP transport: accept loop, connections, command handler, stats, config |
| `baatcheet-cli-client` | Terminal client with coloured, sanitized output |

More: [architecture](docs/specs/02-architecture.md) · [decisions](docs/specs/DECISIONS.md) ·
[requirements](docs/specs/01-requirements.md) · [roadmap](docs/specs/08-roadmap.md) ·
[Java for polyglots](docs/guides/java-for-polyglots.md)

## Development

```powershell
.\mvnw.cmd verify                 # tests, integration tests, coverage gates, formatting check
.\mvnw.cmd spotless:apply         # format the code
```

See [spec-driven workflow](docs/guides/spec-driven-workflow.md) and [coding conventions](docs/guides/coding-conventions.md).
Every push runs the same `verify` on Linux and Windows in [GitHub Actions](.github/workflows/ci.yml).
Release notes: [CHANGELOG.md](CHANGELOG.md).

## License

[MIT](LICENSE) © 2026 Shivam Kumar
