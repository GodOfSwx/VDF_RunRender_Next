package dev.archetype.vfx.core.compute;

import dev.archetype.vfx.core.CoreException;
import dev.archetype.vfx.core.Model;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.management.ManagementFactory;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Adversarial empirical challenge suite for VDF RunRender Next Compute Subsystem.
 * Authored by Challenger M3-1.
 *
 * Empirically tests:
 * 1. Force singularity protection across r=0, r -> 0, subnormal distances, collinear axes,
 *    and boundary conditions for ATTRACT, REPEL, and VORTEX forces.
 * 2. Model constructor boundary invariants for force fields.
 * 3. Raw SSBO buffer corruption resilience (degenerate radius, zero axis) without crash or NaN.
 * 4. Zero heap allocation verification across 10,000 continuous frames of active simulation.
 * 5. Zero heap allocation verification at the 65,536 maximum particle limit.
 * 6. Zero heap allocation verification under dynamic and negative timesteps.
 */
class ComputeAdversarialEmpiricalChallengeTest {

    @BeforeEach
    @AfterEach
    void resetState() {
        ComputeRegistry.resetToCpu();
    }

    // =========================================================================
    // 1. Force Singularity Adversarial Challenges (r = 0, subnormal, collinear)
    // =========================================================================

    @Test
    @DisplayName("Challenge 1: Attract and Repel singularities at exact r=0, negative zero, and subnormals")
    void challengeAttractRepelSingularities() {
        var layout = new ParticleComputeLayout(64);
        layout.particleCount = 12;

        double[][] offsets = {
                {0.0, 0.0, 0.0},          // Exact r = 0.0
                {-0.0, -0.0, -0.0},       // IEEE-754 negative zero
                {1e-13, 0.0, 0.0},        // Distance slightly above 1e-12 threshold
                {1e-15, 0.0, 0.0},        // Distance below 1e-12 threshold
                {1e-25, 1e-25, 1e-25},    // Extremely tiny distance
                {Float.MIN_VALUE, 0, 0}   // Smallest positive float
        };

        layout.positionFloatView.position(0);
        layout.velocityFloatView.position(0);

        for (int i = 0; i < 6; i++) {
            float px = (float) (10.0 + offsets[i][0]);
            float py = (float) (20.0 + offsets[i][1]);
            float pz = (float) (30.0 + offsets[i][2]);
            layout.positionFloatView.put(px).put(py).put(pz).put(0.1f);
            layout.velocityFloatView.put(0.0f).put(0.0f).put(0.0f).put(10.0f);
        }
        for (int i = 0; i < 6; i++) {
            float px = (float) (10.0 + offsets[i][0]);
            float py = (float) (20.0 + offsets[i][1]);
            float pz = (float) (30.0 + offsets[i][2]);
            layout.positionFloatView.put(px).put(py).put(pz).put(0.1f);
            layout.velocityFloatView.put(0.0f).put(0.0f).put(0.0f).put(10.0f);
        }

        var attractField = new Model.ParticleForceField(
                Model.ParticleForceFieldType.ATTRACT,
                new Model.Vec3(10.0, 20.0, 30.0),
                new Model.Vec3(0, 1, 0),
                10.0, 500.0, 1.0, 0.0, 101
        );
        var repelField = new Model.ParticleForceField(
                Model.ParticleForceFieldType.REPEL,
                new Model.Vec3(10.0, 20.0, 30.0),
                new Model.Vec3(0, 1, 0),
                10.0, 500.0, 1.0, 0.0, 102
        );

        layout.packForceFields(List.of(attractField, repelField), 0.0f, 0.016f, 1.0f);

        for (int step = 0; step < 10; step++) {
            boolean ok = ComputeRegistry.stepParticles(layout, 0.016f);
            assertTrue(ok, "stepParticles must succeed without exception at step " + step);
        }

        for (int i = 0; i < 12; i++) {
            int p = i * 4;
            float px = layout.positionFloatView.get(p);
            float py = layout.positionFloatView.get(p + 1);
            float pz = layout.positionFloatView.get(p + 2);
            float vx = layout.velocityFloatView.get(p);
            float vy = layout.velocityFloatView.get(p + 1);
            float vz = layout.velocityFloatView.get(p + 2);

            assertTrue(Float.isFinite(px), "Particle " + i + " posX must be finite, got: " + px);
            assertTrue(Float.isFinite(py), "Particle " + i + " posY must be finite, got: " + py);
            assertTrue(Float.isFinite(pz), "Particle " + i + " posZ must be finite, got: " + pz);

            assertTrue(Float.isFinite(vx), "Particle " + i + " velX must be finite, got: " + vx);
            assertTrue(Float.isFinite(vy), "Particle " + i + " velY must be finite, got: " + vy);
            assertTrue(Float.isFinite(vz), "Particle " + i + " velZ must be finite, got: " + vz);
        }
    }

