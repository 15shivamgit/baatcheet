# Parking Lot

Good ideas that are **intentionally not in scope** for v1.0. Writing them down keeps focus without losing them.
Before adding a feature to a phase, it must move from here into [01-requirements](01-requirements.md) with an FR id.

| # | Idea | Why deferred | Revisit when / trigger | Effort |
|---|---|---|---|---|
| P-01 | TLS for the TCP server (`SSLServerSocket`) | Phase 1 is localhost-only; TLS is covered in Phase 3 via Nginx | Want to expose the TCP server on a network | S |
| P-02 | Refresh tokens + token revocation | Adds token storage/rotation complexity | Users complain about re-login every hour | M |
| P-03 | "Login with GitHub/Google" (OAuth2 client) | Not needed to learn core concepts | After v1.0, as a Spring Security exercise | M |
| P-04 | File and image sharing (S3-compatible storage, e.g. MinIO) | Storage, virus scanning, thumbnails — large scope | After v1.0 | L |
| P-05 | Emoji reactions on messages | Nice UX, new table + events | After FR-305 (edit/delete) is done | S |
| P-06 | Threads / replies | Data model and UI complexity | After reactions | M |
| P-07 | Full-text message search (PostgreSQL `tsvector`) | Not core to real-time learning | After v1.0 | M |
| P-08 | Moderation: kick/ban/mute, room admins, word filter | Needs roles model beyond OWNER/MEMBER | When rooms get "public" use | M |
| P-09 | Bots / webhooks (incoming & outgoing) | Interesting API design exercise, not core | After v1.0 | M |
| P-10 | Message retention policy (auto-delete after N days) | Storage is not a concern at our scale | DB > 1 GB | S |
| P-11 | End-to-end encryption | Very large scope (key management) | Probably never for this project | XL |
| P-12 | Kafka as a durable event log (replay, analytics) | Redis Pub/Sub suffices (ADR-011) | Need guaranteed delivery or event sourcing | L |
| P-13 | RabbitMQ STOMP broker relay instead of Redis | Alternative scale-out design | Comparing approaches as a learning exercise | M |
| P-14 | Kubernetes deployment (Helm chart) | Docker Compose is enough for local demo | Learning K8s | L |
| P-15 | GraalVM native image for faster startup | Spring native adds build complexity | Startup time matters | M |
| P-16 | React/Svelte frontend | ADR-012 chose plain JS | UI grows beyond ~1,500 lines of JS | L |
| P-17 | Mobile/desktop client (JavaFX desktop client is a nice Java exercise) | Out of scope | After v1.0 | L |
| P-18 | NIO `Selector`-based TCP server variant + benchmark vs virtual threads | Great learning comparison, not needed | After v0.1.0, as an experiment branch | M |
| P-19 | Per-room Redis channels / Redis Streams for at-least-once delivery | Single channel is fine at our scale | Event volume > ~5k/s or missed-event issues | M |
| P-20 | Internationalisation of UI strings (Hindi/English) | Not needed for MVP | UI is stable | S |
| P-21 | Push / email notifications for mentions (`@alice`) | Needs mention parsing + notification service | After presence (FR-302) | M |
| P-22 | ~~CI on GitHub Actions~~ — **done 2026-11-29** (`.github/workflows/ci.yml`, Linux + Windows; Testcontainers ITs run on Linux) | — | — | S |
| P-23 | Re-run LT-1 (1,000 clients × 1 msg/s) with the load generator on a second machine and/or Linux | On one 4-core laptop the generator itself uses ~2.8 cores; the T1.14 result mixes server and generator cost | Before Phase 3 load tests, or when a second machine is available | S |
| P-24 | TCP write coalescing (writer waits up to ~1–2 ms to batch lines per system call) + JFR native-method sampling | T1.14: remaining cost ≈ 40 µs CPU per delivered line, mostly one socket write + one wake-up per line | If P-23 confirms the server is the bottleneck | M |
| P-26 | Confirm subscriptions before gap fill after a reconnect: send `receipt` on SUBSCRIBE and answer it server-side once the broker has registered the subscription (an `ExecutorChannelInterceptor`; Spring's simple broker only answers DISCONNECT receipts) | T3.01: one flaky smoke run after a server restart — a message committed between the gap-fill query and the late subscription would be missed | If the smoke test's state dump shows it, or with P-25 in T3.04 | S |
| P-25 | Robust gap fill: fetch `after=<last id − margin>` (or track received ids) after a reconnect | T2.14: ids are assigned at insert but delivered at commit; with concurrent senders a lower id can arrive after a higher one, and a client reconnecting exactly in between misses it with `after=<last id>` | If users report missing messages after reconnects, or with Phase 3 multi-instance delivery | S |

Effort: S ≤ 1 day · M 2–4 days · L 1–2 weeks · XL > 2 weeks.
