# Meaningful RunRender Tests

Read when writing tests, choosing expected values, adding doubles, or measuring allocations.

## Test an observable contract

Name the production fault that should make the test fail: wrong integration, lost state, incorrect phase timing, an excluded collision, stale buffers, bad geometry, or dropped network control. Assert the consumer-visible outcome. Getters, constants, and forwarding methods need separate tests only when they enforce a meaningful contract.

Derive expected values independently. Do not use the implementation or its helper to compute both sides of an assertion. For example, a constant-velocity fixture can derive displacement by hand, while a solver test can check conservation, convergence, or a trusted independent reference.

Use literal fixtures and explicit tolerances for floating-point math. Record why a tolerance is appropriate; do not widen it just to hide a failure. Exact hash comparisons are useful for deterministic replay on the same intended backend/environment, while CPU/GPU numerical comparisons may need justified tolerances.

## Exercise real simulation and boundaries

- Prefer real Core objects, fixed seeds, and explicit tick durations. Keep `tests/core/java/` free of Minecraft/platform dependencies.
- Test zero/one/many particles, birth/death at boundaries, pause/resume, seeking, checkpoints, independent instances, and reused buffers when they affect the change.
- For network code, test the emitted payload, timing, lifecycle, and replay results. Use actual two-client probes for parity and late joins.
- For rendering, distinguish geometry/vertex tests from visible in-game evidence. CPU fallback does not prove that GPU dispatch or shader-pack interoperability worked.
- Use JUnit 5 assertions already present. A small fake at a platform boundary is often sufficient; add a mocking dependency only for a concrete need.

A fake must preserve the relevant side effects and realistic data shape. Verify interactions only when ordering, arguments, or counts are part of the boundary contract. Avoid tests that merely prove the fake itself was called.

Keep test-only setup and cleanup in test utilities. Production lifecycle methods such as `close()` should exist because production owns the resource, not solely to make a test convenient. Restore registry/global state between tests and clean up native resources on all exits.

## Allocation and performance evidence

Warm up before measuring steady state, preallocate the measured fixture, and record the workload, backend, thread, and measurement window. Keep test assertions, snapshots, logging, and report formatting outside the measured loop. A test that exercises CPU fallback cannot establish GPU allocation or timing claims.

Do not assert exact source lines, private field layout, implementation-specific names, or that a removed symbol stays removed. For scripts, run controlled inputs and assert outputs/exit status. For skills, validate structure and references, then review representative decisions when the change is substantial. Human prose does not need synthetic unit tests.

Before finishing, consider whether wrong signs, off-by-one ticks, missing state commits, stale buffers, or skipped controls would fail the tests. Remove assertions that only duplicate implementation and add checks for any material uncovered behavior.
