# 06 — Security

**Status:** Implemented for Phases 1–2 (v0.2.0); Phase 3 parts Draft · **Last updated:** 2026-11-30

Baatcheet is a learning project, but it is built as if it would face the internet. Each phase has a checklist;
a phase is not done until its checklist is green (NFR-05).

## 1. Assets and threats

| Asset | Threat (STRIDE) | Example attack | Mitigation (section) |
|---|---|---|---|
| Server availability | **D**enial of service | 50k idle connections; huge lines; message floods; slow readers | §2 limits, rate limits, slow-consumer policy |
| Other users' terminals / browsers | **T**ampering / injection | ANSI escape codes that clear screens or fake messages; `<script>` in messages | §2.3 sanitizing, §3.5 XSS |
| Identity | **S**poofing | Stealing a JWT; guessing passwords; impersonating a nickname | §3.1–3.3 |
| Private conversations | **I**nformation disclosure | Subscribing to someone else's room or DM topic; reading history without membership | §3.4 authorization |
| Account data | Information disclosure | Leaked password hashes; secrets in git; tokens in logs | §3.1, §4 |
| Audit trail | **R**epudiation | "I never sent that" | Messages store `sender_id` + server timestamp (no client-supplied sender ever) |
| Privileges | **E**levation of privilege | Non-owner adding members to a private room | §3.4 |

## 2. Phase 1 — TCP server controls

### 2.1 Resource limits (all in 02-architecture §4.5)

- [x] Max total connections (Semaphore) and per-IP connections → `ERR E_SERVER_FULL` + close.
- [x] Bounded line reader: hard 4,096-byte limit; never use unbounded `BufferedReader.readLine()` on untrusted
      input (an attacker could send gigabytes without a newline).
- [x] Idle timeout via `Socket.setSoTimeout` → `ERR E_IDLE_TIMEOUT` + close.
- [x] Bounded outbound queue; slow consumers disconnected (ADR-005).
- [x] Token-bucket rate limit for chat messages and PMs (5/s, burst 10).
- [x] Invalid UTF-8 is decoded with replacement characters (`CodingErrorAction.REPLACE`), never crashes the reader.

### 2.2 Input validation

- [x] Every value from the network goes through a core value type (`Nickname`, `RoomName`, message rules) before
      it is used — see [01-requirements §1](01-requirements.md#1-shared-validation-rules).
- [x] The sender nickname always comes from the server-side session, never from client input.

### 2.3 Output safety (terminal injection)

- [x] Server strips C0/C1 control characters (U+0000–U+001F, U+007F–U+009F) from all user text, so ESC (`\u001B`)
      sequences can never reach other clients.
- [x] CLI client also strips control characters from received text before printing (defence in depth), and only
      the client itself adds ANSI colour codes.

**Phase 1 checklist status (2026-11-29, T1.13):** all items above are implemented and covered by tests —
`TcpServerIT` (limits, idle timeout, slow consumer, line length, escape codes), `BoundedLineReaderTest`
(limit, invalid UTF-8), `TokenBucketTest` / `DefaultChatServiceTest` (rate limit, sender from session),
`TextSanitizerTest` and `RendererTest` (control characters on both sides).

### 2.4 Known limitations (accepted for Phase 1)

- No TLS: traffic is plaintext → use only on localhost/LAN. (TLS via `SSLServerSocket` is in the PARKING-LOT.)
  The server therefore binds to `localhost` by default; LAN access needs an explicit `--host=0.0.0.0`.
- `/quit` messages are user content and are not written to INFO logs (only standard reasons are).
- No authentication: nicknames are first-come-first-served and not persistent.

## 3. Phase 2+ — Web application controls

### 3.1 Passwords

- [x] Hash with BCrypt (cost 12) through Spring Security's `DelegatingPasswordEncoder` (stores `{bcrypt}` prefix,
      allowing future algorithm upgrades, e.g. Argon2).
