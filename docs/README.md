# Baatcheet — Project Documentation

> **Baatcheet** (Hindi: *conversation*) is a real-time chat server built in Java, in three phases:
> a pure-Java TCP chat server → a Spring Boot WebSocket web app → a horizontally scalable, containerized system.

This `docs/` folder is the **single source of truth** for the project. Development is **spec-driven**: the
spec describes behaviour first, the task list breaks it into small steps, and code + tests implement exactly
what the spec says. If code and spec disagree, either the code is a bug or the spec must be updated first
(see [guides/spec-driven-workflow.md](guides/spec-driven-workflow.md)).

---

## Folder map

```
docs/
├── README.md                     ← you are here (index)
├── specs/                        ← WHAT we build and WHY
│   ├── 00-overview.md            vision, goals, non-goals, phases, tech stack, glossary
│   ├── 01-requirements.md        functional (FR-xxx) & non-functional (NFR-xx) requirements
│   ├── 02-architecture.md        modules, components, threading model, diagrams per phase
│   ├── 03-data-model.md          domain model, in-memory structures, SQL schema, Redis keys
│   ├── 04-protocol.md            TCP text protocol (Phase 1) + STOMP/WebSocket contract (Phase 2-3)
│   ├── 05-api.md                 REST API contract (Phase 2-3)
│   ├── 06-security.md            threat model and security controls
│   ├── 07-testing-strategy.md    test pyramid, tools, load-test scenarios, coverage gates
│   ├── 08-roadmap.md             milestones, exit criteria, release versions
│   ├── DECISIONS.md              Architecture Decision Records (ADR-001 …)
│   └── PARKING-LOT.md            good ideas that are intentionally deferred
├── tasks/                        ← HOW we build it, step by step
│   ├── phase-1.md                pure-Java TCP server + CLI client      → v0.1.0
│   ├── phase-2.md                Spring Boot + WebSocket + PostgreSQL   → v0.2.0
│   └── phase-3.md                presence, Redis scale-out, Docker, load tests → v1.0.0
├── reports/                      ← measurement reports (e.g. Phase 1 stress test)
└── guides/                       ← practical help while developing
    ├── setup.md                  install JDK 25, IDE, Docker; build & run commands
    ├── spec-driven-workflow.md   how to use these docs day-to-day; Definition of Done
    ├── coding-conventions.md     style, naming, packages, logging, git conventions
    └── java-for-polyglots.md     Java concepts mapped from other languages you already know
```

## Reading order

| If you want to…                         | Read                                                                 |
|-----------------------------------------|----------------------------------------------------------------------|
| Understand the project in 5 minutes     | [00-overview](specs/00-overview.md)                                  |
| Start coding today                      | [guides/setup](guides/setup.md) → [tasks/phase-1](tasks/phase-1.md)  |
| Know exactly what a feature must do     | [01-requirements](specs/01-requirements.md) + [04-protocol](specs/04-protocol.md) |
| Understand how pieces fit together      | [02-architecture](specs/02-architecture.md)                          |
| Know why something was chosen           | [DECISIONS](specs/DECISIONS.md)                                      |

## ID conventions (used for traceability)

| Prefix     | Meaning                         | Example   | Defined in                                  |
|------------|---------------------------------|-----------|---------------------------------------------|
| `FR-xyy`   | Functional requirement (x = phase) | FR-104 | [01-requirements](specs/01-requirements.md) |
| `NFR-xx`   | Non-functional requirement      | NFR-04    | [01-requirements](specs/01-requirements.md) |
| `ADR-xxx`  | Architecture decision           | ADR-005   | [DECISIONS](specs/DECISIONS.md)             |
| `Tx.yy`    | Task (x = phase)                | T1.08     | [tasks/](tasks/)                            |
| `E_XXX`    | Protocol / API error code       | E_NICK_TAKEN | [04-protocol](specs/04-protocol.md)      |
| `Mx`       | Roadmap milestone               | M3        | [08-roadmap](specs/08-roadmap.md)           |

Every task lists the FR/NFR IDs it satisfies; every FR lists the tasks that implement it.

## Document status

| Document | Status | Last reviewed |
|---|---|---|
| specs/00 – 08 | **Implemented** for Phases 1–2 (v0.1.0, v0.2.0); Phase 3 sections still Draft | 2026-11-30 |
| DECISIONS.md | ADR-001 … ADR-015 accepted | 2026-11-29 |
| tasks/phase-1.md | **Implemented** — released as v0.1.0 | 2026-11-29 |
| tasks/phase-2.md | **Implemented** — released as v0.2.0 | 2026-11-30 |
| tasks/phase-2.md | Ready to refine (Phase 1 gate notes added) | 2026-11-29 |
| tasks/phase-3.md | Planned | 2026-11-29 |
| reports/ | [Phase 1 stress test](reports/2026-11-29-phase1-stress.md) | 2026-11-29 |

Status values: **Draft** → **Ready** (approved to implement) → **Implemented** (code matches) → **Superseded**.