    @Test
    @DisplayName("Challenge 2: Vortex singularities with collinear, subnormal, and perpendicular positions")
    void challengeVortexSingularities() {
        var layout = new ParticleComputeLayout(64);
        layout.particleCount = 8;

        // Particle 0: exact vortex center (0, 0, 0)
        // Particle 1: along vortex axis (0, 5, 0) -> cross product is (0, 0, 0)
        // Particle 2: along negative vortex axis (0, -5, 0) -> cross product is (0, 0, 0)
        // Particle 3: microscopic offset from axis (1e-15, 2, 0)
        // Particle 4: microscopic offset below threshold (1e-18, 0, 1e-18)
        // Particle 5: particle at (3, 0, 0) perpendicular
        // Particle 6: particle at (0, 0, 3) perpendicular
        // Particle 7: particle at (1, 1, 1) arbitrary
        layout.positionFloatView.position(0);
        layout.velocityFloatView.position(0);

        layout.positionFloatView.put(0.0f).put(0.0f).put(0.0f).put(0.1f);
        layout.velocityFloatView.put(0.0f).put(0.0f).put(0.0f).put(10.0f);

        layout.positionFloatView.put(0.0f).put(5.0f).put(0.0f).put(0.1f);
        layout.velocityFloatView.put(0.0f).put(0.0f).put(0.0f).put(10.0f);

        layout.positionFloatView.put(0.0f).put(-5.0f).put(0.0f).put(0.1f);
        layout.velocityFloatView.put(0.0f).put(0.0f).put(0.0f).put(10.0f);

        layout.positionFloatView.put(1e-15f).put(2.0f).put(0.0f).put(0.1f);
        layout.velocityFloatView.put(0.0f).put(0.0f).put(0.0f).put(10.0f);

        layout.positionFloatView.put(1e-18f).put(0.0f).put(1e-18f).put(0.1f);
        layout.velocityFloatView.put(0.0f).put(0.0f).put(0.0f).put(10.0f);

        layout.positionFloatView.put(3.0f).put(0.0f).put(0.0f).put(0.1f);
        layout.velocityFloatView.put(0.0f).put(0.0f).put(0.0f).put(10.0f);

        layout.positionFloatView.put(0.0f).put(0.0f).put(3.0f).put(0.1f);
        layout.velocityFloatView.put(0.0f).put(0.0f).put(0.0f).put(10.0f);

        layout.positionFloatView.put(1.0f).put(1.0f).put(1.0f).put(0.1f);
        layout.velocityFloatView.put(0.0f).put(0.0f).put(0.0f).put(10.0f);

        var vortex = new Model.ParticleForceField(
                Model.ParticleForceFieldType.VORTEX,
                new Model.Vec3(0, 0, 0),
                new Model.Vec3(0, 1, 0),
                20.0, 100.0, 1.0, 0.0, 201
        );

        layout.packForceFields(List.of(vortex), 0.0f, 0.016f, 1.0f);

        for (int step = 0; step < 10; step++) {
            boolean ok = ComputeRegistry.stepParticles(layout, 0.016f);
            assertTrue(ok);
        }

        for (int i = 0; i < 8; i++) {
            int p = i * 4;
            float px = layout.positionFloatView.get(p);
            float py = layout.positionFloatView.get(p + 1);
            float pz = layout.positionFloatView.get(p + 2);
            float vx = layout.velocityFloatView.get(p);
            float vy = layout.velocityFloatView.get(p + 1);
            float vz = layout.velocityFloatView.get(p + 2);

            assertTrue(Float.isFinite(px), "Vortex particle " + i + " posX must be finite");
            assertTrue(Float.isFinite(py), "Vortex particle " + i + " posY must be finite");
            assertTrue(Float.isFinite(pz), "Vortex particle " + i + " posZ must be finite");
            assertTrue(Float.isFinite(vx), "Vortex particle " + i + " velX must be finite");
            assertTrue(Float.isFinite(vy), "Vortex particle " + i + " velY must be finite");
            assertTrue(Float.isFinite(vz), "Vortex particle " + i + " velZ must be finite");
        }
    }

