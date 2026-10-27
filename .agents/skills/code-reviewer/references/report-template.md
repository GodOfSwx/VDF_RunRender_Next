# Review Report Guidance

Lead with concrete findings, ordered by severity. Omit empty sections and boilerplate checklists. For a small review, a short paragraph and one or two findings can be sufficient.

Each actionable finding should contain:

- A concise title and priority.
- A verified file/line location close to the defect.
- The input or lifecycle condition that triggers it.
- The resulting incorrect behavior and practical impact.
- A focused correction or regression case when it clarifies the remedy.

| Priority | Meaning |
|---|---|
| P0 | Broad, immediate breakage or critical risk with no special assumptions. |
| P1 | Serious correctness, crash, authority, data corruption, or compatibility defect needing prompt correction. |
| P2 | Bounded but meaningful defect or demonstrated performance regression. |
| P3 | Low-impact issue worth fixing when scope permits. |

Severity follows demonstrated impact, not the number of changed lines. Keep speculative concerns as qualified questions rather than confirmed defects.

## Example structure

1. `[P2] Preserve the paused timeline during late join` — verified location, triggering control sequence, mismatch, and remedy.
2. Other findings, if present.

Then state what was inspected and what verification actually ran. For example: “Reviewed the network diff and callers; focused JUnit command passed. Two-client probe was not run, so live LAN behavior remains unverified.” Substitute actual evidence; this is not a result to copy.

If no actionable defects are found, say so and identify material verification limits. A static review cannot certify FPS, zero allocation, shader-pack compatibility, or real GPU behavior. Provide an approve/request-changes verdict only when requested or useful, and keep it consistent with the findings. Do not post the report externally without authorization.
