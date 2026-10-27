package dev.archetype.vfx.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class GpuParticleMetadataTest {

    private static Model.GpuParticleGeometry createSphereSpec(int capacity, long seed) {
        return new Model.GpuParticleGeometry(
                capacity,
                Model.ParticleSpawnShape.SPHERE,
                Model.ParticleFacing.CAMERA,
                0.5, 1.5,
                new Model.Vec3(0.0, 2.0, 0.0),
                new Model.Vec3(0.5, 0.2, 0.5),
                Model.Vec3.ZERO,
                0.0,
                0.0, 0.0, 0.0,
                Model.ScalarCurve.constant(1.0),
                Model.ScalarCurve.constant(1.0),
                Model.ColorGradient.constant(1.0, 1.0, 1.0, 1.0),
                seed
        );
    }

    private static Model.GpuParticleGeometry createLegacyFixtureSpec() {
        return new Model.GpuParticleGeometry(
                16,
                Model.ParticleSpawnShape.POINT,
                Model.ParticleFacing.CAMERA,
                1.0, 1.0,
                new Model.Vec3(1.0, 2.0, -1.0),
                Model.Vec3.ZERO,
                new Model.Vec3(0.0, -9.8, 0.0),
                0.5,
                0.0, 0.0, 0.0,
                Model.ScalarCurve.constant(0.5),
                Model.ScalarCurve.constant(1.0),
                Model.ColorGradient.constant(1.0, 1.0, 1.0, 0.8),
                777L
        );
    }

    @Test
    void identityPreservedAcrossSwapBack() {
        var buffer = new GpuParticleBuffer(4);

        int idx0 = buffer.spawn(1f, 2f, 3f, 0f, 0f, 0f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 100L, 10L, 1L);
        int idx1 = buffer.spawn(4f, 5f, 6f, 0f, 0f, 0f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 200L, 20L, 2L);
        int idx2 = buffer.spawn(7f, 8f, 9f, 0f, 0f, 0f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 300L, 30L, 3L);

        assertEquals(0, idx0);
        assertEquals(1, idx1);
        assertEquals(2, idx2);
        assertEquals(3, buffer.aliveCount);

        assertEquals(10L, buffer.spawnIndices[0]);
        assertEquals(1L, buffer.phaseVisits[0]);
        assertEquals(20L, buffer.spawnIndices[1]);
        assertEquals(2L, buffer.phaseVisits[1]);
        assertEquals(30L, buffer.spawnIndices[2]);
        assertEquals(3L, buffer.phaseVisits[2]);

        // Remove slot 0: slot 2 (last) must swap into slot 0
        buffer.remove(0);

        assertEquals(2, buffer.aliveCount);
        assertEquals(30L, buffer.spawnIndices[0]);
        assertEquals(3L, buffer.phaseVisits[0]);
        assertEquals(300L, buffer.seed[0]);
        assertEquals(7f, buffer.posX[0]);

        assertEquals(20L, buffer.spawnIndices[1]);
        assertEquals(2L, buffer.phaseVisits[1]);
    }

    @Test
    void legacySpawnSignatureRetainsBackwardCompatibility() {
        var spec = createLegacyFixtureSpec();
        var simulator = new GpuParticleSimulator(spec);
        var buffer = new GpuParticleBuffer(16);

        int spawned = simulator.spawn(
                buffer, 1,
                2000L, 33,
                0f, 0f, 0f,
                1f, 0f, 0f,
                0f, 1f, 0f,
                0f, 0f, 1f,
                1.0f
        );

        assertEquals(1, spawned);
        assertEquals(1L, simulator.spawnSequence());
        assertEquals(1L, buffer.spawnIndices[0]);
        assertEquals(0L, buffer.phaseVisits[0], "Legacy spawn signature must default phaseVisit to 0L");
        assertEquals(0x82A239DC3F2F9C78L, buffer.seed[0], "Seed must match pinned legacy formula");
        assertEquals(1.0f, buffer.lifetime[0], 1e-6f);
        assertEquals(0.0f, buffer.age[0], 1e-6f);
        assertEquals(0.5f, buffer.size[0], 1e-6f);
        assertEquals(0.8f, buffer.colorA[0], 1e-6f);

        // Pinned initial position and velocity
        assertEquals(0.0f, buffer.posX[0], 1e-6f);
        assertEquals(0.0f, buffer.posY[0], 1e-6f);
        assertEquals(0.0f, buffer.posZ[0], 1e-6f);
        assertEquals(1.0f, buffer.velX[0], 1e-6f);
        assertEquals(2.0f, buffer.velY[0], 1e-6f);
        assertEquals(-1.0f, buffer.velZ[0], 1e-6f);

        // Step kinematics for dt = 0.05s
        simulator.step(buffer, 0.05f, 0.05f);

        assertEquals(1, buffer.aliveCount);
        assertEquals(0.05f, buffer.age[0], 1e-6f);
        assertEquals(0.0f, buffer.previousAge[0], 1e-6f);
        assertEquals(0.0f, buffer.previousPosX[0], 1e-6f);
        assertEquals(0.0f, buffer.previousPosY[0], 1e-6f);
        assertEquals(0.0f, buffer.previousPosZ[0], 1e-6f);

        // Independent pinned stepped velocities and positions:
        // damping = exp(-0.5 * 0.05) = 0.9753099084f
        // vx1 = (1.0 + 0) * damping = 0.97530991f
        // vy1 = (2.0 - 9.8 * 0.05) * damping = 1.47271800f
        // vz1 = (-1.0 + 0) * damping = -0.97530991f
        // px1 = 0 + vx1 * 0.05 = 0.04876550f
        // py1 = 0 + vy1 * 0.05 = 0.07363590f
        // pz1 = 0 + vz1 * 0.05 = -0.04876550f
        assertEquals(0.97530991f, buffer.velX[0], 1e-6f);
        assertEquals(1.47271800f, buffer.velY[0], 1e-6f);
        assertEquals(-0.97530991f, buffer.velZ[0], 1e-6f);

        assertEquals(0.04876550f, buffer.posX[0], 1e-6f);
        assertEquals(0.07363590f, buffer.posY[0], 1e-6f);
        assertEquals(-0.04876550f, buffer.posZ[0], 1e-6f);

        // Identity and metadata preserved across kinematic step
        assertEquals(1L, buffer.spawnIndices[0]);
        assertEquals(0L, buffer.phaseVisits[0]);
        assertEquals(0x82A239DC3F2F9C78L, buffer.seed[0]);

        // Sequential multi-particle spawn preserves sequential identity and 0L phaseVisit
        int spawnedMore = simulator.spawn(
                buffer, 3,
                2000L, 33,
                0f, 0f, 0f,
                1f, 0f, 0f,
                0f, 1f, 0f,
                0f, 0f, 1f,
                1.0f
        );
        assertEquals(3, spawnedMore);
        assertEquals(4L, simulator.spawnSequence());
        assertEquals(4, buffer.aliveCount);
        for (int i = 0; i < 4; i++) {
            assertEquals((long) (i + 1), buffer.spawnIndices[i], "Spawn index should match sequential sequence");
            assertEquals(0L, buffer.phaseVisits[i], "Legacy spawn signature must default phaseVisit to 0L");
        }
    }

    @Test
    void newSpawnOverloadIncorporatesPhaseVisitMatchingOracleO1() {
        var spec = createSphereSpec(16, 42L);
        var simulator = new GpuParticleSimulator(spec);
        var buffer = new GpuParticleBuffer(16);

        int spawned = simulator.spawn(
                buffer, 1,
                1000L, 17, 1L,
                0f, 0f, 0f,
                1f, 0f, 0f,
                0f, 1f, 0f,
                0f, 0f, 1f,
                1.0f
        );

        assertEquals(1, spawned);
        assertEquals(1L, simulator.spawnSequence());
        assertEquals(1L, buffer.spawnIndices[0]);
        assertEquals(1L, buffer.phaseVisits[0]);

        // Oracle O1 verified numbers:
        assertEquals(0x0636F8FE2BA64B2AL, buffer.seed[0], "Seed must match Oracle O1 pSeed");
        assertEquals(1.06523097f, buffer.lifetime[0], 1e-6f, "Lifetime must match Oracle O1");

        // Local coordinate matching Oracle O1:
        assertEquals(0.21407251f, buffer.posX[0], 1e-6f);
        assertEquals(0.60335153f, buffer.posY[0], 1e-6f);
        assertEquals(-0.33177456f, buffer.posZ[0], 1e-6f);

        // Local velocity matching Oracle O1:
        assertEquals(-0.35672736f, buffer.velX[0], 1e-6f);
        assertEquals(1.99270499f, buffer.velY[0], 1e-6f);
        assertEquals(-0.39451736f, buffer.velZ[0], 1e-6f);
    }

    @Test
    void fullPoolDoesNotConsumeSpawnSequence() {
        var spec = createSphereSpec(2, 42L);
        var simulator = new GpuParticleSimulator(spec);
        var buffer = new GpuParticleBuffer(2);

        int spawned = simulator.spawn(
                buffer, 2,
                1000L, 17, 1L,
                0f, 0f, 0f,
                1f, 0f, 0f,
                0f, 1f, 0f,
                0f, 0f, 1f,
                1.0f
        );
        assertEquals(2, spawned);
        assertEquals(2L, simulator.spawnSequence());

        // Pool is full: requesting 5 more particles must be dropped without advancing sequence
        int dropped = simulator.spawn(
                buffer, 5,
                1000L, 17, 1L,
                0f, 0f, 0f,
                1f, 0f, 0f,
                0f, 1f, 0f,
                0f, 0f, 1f,
                1.0f
        );
        assertEquals(0, dropped);
        assertEquals(2L, simulator.spawnSequence(), "Dropped spawn requests must not consume spawnSequence");
    }

    @Test
    void spawnSequenceExhaustionRejectsWithoutPartialBatch() {
        var spec = createSphereSpec(16, 42L);
        var simulator = new GpuParticleSimulator(spec);
        var buffer = new GpuParticleBuffer(16);

        // Case 1: At Long.MAX_VALUE, request 1 particle
        simulator.setSpawnSequence(Long.MAX_VALUE);
        assertEquals(Long.MAX_VALUE, simulator.spawnSequence());

        CoreException ex1 = assertThrows(CoreException.class, () -> simulator.spawn(
                buffer, 1, 1000L, 17, 1L, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 1f
        ));
        assertEquals("CORE_PARTICLE_SEQUENCE_EXHAUSTED", ex1.code());
        assertEquals(Long.MAX_VALUE, simulator.spawnSequence(), "Sequence must remain unchanged on exhaustion");
        assertEquals(0, buffer.aliveCount, "Buffer must remain empty, no partial particle spawned");

        // Case 2: Near Long.MAX_VALUE with pre-existing particles, request multi-particle batch exceeding limit
        buffer.spawn(1f, 2f, 3f, 0f, 0f, 0f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 100L, 10L, 1L);
        buffer.spawn(4f, 5f, 6f, 0f, 0f, 0f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 200L, 20L, 2L);
        assertEquals(2, buffer.aliveCount);

        simulator.setSpawnSequence(Long.MAX_VALUE - 2L);
        assertEquals(Long.MAX_VALUE - 2L, simulator.spawnSequence());

        // Requesting 5 particles: 2 + 5 = 7 exceeds spec capacity (16 has room), but sequence would overflow
        CoreException ex2 = assertThrows(CoreException.class, () -> simulator.spawn(
                buffer, 5, 1000L, 17, 1L, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 1f
        ));
        assertEquals("CORE_PARTICLE_SEQUENCE_EXHAUSTED", ex2.code());
        assertEquals(Long.MAX_VALUE - 2L, simulator.spawnSequence(), "Sequence unchanged when multi-batch rejected");
        assertEquals(2, buffer.aliveCount, "No partial batch spawned into buffer; existing particles intact");

        // Case 3: Exact boundary: exactly 2 particles can be spawned to reach Long.MAX_VALUE
        int spawned = simulator.spawn(
                buffer, 2, 1000L, 17, 1L, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 1f
        );
        assertEquals(2, spawned);
        assertEquals(4, buffer.aliveCount);
        assertEquals(Long.MAX_VALUE, simulator.spawnSequence(), "Sequence reached Long.MAX_VALUE exactly");
        assertEquals(Long.MAX_VALUE - 1L, buffer.spawnIndices[2]);
        assertEquals(Long.MAX_VALUE, buffer.spawnIndices[3]);

        // Attempting to spawn 1 more now exhausts
        CoreException ex3 = assertThrows(CoreException.class, () -> simulator.spawn(
                buffer, 1, 1000L, 17, 1L, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 1f
        ));
        assertEquals("CORE_PARTICLE_SEQUENCE_EXHAUSTED", ex3.code());
        assertEquals(Long.MAX_VALUE, simulator.spawnSequence());
        assertEquals(4, buffer.aliveCount);
    }

    @Test
    void sequenceSaveSpawnRestoreSpawnReplayParity() {
        var spec = createSphereSpec(16, 42L);
        var simulator = new GpuParticleSimulator(spec);
        var buffer = new GpuParticleBuffer(16);

        // Warm up with 3 particles
        simulator.spawn(buffer, 3, 1000L, 17, 1L, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 1f);
        long savedSeq = simulator.spawnSequence();
        assertEquals(3L, savedSeq);
        assertEquals(3, buffer.aliveCount);

        // Take a real buffer checkpoint using production BufferCheckpoint
        BufferCheckpoint checkpoint = BufferCheckpoint.capture(buffer);

        // Continuation run: spawn 4 particles and record all 7 particles
        simulator.spawn(buffer, 4, 1000L, 17, 2L, 1f, 2f, 3f, 1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 1f);
        assertEquals(7, buffer.aliveCount);
        assertEquals(7L, simulator.spawnSequence());

        long[] continuationSeeds = new long[7];
        long[] continuationIndices = new long[7];
        long[] continuationVisits = new long[7];
        float[] continuationX = new float[7];
        float[] continuationY = new float[7];
        float[] continuationZ = new float[7];
        float[] continuationVx = new float[7];
        float[] continuationVy = new float[7];
        float[] continuationVz = new float[7];

        for (int i = 0; i < 7; i++) {
            continuationSeeds[i] = buffer.seed[i];
            continuationIndices[i] = buffer.spawnIndices[i];
            continuationVisits[i] = buffer.phaseVisits[i];
            continuationX[i] = buffer.posX[i];
            continuationY[i] = buffer.posY[i];
            continuationZ[i] = buffer.posZ[i];
            continuationVx[i] = buffer.velX[i];
            continuationVy[i] = buffer.velY[i];
            continuationVz[i] = buffer.velZ[i];
        }

        // Actively DIRTY the first 3 particles: positions, velocities, previous, age, lifetime, size, appearance, seed, identity
        simulator.setSpawnSequence(999L);
        for (int i = 0; i < 3; i++) {
            buffer.posX[i] = 9999.0f;
            buffer.posY[i] = -8888.0f;
            buffer.posZ[i] = 7777.0f;
            buffer.previousPosX[i] = 6666.0f;
            buffer.previousPosY[i] = -5555.0f;
            buffer.previousPosZ[i] = 4444.0f;
            buffer.velX[i] = 555.0f;
            buffer.velY[i] = -666.0f;
            buffer.velZ[i] = 777.0f;
            buffer.age[i] = 123.4f;
            buffer.previousAge[i] = 100.0f;
            buffer.lifetime[i] = 456.7f;
            buffer.size[i] = 88.0f;
            buffer.baseSize[i] = 77.0f;
            buffer.colorR[i] = 0.123f;
            buffer.colorG[i] = 0.456f;
            buffer.colorB[i] = 0.789f;
            buffer.colorA[i] = 0.321f;
            buffer.baseAlpha[i] = 0.654f;
            buffer.flipbookPosition[i] = 0.99f;
            buffer.seed[i] = 0xDEADBEEFCAFEBABEL;
            buffer.spawnIndices[i] = 999999L;
            buffer.phaseVisits[i] = 888888L;
            buffer.rotation[i] = 3.14159f;
        }

        // Restore sequence AND real buffer checkpoint via production BufferCheckpoint
        simulator.setSpawnSequence(savedSeq);
        checkpoint.restoreInto(buffer);

        assertEquals(savedSeq, simulator.spawnSequence());
        assertEquals(3, buffer.aliveCount);

        // Verify the 3 restored particles match continuation run
        for (int i = 0; i < 3; i++) {
            assertEquals(continuationIndices[i], buffer.spawnIndices[i], "Restored particle " + i + " identity mismatch");
            assertEquals(continuationVisits[i], buffer.phaseVisits[i], "Restored particle " + i + " visit mismatch");
            assertEquals(continuationSeeds[i], buffer.seed[i], "Restored particle " + i + " seed mismatch");
            assertEquals(continuationX[i], buffer.posX[i], 0f);
            assertEquals(continuationY[i], buffer.posY[i], 0f);
            assertEquals(continuationZ[i], buffer.posZ[i], 0f);
            assertEquals(continuationVx[i], buffer.velX[i], 0f);
            assertEquals(continuationVy[i], buffer.velY[i], 0f);
            assertEquals(continuationVz[i], buffer.velZ[i], 0f);
        }

        // Re-spawn 4 particles with identical parameters as continuation run
        simulator.spawn(buffer, 4, 1000L, 17, 2L, 1f, 2f, 3f, 1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 1f);
        assertEquals(7, buffer.aliveCount);
        assertEquals(7L, simulator.spawnSequence());

        // Verify all 7 particles: 0..2 remain intact, and 3..6 match continuation bit-for-bit
        for (int i = 0; i < 7; i++) {
            assertEquals(continuationSeeds[i], buffer.seed[i], "Replay seed mismatch at index " + i);
            assertEquals(continuationIndices[i], buffer.spawnIndices[i], "Replay spawnIndex mismatch at index " + i);
            assertEquals(continuationVisits[i], buffer.phaseVisits[i], "Replay phaseVisit mismatch at index " + i);
            assertEquals(continuationX[i], buffer.posX[i], 0f, "Replay posX mismatch at index " + i);
            assertEquals(continuationY[i], buffer.posY[i], 0f, "Replay posY mismatch at index " + i);
            assertEquals(continuationZ[i], buffer.posZ[i], 0f, "Replay posZ mismatch at index " + i);
            assertEquals(continuationVx[i], buffer.velX[i], 0f, "Replay velX mismatch at index " + i);
            assertEquals(continuationVy[i], buffer.velY[i], 0f, "Replay velY mismatch at index " + i);
            assertEquals(continuationVz[i], buffer.velZ[i], 0f, "Replay velZ mismatch at index " + i);
        }
    }

    @Test
    void sequenceSetterValidation() {
        var spec = createSphereSpec(16, 42L);
        var simulator = new GpuParticleSimulator(spec);

        simulator.setSpawnSequence(42L);
        assertEquals(42L, simulator.spawnSequence());

        assertThrows(IllegalArgumentException.class, () -> simulator.setSpawnSequence(-1L));
        assertEquals(42L, simulator.spawnSequence(), "Sequence must remain unchanged after rejected -1L");

        assertThrows(IllegalArgumentException.class, () -> simulator.setSpawnSequence(-100L));
        assertEquals(42L, simulator.spawnSequence(), "Sequence must remain unchanged after rejected -100L");

        simulator.setSpawnSequence(0L);
        assertEquals(0L, simulator.spawnSequence());
    }
}
