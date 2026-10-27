# Evidence-Based Review Feedback

Examples below are hypothetical patterns. Replace locations with verified current lines before publishing a finding.

## Defect

> [P1] Restore indexed SSBO ranges after a fluid dispatch. The exception path resets binding 0 to zero while the caller may have bound a buffer range before dispatch. The next render operation then reads different state. Capture and restore the previous buffer, offset, and size, and exercise a dispatch failure on a real GL context before claiming driver-state safety.

This names the trigger, incorrect behavior, consequence, and focused remedy. Avoid reporting a defect merely because a method is long or an allocation appears outside the active loop.

## Regression coverage

> [P2] Cover a late join while paused after changing a parameter. Existing coverage starts two clients together, so it does not establish reconstruction of the paused parameter timeline. Assert identical state at the same effect age before and after resume.

Use this only if inspection confirms the coverage gap matters to the change. Do not demand every probe for unrelated edits.

## Performance qualification

> This render path constructs one temporary vector per submitted particle. Reusing coordinates may reduce allocation, but the patch has no allocation measurement yet. Check the active path with the existing allocation probe/JFR before quoting a bytes/frame or FPS improvement.

Distinguish static allocation evidence from measured performance. Avoid invented timings, counts, and hardware results.

## Questions and useful observations

> The new parameter is clamped in the packet decoder but accepted directly by the local API. Is the API intended to accept a wider range? Both paths reach the same solver, so this needs one documented contract.

> The change preserves reusable render buffers and keeps Minecraft-specific projection in Runtime; the focused determinism test covers the new Core formula.

Ask only when a real ambiguity remains. Mention a useful preserved invariant when it helps the reviewer; praise is optional. Do not block on naming or formatting preferences without a project requirement or concrete maintenance consequence.
