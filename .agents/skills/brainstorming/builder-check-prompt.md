# RunRender Design Check

Use for a substantial design before implementing across module boundaries. Give the relevant specialist the user requirement, proposed design, affected paths, and verification plan. For a small change, perform this check directly.

Review the design against these questions:

- Does it deliver the requested behavior without unrelated features?
- Does Core retain pure simulation ownership, deterministic inputs, and platform independence?
- Are buffer ownership, steady-state allocation, lifecycle, checkpoints, and interpolation explicit?
- Do render changes preserve vanilla render shaders, UI/gizmos, and the existing compute fallback contract?
- Do network changes preserve server timing authority and client replay/late joins?
- Can the proposed tests or real probes demonstrate the behavior being claimed?

Return concrete gaps with affected paths and the consequences. Distinguish blocking correctness issues from optional simplifications. Do not require another user approval solely because a review occurred.