    @Test
    @DisplayName("Challenge 3: Model.ParticleForceField invariant rejection gates")
    void challengeModelForceFieldInvariants() {
        // Radius <= 0 rejected
        assertThrows(CoreException.class, () -> new Model.ParticleForceField(
                Model.ParticleForceFieldType.ATTRACT, Model.Vec3.ZERO, new Model.Vec3(0, 1, 0),
                0.0, 10.0, 1.0, 0.0, 1
        ), "Zero radius must be rejected with CoreException");

        assertThrows(CoreException.class, () -> new Model.ParticleForceField(
                Model.ParticleForceFieldType.REPEL, Model.Vec3.ZERO, new Model.Vec3(0, 1, 0),
                -5.0, 10.0, 1.0, 0.0, 2
        ), "Negative radius must be rejected with CoreException");

        // Zero axis for Vortex rejected
        assertThrows(CoreException.class, () -> new Model.ParticleForceField(
                Model.ParticleForceFieldType.VORTEX, Model.Vec3.ZERO, Model.Vec3.ZERO,
                10.0, 10.0, 1.0, 0.0, 3
        ), "Zero axis for vortex must be rejected with CoreException");

        // Zero axis for Wind rejected
        assertThrows(CoreException.class, () -> new Model.ParticleForceField(
                Model.ParticleForceFieldType.WIND, Model.Vec3.ZERO, Model.Vec3.ZERO,
                10.0, 10.0, 1.0, 0.0, 4
        ), "Zero axis for wind must be rejected with CoreException");

        // Negative strength rejected
        assertThrows(CoreException.class, () -> new Model.ParticleForceField(
                Model.ParticleForceFieldType.ATTRACT, Model.Vec3.ZERO, new Model.Vec3(0, 1, 0),
                10.0, -100.0, 1.0, 0.0, 5
        ), "Negative strength must be rejected with CoreException");
    }

    @Test
    @DisplayName("Challenge 4: Raw SSBO buffer corruption resilience (zero radius, zero axis injected directly)")
    void challengeRawBufferCorruptionResilience() {
        var layout = new ParticleComputeLayout(16);
        layout.particleCount = 4;
        layout.positionFloatView.position(0);
        layout.velocityFloatView.position(0);
        for (int i = 0; i < 4; i++) {
            layout.positionFloatView.put(0.0f).put(0.0f).put(0.0f).put(0.1f);
            layout.velocityFloatView.put(0.0f).put(0.0f).put(0.0f).put(10.0f);
        }

        // Manually write corrupt force field data into SSBO buffers:
        // Header: 2 fields
        layout.forceFieldIntView.position(0);
        layout.forceFieldIntView.put(2);
        layout.forceFieldFloatView.position(1);
        layout.forceFieldFloatView.put(0.0f).put(0.016f).put(1.0f);

        // Field 0: Vortex with zero axis (0, 0, 0) and zero radius (0.0f)
        int f0 = 4;
        layout.forceFieldFloatView.put(f0, (float) ParticleComputeLayout.TYPE_VORTEX);
        layout.forceFieldFloatView.put(f0 + 1, 0.0f); // zero radius
        layout.forceFieldFloatView.put(f0 + 2, 50.0f); // strength
        layout.forceFieldFloatView.put(f0 + 3, 1.0f); // freq
        layout.forceFieldFloatView.put(f0 + 4, 0.0f).put(f0 + 5, 0.0f).put(f0 + 6, 0.0f).put(f0 + 7, 0.0f); // pos
        layout.forceFieldFloatView.put(f0 + 8, 0.0f).put(f0 + 9, 0.0f).put(f0 + 10, 0.0f); // ZERO AXIS
        layout.forceFieldIntView.put(f0 + 11, 42);

        // Field 1: Attract with negative radius (-10.0f)
        int f1 = 16;
        layout.forceFieldFloatView.put(f1, (float) ParticleComputeLayout.TYPE_ATTRACT);
        layout.forceFieldFloatView.put(f1 + 1, -10.0f); // negative radius
        layout.forceFieldFloatView.put(f1 + 2, 100.0f);
        layout.forceFieldFloatView.put(f1 + 3, 1.0f);
        layout.forceFieldFloatView.put(f1 + 4, 0.0f).put(f1 + 5, 0.0f).put(f1 + 6, 0.0f).put(f1 + 7, 0.0f);
        layout.forceFieldFloatView.put(f1 + 8, 0.0f).put(f1 + 9, 1.0f).put(f1 + 10, 0.0f);
        layout.forceFieldIntView.put(f1 + 11, 43);

        // CPU Fallback must survive corrupted raw buffers gracefully
        boolean ok = ComputeRegistry.stepParticles(layout, 0.016f);
        assertTrue(ok, "stepParticles must survive corrupted raw buffers without throwing");

        for (int i = 0; i < 4; i++) {
            int p = i * 4;
            assertTrue(Float.isFinite(layout.positionFloatView.get(p)));
            assertTrue(Float.isFinite(layout.positionFloatView.get(p + 1)));
            assertTrue(Float.isFinite(layout.positionFloatView.get(p + 2)));
            assertTrue(Float.isFinite(layout.velocityFloatView.get(p)));
            assertTrue(Float.isFinite(layout.velocityFloatView.get(p + 1)));
            assertTrue(Float.isFinite(layout.velocityFloatView.get(p + 2)));
        }
    }

