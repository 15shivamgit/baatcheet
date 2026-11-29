# Coding Conventions

## 1. Formatting

- **google-java-format** applied by Spotless (`.\mvnw.cmd spotless:apply`); `verify` fails on unformatted code.
  Don't debate formatting — the tool decides.
- UTF-8 everywhere; LF line endings in the repo (`.gitattributes`: `* text=auto eol=lf`, `*.cmd text eol=crlf`).

## 2. Naming

| Element | Convention | Example |
|---|---|---|
| Packages | lower-case, singular, by concept/feature | `dev.baatcheet.core.ratelimit`, `dev.baatcheet.web.room` |
| Classes | `UpperCamelCase` nouns | `ClientConnection`, `RoomService` |
| Interfaces (ports) | describe the role, no `I` prefix | `SessionSink`, `EventPublisher` |
| Implementations | prefix describing *how* | `InMemoryRoomRegistry`, `RedisEventPublisher`, `DefaultChatService` |
| Methods | `lowerCamelCase` verbs | `join`, `tryConsume`, `findBySlug` |
| Constants | `UPPER_SNAKE_CASE` | `MAX_LINE_BYTES` |
| Tests | `<Class>Test` / `<Feature>IT`; methods describe behaviour | `rejectsDuplicateNicknameCaseInsensitively()` + `@DisplayName("FR-102: …")` |

## 3. Design rules

1. **Immutability by default.** Records for values, DTOs, events and commands. Fields `final` unless there is a reason.
2. **Validate at construction.** Value objects (`Nickname`, `RoomName`, `MessageText`) can't exist in an invalid state.
3. **No `null` in APIs.** Return `Optional<T>` for "maybe absent" lookups; never return `null` collections (return empty).
   Parameters are non-null unless named `…OrNull` (avoid).
4. **Exhaustive `switch`** over sealed types and enums — no `default` branch for sealed hierarchies, so the compiler
   catches new cases.
5. **Unchecked domain exceptions.** Core throws `ChatException(ErrorCode, …)`. Translate exceptions only at boundaries
   (command handler, REST advice, STOMP handler). Never swallow exceptions silently — at least log them.
6. **Concurrency:** prefer `java.util.concurrent` types over manual `wait/notify`; document thread-safety in the class
   Javadoc (`/** Thread-safe. */` or `/** Not thread-safe; owned by the reader thread. */`); never call foreign code
   (sinks, listeners) while holding a lock, except the documented non-blocking `offer()` in `Room.broadcast`.
7. **Injection over statics.** Pass `Clock`, config and ports through constructors. No mutable static state.
8. **Spring (Phase 2+):** constructor injection only (no field `@Autowired`); `@Transactional` on service methods only;
   controllers are thin; entities never leave the persistence/service layer.
9. **Small units.** Methods ≲ 30 lines, classes with one responsibility. If a name needs "And", split it.

## 4. Logging

```java
private static final Logger log = LoggerFactory.getLogger(ClientConnection.class);

log.info("Session {} registered as {}", sessionId, nickname);   // ✅ parameterized
log.info("Session " + sessionId + " registered");               // ❌ string concatenation
log.debug("Command received: {}", command.getClass().getSimpleName()); // ✅ no message content
```

| Level | Use for |
|---|---|
| ERROR | Unexpected failures needing attention (with stack trace) |
| WARN | Recoverable problems: slow consumer disconnected, rate limit abuse, Redis reconnecting |
| INFO | Lifecycle: startup/shutdown, connect/disconnect, register, join/leave |
| DEBUG | Commands, internal state changes (no message content) |
| TRACE | Raw protocol lines — local debugging only |

Never log passwords, tokens, or message content at INFO or above (NFR-07).

## 5. Javadoc and comments

- Every public class: one sentence on *why it exists* and its thread-safety.
- Comments explain *why*, not *what*. Reference specs where useful: `// ADR-005: never block the broadcaster`.

## 6. Git

- Branches: `main` is always green. Work on `feat/T1.05-chat-service`, `fix/…`, `docs/…`; merge when the task is done.
- Commits: [Conventional Commits](https://www.conventionalcommits.org):
  `feat(core): T1.05 in-memory chat service`, `fix(tcp): T1.07 handle CRLF at line limit`,
  `docs(specs): clarify FR-105`, `test(protocol): round-trip codec tests`, `build: add spotless`.
- Never commit: `target/`, IDE files, `.env`, logs, secrets.
- Tag releases `v0.1.0`, `v0.2.0`, `v1.0.0`.

## 7. Pull request / self-review checklist

- [ ] Task id in title; spec links in description.
- [ ] Tests cover acceptance criteria and edge cases; no `Thread.sleep` in tests.
- [ ] Thread-safety considered and documented.
- [ ] Errors use `ErrorCode`; no leaked stack traces to clients.
- [ ] No new dependency without an ADR (or a one-line note if trivial).