- [x] Policy: 8–128 chars, no composition rules; reject the username itself as password.
- [x] Login errors are identical for unknown user and wrong password.
- [x] Login rate limit: 5 attempts per minute per client IP + username, then `429` with `Retry-After`; the real
      user from another address is not locked out. Registration: 10 per hour per IP. *(T2.13, `RateLimitIT`.)*
- [x] Constant work for unknown users (still run a dummy hash) to avoid timing-based user enumeration.

### 3.2 JWT access tokens (ADR-008)

| Setting | Value |
|---|---|
| Algorithm | HS256 (symmetric; single issuer = our app). Phase 3 instances share the secret. |
| Secret | ≥ 256-bit random value from env var `BAATCHEET_JWT_SECRET`; app **fails to start** if missing or too short. Generate with `openssl rand -base64 48`. |
| Claims | `iss=baatcheet`, `sub=<username>`, `uid=<userId>`, `iat`, `exp`, `jti` |
| Lifetime | 60 minutes; no refresh tokens in v1 (user logs in again — refresh tokens are in PARKING-LOT) |
| Validation | Signature, `exp` (≤ 60 s clock skew), `iss`. Implemented with Spring Security OAuth2 Resource Server (Nimbus). Tested: tampered payload, expired, foreign issuer, foreign key, `alg: none` → all 401 (T2.03). |
| Storage in browser | `sessionStorage` (cleared when tab closes). Accepted XSS trade-off, mitigated by strict CSP and `textContent`-only rendering (§3.5). |

### 3.3 WebSocket authentication

- [x] `StompAuthInterceptor` (a `ChannelInterceptor` on the inbound channel) validates the JWT in the STOMP
      `CONNECT` frame and sets the `Principal` on the session. Every later frame uses that Principal.
- [x] Browsers cannot set headers on the WebSocket HTTP handshake, which is why the token goes in the STOMP
      `CONNECT` frame and **not** in a query string (query strings end up in access logs).
- [x] Origin check on the handshake: `setAllowedOrigins(<configured list>)` from `baatcheet.cors.allowed-origins`; wildcards refused at startup.
- [ ] Expired token: existing connections keep working until disconnect (documented limitation); reconnect requires
      a valid token. *(The UI signs out on a 401 or an `ERROR E_UNAUTHORIZED` frame, T2.11.)*

### 3.4 Authorization

- [x] `SubscriptionGuard` (inbound `ChannelInterceptor`): `SUBSCRIBE /topic/rooms/{slug}[/typing]` only for room
      members; `SEND` only to `/app/**`; everything else refused (deny by default). Refused frames are dropped and an
      `E_FORBIDDEN` event goes to `/user/queue/errors`.
- [x] Every service method re-checks membership/ownership (do not trust that the interceptor ran — defence in depth). *(REST: `RoomService`, T2.04.)*
- [x] Private and DM rooms are invisible to non-members: every endpoint returns 404, never 403. *(T2.04.)*
- [x] History endpoint checks membership for every page request. *(T2.10, `MessageHistoryIT`)*
- [x] Membership ends → subscriptions end: on leave/removal the server removes the user's subscriptions to that
      room from the broker (`SubscriptionRevoker`), right after delivering `member.left`. Without it a removed
      member kept receiving a private room until reconnecting (found while building the UI, T2.11). Phase 3: every
      instance must revoke for its own sessions.

### 3.5 Browser security

- [x] Render user content with `textContent` / `createTextNode` only — never `innerHTML` with user data.
      *(T2.11; `StaticUiTest` fails the build on `innerHTML`, `insertAdjacentHTML`, `eval` …; the browser smoke
      test sends `<img onerror=…>` and checks it stays text.)*
