---
name: systematic-debugging
description: Investigate RunRender bugs, test or build failures, unexpected rendering/network behavior, and measured performance regressions before selecting a fix.
---

# Systematic Debugging for RunRender

Establish a supported cause before changing behavior. Match investigation depth to the problem; a clear stack trace and a small reproduction may be enough. Keep a distinction between observations, hypotheses, and verified conclusions.

## Investigate

- Read the full relevant error, first failure, stack trace, and command exit status. Inspect recent changes and current configuration before relying on old logs.
- Reproduce with the smallest affected Java 21/Gradle test or existing probe. If reproduction is intermittent, record the seed, simulation age, timeline/control sequence, capacity, client role, and environment needed to compare runs.
- Trace the failing boundary: definition/API/payload → Core state and integration → reusable snapshot → Runtime attachment/interpolation → render submission. For build failures, trace wrapper/JDK/configuration/dependency/task inputs first.
- Compare with a working case in the repository. Identify which assumption differs; do not simultaneously change several unrelated variables.

For Windows, start from the repository and inspect `dev.ps1`/Gradle task mappings. Typical focused checks are:

```powershell
.\gradlew.bat :core:test --tests 'fully.qualified.TestClass' --offline --no-daemon --console=plain --max-workers=1
.\gradlew.bat :core:verifyCoreBoundary --offline --no-daemon --console=plain --max-workers=1
.\gradlew.bat :runtime:test --tests 'fully.qualified.TestClass' --offline --no-daemon --console=plain --max-workers=1
```

Honor user constraints such as static-only or no build/client/probe. Missing permission to run a live probe does not prevent useful source analysis; report the remaining uncertainty. Do not change global JDK/configuration merely to hide a local launch problem.

## Test a hypothesis

State the suspected cause and the observation that would support or disprove it. Prefer a failing behavioral test or controlled diagnostic over speculative edits. Keep diagnostics bounded and remove temporary instrumentation once it has served its purpose. Logging, stack capture, and temporary allocations can invalidate hot-loop measurements; measure again without them.

If a hypothesis fails, incorporate the result and inspect the next relevant boundary. Repeated failed fixes call for revisiting assumptions, shared state, and ownership; an arbitrary attempt count does not prove an architectural problem or require stopping authorized work. Ask the user when a real product/architecture decision or unavailable prerequisite blocks progress.

## Fix and verify

- Preserve Core purity, vanilla render shaders, existing compute fallback/state restoration, UI authoring tools, and server/client authority. Debugging does not authorize replacing a subsystem or removing controls.
- For changed simulation behavior, add a deterministic regression case that fails for the observed cause. Use the local [test-driven-development skill](../test-driven-development/SKILL.md) when implementing a feature or bug fix.
- Verify the focused reproduction and required project gates, then use [verification-before-completion](../verification-before-completion/SKILL.md) before claiming success. Do not quote old tests as fresh results.
- Headless tests establish logic/fallback contracts, not real GL correctness, visuals, GPU timings, or live LAN parity. Inspect probe prerequisites before launching clients. `dev.ps1 run` alone is a launch command.

## Supporting techniques

- [Root cause tracing](root-cause-tracing.md): follow a bad value or state backward to its source.
- [Defense in depth](defense-in-depth.md): place checks at meaningful trust/ownership boundaries after identifying the cause.
- [Condition-based waiting](condition-based-waiting.md): debug asynchronous readiness without arbitrary long sleeps.

When the cause is environmental or cannot be reproduced within scope, document the evidence, attempted checks, and precise next observation needed. Do not invent certainty or call an unverified workaround a fix.
