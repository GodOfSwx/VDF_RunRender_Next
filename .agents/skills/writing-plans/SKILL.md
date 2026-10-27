---
name: writing-plans
description: Plan multi-step RunRender changes across simulation, rendering, networking, and verification before implementation. Keep small, fully specified edits lightweight.
---

# RunRender Execution Plans

Read the relevant source, tests, `AGENTS.md`, and [runrender-quality](../runrender-quality/SKILL.md). Build on the user's accepted requirements and the existing implementation. Do not add another permission step for work already authorized.

## Plan contents

For a substantial change, state:

1. The concrete problem and resulting user-visible behavior.
2. Affected files and ownership: Core simulation, runtime/render integration, or network/API/tools.
3. Ordered tasks, dependencies, and a narrow handoff for each specialist. Give agents non-overlapping edit scopes where practical; perform dependent changes in sequence.
4. Deterministic regression tests to add before behavior changes, including relevant seeds, time boundaries, checkpoint/late-join cases, and numeric tolerances.
5. Allocation, buffer lifetime, vanilla render shader, compute fallback/state, and authoring UI constraints that the change touches.
6. Verification commands and the evidence each establishes. Use the current command matrix in `AGENTS.md`; mark real-client, multiplayer, allocation, and hardware checks separately.

Use a short checklist in the conversation for ordinary multi-step work. Create a plan file only when the user requests it or a long task requires one; use an agreed/current task location and avoid creating a historical documentation tree.

For a documentation-only edit, plan file removal, reference consistency, and skill validation. Do not invent Java tests or launch Minecraft to validate prose.

## Execution and handoff

- Follow the coordinator/specialist/QA responsibilities in `AGENTS.md` using the available collaboration tools. A review should verify the actual result and evidence independently.
- Do not require unavailable skill packages or commands to execute the plan. Local skills include [brainstorming](../brainstorming/SKILL.md), [test-driven-development](../test-driven-development/SKILL.md), [systematic-debugging](../systematic-debugging/SKILL.md), and [verification-before-completion](../verification-before-completion/SKILL.md).
- Inspect the workspace before assuming Git, a branch, a worktree, or a clean checkout exists. The current directory may be a source snapshot without `.git`. Preserve existing work and use supported worktree tools only when a suitable Git repository and the task require isolation.
- Reuse existing authorization. Ask only about unresolved requirements or an action that actually needs additional approval. A normal review handoff is not a reason to stop execution.
- Update the plan when evidence changes the approach. Finish with the resulting behavior, fresh verification evidence, and remaining limitations; do not create progress/history documents by default.
