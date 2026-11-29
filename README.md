# Baatcheet

A real-time chat server in Java, built in three phases:

1. **Pure-Java TCP chat** — `ServerSocket`, virtual threads, rooms and private messages, terminal client *(in progress)*
2. **Web chat** — Spring Boot 4, WebSocket/STOMP, JWT auth, PostgreSQL history
3. **Scale & polish** — presence, typing, Redis fan-out across instances, Docker Compose, Gatling load tests

All specifications, decisions and task lists live in [`docs/`](docs/README.md). Development is spec-driven:
start with [docs/specs/00-overview.md](docs/specs/00-overview.md).

## Requirements

- JDK 25 (Eclipse Temurin recommended): see [docs/guides/setup.md](docs/guides/setup.md)
- Maven is **not** required; use the wrapper (`mvnw` / `mvnw.cmd`)
- Docker (from Phase 2)

## Build

```powershell
.\mvnw.cmd verify          # Windows
./mvnw verify              # macOS / Linux / Git Bash
```

## Project layout

| Module | Purpose |
|---|---|
| `baatcheet-core` | Framework-free domain model, validation, chat service, ports |
| `baatcheet-protocol` | Baatcheet Text Protocol v1: command parser and server-line codec |
| `baatcheet-tcp-server` | Phase 1 TCP server (one virtual thread per connection) |
| `baatcheet-cli-client` | Phase 1 terminal client |

## Status

See [docs/tasks/phase-1.md](docs/tasks/phase-1.md) for progress and [CHANGELOG.md](CHANGELOG.md) for releases.
