---
name: 162-java-profiling-analyze
description: Interpretation limits and comparison patterns for existing RunRender probe telemetry and Java profiling artifacts.
license: Apache-2.0
metadata:
  author: Juan Antonio Breña Moral
  version: 0.19.0
  adapted-for: VDF RunRender Next
---

# RunRender Performance Analysis Reference

## Evidence map

| Source | Useful evidence | Limits |
|---|---|---|
| `runtime/build/reports/profiling-probe/` | Existing `result.json`, process log, and captured images | Inspect the run and schema; generated output does not establish current-code performance |
| Other `runtime/build/reports/` probe directories | Scene-specific counters, results, and captures when present | A passing lifecycle/visual probe is not automatically a benchmark |
| `core/build/reports/`, test results | Test outcomes, coverage, any actual diagnostic measurements | Coverage and total suite time do not measure per-tick allocation or game FPS |
| Actual client logs | Startup, fallback, error, profiler output, and timestamps | Missing log entries may mean logging was disabled |
| Supplied JFR/GC logs/thread dumps | CPU samples, sampled allocations, GC pauses, thread state | Event settings, sampling, duration, and workload constrain conclusions |

Resolve filenames by listing the selected directory. Record missing metadata as unknown. Do not invent a build identity from report age, or copy old probe numbers into claims about a new implementation.

## VfxProfiler semantics

Check the current `runtime/src/main/java/dev/vdfrunrender/diagnostics/VfxProfiler.java` and its call sites before interpreting new fields.

- Durations use `System.nanoTime()` on the client thread. The six CPU stages are `LOCAL_TICK`, `NETWORK_TICK`, `PREPARE`, `SUBMIT`, `FLUSH`, and `RENDER`.
- Each stage has a separate rolling history of at most 240 samples. Average, p95, maximum, and sample count describe that window. A short run or small sample count cannot characterize a long session's tail latency.
- `RENDER` can include work measured by other render stages. Trace call sites before summing stage averages. Never add percentiles to infer an end-to-end percentile.
- Live and submitted particle counts, selected/culled effects, vertices, and flush calls explain workload. A reduced frame time caused by fewer visible particles is a quality/workload change, not evidence of a faster equivalent workload.
- Compute dispatches, GL dispatch calls, fluid invocations, and CPU fallbacks are counters. They do not measure device execution duration or utilization.
- `snapshot()` copies/sorts timing arrays and creates records/maps; `describe()` formats output. Separate this diagnostic work from the hot path being measured.

Low CPU `SUBMIT` or `FLUSH` times do not establish a GPU bottleneck or prove GPU work is cheap. A GPU conclusion needs suitable device timing evidence; otherwise present it as unconfirmed.

## CPU, allocation, GC, and threads

For CPU samples, identify the hot stack and thread, distinguish self from inclusive time, and account for waiting, JIT warmup, loading, and diagnostic overhead. Correlate a stack with a measured slow interval rather than equating a frequent method with the user's slowdown.

For allocations, distinguish object creation during definition loading, effect creation, capacity growth, checkpoint/snapshot export, and active simulation/render loops. Look for per-tick vectors, boxing, streams, varargs, capturing lambdas, and repeated array/list growth. Report bytes/op only when the recording or diagnostic actually provides a denominator.

The existing `:core:allocationProbe` and `:core:upgradeAllocationProbe` tasks measure selected diagnostic scenarios. Inspect their implementation and measurement support before reusing results. Warmup and per-thread allocation counters can strengthen a scoped zero-allocation claim; sampled JFR events alone cannot prove zero allocations. Core microbenchmark timings do not establish in-game FPS.

For GC, report collector, heap settings, duration, pause distribution, and workload where available. Correlate pauses with frame spikes; do not infer a memory leak from rising heap between collections. A leak claim needs retained-growth evidence across comparable cycles.

For threading, use repeated dumps or relevant JFR events to separate a transient wait from persistent contention. Check client-thread blocking and server/client ownership. The server handles timing and anchors; performance work must preserve deterministic Core replay and platform boundaries.

## Compare equivalent runs

Use the same scene, seed, simulation ages, active effect count, camera, resolution, quality/culling settings, JVM/heap, hardware, and sampling procedure. Note any difference that cannot be controlled. Separate startup/loading from steady state.

Report baseline and candidate sample counts, average/p95/max when supplied, allocation rate or bytes/op when measured, workload counters, and observed visual/correctness differences. A single screenshot supports appearance for that view; it does not establish all frames or shader-pack compatibility.

If the user authorizes an optimization, remeasure the original scenario after it and run the relevant correctness gates. Network/lifecycle changes may need the existing two-client probe to check equal-age Core state hashes. Do not launch that integration workload solely to analyze existing reports.

## Findings format

Use only the fields needed to explain the result:

- Observation: metric, unit, sample count, artifact path, and timestamp.
- Context: scene/build/JVM/settings known from the artifact; label unknowns.
- Interpretation: what the evidence supports, competing explanations, and confidence.
- Candidate change: affected layer and expected mechanism; label unmeasured benefits as hypotheses.
- Validation: smallest comparison that could confirm the improvement without degrading replay, visuals, UI, or allocation behavior.

Rank findings by observed user impact and confidence, then implementation effort. Impact/effort estimates help ordering; they are not measurements. Prefer one clear finding with adequate evidence over a catalog of speculative optimizations.
