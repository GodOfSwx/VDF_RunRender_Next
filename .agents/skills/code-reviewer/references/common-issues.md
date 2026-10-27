# Common RunRender Failure Patterns

These are investigation leads, not findings without a concrete path and trigger.

## Integration ownership and time

Applying a compute result and then analytically integrating the same interval can advance particles twice. Skipping Core integration globally can instead bypass force fields or birth/death/trail events. Trace the actual component and interval ownership; compare equivalent CPU/fallback runs at the same effect age and seed. Do not infer the current lifecycle from an old SPH design diagram.

Late joins and paused parameter changes must reconstruct the same timeline. Comparing host and guest at the same wall-clock time can falsely report divergence; compare equal simulation ages and effect identities.

## Buffer lifetime and hidden allocation

```java
// Hypothetical hot-loop allocation to investigate:
for (int i = 0; i < count; i++) {
    Vec3 offset = new Vec3(xs[i], ys[i], zs[i]);
    consume(offset);
}
```

If this runs each frame, inspect whether primitive coordinates or existing reusable storage satisfy the consumer's ownership contract. Do not blindly share one mutable scratch object with a consumer that retains it. Count boxing, capturing callbacks, temporary collections, buffer growth, and snapshot allocation as well as explicit `new`.

An immutable diagnostic snapshot requested on demand differs from a snapshot allocated every particle update. Establish call frequency before assigning severity.

## GL state and compute fallback

Binding an indexed SSBO changes state beyond the current program. Restoring every binding to zero is not equivalent to restoring the previous buffer/range. Inspect success and exception paths, generic binding, indexed binding/offset/size, staging buffer positions, and program state. Headless JUnit fallback cannot establish real-driver state restoration or GPU timings.

Check optional compute availability and resource teardown without changing vanilla render shaders or introducing GPU types into Core. A failed GPU dispatch must not leave partly committed authoritative state before CPU fallback.

## UI and threading regressions

Moving rendering or resource access between threads can violate Minecraft/GL ownership. Removing a control to avoid an exception can silently break authoring workflows. Verify the affected browser, slider, scrubber, marker, or gizmo path, including reopen, resize, and world reload when relevant.

## Global test pollution

Tests that register a fake `ComputeBackend` or mutate global registries must restore state even after assertion failure. Use per-test ownership and `finally`/lifecycle cleanup appropriate to the existing API. A test that passes alone but fails in the suite needs ordering/state evidence, not a larger timeout.