- [x] Response headers (Spring Security; Nginx in Phase 3): `Content-Security-Policy: default-src 'self';
      connect-src 'self'; img-src 'self' data:; style-src 'self'; script-src 'self'; frame-ancestors 'none';
      base-uri 'none'; form-action 'self'; object-src 'none'`, `X-Content-Type-Options: nosniff`,
      `Referrer-Policy: no-referrer`, `X-Frame-Options: DENY`. *(T2.11, `WebUiIT`; pages have no inline
      scripts, styles or handlers — `StaticUiTest`; no CSP violations in the browser smoke test.)*
- [x] Third-party JS (`@stomp/stompjs` 7.5.0) is **vendored** into `static/vendor/` with a pinned version, not
      loaded from a CDN (keeps CSP `'self'`-only, no supply-chain surprise at runtime). npm integrity checked on
      download; `StaticUiTest` checks the file against the SHA-256 in `vendor/README.md`.
- [x] CSRF protection disabled because auth is a bearer header (not cookies) — documented in `SecurityConfig`.
- [x] CORS: allow only configured origins. *(WebSocket handshake: `baatcheet.cors.allowed-origins`. REST sends no
      CORS headers at all, so browsers allow it from the same origin only.)*

### 3.6 Data protection

- [x] All SQL through JPA/parameterized queries — no string concatenation. *(T2.14: `WebArchitectureTest.sqlOnlyInPersistence`
      keeps JDBC/JPA query APIs inside `persistence`; every statement there is a constant with named parameters —
      reviewed: `MessageWriter`, `RoomWriter`, the `@Query` JPQL in the repositories.)*
- [x] DTOs never contain `passwordHash`; entities are never serialized directly. *(ArchUnit: controllers never touch the persistence package.)*
- [x] Message content, passwords and tokens are never logged at INFO or above; a log filter masks `Authorization`.
      *(T2.14: our code logs none of them; `logback-spring.xml` masks `Bearer …`, JWT-shaped strings and JSON
      `"password"` values in every message and stack trace; `LogMaskingIT` checks the real console output with the
      production config at INFO.)*
- [ ] Database user for the app has only DML rights on its schema in the `prod` compose profile (Flyway runs with a
      migration user). *(Phase 3, with the production compose file — T3.07.)*

## 4. Secrets and supply chain

- [x] No secrets in git. `.env` is in `.gitignore`; `.env.example` documents variables with fake values. *(Checked
      in T2.14. The only literal values are deliberate dev-only placeholders: the `dev` profile's JWT secret and
      the compose default password `baatcheet-dev`; production fails to start without `BAATCHEET_JWT_SECRET`.)*
- [ ] Docker images run as a non-root user; base image pinned by major version (`eclipse-temurin:25-jre`).
- [ ] Dependencies managed by Spring Boot BOM / Maven `dependencyManagement`; run `./mvnw versions:display-dependency-updates`
      monthly. Optional: OWASP Dependency-Check or GitHub Dependabot in CI.
- [ ] Phase 3: Nginx terminates TLS with a self-signed/dev certificate (mkcert) to exercise `wss://` locally.

## 5. Security test cases (minimum)

| Test | Phase | Expected |
|---|---|---|
| Send 10 MB without newline | 1 | `ERR E_LINE_TOO_LONG`, server memory stable |
| Send `\u001B[2J` inside a message | 1 | Other clients receive text without the ESC character |
| Open 25 connections from one IP | 1 | 21st+ rejected with `E_SERVER_FULL` |
| Flood 100 messages in 1 s | 1, 2 | ~10 accepted, rest `E_RATE_LIMITED` *(P2: `RateLimitIT.chatFlood`)* |
| STOMP CONNECT without/with expired token | 2 | `ERROR` frame, connection closed |
| Subscribe to a room you are not in | 2 | Subscription rejected, `E_FORBIDDEN` on errors queue |
| SEND directly to `/topic/rooms/java` | 2 | Rejected |
| Message `<img src=x onerror=alert(1)>` | 2 | Displayed as literal text |
| Login with wrong password 6× in a minute | 2 | 6th → 429 *(`RateLimitIT.loginBruteForce`)* |
| Read DM history of another pair | 2 | 404 |
