# Phase 1 stress test — 2026-11-29

**Task:** T1.14 · **Requirements:** NFR-01, NFR-03, NFR-04 · **Scenario:** LT-1 ([07-testing §5](../specs/07-testing-strategy.md#5-performance-and-load-tests))

## Summary

| Requirement | Target | Result | Verdict |
|---|---|---|---|
| **NFR-01** latency | 1,000 clients; p99 fan-out < 50 ms in a 100-member room | **p99 = 41.6 ms** at 0.2 msg/s per client (20,000 deliveries/s) | ✅ met |
| LT-1 load level | same, with every client sending 1 msg/s (100,000 deliveries/s) | p50 = 689 ms, p99 > 2 s | ❌ not met on this laptop — see [Bottleneck](#bottleneck) |
| **NFR-03** memory | 1,000 clients within `-Xmx512m` | live heap ≤ 49 MB, peak 158 MB, committed ≤ 194 MB | ✅ met (wide margin) |
| **NFR-04** correctness | no loss, same order for all members | **0 lost, 0 sequence gaps** in every completed run (up to 13.5 M deliveries) | ✅ met |

Capacity on this machine, with the load generator on the same laptop:

| Rate per client | Messages/s | Deliveries/s | p50 | p90 | p99 | p99.9 | max |
|---|---|---|---|---|---|---|---|
| 0.2 msg/s | 200 | 20,000 | 12.8 ms | 26.5 ms | **41.6 ms** | 55.2 ms | 78 ms |
| 0.5 msg/s | 500 | 50,000 | 48.3 ms | 85.3 ms | 240 ms | 371 ms | 793 ms |
| 1.0 msg/s | 1,000 | 100,000 | 689 ms | 1,134 ms | > 2,000 ms | > 2,000 ms | 8,387 ms |

The server stays **correct under overload** (nothing lost or reordered, no slow-consumer disconnects); it gets
**slower**, because the CPU is saturated and messages queue up.

## Setup

| Item | Value |
|---|---|
| Machine | Laptop, Intel Core i5-8250U (4 cores / 8 threads, 1.6 GHz base), 11.9 GB RAM |
| OS / JDK | Windows 11 Home · Eclipse Temurin 25.0.5 LTS · G1 GC (default) |
| Server | `java -Xmx512m -Xlog:gc:file=gc.log -jar baatcheet-tcp-server-0.1.0-SNAPSHOT.jar --max-connections-per-ip=5000 --rate.burst=100` |
| Load generator | `java -Xmx2g -cp baatcheet-tcp-server/target/test-classes dev.baatcheet.tcp.stress.StressClient --clients=1000 --rooms=10 --rate=<r> --duration=<s> --warmup=15` — a **separate JVM on the same laptop** |
| Topology | 1,000 clients, 10 rooms × 100 members, every member receives every message of its room (including its own) |
| Duration | 15 s warm-up (latencies ignored while the JIT compiles) + 120 s (1.0 msg/s) or 60 s (0.2, 0.5 msg/s) |

**Why `--rate.burst=100`:** with the CPU saturated, the generator's sender threads were sometimes delayed and then
sent several messages at once; the server's default limit (burst 10) correctly rejected them with
`E_RATE_LIMITED` (982 rejections in one run). That is the rate limiter working as designed, but it mixes a
client-side artefact into the latency numbers, so the burst was raised for the measurements.

## Method

- Each message is `L <System.nanoTime()> <senderId> <seq>`. Sender and receivers live in the same JVM, so
  `receive time − send time` is the true end-to-end fan-out latency (client send → server → every member).
- Latencies go into a 10 µs-bucket histogram up to 2 s (values above are reported as "> 2,000 ms").
- Every receiver checks that each sender's sequence numbers arrive as 0, 1, 2, … → detects loss *and* reordering.
- Server process sampled every 15 s (CPU time, working set, `jcmd GC.heap_info`); GC pauses from the GC log.
- The same tool runs in every build as `StressSmokeIT` (40 clients, 4 rooms, 5 msg/s, 4 s) with
  "nothing lost, nothing reordered" assertions.

## Resource usage (1.0 msg/s run)

| Time (s) | Server CPU (s) | Generator CPU (s) | Server working set | Heap used |
|---|---|---|---|---|
| 15 | 70 | 38 | 178 MB | 58 MB |
| 60 | 273 | 163 | 213 MB | 47 MB |
| 120 | 532 | 331 | 218 MB | 74 MB |

Steady state: **server ≈ 4.4 cores, generator ≈ 2.8 cores** of the laptop's 8 hardware threads (4 physical cores).
GC: 11 young pauses, average 12 ms, max 50 ms; live set after GC ≤ 46 MB. Server threads: ~40 OS threads for
1,000 connections (2,000 virtual threads run on 8 carrier threads).

## Findings and fixes made during the test

The test did its job: it found problems that no unit or integration test had shown.

1. **Connections refused during setup (fixed).** The first runs aborted with `Connection refused` after ~200 and
   ~270 clients. A probe showed that **Windows client editions cap the accept backlog at 200** (requesting 1,024 still
   queues only 200) and refuse further connections immediately. The server's accept loop also did the whole
   session setup (session, threads, logging) itself and stalled for ~230 ms under load, so the backlog overflowed.
   *Fix:* the accept loop now only accepts and hands each socket to a virtual thread; backlog raised to 1,024
   (effective 200 on Windows 11 Home). Setup now completes; the generator still needed 20–116 connect retries
   while opening 1,000 connections in ~8 s, which it reports.
2. **Encoding repeated per recipient (fixed).** Each of the 100 members of a room re-built and re-encoded the
   same line. *Fix:* `EventLines.wire()` encodes once per broadcast (per-thread memo, identity check) and every
   member's queue shares the same UTF-8 byte array.
3. **Writer path (improved).** JFR showed `BufferedWriter`/`StreamEncoder` (≈25 % of samples) and virtual-thread
   park/unpark (≈20 %) in the writer. *Fix:* the outbound queue now holds bytes; the writer drains every waiting
   line (`drainTo`) and flushes once. Correctness unchanged; CPU only slightly lower (see bottleneck).
4. **Rate limiting under client starvation (not a bug).** See *Setup*. With the default burst the server reports
   `E_RATE_LIMITED`; the generator now counts and reports server `ERR` lines.

### Run log

| # | Change before the run | Outcome |
|---|---|---|
| 1 | — | Aborted: client 183 refused (201 connected) |
| 2 | Connect retry in the generator | Aborted: client 274 refused after 10 retries → backlog probe, accept-loop analysis |
| 3 | Accept loop hands off to virtual threads, backlog 1,024 | Completed: 0 lost, p50 727 ms, server CPU 553 s |
| 4 | Encode once per broadcast | 800 deliveries "lost" = 8 rate-limited messages; CPU 548 s |
| 5 | 30 s run with JFR profiling | Hot methods in the writer path; 982 `E_RATE_LIMITED` |
| 6 | Byte queue + batched writer; burst 100 | Completed: 0 lost, 0 errors, p50 689 ms, CPU 536 s |
| 7–8 | Same build at 0.2 and 0.5 msg/s | p99 41.6 ms and 240 ms (capacity table above) |

## Bottleneck

At 100,000 deliveries/s the server spends ≈ **40 µs of CPU per delivered line**. After fixes 2–3 the remaining cost
is mostly outside Java code (JFR's Java samples no longer explain it): one socket write system call and one
writer wake-up per delivered line, on Windows. Running a 1,000-client generator on the same 4-core laptop takes
another ≈ 2.8 cores, so the machine is saturated and latency becomes queueing time.

What this does **not** show: how the server performs on its own hardware, on Linux, or with the load generator on
another machine. Those are follow-ups (below), not guesses in this report.

## Follow-ups

- **P-23 (PARKING-LOT):** re-run LT-1 with the generator on a second machine and/or on Linux to separate server
  cost from generator cost.
- **P-24 (PARKING-LOT):** write coalescing — let the writer wait up to ~1–2 ms to batch lines per system call
  (trades a small latency floor for throughput); measure with JFR native-method sampling.
- Re-evaluate NFR-01/LT-1 targets after P-23: the 1 msg/s × 100-member scenario (100 k deliveries/s) may be
  above what a laptop should be expected to sustain with a co-located generator.

## Reproduce

```powershell
.\mvnw.cmd install                                   # builds the server jar and the generator (test classes)
java -Xmx512m -Xlog:gc:file=gc.log -jar baatcheet-tcp-server\target\baatcheet-tcp-server-0.1.0-SNAPSHOT.jar `
     --max-connections-per-ip=5000 --rate.burst=100
# second terminal
java -Xmx2g -cp baatcheet-tcp-server\target\test-classes dev.baatcheet.tcp.stress.StressClient `
     --clients=1000 --rooms=10 --rate=0.2 --duration=60 --warmup=15
```
