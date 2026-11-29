# 08 — Roadmap

**Status:** Implemented for Phases 1–2 (v0.2.0); Phase 3 parts Draft · **Last updated:** 2026-11-30

Effort estimates assume roughly 1–2 hours/day of focused work. They are planning aids, not deadlines; update them
when a milestone finishes (actual vs. estimate is useful data).

## 1. Timeline overview

```mermaid
gantt
  title Baatcheet roadmap (estimates)
  dateFormat  YYYY-MM-DD
  axisFormat  %d %b
  section Phase 1 · TCP
  M1 Foundation           :m1, 2026-12-01, 4d
  M2 Core + protocol      :m2, after m1, 5d
  M3 TCP server + CLI     :m3, after m2, 6d
  M4 Hardening + v0.1.0   :m4, after m3, 4d
  section Phase 2 · Web
  M5 Spring + DB + auth   :m5, after m4, 7d
  M6 Real-time + UI       :m6, after m5, 9d
  M7 Hardening + v0.2.0   :m7, after m6, 4d
  section Phase 3 · Scale
  M8 Presence + Redis     :m8, after m7, 8d
  M9 Docker + ops + load  :m9, after m8, 8d
```

## 2. Milestones

### Phase 1 — Pure-Java TCP chat → `v0.1.0`

| Milestone | Tasks | Deliverable | Exit criteria |
|---|---|---|---|
| **M1 Foundation** | T1.01 | Multi-module Maven build, wrapper, formatting, CI-ready `verify` | `.\mvnw.cmd verify` passes on an empty skeleton; `git` initialised |
| **M2 Core + protocol** | T1.02–T1.05, T1.10 | Validated domain types, sealed commands/events, parser + codec, in-memory `ChatService`, rate limiter | All unit tests green; core/protocol coverage ≥ 80 % |
| **M3 TCP server + CLI** | T1.06–T1.09, T1.11 | Runnable server and client; all MUST commands work | Manual chat between 3 clients; `TcpServerIT` covers every Phase 1 Gherkin scenario |
| **M4 Hardening + release** | T1.12–T1.15 | Limits, shutdown, stress test, fat jars, README | NFR-01/03 measured and recorded; security checklist §2 green; tag `v0.1.0` |

### Phase 2 — Spring Boot web chat → `v0.2.0`

| Milestone | Tasks | Deliverable | Exit criteria |
|---|---|---|---|
| **M5 Spring + DB + auth** | T2.01–T2.04 | Spring Boot module, Postgres in Docker, Flyway schema, register/login/JWT, rooms REST | REST tests green with Testcontainers; Swagger UI shows all endpoints |
| **M6 Real-time + UI** | T2.05–T2.11 | STOMP with auth + authorization, persist-then-publish, DMs, history, web UI | Two browsers chat, DM and see history after reload |
| **M7 Hardening + release** | T2.12–T2.15 | Errors, rate limits, full test suite, docs | Security checklist §3 green; `StompIT` green; tag `v0.2.0` |

### Phase 3 — Scale & polish → `v1.0.0`

| Milestone | Tasks | Deliverable | Exit criteria |
|---|---|---|---|
| **M8 Presence + Redis** | T3.01–T3.06 | Typing, presence, unread counts, Redis fan-out, distributed rate limit | `RedisFanoutIT` green (two contexts) |
| **M9 Docker + ops + load** | T3.07–T3.13 | Dockerfile, compose (2 apps + Nginx + Postgres + Redis + optional Prometheus/Grafana), metrics, Gatling, resilience | `docker compose up` works from a clean clone; Gatling report committed; tag `v1.0.0` |

## 3. Dependencies

```mermaid
flowchart LR
  M1 --> M2 --> M3 --> M4 --> M5 --> M6 --> M7 --> M8 --> M9
  M2 -. core reused .-> M6
```

Phase 2 cannot start before `v0.1.0`: the core domain and error model must be stable first.

## 4. Release versioning

[Semantic Versioning](https://semver.org): `0.x` while building. `v0.1.0` = Phase 1, `v0.2.0` = Phase 2,
`v1.0.0` = Phase 3. Patch versions (`v0.1.1`) for fixes. Each release has a section in `CHANGELOG.md`
([Keep a Changelog](https://keepachangelog.com) format).

## 5. Phase gates (checked before starting the next phase)

- [ ] All MUST requirements of the phase are implemented and have tests.
- [ ] Spec documents updated to match reality (status → *Implemented*).
- [ ] New decisions recorded in DECISIONS.md.
- [ ] Next phase's task file refined (estimates, unknowns, starter versions checked on start.spring.io).
- [ ] Retrospective: 3 bullets "what went well / what to change" added at the bottom of the phase task file.
