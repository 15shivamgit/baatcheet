# 00 — Overview

| | |
|---|---|
| **Project** | Baatcheet — real-time chat server in Java |
| **Status** | Draft v1 (ready for Phase 1) |
| **Owner** | Project author |
| **Last updated** | 2026-11-29 |

## 1. Purpose

Build a production-style, real-time chat system in Java that:

1. **Teaches modern Java properly** — concurrency, networking, OOP/DDD design, the JVM, and the Spring ecosystem —
   for a developer who already knows other languages well.
2. **Results in a portfolio-grade project** — clean architecture, tests, load-test numbers, containerized deployment,
   and documentation that can be discussed confidently in interviews.

## 2. Vision

> "Start with a raw socket and end with a horizontally scalable system — and understand every layer in between."

Each phase produces a **working, demoable** product. Nothing is half-built when a phase ends.

## 3. Phases at a glance

| Phase | Name | What you get | Key Java/infra skills | Release |
|---|---|---|---|---|
| **1** | Pure-Java TCP chat | TCP server + terminal client: nicknames, rooms, private messages | `ServerSocket`, virtual threads, `ConcurrentHashMap`, `BlockingQueue`, sealed types, records, pattern matching, JUnit | `v0.1.0` |
| **2** | Web chat | Browser chat with accounts, persistent rooms, history, DMs | Spring Boot 4, WebSocket + STOMP, Spring Security + JWT, JPA/Hibernate, Flyway, PostgreSQL, Testcontainers | `v0.2.0` |
| **3** | Scale & polish | Presence, typing, unread counts, multi-instance via Redis, Docker Compose, metrics, load tests | Redis Pub/Sub, Docker, Nginx, Micrometer/Prometheus, Gatling | `v1.0.0` |

## 4. Goals

| ID | Goal | Measured by |
|---|---|---|
| G1 | Working TCP chat with rooms & DMs using only the JDK (+ logging/test libs) | Phase 1 exit criteria in [08-roadmap](08-roadmap.md) |
| G2 | Framework-free domain core reused by every transport | ArchUnit rule: `baatcheet-core` has no Spring/Jakarta deps (NFR-06) |
| G3 | Secure, persistent web chat | Phase 2 exit criteria; security checklist in [06-security](06-security.md) |
| G4 | Horizontal scalability proven, not claimed | Gatling report against 2 instances (FR-308, NFR-02) |
| G5 | One-command local deployment | `docker compose up` brings up the full stack (FR-306) |
| G6 | High-quality engineering practice | ≥ 80 % line coverage on core/protocol, CI green, ADRs for major choices |

## 5. Non-goals (explicitly out of scope for v1.0)

- Mobile apps, push notifications, email.
- End-to-end encryption, voice/video calls, file/image uploads.
- Federation with other chat systems (IRC/XMPP/Matrix compatibility).
- Multi-region deployment, Kubernetes, managed cloud setup.
- A polished SPA framework frontend (React/Angular). The web UI is intentionally plain HTML/CSS/JS (ADR-012).

Deferred ideas are tracked in [PARKING-LOT.md](PARKING-LOT.md) so they are not lost.

## 6. Users / personas

| Persona | Phase | Needs |
|---|---|---|
| **Terminal user** | 1 | Connects with the CLI client (or `ncat`/telnet), picks a nickname, chats in rooms. |
| **Web user** | 2–3 | Registers, logs in, joins rooms, sees history, sends DMs, sees who is online/typing. |
| **Operator (you)** | 1–3 | Starts/stops the server, reads logs and metrics, runs load tests, scales instances. |

## 7. Tech stack

Versions are the **target baseline** as of 2026-11-29. At the start of each phase, confirm the latest patch
release (e.g. via [start.spring.io](https://start.spring.io)) and record changes in [DECISIONS.md](DECISIONS.md).

| Area | Choice | Version baseline | Phase | ADR |
|---|---|---|---|---|
| Language / runtime | Java (Eclipse Temurin JDK) | **25 LTS**, no preview features | 1+ | ADR-001 |
| Build | Maven multi-module + Maven Wrapper | Maven 3.10.2 (wrapper 3.3.4) | 1+ | ADR-002 |
| Logging | SLF4J + Logback | SLF4J 2.0.20 / Logback 1.6.8 | 1+ | ADR-014 |
| Testing | JUnit Jupiter, AssertJ, Mockito, ArchUnit | JUnit 6.1.3, AssertJ 3.27.7, Mockito 5.25.0, ArchUnit 1.5.1 | 1+ | — |
| Code style | Spotless + google-java-format | Spotless 3.12.0 | 1+ | — |
| Coverage | JaCoCo | 0.8.16 | 1+ | — |
| Web framework | Spring Boot (Spring Framework 7) | **4.2.x** (4.2.0 latest stable on 2026-11-29) | 2+ | ADR-007 |
| Real-time transport | WebSocket + STOMP (Spring simple broker) | — | 2+ | ADR-007 |
| Auth | Spring Security, JWT (HS256), BCrypt | — | 2+ | ADR-008 |
| Database | PostgreSQL + Spring Data JPA + Flyway | PostgreSQL 18 | 2+ | ADR-009 |
| Integration tests | Testcontainers | 2.x | 2+ | — |
| Frontend | Plain HTML/CSS/JS + `@stomp/stompjs` (vendored) | — | 2+ | ADR-012 |
| Scale-out / cache | Redis (or Valkey) Pub/Sub + TTL keys | Redis 8.x | 3 | ADR-011 |
| Containers | Docker + Docker Compose, Nginx reverse proxy | Docker 29.x (installed) | 3 | — |
| Observability | Spring Boot Actuator, Micrometer, Prometheus, Grafana | — | 3 | — |
| Load testing | Gatling (Java DSL) | latest | 3 | — |

## 8. Success criteria for v1.0.0

- All **MUST** requirements in [01-requirements](01-requirements.md) implemented and tested.
- `docker compose up` starts Postgres, Redis, 2 app instances and Nginx; two browsers connected to different
  instances can chat in real time.
- A Gatling report is committed under `docs/reports/` showing NFR-02 targets met (or honestly documenting the gap).
- The README explains the architecture with a diagram and has a short demo GIF.

## 9. Glossary

| Term | Meaning |
|---|---|
| **Session** | One live client connection (TCP socket in Phase 1, WebSocket/STOMP session in Phase 2+). |
| **Nickname** | Phase 1 identity: chosen per connection, not persisted. |
| **User / username** | Phase 2+ identity: a registered, persisted account. |
| **Room** | A named channel (e.g. `#general`). Phase 1: in-memory, ephemeral. Phase 2+: persisted. |
| **Active room** | Phase 1: the room that plain (non-command) text is sent to. |
| **DM** | Direct (private) message between two users. Phase 1: `/msg`. Phase 2+: a `DIRECT` room (ADR-010). |
| **Fan-out** | Delivering one message to every member of a room. |
| **Slow consumer** | A client that cannot read as fast as messages arrive; its outbound queue fills up (ADR-005). |
| **Port / adapter** | Hexagonal architecture: core defines interfaces (*ports*); TCP, Spring, JPA, Redis code implements them (*adapters*). |
| **Instance** | One running copy of the server process. Phase 3 runs several behind Nginx. |
| **Virtual thread** | Lightweight JVM-managed thread (Java 21+); cheap enough to use one per connection. |
| **STOMP** | Simple text messaging protocol layered over WebSocket; gives us destinations, subscriptions, and headers. |
