---
name: brainstorming
description: Clarify RunRender feature behavior and architectural choices before implementation when requirements or tradeoffs are unclear. Handle small, fully specified changes directly.
---

# RunRender Design Decisions

Start from the user's requested outcome and the existing code. Read `AGENTS.md` and the affected Core, runtime, network, or authoring paths before choosing a design. Use the existing Java 21, Gradle, and NeoForge stack.

## Choose the amount of design needed

- For a concrete fix, documentation cleanup, or mechanical change, state the approach briefly and proceed within the user's authorization.
- For a new solver, protocol, renderer behavior, or feature spanning modules, identify the observable behavior, ownership, tradeoffs, and verification before implementation. Use [writing-plans](../writing-plans/SKILL.md) for the execution plan.
- Ask a focused question only when the missing answer changes correctness, scope, compatibility, or a consequential user choice. Continue independent investigation while waiting. Do not request design approval again when the user has already authorized the approach.

## RunRender design checklist

1. Identify which state belongs in pure `core/` and which needs the Minecraft bridge in `runtime/`.
2. Define deterministic inputs: seed, timeline, parameters, attachment data, and checkpoint behavior. Preserve server authority without server particle simulation.
3. Keep rendering on vanilla Minecraft render shaders. Respect the existing optional compute backend's fallback and OpenGL state restoration; see [runrender-quality](../runrender-quality/SKILL.md).
4. Plan buffer ownership, capacity growth, and reuse so steady-state tick/render work does not introduce heap allocation.
5. Preserve authoring panels, gizmos, parameter editing, pause/step/scrub, and late-join behavior relevant to the change.
6. Name the checks that will establish correctness. Distinguish deterministic unit tests, real client rendering, multiplayer parity, and hardware measurements.

Compare alternatives only when the tradeoff matters. State assumptions as assumptions. Avoid speculative abstractions or adding dependencies solely for a design exercise.

Keep the design in the conversation for ordinary work. Write a separate document only when requested or when a substantial task needs a shared execution artifact; do not create status/history files by default.

For substantial designs, use [builder-check-prompt.md](builder-check-prompt.md) for a bounded specialist review. For UI geometry or interaction choices that benefit from a visual, read [visual-companion.md](visual-companion.md).
