# Root Cause Tracing

Trace a failing value or state backward through its callers until the violated assumption is explained. The frame where an exception occurs is not necessarily the source.

## RunRender tracing questions

| Symptom | Trace backward through |
|---|---|
| Particle position jumps | Submitted vertex → interpolated snapshot → previous/current buffer swap → integration interval → emitter birth/state ownership. |
| Client hashes differ | Equal effect identity/age → seed/timeline/parameters → received Start/Control → server scheduled time and late-join reconstruction. |
| Render state changes after compute | Caller state → dispatch success/failure → indexed SSBO range/generic binding/program capture and restoration → init/resize/close ownership. |
| Test passes alone, fails in suite | Failing assertion → shared registry/backend state → prior test mutation → cleanup after exceptions. |
| Probe never produces a report | Process exit/log → JDK and launch arguments → compiled probe/main resources → Gradle property and selected source sets. |

These are routes for investigation, not established causes. Inspect current call chains before applying them.

## Example: apparent particle double integration

Observe one particle at a known seed, birth time, and target age. Follow the authoritative store update into the snapshot, then identify every solver touching that particle during the interval. Check whether a compute commit advances the integrated-time marker, whether Core subsequently integrates that interval, and whether births/deaths shorten the live interval. Compare with a known-good CPU path using the same inputs.

The right correction depends on ownership: a blanket integration skip may hide the jump while breaking ordinary particles or trails. Fix the cause at the component/interval boundary and cover it with a deterministic test.

## Evidence collection

Use existing counters/logs first. Add bounded diagnostics only where a missing observation prevents distinguishing hypotheses. Record identifiers, counts, effect time, and the relevant caller; avoid dumping all particle data or environment secrets. Keep expensive stack capture outside steady-state loops or enable it for a single controlled event.

For test contamination, run the failing test alone, then with suspected predecessors; reduce the set until the state mutation and cleanup gap are identified. Use Gradle test filtering and JUnit lifecycle checks; this investigation does not require Bash or a separate test runner.

If the call chain ends at an unavailable external input, record that boundary and the data needed to continue. Do not patch the last observable symptom as though the origin were proven. Use [defense-in-depth.md](defense-in-depth.md) when independent entry paths need guards.
