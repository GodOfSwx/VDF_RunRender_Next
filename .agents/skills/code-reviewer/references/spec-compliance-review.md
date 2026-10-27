# Spec Compliance Review

Determine the requested outcome before spending time on style. Requirements and quality can be reviewed together when that makes the change easier to understand; no separate review ceremony is required.

## Build a small requirement map

For substantial changes, map each requested behavior to implementation, tests, and remaining evidence. Use the user's current instructions first, then applicable project rules. Treat old plans/status reports as historical context and check whether later instructions supersede them.

| Example requirement | Evidence to seek |
|---|---|
| New Core formula | Engine-independent implementation plus deterministic boundary/known-result tests. |
| Preserve UI authoring | Existing controls remain reachable and their affected behavior is verified. |
| Deterministic late join | Same seed and timeline; equal-age paused/resumed state checks; live probe if in scope. |
| Vanilla rendering compatibility | Changed render passes keep vanilla shader states; existing compute is reviewed separately for fallback/state restoration. |
| Performance improvement | Comparable workload, environment, metric, sample count, and fresh measurement. |

Distinguish three kinds of gaps:

- **Missing behavior:** a requested path, boundary, or error case is absent.
- **Conflicting implementation:** code behaves differently from the current requirement or project architecture.
- **Unverified claim:** implementation exists but the stated hardware, multiplayer, visual, or allocation result lacks evidence.

An unrequested abstraction is not automatically defective. Report added scope when it changes behavior, creates a concrete maintenance cost, or conflicts with the task. Resolve routine details using nearby conventions; ask only when ambiguity materially affects the outcome.

## Reporting

For example: “The fluid asset and split counters exist, but the proposed GPU timing stages are absent from `VfxProfiler.Stage`. Describe GPU timing as pending rather than implemented.” Verify current files and lines before using this example.

Do not mark a milestone complete solely because a class or asset exists. Conversely, do not describe implemented work as entirely planned when only live verification remains. If the user requests static inspection, provide the evidence map and limits without running prohibited probes.

Adapted from the spec compliance approach in obra/superpowers by Jesse Vincent, MIT License.
