# Validation at Meaningful Boundaries

After tracing a bug, fix its source and check whether another supported entry path can violate the same invariant. Add checks where trust, ownership, or context changes. Repeating every validation at every method adds overhead and can hide the actual contract.

## RunRender boundaries

| Boundary | Appropriate checks |
|---|---|
| Definition/API/network input | Finite values, valid ranges, bounded counts, required identifiers, and consistent public contracts. Reject malformed input before authoritative mutation. |
| Core solver/store | Count/capacity and integration interval invariants; no platform dependencies. Prefer validated setup and cheap existing invariants over repeated expensive work per particle. |
| Runtime/GL dispatch | Correct thread/context, supported optional backend, buffer sizes, complete state restoration on success/failure, and a safe CPU fallback contract. |
| Playback lifecycle | Valid anchors/dimensions, deterministic timeline controls, cleanup on stop/disconnect/reload, and no server particle simulation. |
| Tests and diagnostics | Independent ownership and cleanup of global state; bounded evidence that does not invalidate allocation/performance results. |

## Example: malformed particle count

If an invalid packet count reaches a buffer operation, trace the decoder and all local API entry paths. Bound external input before allocating or mutating state. Keep a solver-side capacity invariant if trusted internal callers can also supply the count. Add behavioral regression tests for relevant entry paths; do not add redundant checks solely to increase the number of layers.

## Failure behavior

Choose a consistent response for each boundary: reject invalid input, fail the operation with context, or use a documented fallback. Do not silently clamp a broken internal invariant, catch every exception and continue with partial authoritative state, or erase the error by disabling UI/network functionality.

For GL resources, validation alone is insufficient: inspect ownership and restoration in `finally`, cleanup after partial initialization, and close thread affinity. Headless tests can cover control flow but real-driver claims require a real context. Report which evidence exists.
