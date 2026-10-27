---
name: verification-before-completion
description: Verify RunRender completion claims with fresh command results and actual artifacts, choosing unit checks, builds, real probes, or document validation to match the change.
---

# Verify Before Reporting Completion

Read `AGENTS.md` and choose the checks that establish the claimed result. Run them after the final relevant edit, inspect the complete result and exit status, and report failures or unavailable checks accurately. An agent's report, an old log, or a test stub is not independent evidence.

## Match evidence to the change

| Change or claim | Required evidence |
|---|---|
| New formula, solver, simulation fix | Deterministic regression test, relevant Core tests, project gate |
| Core isolation | `:core:verifyCoreBoundary` or `:core:check` |
| Java/runtime behavior change | `powershell.exe -File dev.ps1 test` (Core check, runtime tests, JAR) |
| Runtime JAR built | `powershell.exe -File dev.ps1 build`, exit status and produced JAR |
| Rendering/UI works | Relevant real client probe or interaction evidence in addition to tests |
| Multiplayer/lifecycle parity | Relevant two-client probe, fresh results, enough shared checkpoints, controls/late joins |
| Allocation or speed improvement | Comparable measured before/after workloads, warmup, backend and hardware details |
| Markdown/skill-only cleanup | Deleted paths absent, retained references valid, frontmatter/skill validation, content review |

For documentation-only changes, do not launch Minecraft or add implementation-mirroring unit tests. If documentation contains a command, confirm it matches the current script/task; describing it accurately does not prove that the application passes it.

## Read results precisely

- Report the commands run, their actual exit status, and material warnings/failures.
- Distinguish tests executed from Gradle `UP-TO-DATE`/`FROM-CACHE`; use `--rerun-tasks` when a fresh execution is needed for a regression or benchmark claim.
- Inspect the final changed content. When Git is available, review its diff; otherwise compare the affected files with the planned scope and inspect actual files directly. Do not assume this workspace contains `.git`.
- A green suite does not prove visual quality, zero allocation, shader-pack compatibility, physical GPU performance, or requirement completeness.
- Inspect GPU tests and probes for CPU fallback/skips before claiming hardware coverage. `VfxProfiler` exposes CPU stages and compute counters; it does not currently expose dedicated GPU upload/dispatch/readback timing stages.
- `dev.ps1 run` launches the client; it is not an automated success gate. See [runrender-quality](../runrender-quality/SKILL.md) for explicit probe commands and prerequisites.

If a check fails, use [systematic-debugging](../systematic-debugging/SKILL.md) and continue within the authorized scope. If the environment prevents a check, identify the missing prerequisite and state the narrower evidence that was obtained. Do not mark an unverified behavior as fixed.