    // =========================================================================
    // 2. Zero-Allocation Empirical Verifications (10k frames & 65,536 particles)
    // =========================================================================

    @Test
    @DisplayName("Challenge 5: Strict 0 heap bytes across 10,000 continuous frames")
    void challengeEmpiricalZeroAllocation_10000Frames() {
        var layout = new ParticleComputeLayout(2048);
        layout.particleCount = 2048;
        layout.accelerationY = -9.81f;
        layout.dampingIsStepFactor = true;

        for (int i = 0; i < 2048; i++) {
            int p = i * 4;
            layout.positionFloatView.put(p, (float) (i % 32)).put(p + 1, 50.0f).put(p + 2, (float) (i % 32)).put(p + 3, 0.1f);
            layout.velocityFloatView.put(p, 0.1f).put(p + 1, 0.0f).put(p + 2, 0.1f).put(p + 3, 10000.0f);
        }

        var activeFields = List.of(
                new Model.ParticleForceField(Model.ParticleForceFieldType.VORTEX, new Model.Vec3(16, 50, 16), new Model.Vec3(0, 1, 0), 25.0, 15.0, 1.0, 0.0, 401),
                new Model.ParticleForceField(Model.ParticleForceFieldType.TURBULENCE, new Model.Vec3(16, 50, 16), new Model.Vec3(0, 1, 0), 25.0, 5.0, 1.0, 0.5, 402),
                new Model.ParticleForceField(Model.ParticleForceFieldType.ATTRACT, new Model.Vec3(16, 20, 16), new Model.Vec3(0, 1, 0), 30.0, 20.0, 1.0, 0.0, 403)
        );
        layout.packForceFields(activeFields, 0.0f, 0.016f, 0.98f);

        // Thorough warmup: 2,500 iterations for complete C2 JIT compilation & OSR
        for (int i = 0; i < 2_500; i++) {
            ComputeRegistry.stepParticles(layout, 0.016f);
        }

        var threadBean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        org.junit.jupiter.api.Assumptions.assumeTrue(threadBean.isThreadAllocatedMemorySupported(),
                "Thread allocation counters are unavailable on this JVM");
        if (!threadBean.isThreadAllocatedMemoryEnabled()) threadBean.setThreadAllocatedMemoryEnabled(true);

        long threadId = Thread.currentThread().threadId();
        long before = threadBean.getThreadAllocatedBytes(threadId);

        // Execute 10,000 continuous frames
        for (int frame = 0; frame < 10_000; frame++) {
            ComputeRegistry.stepParticles(layout, 0.016f);
        }

        long after = threadBean.getThreadAllocatedBytes(threadId);
        long allocated = after - before;

        assertEquals(0L, allocated, "10,000 continuous frames must allocate strictly 0 heap bytes, but allocated " + allocated + " bytes");
    }

