---
name: 131-java-testing-unit-testing
description: RunRender examples for JUnit 5 numerical boundaries, deterministic replay, and measured allocation checks.
license: Apache-2.0
metadata:
  author: Juan Antonio Breña Moral
  version: 0.19.0
  adapted-for: VDF RunRender Next
---

# RunRender Test Patterns

## Numerical expectations

Use the existing Jupiter assertions. Literal expectations derived from a known geometry or equation make failures interpretable. A tolerance should follow the solver's scale and error budget; do not widen it solely to make a failure disappear.

This example uses the existing `Model.Vec3` API. It belongs in the Core test package and needs no additional testing library:

```java
package dev.archetype.vfx.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.junit.jupiter.api.Assertions.*;

class VectorContractTest {
    @Test
    void normalizesThreeFourVectorAndPreservesDirection() {
        var result = new Model.Vec3(3, 4, 0).normalize();

        assertEquals(0.6, result.x(), 1e-12);
        assertEquals(0.8, result.y(), 1e-12);
        assertEquals(0.0, result.z(), 0.0);
        assertEquals(1.0, result.length(), 1e-12);
    }

    @Test
    void zeroDirectionStaysFinite() {
        assertEquals(Model.Vec3.ZERO, Model.Vec3.ZERO.normalize());
    }

    @ParameterizedTest
    @ValueSource(doubles = {
        Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY
    })
    void rejectsNonFiniteCoordinate(double coordinate) {
        assertThrows(CoreException.class,
            () -> new Model.Vec3(coordinate, 0, 0));
    }
}
```

Adapt this shape to the changed contract; do not add duplicate vector tests just to follow the example. For physics, useful invariants include finite state, fixed anchors, constraint error, and conservation within a justified error budget. An analytic result should complement comparisons between two implementations: both implementations can share the same bug.

## Seeds and replay

Existing examples of checkpoint and particle replay are in `core/src/test/java/dev/archetype/vfx/core/CheckpointDeltaTest.java`. Use a small fixture exercising the changed feature and follow this shape:

1. Start independent instances from the same definition, parameters, origin, and seed. Set the seed before advancing; do not rely on a shared global RNG.
2. Advance through the same explicit steps. Ensure the fixture actually emits particles or activates the solver; empty snapshots can make a replay test pass vacuously.
3. Compare count, particle identities, positions, velocities, and lifecycle state relevant to the contract. Compare checkpoint JSON semantically when field order is irrelevant.
4. Save a checkpoint, advance, restore, and advance again through the same input sequence. Compare the replayed result to the saved expected state.
5. For a changed timeline boundary, test immediately before, at, and after that boundary. Exercise parameter updates, pause/resume, seek, or RNG restoration only when the feature depends on them.

Do not assume different seeds must always produce different outputs; test that only for a fixture with a specified random influence. Do not equate host and guest wall-clock times: multiplayer replay compares equal simulation age.

## Buffers and Core boundary

For reusable output buffers, test observable contents after reuse: a smaller frame must not expose stale entries from a larger previous frame, capacity growth must retain valid data, and reading a prior published frame must respect its documented lifetime. Assert the live range unless cleared tails are part of the contract.

The existing `:core:verifyCoreBoundary` task checks production sources and the Core runtime classpath for platform dependencies. Use it to verify the architectural boundary; do not replace it with tests that grep Java source. Tests under Core must also remain platform-independent.

```powershell
.\gradlew.bat :core:check --offline --no-daemon --console=plain --max-workers=1
```

## Allocation and performance

Keep setup, array creation, checkpoint creation, assertions, and diagnostic snapshots outside the measured active `tick()`/`render()` region. Reuse frame buffers there. Review hidden boxing, streams, varargs, capturing lambdas, and temporary vectors in production hot paths.

The project provides diagnostic tasks:

```powershell
.\gradlew.bat :core:allocationProbe --offline --no-daemon --console=plain --max-workers=1
.\gradlew.bat :core:upgradeAllocationProbe --offline --no-daemon --console=plain --max-workers=1
```

Use them when allocation is part of the requested work, after checking their covered scenarios. Warm up before sampling and report bytes/op with the measured scenario, iteration count, and measurement support. A diagnostic microbenchmark is not a unit-test timing threshold or proof of Minecraft FPS. No sampled allocation stack in a JFR recording is not proof of zero allocation.

## Review checklist

- Name the behavior or realistic defect each test catches.
- Derive expected values without calling the same production helper as the result.
- Use independent state, stable inputs, and fixed seeds.
- Preserve deterministic Core tests; isolate platform dependencies in Runtime.
- Keep plain JUnit assertions unless another library materially helps.
- Verify the affected behavior and run `powershell.exe -File dev.ps1 test` before claiming an implementation passes. For a documentation-only skill edit, validate the skill and references; do not launch unrelated game probes.
