package dev.archetype.vfx.core.v2;

import dev.archetype.vfx.core.v2.collision.SweptBladeCutter;
import dev.archetype.vfx.core.v2.collision.V2ContinuousCollider;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class V2RodInstanceTest {

    @Test
    void testV2RodInstanceChainLifecycleAndTubeVbo() {
        V2RodInstance instance = new V2RodInstance(16, 16, 6);
        instance.initChain(5, 2.0, 1.0, 0.05, true);

        assertEquals(5, instance.rod.nodeCount);
        assertEquals(4, instance.rod.segmentCount);
        assertEquals(3, instance.rod.junctionCount);

        // 4 segments * 6 radial * 2 triangles = 48 triangles
        assertEquals(48, instance.getActiveTriangleCount());
        assertEquals(144, instance.getIndexCount());

        // Add capsule collider
        instance.addCollider(V2ContinuousCollider.capsule(-1, -1, 0, 1, -1, 0, 0.2, 0.3, 0.0));

        // Step simulation for 10 frames
        for (int i = 0; i < 10; i++) {
            instance.step(0.016);
        }

        FloatBuffer vb = instance.getVertexBuffer();
        IntBuffer ib = instance.getIndexBuffer();

        assertNotNull(vb);
        assertNotNull(ib);
        assertEquals(instance.getActiveVertexCount() * 8, vb.remaining());
        assertEquals(instance.getIndexCount(), ib.remaining());

        // Verify normal vectors are unit length
        for (int i = 0; i < instance.getActiveVertexCount(); i++) {
            int offset = i * 8;
            float nx = vb.get(offset + 3);
            float ny = vb.get(offset + 4);
            float nz = vb.get(offset + 5);
            float len = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
            assertEquals(1.0f, len, 1e-4f, "Tube normal must be normalized");
        }
    }

    @Test
    void testV2RodInstanceTreeGenerationAndSlicing() {
        V2RodInstance instance = new V2RodInstance(32, 32, 6);
        // Tree: depth 2, branch factor 2
        instance.initTree(2, 2, 0.8, 1.0, 0.04, true);

        assertTrue(instance.rod.segmentCount > 4, "Tree must generate multiple branches");
        assertTrue(instance.rod.junctionCount > 2, "Tree must generate junction hinges");

        int initialTris = instance.getActiveTriangleCount();
        assertTrue(initialTris > 0);

        // Blade sweeps across the trunk at y = -0.5
        SweptBladeCutter blade = new SweptBladeCutter(-1.0, -0.5, 0.5, 1.0, -0.5, 0.5);
        blade.updateBlade(-1.0, -0.5, -0.5, 1.0, -0.5, -0.5);

        int cutCount = instance.slice(blade);
        assertTrue(cutCount > 0, "Blade must slice rod branch");

        // Step simulation: active triangle count should decrease (severed segment geometry eliminated)
        instance.step(0.016);
        assertTrue(instance.getActiveTriangleCount() < initialTris, "Severed segment must reduce tube triangles");
    }

    @Test
    void testV2RodInstanceSnapshotSaveAndRestore() {
        V2RodInstance instance = new V2RodInstance(16, 16, 6);
        instance.initChain(4, 3.0, 1.0, 0.05, true);

        // Deflect node 3 to trigger pendulum motion
        instance.rod.posX[3] += 0.8;

        // Step a few frames to let it move
        for (int i = 0; i < 5; i++) {
            instance.step(0.016);
        }

        // Save snapshot
        V2RodInstance.Snapshot snapshot = instance.saveSnapshot();
        assertNotNull(snapshot);
        assertNull(snapshot.materialState,"Scalar snapshots must not allocate unused material-frame state");
        assertTrue(snapshot.estimatedBytes() > 0);

        double savedX = instance.rod.posX[3];
        int savedTris = instance.getActiveTriangleCount();

        // Step further
        for (int i = 0; i < 10; i++) {
            instance.step(0.016);
        }
        assertNotEquals(savedX, instance.rod.posX[3], 1e-4);

        // Restore snapshot
        instance.restoreSnapshot(snapshot);
        assertEquals(savedX, instance.rod.posX[3], 1e-9, "Restored X position must match snapshot");
        assertEquals(savedTris, instance.getActiveTriangleCount(), "Restored triangle count must match snapshot");
    }

    @Test
    void testV2RodInstanceInitFromSpecAndTearing() {
        dev.archetype.vfx.core.RodSpec spec = new dev.archetype.vfx.core.RodSpec(
                5, 2.0, 1.0, 12, 0.0, 0.01, 0.0, 0.0, 1.0, 0.0, 1.0,
                new dev.archetype.vfx.core.Model.Vec3(0, -1, 0),
                new dev.archetype.vfx.core.Model.Vec3(0, -9.81, 0),
                java.util.List.of(), java.util.List.of(),
                new dev.archetype.vfx.core.SoftBodySpec(0.03, false, 0.1, false, true, 1.5, 0.0, 0.0, ""),
                null, true, 8, 0.03, 1, 2, true
        );

        V2RodInstance instance = new V2RodInstance(16, 16, 8);
        instance.initFromSpec(spec);

        assertEquals(5, instance.rod.nodeCount);
        assertEquals(4, instance.rod.segmentCount);
        // Authored tear_strain 1.5 (stretch ratio) converts to relative 0.5 at the
        // V2RodInstance boundary (G1-CONTRACT §1); the rod solver consumes relative strain.
        assertEquals(0.5, instance.rod.tearStrain, 1e-6);

        // Simulate
        instance.step(0.016);
        assertTrue(instance.getActiveTriangleCount() > 0);
    }

    @Test
    void testV2RodInstance3DBranchingAndJaggedZ() {
        V2RodInstance instance = new V2RodInstance(64, 64, 6);
        instance.initTree(3, 2, 0.5, 1.0, 0.04, true);

        assertTrue(instance.rod.nodeCount > 8, "Tree with depth 3 must have multiple nodes");

        // Verify nodes occupy true 3D space (non-zero Z coordinates)
        boolean hasNonZeroZ = false;
        for (int i = 0; i < instance.rod.nodeCount; i++) {
            if (Math.abs(instance.rod.posZ[i]) > 1e-4) {
                hasNonZeroZ = true;
                break;
            }
        }
        assertTrue(hasNonZeroZ, "3D branching lightning tree must distribute tendrils into Z axis");

        // Verify snapshot preserves simulationTime
        instance.step(0.02);
        assertTrue(instance.rod.simulationTime > 0.0);
        V2RodInstance.Snapshot snap = instance.saveSnapshot();
        assertEquals(instance.rod.simulationTime, snap.simulationTime, 1e-9);

        instance.step(0.02);
        instance.restoreSnapshot(snap);
        assertEquals(snap.simulationTime, instance.rod.simulationTime, 1e-9);
    }

    @Test
    void testV2RodInstanceForceFieldTurbulenceAndWind() {
        dev.archetype.vfx.core.Model.ParticleForceField wind = new dev.archetype.vfx.core.Model.ParticleForceField(
                dev.archetype.vfx.core.Model.ParticleForceFieldType.WIND,
                dev.archetype.vfx.core.Model.Vec3.ZERO,
                new dev.archetype.vfx.core.Model.Vec3(1.0, 0.0, 0.0),
                30.0, 10.0
        );

        dev.archetype.vfx.core.RodSpec spec = new dev.archetype.vfx.core.RodSpec(
                6, 2.0, 1.0, 8, 0.0, 0.01, 0.0, 0.0, 1.0, 0.0, 1.0,
                new dev.archetype.vfx.core.Model.Vec3(0, -1, 0),
                new dev.archetype.vfx.core.Model.Vec3(0, 0, 0), // zero gravity to isolate wind
                java.util.List.of(wind), java.util.List.of(),
                new dev.archetype.vfx.core.SoftBodySpec(0.03, false, 0.1, false, false, 0.0, 0.0, 0.0, ""),
                null, true, 8, 0.03, 1, 2, true
        );

        V2RodInstance instance = new V2RodInstance(16, 16, 6);
        instance.initFromSpec(spec);

        // Step simulation under wind
        for (int i = 0; i < 30; i++) {
            instance.step(0.016);
        }

        // Free hanging tip should be blown in +X direction
        int tip = instance.rod.nodeCount - 1;
        assertTrue(instance.rod.posX[tip] > 0.05, "Tip should deflect in +X direction under wind force field: " + instance.rod.posX[tip]);
    }

    @Test
    void testV2RodInstanceZeroAllocationDuringSteadyState() {
        var bean = (com.sun.management.ThreadMXBean) java.lang.management.ManagementFactory.getThreadMXBean();
        org.junit.jupiter.api.Assumptions.assumeTrue(bean.isThreadAllocatedMemorySupported(),
                "Thread allocation counters are unavailable on this JVM");
        bean.setThreadAllocatedMemoryEnabled(true);
        long thread = Thread.currentThread().threadId();

        dev.archetype.vfx.core.Model.ParticleForceField turb = new dev.archetype.vfx.core.Model.ParticleForceField(
                dev.archetype.vfx.core.Model.ParticleForceFieldType.TURBULENCE,
                dev.archetype.vfx.core.Model.Vec3.ZERO,
                dev.archetype.vfx.core.Model.Vec3.ZERO,
                10.0, 15.0, 1.5, 0.8, 12345
        );

        dev.archetype.vfx.core.RodSpec spec = new dev.archetype.vfx.core.RodSpec(
                8, 2.0, 1.0, 10, 0.0, 0.01, 0.0, 0.0, 1.0, 0.0, 1.0,
                new dev.archetype.vfx.core.Model.Vec3(0, -1, 0),
                new dev.archetype.vfx.core.Model.Vec3(0, -9.81, 0),
                java.util.List.of(turb), java.util.List.of(),
                new dev.archetype.vfx.core.SoftBodySpec(0.03, false, 0.1, false, false, 0.0, 0.0, 0.0, ""),
                null, true, 8, 0.03, 2, 2, true
        );

        V2RodInstance instance = new V2RodInstance(32, 32, 6);
        instance.initFromSpec(spec);

        // Coverage instrumentation and C2 compilation can defer class loading.
        // Establish a bounded steady state with quiet batches.
        int quietBatches = 0;
        for (int batch = 0; batch < 20 && quietBatches < 3; batch++) {
            long before = bean.getThreadAllocatedBytes(thread);
            for (int i = 0; i < 2000; i++) {
                instance.step(0.016);
            }
            quietBatches = bean.getThreadAllocatedBytes(thread) == before ? quietBatches + 1 : 0;
        }
        assertEquals(3, quietBatches, "Rod simulation and tube update must reach allocation-free steady state");

        // Sample several consecutive windows rather than one long one.
        //
        // A single 2000-step window occasionally reported 72 bytes on a cold run and then passed
        // three times in a row: a deoptimization landing inside the window inflates the whole
        // figure, and there is no way to tell that apart from a real allocation with one sample.
        // Per-window assertions localise it - whichever window sees the deopt fails, and the
        // neighbouring windows still prove the steady state is otherwise clean.
        //
        // The contract is unchanged: every window must be exactly zero. This only changes how the
        // measurement is sliced, not what counts as a pass.
        for (int window = 0; window < 8; window++) {
            long startBytes = bean.getThreadAllocatedBytes(thread);
            for (int i = 0; i < 500; i++) {
                instance.step(0.016);
            }
            long allocated = bean.getThreadAllocatedBytes(thread) - startBytes;
            assertEquals(0, allocated, "Branching rod simulation with turbulence force field must produce"
                    + " 0 GC heap allocations during steady-state ticks (window " + window + ")");
        }
    }
}
