---
name: 131-java-testing-unit-testing
description: Write or review RunRender Java 21 unit tests with the existing Gradle and JUnit 5 setup, especially deterministic simulation, numerical boundaries, and checkpoint replay.
license: Apache-2.0
metadata:
  author: Juan Antonio Breña Moral
  version: 0.19.0
  adapted-for: VDF RunRender Next
---

# RunRender Java Unit Tests

Use the existing JUnit Jupiter assertions and parameterized tests. The project uses Gradle, Java 21, and JUnit 5; adding AssertJ, Mockito, or nullness libraries is optional and needs a concrete benefit to the requested work.

## Choose the boundary

- Put engine math, solvers, particle state, seeds, and replay tests in `core/src/test/java/dev/archetype/vfx/core/` or its matching subpackage. Keep these tests independent of Minecraft, NeoForge, LWJGL, JOML, and runtime classes.
- Put platform adapters, render submissions, networking, and UI contract tests in `runtime/src/test/java/dev/vdfrunrender/`. Prefer existing fakes or recording consumers over introducing a mocking framework.
- A unit test cannot establish real client visuals, shader compatibility, multiplayer parity, or end-to-end frame performance. Identify any integration evidence needed by the changed behavior.

## Test behavior

For a bug, reproduce the failing behavior first. For new simulation behavior, derive a numerical expectation or invariant before implementing it. Use fixed seeds, explicit time steps, and independent expected values. Keep fixture setup outside any measured hot loop.

Cover the boundaries affected by the change: empty or exhausted buffers, zero-length paths, capacity limits, activation/expiry ticks, invalid input, checkpoint restore, or late-join reconstruction. Choose relevant cases rather than applying every case to every test. Compare exact values for bit-identical replay contracts; justify tolerances for numerical methods.

Keep tests independent and package-private. Test public or package-visible behavior instead of using reflection. Avoid tests of trivial getters, source text, or private structure that detect only intentional refactors.

Read [the reference](references/131-java-testing-unit-testing.md) when choosing numerical, replay, or allocation checks.

## Verify

Run the narrow affected test while iterating, for example:

```powershell
.\gradlew.bat :core:test --tests 'dev.archetype.vfx.core.DistortionKinematicsTest' --offline --no-daemon --console=plain --max-workers=1
```

Replace the class with the actual affected test; use `:runtime:test` for runtime tests. Before declaring an implementation complete, run the repository gate:

```powershell
powershell.exe -File dev.ps1 test
```

This gate runs `:core:check`, `:runtime:test`, and `:runtime:jar`; Core check includes boundary and coverage verification. Report failed checks or unavailable dependencies precisely. Investigate compilation failures within the authorized task; do not require the user to fix unrelated build failures before you can inspect tests or explain findings.
