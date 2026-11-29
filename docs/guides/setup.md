# Setup Guide (Windows 11)

Status of the dev machine on 2026-11-29: **Docker 29.x installed**, **Java and Maven not installed**. Maven does not
need to be installed — the project uses the Maven Wrapper (ADR-002).

## 1. Install the JDK (Java 25 LTS)

```powershell
winget install EclipseAdoptium.Temurin.25.JDK
```

Close and reopen the terminal (and VS Code), then verify:

```powershell
java -version        # should print: openjdk version "25.x" ... Temurin
javac -version
echo $env:JAVA_HOME  # should point to the Temurin 25 folder
```

> **This machine (2026-11-29):** Temurin 25.0.5 is installed and set as the *machine-level* `JAVA_HOME`, but a
> *user-level* `JAVA_HOME` points to Android Studio's bundled JBR, and user-level wins. That JBR is also Java 25,
> so builds work. To use Temurin everywhere, change the user-level variable (command below) and reopen terminals.

If `JAVA_HOME` is empty or points to the wrong JDK, set it (adjust the path to what the installer created):

```powershell
[Environment]::SetEnvironmentVariable("JAVA_HOME", "C:\Program Files\Eclipse Adoptium\jdk-25.0.x-hotspot", "User")
```

> If the winget package id is not found, run `winget search Temurin` and pick the JDK 25 entry, or download the MSI
> from [adoptium.net](https://adoptium.net) and tick *Set JAVA_HOME* during installation.

## 2. IDE

**Option A — VS Code (current editor):** install the **Extension Pack for Java** (`vscjava.vscode-java-pack`).
Useful extras: *Spring Boot Extension Pack* (Phase 2), *Markdown Preview Mermaid Support* (renders the diagrams in
these docs), *Docker*.

**Option B — IntelliJ IDEA:** the most popular Java IDE; excellent Maven, Spring and debugger support.

Either way: set the project SDK to Temurin 25 and enable *format on save* only after Spotless is configured (T1.01).

## 3. Docker

Already installed. Make sure Docker Desktop is running before Phase 2 (`docker info` should succeed). Testcontainers
uses the same Docker daemon.

## 4. Tools for manual TCP testing (Phase 1)

| Tool | How to get it | Usage |
|---|---|---|
| Our CLI client | built in T1.11 | `java -jar baatcheet-cli-client/target/baatcheet-cli-client.jar --nick=alice` |
| `ncat` | comes with [Nmap](https://nmap.org/download) for Windows | `ncat localhost 5555` |
| Windows Telnet client | `dism /online /Enable-Feature /FeatureName:TelnetClient` (admin terminal) | `telnet localhost 5555` |
| Port check | built into PowerShell | `Test-NetConnection localhost -Port 5555` |

## 5. Everyday commands

Run from the repository root (`d:\Code\java-project`). On Windows use `.\mvnw.cmd`; on macOS/Linux/Git Bash `./mvnw`.

| Task | Command |
|---|---|
| Build + unit tests | `.\mvnw.cmd test` |
| Full check (integration tests, coverage, formatting) | `.\mvnw.cmd verify` |
| Fix formatting | `.\mvnw.cmd spotless:apply` |
| Build runnable jars | `.\mvnw.cmd package -DskipTests` |
| Run the TCP server | `java -jar baatcheet-tcp-server\target\baatcheet-tcp-server.jar --port=5555` |
| Run the CLI client | `java -jar baatcheet-cli-client\target\baatcheet-cli-client.jar --nick=alice` |
| Run one test class | `.\mvnw.cmd -pl baatcheet-core -Dtest=NicknameTest test` |
| Phase 2: start Postgres | `docker compose up -d postgres` |
| Phase 2: run the web app | `.\mvnw.cmd -pl baatcheet-web spring-boot:run -Dspring-boot.run.profiles=dev` (starts PostgreSQL from `compose.yaml` automatically; Docker Desktop must be running) |
| Phase 3: whole stack | `docker compose up --build` (add `--profile observability` for Prometheus/Grafana) |

### Server logs (Phase 1)

The TCP server logs to the console and to `logs/baatcheet-tcp.log` in the current directory (rotated daily and at
10 MB, 7 days kept). Choose another directory with `java -Dbaatcheet.log.dir=D:\baatcheet-logs -jar …`
(the `-D` option must come **before** `-jar`).

## 6. Environment variables (Phase 2+)

Copy `.env.example` to `.env` (never commit `.env`).

| Variable | Example | Used by |
|---|---|---|
| `BAATCHEET_JWT_SECRET` | output of `openssl rand -base64 48` (Git Bash has openssl) | web app (required) |
| `POSTGRES_DB` / `POSTGRES_USER` / `POSTGRES_PASSWORD` | `baatcheet` / `baatcheet` / `change-me` | compose, web app |
| `SPRING_PROFILES_ACTIVE` | `dev` | web app |
| `BAATCHEET_EVENTS_MODE` | `local` or `redis` | web app (Phase 3) |

PowerShell alternative to openssl:
`[Convert]::ToBase64String((1..48 | ForEach-Object { Get-Random -Maximum 256 }) -as [byte[]])`
(fine for local dev; use a proper secret manager for anything real).

## 7. Troubleshooting

| Problem | Fix |
|---|---|
| `java` not recognized | Reopen terminal after install; check `PATH` contains `%JAVA_HOME%\bin`. |
| `mvnw.cmd` fails with "JAVA_HOME not found" | Set `JAVA_HOME` (section 1). |
| Port 5555 already in use | `Get-NetTCPConnection -LocalPort 5555 \| Select-Object OwningProcess` then stop that process, or run with `--port=6000`. |
| Testcontainers: "Could not find a valid Docker environment" | Start Docker Desktop; `docker info` must work. |
| Garbled Hindi/emoji in terminal | Use Windows Terminal; run `chcp 65001`; the client prints UTF-8. |
| Windows Firewall prompt when starting the server | Allow on *Private* networks only (Phase 1 has no TLS/auth). |
