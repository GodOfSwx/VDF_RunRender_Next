---
name: test-driven-development
description: Use test-first deterministic regression coverage for RunRender features, bug fixes, and simulation behavior changes before modifying production code.
---

# RunRender Test-Driven Development

Write a regression test for the behavior being introduced or fixed, run it to observe the expected failure, implement the smallest appropriate change, then rerun and refactor while green. Follow [writing-good-tests.md](writing-good-tests.md) when designing expectations or test doubles.

## Scope

- New math, solvers, state transitions, protocol behavior, and nontrivial render geometry need observable coverage. Core formulas and solvers require deterministic JUnit 5 tests before completion.
- Use existing tests to protect behavior-preserving refactors; add a test when an important contract is unprotected.
- Documentation cleanup, mechanical configuration edits, generated assets, trivial forwarding, and throwaway experiments do not require artificial unit tests. Validate the artifact or relevant consumer instead. Do not ask for an exception when the task already authorizes such work.
- For a client-only visual defect, combine a focused geometry/lifecycle regression when feasible with a real client probe. A unit test alone cannot establish visual correctness.

## Red, green, refactor

1. Reproduce the defect or specify one independent expected result using Java 21/JUnit 5. Name the real production fault the test should catch.
2. Run the focused test with the Gradle wrapper. An assertion failure should demonstrate the missing behavior; compiler errors, unavailable native libraries, and bad fixtures are different failures and must be reported accurately.
3. Change production code in the module that owns the behavior. Preserve Core purity, deterministic replay, reuse of buffers, and runtime/UI boundaries.
4. Rerun the focused test, then the relevant surrounding tests. Refactor only while preserving the tested behavior.
5. For Java or runtime behavior changes, run the project gate `powershell.exe -File dev.ps1 test`. Add real probes when required by the affected behavior, and report any failure or missing environment separately.

Do not delete the user's existing work to recreate a ceremonial test-first sequence. If implementation already exists, prove a new regression test distinguishes the faulty and corrected behavior using a controlled temporary change or isolated copy, then restore the intended result.

## Commands from the project root

```powershell
# Example: an existing deterministic Core regression class.
.\gradlew.bat :core:test --tests 'dev.archetype.vfx.core.CorePlaybackTimelineTest' --offline --no-daemon --console=plain --max-workers=1

# Core verification includes the platform boundary and configured coverage checks.
.\gradlew.bat :core:check --offline --no-daemon --console=plain --max-workers=1

# Project gate: Core check, runtime tests, runtime JAR.
powershell.exe -File dev.ps1 test
```

Replace the example class with the relevant test. Use `:runtime:test --tests '<fully qualified test class>'` for runtime coverage. Use `--rerun-tasks` when a previous cached/up-to-date result cannot demonstrate the red/green transition.

The wrapper needs JDK 21 and cached dependencies for `--offline`; `dev.ps1` locates the JDK and sets project-local temporary paths. Follow the current build configuration instead of adding Maven or a new test library.

Keep fixed seeds, hand-derived expectations, numerical tolerances, independent instances, and explicit timelines. Avoid wall-clock sleeps for simulation progress, tests that only inspect source text, and reflection-based assertions on private state.
