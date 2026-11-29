# Java for Polyglots

You already know other languages. This guide maps what you know to modern Java (25) and shows where each concept
appears in Baatcheet, so you can learn Java *through* the project.

## 1. Concept map

| You know (other languages) | Java equivalent | Where in Baatcheet |
|---|---|---|
| npm / pip / cargo / go mod | **Maven** (`pom.xml`), Maven Central, BOMs | T1.01 |
| Package / module / namespace | `package` (folder = package); optional JPMS `module-info.java` (not used) | everywhere |
| TS interface, Go interface, Rust trait | `interface` (can have `default` methods) | ports: `SessionSink`, `EventPublisher` |
| Data class, struct, TS type, Python `@dataclass` | **`record`** (immutable, auto `equals/hashCode/toString`) | `Nickname`, events, DTOs |
| Rust enum with data, TS discriminated union, Kotlin sealed class | **`sealed interface` + records** | `Command`, `ServerLine`, `ChatEvent` |
| `match` (Rust/Python/Scala) | **`switch` with pattern matching** + record deconstruction + `when` guards | codec, command handler |
| `Option` / `Maybe` / `T \| undefined` | `Optional<T>` (return values; also optional record components such as `Command.Leave(Optional<String> room)`; never for fields of mutable classes or parameters) | lookups in `ChatService`, parsed commands |
| Rust `Result<T, E>` / Go `error` | Exceptions (unchecked `RuntimeException` for domain errors) | `ChatException(ErrorCode)` |
| Python `with`, C# `using`, Go `defer`, Rust `Drop` | **try-with-resources** (`AutoCloseable`) | sockets, streams |
| Goroutines, green threads, async tasks | **Virtual threads** (`Thread.ofVirtual()`, `newVirtualThreadPerTaskExecutor()`) | one reader + one writer per connection |
| Go channels | `BlockingQueue` (`ArrayBlockingQueue`, `LinkedBlockingQueue`) | outbound queue (ADR-005) |
| JS Promise / Rust Future | `CompletableFuture<T>` (rarely needed with virtual threads) | maybe in tests |
| `async/await` | Usually unnecessary: write blocking code on virtual threads | whole Phase 1 |
| Mutex / `sync.Mutex` / `threading.Lock` | `synchronized` block or `ReentrantLock` | `Room` lock |
| Atomic types | `AtomicLong`, `AtomicBoolean`, `LongAdder` | session ids, stats, idempotent close |
| Thread-safe dict | `ConcurrentHashMap` (`putIfAbsent`, `computeIfAbsent`) | nickname and room registries |
| Python list/dict comprehensions, JS array methods | **Streams**: `list.stream().filter(…).map(…).toList()` | `/rooms`, `/who` |
| Lambdas / closures | Lambdas `x -> x * 2`, method refs `String::trim` | everywhere |
| Generics | Generics with type erasure (`List<String>`; no `List<int>` — use `List<Integer>`) | collections |
| `Date` / `datetime` | `java.time`: `Instant`, `Duration`, `Clock`, `ZonedDateTime` | timestamps, rate limiter |
| Dependency injection (NestJS, ASP.NET) | **Spring** IoC container, constructor injection | Phase 2 |
| Express/FastAPI routes | Spring MVC `@RestController`, `@GetMapping` | Phase 2 REST |
| ORM (Prisma, SQLAlchemy, EF) | **JPA/Hibernate** + Spring Data repositories | Phase 2 persistence |
| DB migrations (Alembic, Prisma migrate) | **Flyway** (`V1__init.sql`) | Phase 2 |
| Jest / pytest | **JUnit Jupiter** + AssertJ + Mockito | all phases |
| Docker test DB / testing containers | **Testcontainers** | Phase 2–3 |
| k6 / Locust | **Gatling** (Java DSL) | Phase 3 |

## 2. Java things that surprise newcomers

1. **`==` vs `.equals()`** — `==` compares references for objects. Always use `.equals()` for strings and records.
2. **Strings are UTF-16.** `"👋".length()` is 2. Use `codePointCount` for user-visible length (our 2000-char rule).
3. **Checked exceptions.** `IOException` must be caught or declared. In core we use unchecked exceptions; at I/O
   boundaries we catch and translate.
4. **Primitives vs boxed types.** `int` vs `Integer`; boxed values can be `null` and auto-unboxing a `null` throws
   `NullPointerException`.
5. **`final` ≠ immutable.** A `final List` can still be modified; use `List.of(...)` / `List.copyOf(...)` for immutable
   collections.
6. **Default charset/locale traps.** Always pass `StandardCharsets.UTF_8` and `Locale.ROOT` for case conversion
   (the Turkish-i problem).
7. **Everything is in a class.** (Java 25 allows simple `void main()` scripts — JEP 512 — handy for experiments, but
   the project uses normal classes.)
8. **The JVM warms up.** First requests are slower (JIT). Warm up before measuring (T1.14).

## 3. Mini examples in project style

```java
// Sealed command type + parser result handled exhaustively
sealed interface Command permits Join, Say, Quit {}
record Join(String room) implements Command {}
record Say(String text) implements Command {}
record Quit(Optional<String> reason) implements Command {}

String describe(Command c) {
    return switch (c) {
        case Join(var room) -> "join " + room;
        case Say(var text) when text.length() > 50 -> "long message";
        case Say(var text) -> "say " + text;
        case Quit q -> "quit " + q.reason().orElse("quit");
    };                       // no default: the compiler checks every case is covered
}
```

```java
// One virtual thread per connection, blocking code, auto-closed executor
try (var serverSocket = new ServerSocket(5555);
     var executor = Executors.newVirtualThreadPerTaskExecutor()) {
    while (true) {
        Socket socket = serverSocket.accept();
        executor.submit(() -> handle(socket));   // cheap: thousands of these are fine
    }
}
```

```java
// Atomic nickname registration without explicit locks
Session existing = sessionsByNick.putIfAbsent(nick.key(), session);
if (existing != null) {
    throw new ChatException(ErrorCode.E_NICK_TAKEN, "Nickname '%s' is already in use".formatted(nick.value()));
}
```

## 4. Learning resources

| Topic | Resource |
|---|---|
| Language features by version | [dev.java/learn](https://dev.java/learn/) (official) |
| JEPs (what changed and why) | [openjdk.org/jeps](https://openjdk.org/jeps/0) — e.g. JEP 444 virtual threads, JEP 491 no pinning, JEP 441 pattern matching for switch |
| Concurrency | *Java Concurrency in Practice* (Goetz) — old but still the best explanation of the memory model |
| Effective Java style | *Effective Java*, 3rd ed. (Bloch) |
| Spring | [spring.io/guides](https://spring.io/guides) — "Using WebSocket to build an interactive web application", "Accessing data with JPA" |
| Spring reference | [docs.spring.io/spring-framework/reference/web/websocket.html](https://docs.spring.io/spring-framework/reference/web/websocket.html) |
| Testcontainers | [testcontainers.com/guides](https://testcontainers.com/guides/) |