    @Test
    @DisplayName("Challenge 6: Strict 0 heap bytes at 65,536 maximum particle limit")
    void challengeEmpiricalZeroAllocation_65536Particles() {
        var layout = new ParticleComputeLayout(65536);
        layout.particleCount = 65536;
        layout.accelerationY = -9.81f;

        for (int i = 0; i < 65536; i++) {
            int p = i * 4;
            layout.positionFloatView.put(p, 1.0f).put(p + 1, 2.0f).put(p + 2, 3.0f).put(p + 3, 0.1f);
            layout.velocityFloatView.put(p, 0.1f).put(p + 1, 0.2f).put(p + 2, 0.3f).put(p + 3, 100.0f);
        }

        var fields = List.of(
                new Model.ParticleForceField(Model.ParticleForceFieldType.ATTRACT, new Model.Vec3(0, 0, 0), new Model.Vec3(0, 1, 0), 100.0, 10.0, 1.0, 0.0, 501),
                new Model.ParticleForceField(Model.ParticleForceFieldType.WIND, new Model.Vec3(0, 0, 0), new Model.Vec3(1, 0, 0), 100.0, 5.0, 1.0, 0.0, 502)
        );
        layout.packForceFields(fields, 0.0f, 0.016f, 0.99f);

        // Warmup: 2,500 iterations
        for (int i = 0; i < 2_500; i++) {
            ComputeRegistry.stepParticles(layout, 0.016f);
        }

        var threadBean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        org.junit.jupiter.api.Assumptions.assumeTrue(threadBean.isThreadAllocatedMemorySupported(),
                "Thread allocation counters are unavailable on this JVM");
        if (!threadBean.isThreadAllocatedMemoryEnabled()) threadBean.setThreadAllocatedMemoryEnabled(true);

        long threadId = Thread.currentThread().threadId();
        long before = threadBean.getThreadAllocatedBytes(threadId);

        // Execute 100 frames at max capacity
        for (int frame = 0; frame < 100; frame++) {
            ComputeRegistry.stepParticles(layout, 0.016f);
        }

        long after = threadBean.getThreadAllocatedBytes(threadId);
        long allocated = after - before;

        assertEquals(0L, allocated, "65,536 particles limit must allocate strictly 0 heap bytes, but allocated " + allocated + " bytes");
    }

    @Test
    @DisplayName("Challenge 7: Zero heap bytes across dynamic timestep variations")
    void challengeEmpiricalZeroAllocation_DynamicDt() {
        var layout = new ParticleComputeLayout(512);
        layout.particleCount = 256;
        for (int i = 0; i < 256; i++) {
            int p = i * 4;
            layout.positionFloatView.put(p, 0.0f).put(p + 1, 10.0f).put(p + 2, 0.0f).put(p + 3, 0.1f);
            layout.velocityFloatView.put(p, 0.0f).put(p + 1, 0.0f).put(p + 2, 0.0f).put(p + 3, 10.0f);
        }

        var threadBean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        org.junit.jupiter.api.Assumptions.assumeTrue(threadBean.isThreadAllocatedMemorySupported(),
                "Thread allocation counters are unavailable on this JVM");
        if (!threadBean.isThreadAllocatedMemoryEnabled()) threadBean.setThreadAllocatedMemoryEnabled(true);

        long threadId = Thread.currentThread().threadId();
        // Warm the exact same loop and all four timestep branches, including
        // the management query, before measuring steady-state allocations.
        stepDynamicFrames(layout,10_000);
        threadBean.getThreadAllocatedBytes(threadId);
        long before = threadBean.getThreadAllocatedBytes(threadId);
        stepDynamicFrames(layout,1_000);
        long after = threadBean.getThreadAllocatedBytes(threadId);
        assertEquals(0L, after - before, "Dynamic dt stepping must allocate strictly 0 heap bytes");
    }

    private static void stepDynamicFrames(ParticleComputeLayout layout,int frames) {
        for (int frame = 0; frame < frames; frame++) {
            float dt = switch (frame % 4) {
                case 0 -> 0.016f;
                case 1 -> 0.0f;
                case 2 -> -0.016f;
                default -> 0.033f;
            };
            ComputeRegistry.stepParticles(layout, dt);
        }

    }
}
