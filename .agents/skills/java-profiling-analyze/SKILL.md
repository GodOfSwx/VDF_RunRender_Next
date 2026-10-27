---
name: 162-java-profiling-analyze
description: Analyze RunRender CPU, allocation, GC, and frame telemetry from existing probe reports, logs, or supplied JFR recordings, and prioritize evidence-backed performance fixes.
license: Apache-2.0
metadata:
  author: Juan Antonio Breña Moral
  version: 0.19.0
  adapted-for: VDF RunRender Next
---

# Analyze RunRender Profiling Evidence

Use for analysis of available performance evidence. Locate the relevant artifacts before requesting new recording sessions. Do not assume a `profiler/` directory or require an external commercial profiler.

## Find inputs

Inspect the source paths that exist and match the requested scene:

- `runtime/build/reports/`: probe results, process logs, screenshots, and test reports. Profiling evidence may be under `profiling-probe`, `panel-perf`, or `world-panel-perf`; inspect actual fields and timestamps.
- `core/build/reports/` and `core/build/test-results/`: tests and coverage; only treat a file as a performance measurement if it contains measured performance data.
- `logs/`, `run/logs/`, or the actual client working directory's logs.
- User-supplied JFR recordings, GC logs, thread dumps, or profiler exports.

Generated reports can be stale. Record the timestamp, code/build identity when available, JVM, scene, particle count, seed, settings, and warmup/sample duration. If evidence is missing, state which conclusion it prevents and propose the smallest useful measurement; continue analysis of the available evidence.

## Interpret correctly

`runtime/src/main/java/dev/vdfrunrender/diagnostics/VfxProfiler.java` records client-thread CPU durations for `LOCAL_TICK`, `NETWORK_TICK`, `PREPARE`, `SUBMIT`, `FLUSH`, and `RENDER`. Its rolling window contains up to 240 samples. It also reports frame counters and compute dispatch/fallback counts.

CPU submission/flush time is not GPU execution time. Flush count is not a count of every driver draw call; dispatch counts are not GPU timings. Check stage nesting before adding durations. Its `snapshot()`/`describe()` allocate on demand; account for diagnostic overhead when interpreting allocation samples.

Read [the analysis reference](references/162-java-profiling-analyze.md) for comparison rules and measurement limits.

## Deliver findings

For each material finding, cite an actual artifact and metric, describe the workload and uncertainty, distinguish observation from hypothesis, and propose a scoped validation step. Rank by likely user impact, confidence, and effort. Do not claim a cause or speedup from source inspection alone.

Return findings in chat by default. Write a report file only when requested or needed as a task deliverable, in the agreed location. Do not automatically create dated analysis/solutions documents. Starting clients, collecting recordings, modifying code, or installing tools requires that work to be within the user's authorized task; an analysis request does not by itself require any of them.
