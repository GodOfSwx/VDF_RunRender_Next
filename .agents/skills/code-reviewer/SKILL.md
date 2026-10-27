---
name: code-reviewer
description: Review RunRender Java code, diffs, and pull requests for correctness, architecture, performance, and meaningful verification. Use for code reviews and focused quality audits.
license: MIT
metadata:
  author: https://github.com/Jeffallan
  company: https://synergetic.solutions
  version: "1.1.0"
  domain: quality
  triggers: code review, PR review, pull request, review code, code quality
  role: specialist
  scope: review
  output-format: report
  related-skills: runrender-quality, verification-before-completion
---

# RunRender Code Review

Review the requested scope against actual callers, tests, and current project requirements. An implementation report or old status document is a claim to verify. Keep review read-only unless the user also requests fixes.

## Workflow

1. Read the requested change and applicable `AGENTS.md`. Inspect the diff, relevant callers, and tests; summarize the intended behavior. Continue useful inspection when minor context is missing.
2. Trace correctness before style: simulation ownership and time, buffer lifetime, client/server authority, rendering state, and user-visible UI behavior.
3. Check affected constraints in [review-checklist.md](references/review-checklist.md). Read [common-issues.md](references/common-issues.md) for project failure patterns and [spec-compliance-review.md](references/spec-compliance-review.md) when comparing an implementation with requirements.
4. Verify claims using appropriate checks within the user's scope. For Java 21 on Windows, use the project Gradle wrapper or `dev.ps1`; inspect their current task mappings. Never launch game clients or hardware probes for a static-only review. Report checks not run and what remains unverified.
5. Report actionable defects with verified file/line evidence, trigger, and consequence. Separate demonstrated defects from questions and optional suggestions. Use [feedback-examples.md](references/feedback-examples.md) and [report-template.md](references/report-template.md) as aids, not mandatory empty sections.

## Project constraints

- Core stays platform independent. Check both source references and runtime dependencies with `:core:verifyCoreBoundary` when relevant.
- Runtime consumes Core state, adapts Minecraft 1.21.1/NeoForge, and preserves authoring panels, controls, gizmos, and marker overlays.
- Render passes use vanilla Minecraft shaders. Existing optional `Gl43ComputeBackend` uses compute GLSL; review fallback, state restoration, thread affinity, and resource ownership rather than treating it as a new render pass.
- Check active tick/render paths for allocations, unbounded buffers, and repeated expensive work. Allocation suspicion is not a measured bytes/frame or FPS result; qualify it and cite the hot path.
- Server owns playback timing and anchor lifecycle, clients replay deterministic simulation. Review seed, timeline, late joins, pause/seek/stop, and equal-age checkpoint comparisons for network changes.
- New formulas and solvers need deterministic Core tests. Select focused tests for changed behavior; full gates and real multiplayer/render probes depend on scope and applicable project rules.

Use [receiving-feedback.md](references/receiving-feedback.md) when acting on review comments. Do not expand an ordinary review into unrelated hardening, broad refactoring, external posting, or performance benchmarking.
