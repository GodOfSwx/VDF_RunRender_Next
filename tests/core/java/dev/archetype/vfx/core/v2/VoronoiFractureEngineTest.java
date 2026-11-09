package dev.archetype.vfx.core.v2;

import dev.archetype.vfx.core.AnalyticalCollider;
import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.v2.fracture.VoronoiFractureEngine;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class VoronoiFractureEngineTest {

    @Test
    void testImpulseThresholdTrigger() {
        VoronoiFractureEngine engine = new VoronoiFractureEngine(32, 50.0, 3.0, 0.0);

        // Sub-threshold impulse (30.0 < 50.0) -> Should NOT fracture
        int spawnedSub = engine.checkAndTriggerFracture(0, 5, 0, 0, -30, 0, 1.0, 8, 12345L);
        assertEquals(0, spawnedSub);
        assertEquals(0, engine.activeCount);

        // Above-threshold impulse (100.0 > 50.0) -> Triggers fracture
        int spawnedSuper = engine.checkAndTriggerFracture(0, 5, 0, 0, -100, 0, 1.0, 8, 12345L);
        assertEquals(8, spawnedSuper);
        assertEquals(8, engine.activeCount);
    }

    @Test
    void testDeterministicVoronoiGeneration() {
        VoronoiFractureEngine engineA = new VoronoiFractureEngine(32, 50.0, 3.0, 0.0);
        VoronoiFractureEngine engineB = new VoronoiFractureEngine(32, 50.0, 3.0, 0.0);

        long seed = 987654321L;
        int countA = engineA.triggerFracture(1.0, 4.0, -2.0, 10, -80, 5, 1.5, 12, seed);
        int countB = engineB.triggerFracture(1.0, 4.0, -2.0, 10, -80, 5, 1.5, 12, seed);

        assertEquals(countA, countB);
        for (int i = 0; i < countA; i++) {
            assertEquals(engineA.posX[i], engineB.posX[i], 1e-9);
            assertEquals(engineA.posY[i], engineB.posY[i], 1e-9);
            assertEquals(engineA.posZ[i], engineB.posZ[i], 1e-9);
            assertEquals(engineA.velX[i], engineB.velX[i], 1e-9);
            assertEquals(engineA.velY[i], engineB.velY[i], 1e-9);
            assertEquals(engineA.velZ[i], engineB.velZ[i], 1e-9);
            assertEquals(engineA.mass[i], engineB.mass[i], 1e-9);
            assertEquals(engineA.invInertiaX[i], engineB.invInertiaX[i], 1e-9);
            assertEquals(engineA.hullVertexCount[i], engineB.hullVertexCount[i]);
        }
    }

    @Test
    void test6DofRigidBodyPhysicsAndBouncing() {
        VoronoiFractureEngine engine = new VoronoiFractureEngine(32, 20.0, 5.0, 0.0);
        engine.restitution = 0.5;
        engine.gravityY = -9.81;

        // Spawn 4 fragments at height y=3.0
        engine.triggerFracture(0, 3, 0, 0, -30, 0, 0.5, 4, 42L);
        assertTrue(engine.activeCount > 0);

        // Record initial orientation of fragment 0
        double initialQx = engine.quat[0];
        double initialQy = engine.quat[1];
        double initialQz = engine.quat[2];
        double initialQw = engine.quat[3];

        // Step simulation for 0.5 seconds (falling under gravity)
        for (int s = 0; s < 50; s++) {
            engine.step(0.01);
        }

        // Fragments should have fallen and orientations should have tumbled due to angular velocity
        boolean hasFallen = false;
        boolean hasTumbled = false;
        for (int i = 0; i < engine.activeCount; i++) {
            if (engine.posY[i] < 3.0) hasFallen = true;
            int qOff = i * 4;
            if (Math.abs(engine.quat[qOff] - initialQx) > 1e-4 ||
                Math.abs(engine.quat[qOff+1] - initialQy) > 1e-4 ||
                Math.abs(engine.quat[qOff+2] - initialQz) > 1e-4 ||
                Math.abs(engine.quat[qOff+3] - initialQw) > 1e-4) {
                hasTumbled = true;
            }
        }
        assertTrue(hasFallen, "Fragments must fall under gravity");
        assertTrue(hasTumbled, "Fragments must tumble in 6-DOF");

        // Step further to hit ground and verify ground containment (vertices should stay >= groundY)
        for (int s = 0; s < 100; s++) {
            engine.step(0.01);
        }

        double[] vtxOut = new double[3];
        for (int i = 0; i < engine.activeCount; i++) {
            int vCount = engine.hullVertexCount[i];
            for (int v = 0; v < vCount; v++) {
                engine.worldHullVertex(i, v, vtxOut);
                // Allow a small numerical tolerance
                assertTrue(vtxOut[1] >= engine.groundY - 0.05,
                        "Fragment vertex " + v + " should be above ground: " + vtxOut[1]);
            }
        }
    }

    @Test
    void testAnalyticalColliderInteraction() {
        VoronoiFractureEngine engine = new VoronoiFractureEngine(32, 20.0, 5.0, -10.0); // low ground
        // Add a sphere collider at (0, 2, 0) with radius 1.5
        engine.addCollider(AnalyticalCollider.sphere(new Model.Vec3(0, 2, 0), 1.5, 0.3, 0.6));

        // Spawn fragments above the sphere at y=5.0
        engine.triggerFracture(0, 5, 0, 0, -40, 0, 0.4, 6, 777L);

        // Simulate 1.0 second
        for (int s = 0; s < 100; s++) {
            engine.step(0.01);
        }

        // Fragments should have deflected off the sphere
        for (int i = 0; i < engine.activeCount; i++) {
            double distToSphere = Math.sqrt(engine.posX[i]*engine.posX[i] +
                                            (engine.posY[i] - 2.0)*(engine.posY[i] - 2.0) +
                                            engine.posZ[i]*engine.posZ[i]);
            // Center of fragment should stay outside or near surface of sphere
            assertTrue(distToSphere >= 1.2, "Fragment center should not deeply penetrate sphere");
        }
    }

    @Test
    void testLifetimeAndFadeOut() {
        VoronoiFractureEngine engine = new VoronoiFractureEngine(16, 10.0, 1.0, 0.0);
        engine.triggerFracture(0, 2, 0, 0, 0, 0, 0.5, 4, 111L);
        assertEquals(4, engine.activeCount);

        // Step 0.5s -> alpha should be 1.0 (before 0.75 progress)
        for (int s = 0; s < 50; s++) engine.step(0.01);
        assertEquals(4, engine.activeCount);
        assertEquals(1.0, engine.alpha(0), 1e-4);

        // Step to 0.85s -> alpha should be fading (< 1.0)
        for (int s = 0; s < 35; s++) engine.step(0.01);
        assertEquals(4, engine.activeCount);
        assertTrue(engine.alpha(0) < 1.0 && engine.alpha(0) > 0.0, "Fragment should be fading out");

        // Step to 1.1s -> lifetime expired, all fragments removed
        for (int s = 0; s < 30; s++) engine.step(0.01);
        assertEquals(0, engine.activeCount, "Expired fragments should despawn");
    }

    @Test
    void testZeroAllocationAtSteadyState() {
        VoronoiFractureEngine engine = new VoronoiFractureEngine(32, 10.0, 10.0, 0.0);
        engine.triggerFracture(0, 3, 0, 5, 10, -5, 0.8, 16, 555L);

        java.lang.management.ThreadMXBean threadBean = java.lang.management.ManagementFactory.getThreadMXBean();
        if (threadBean instanceof com.sun.management.ThreadMXBean sunBean && sunBean.isThreadAllocatedMemorySupported()) {
            sunBean.setThreadAllocatedMemoryEnabled(true);
            long threadId = Thread.currentThread().threadId();

            // Warm up
            for (int i = 0; i < 30; i++) {
                engine.step(0.01);
            }

            long startBytes = sunBean.getThreadAllocatedBytes(threadId);
            for (int i = 0; i < 30; i++) {
                engine.step(0.01);
            }
            long endBytes = sunBean.getThreadAllocatedBytes(threadId);
            assertEquals(0, endBytes - startBytes, "VoronoiFractureEngine.step must allocate 0 bytes at steady state");
        }
    }

    @Test
    void testExportToMesh() {
        VoronoiFractureEngine engine = new VoronoiFractureEngine(16, 10.0, 5.0, 0.0);
        engine.triggerFracture(0, 2, 0, 0, -20, 0, 0.5, 4, 123L);

        dev.archetype.vfx.core.v2.topology.HalfEdgeMesh mesh = new dev.archetype.vfx.core.v2.topology.HalfEdgeMesh(128, 256);
        int exported = engine.exportToMesh(mesh);
        assertEquals(4, exported);
        assertTrue(mesh.vertexCount > 4, "Mesh should have vertices for fragments");
        assertTrue(mesh.faceCount > 4, "Mesh should have faces for fragments");
    }

    @Test
    void testCapacityRejectionWhenMaxFragmentsIsOne() {
        // maxFragments = 1: cannot host the minimum 2 fragments required for Voronoi fracture
        VoronoiFractureEngine engine = new VoronoiFractureEngine(1, 10.0, 5.0, 0.0);
        assertEquals(0, engine.triggerFracture(0, 2, 0, 0, 1, 0, 1.0, 2, 42L));
        assertEquals(0, engine.activeCount);
    }

    @Test
    void testCapacityRejectionWhenPoolFullyExhausted() {
        // Pool capacity = 2, spawn 2 fragments to fully exhaust capacity (0 slots left)
        VoronoiFractureEngine engine = new VoronoiFractureEngine(2, 10.0, 5.0, 0.0);
        assertEquals(2, engine.triggerFracture(0, 2, 0, 0, 1, 0, 1.0, 2, 42L));
        assertEquals(2, engine.activeCount);

        // Next fracture request when 0 slots remaining must reject gracefully with 0
        assertEquals(0, engine.triggerFracture(0, 2, 0, 0, 1, 0, 1.0, 2, 43L));
        assertEquals(2, engine.activeCount);
    }

    @Test
    void testCapacityRejectionWhenSingleSlotRemaining() {
        // Pool capacity = 3, spawn 2 fragments, leaving exactly 1 slot available
        VoronoiFractureEngine engine = new VoronoiFractureEngine(3, 10.0, 5.0, 0.0);
        assertEquals(2, engine.triggerFracture(0, 2, 0, 0, 1, 0, 1.0, 2, 42L));
        assertEquals(2, engine.activeCount);

        // Next fracture request when only 1 slot remaining must reject gracefully with 0
        assertEquals(0, engine.triggerFracture(0, 2, 0, 0, 1, 0, 1.0, 2, 43L));
        assertEquals(2, engine.activeCount);
    }

    @Test
    void testClampingLowerBoundPreservedWhenCapacityAvailable() {
        // When available >= 2, requestedCount <= 1 is clamped up to 2
        VoronoiFractureEngine engine = new VoronoiFractureEngine(16, 10.0, 5.0, 0.0);
        assertEquals(2, engine.triggerFracture(0, 2, 0, 0, 1, 0, 1.0, 1, 42L));
        assertEquals(2, engine.triggerFracture(0, 2, 0, 0, 1, 0, 1.0, 0, 43L));
        assertEquals(2, engine.triggerFracture(0, 2, 0, 0, 1, 0, 1.0, -5, 44L));
        assertEquals(6, engine.activeCount);
    }

    @Test
    void testClampingUpperBoundPreservedWhenCapacityAvailable() {
        // 1. Clamping to remaining capacity when requestedCount exceeds available
        VoronoiFractureEngine engine16 = new VoronoiFractureEngine(16, 10.0, 5.0, 0.0);
        assertEquals(16, engine16.triggerFracture(0, 2, 0, 0, 1, 0, 1.0, 20, 42L));
        assertEquals(16, engine16.activeCount);

        // 2. Clamping to 64 hard ceiling when requestedCount and available both exceed 64
        VoronoiFractureEngine engine128 = new VoronoiFractureEngine(128, 10.0, 5.0, 0.0);
        assertEquals(64, engine128.triggerFracture(0, 2, 0, 0, 1, 0, 1.0, 100, 42L));
        assertEquals(64, engine128.activeCount);

        // 3. Clamping to remaining slots when partially filled: capacity=16, 10 used, 6 available
        VoronoiFractureEngine enginePartial = new VoronoiFractureEngine(16, 10.0, 5.0, 0.0);
        assertEquals(10, enginePartial.triggerFracture(0, 2, 0, 0, 1, 0, 1.0, 10, 42L));
        assertEquals(10, enginePartial.activeCount);
        assertEquals(6, enginePartial.triggerFracture(0, 2, 0, 0, 1, 0, 1.0, 10, 43L));
        assertEquals(16, enginePartial.activeCount);
    }
}
