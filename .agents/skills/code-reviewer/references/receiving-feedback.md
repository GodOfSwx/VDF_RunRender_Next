# Acting on Review Feedback

Verify the comment against the current diff, callers, tests, and applicable requirements before editing. Feedback is evidence to evaluate, not automatic authority to expand the task.

1. Identify the claimed trigger and consequence. Inspect the relevant path rather than reacting only to the proposed solution.
2. Reproduce or establish the defect from code. Separate a demonstrated bug from a style preference, coverage suggestion, or uncertain hypothesis.
3. Apply the smallest coherent correction within the user's scope and verify affected behavior. Related fixes may share a commit; there is no requirement for one commit per comment.
4. Respond with the change and evidence, or explain a disagreement with concrete code/test references. Ask for clarification only when the unresolved decision matters.

## Project examples

- “Remove all GLSL” may conflate vanilla render passes with the existing optional compute backend. Check current shader policy and the affected pipeline before removing functionality.
- “Move this vector helper to Core” is reasonable only if its contract can stay independent of Minecraft/JOML and does not move camera or world adapters across the boundary.
- “Reuse this object” must respect ownership. A scratch buffer is unsafe when a queued consumer retains it.
- “This belongs to Core” may confuse the type's declaring module with its lifecycle owner. Core declares the snapshot types — `FrameBuffer` nested in `CoreEffectInstance`, plus `MeshFrameBuffer` and `CoreFrameInterpolator` as separate Core classes — while `VdfInstance` allocates, swaps, and prepares `previous`/`current`. Verify both roles before moving or relabelling.
- A reviewer-supplied `Class.method` reference still needs its own check: confirm the declaration exists at the cited lines and that the named caller actually has that direction. Accept the substance, re-verify the wording.
- A declared API is not a production edge. Confirm an actual call site in `src/` before asserting that one class calls another; an optional or test-only method does not create a runtime relationship.
- “Increase the probe timeout” needs evidence that progress is healthy. A missing client result may instead reflect a launch failure, stale launch arguments, or a wrong JDK path.

Use technical responses such as “Added the missing range restoration and a regression case; the focused test passed. Real-driver verification remains pending.” State only what actually happened. Avoid automatic agreement, forced praise, broad rewrites, or stronger completion claims than the verification supports.

Adapted from the receiving feedback approach in obra/superpowers by Jesse Vincent, MIT License.
