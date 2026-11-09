package dev.archetype.vfx.core.compute;

import dev.archetype.vfx.core.GpuParticleBuffer;
import dev.archetype.vfx.core.Model;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.management.ManagementFactory;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Tier 1 & Tier 2 Boundary, Barrier, and Zero-Allocation tests for Compute Subsystem.
 * Enforces zero-allocation hot loops, boundary value handling (0 particles, 65536 capacity,
 * expired particles, infinite lifetime, r=0 singularities), and buffer coherence.
 */
class ComputeBoundaryAndBarrierTest {

    @BeforeEach
    @AfterEach
    void resetRegistry() {
        ComputeRegistry.resetToCpu();
    }

    // =========================================================================
    // Boundary Value Analysis: Particle Lifetimes & Kinematic Flags (F4)
    // =========================================================================

    @Test
    void testExpiredParticleLifetimeBoundary() {
        var layout = new ParticleComputeLayout(16);
        layout.particleCount = 2;
        layout.accelerationY = -9.81f;

        // Particle 0: Active (age = 0.5, life = 2.0)
        // Particle 1: Expired (age = 2.5, life = 2.0) -> age >= life && life > 0.0
        layout.positionFloatView.position(0);
        layout.velocityFloatView.position(0);

        layout.positionFloatView.put(0.0f).put(10.0f).put(0.0f).put(0.5f);
        layout.velocityFloatView.put(0.0f).put(0.0f).put(0.0f).put(2.0f);

        layout.positionFloatView.put(5.0f).put(20.0f).put(5.0f).put(2.5f);
        layout.velocityFloatView.put(1.0f).put(2.0f).put(3.0f).put(2.0f);

        boolean ok = ComputeRegistry.stepParticles(layout, 0.05f);
        assertTrue(ok);

        // Active particle should have moved under gravity
        float activeY = layout.positionFloatView.get(1);
        float activeVy = layout.velocityFloatView.get(1);
        assertTrue(activeY < 10.0f, "Active particle must fall under gravity");
        assertTrue(activeVy < 0.0f, "Active particle velocity must become negative");

        // Expired particle must remain strictly unchanged
        assertEquals(5.0f, layout.positionFloatView.get(4), 1e-6f, "Expired particle posX must not change");
        assertEquals(20.0f, layout.positionFloatView.get(5), 1e-6f, "Expired particle posY must not change");
        assertEquals(5.0f, layout.positionFloatView.get(6), 1e-6f, "Expired particle posZ must not change");
        assertEquals(2.5f, layout.positionFloatView.get(7), 1e-6f, "Expired particle age must not advance");

        assertEquals(1.0f, layout.velocityFloatView.get(4), 1e-6f, "Expired particle velX must not change");
        assertEquals(2.0f, layout.velocityFloatView.get(5), 1e-6f, "Expired particle velY must not change");
        assertEquals(3.0f, layout.velocityFloatView.get(6), 1e-6f, "Expired particle velZ must not change");
    }

    @Test
    void testInfiniteLifetimeZeroBoundary() {
        var layout = new ParticleComputeLayout(16);
        layout.particleCount = 1;
        layout.accelerationY = -9.81f;

        // Infinite lifetime convention: lifetime == 0.0f, even if age is high
        layout.positionFloatView.position(0);
        layout.velocityFloatView.position(0);

        layout.positionFloatView.put(0.0f).put(100.0f).put(0.0f).put(9999.0f);
        layout.velocityFloatView.put(0.0f).put(0.0f).put(0.0f).put(0.0f);

        boolean ok = ComputeRegistry.stepParticles(layout, 0.1f);
        assertTrue(ok);

        float posY = layout.positionFloatView.get(1);
        float velY = layout.velocityFloatView.get(1);
        float age = layout.positionFloatView.get(3);

        assertTrue(posY < 100.0f, "Particle with life=0.0 must simulate infinitely");
        assertTrue(velY < 0.0f, "Particle with life=0.0 must accelerate");
        assertEquals(9999.1f, age, 1e-3f, "Age must advance by dt");
    }

    @Test
    void testIntegrateAgeFlagToggle() {
        var layout = new ParticleComputeLayout(16);
        layout.particleCount = 1;
        layout.accelerationX = 10.0f;
        layout.integrateAge = false;

        layout.positionFloatView.position(0);
        layout.velocityFloatView.position(0);
        layout.positionFloatView.put(0.0f).put(0.0f).put(0.0f).put(1.234f);
        layout.velocityFloatView.put(0.0f).put(0.0f).put(0.0f).put(10.0f);

        ComputeRegistry.stepParticles(layout, 0.05f);

        // Kinematics updated
        assertTrue(layout.positionFloatView.get(0) > 0.0f, "Position must advance");
        // Age remains constant
        assertEquals(1.234f, layout.positionFloatView.get(3), 1e-6f, "Age must not advance when integrateAge is false");

        // Toggle back to true
        layout.integrateAge = true;
        ComputeRegistry.stepParticles(layout, 0.05f);
        assertEquals(1.284f, layout.positionFloatView.get(3), 1e-4f, "Age must advance when integrateAge is true");
    }

    @Test
    void testDampingIsStepFactorToggle() {
        // Model 1: dampingIsStepFactor = true (v = v * damping)
        var layoutStep = new ParticleComputeLayout(16);
        layoutStep.particleCount = 1;
        layoutStep.dampingIsStepFactor = true;
        layoutStep.positionFloatView.position(0);
        layoutStep.velocityFloatView.position(0);
        layoutStep.positionFloatView.put(0.0f).put(0.0f).put(0.0f).put(0.0f);
        layoutStep.velocityFloatView.put(10.0f).put(0.0f).put(0.0f).put(10.0f);
        layoutStep.packForceFields(List.of(), 0.0f, 0.1f, 0.8f);

        ComputeRegistry.stepParticles(layoutStep, 0.1f);
        float velStep = layoutStep.velocityFloatView.get(0);
        assertEquals(8.0f, velStep, 1e-4f, "Step factor damping must multiply velocity by damping directly (10 * 0.8 = 8)");

        // Model 2: dampingIsStepFactor = false (v = v * damping^dt)
        var layoutPow = new ParticleComputeLayout(16);
        layoutPow.particleCount = 1;
        layoutPow.dampingIsStepFactor = false;
        layoutPow.positionFloatView.position(0);
        layoutPow.velocityFloatView.position(0);
        layoutPow.positionFloatView.put(0.0f).put(0.0f).put(0.0f).put(0.0f);
        layoutPow.velocityFloatView.put(10.0f).put(0.0f).put(0.0f).put(10.0f);
        layoutPow.packForceFields(List.of(), 0.0f, 0.1f, 0.8f);

        ComputeRegistry.stepParticles(layoutPow, 0.1f);
        float velPow = layoutPow.velocityFloatView.get(0);
        float expected = 10.0f * (float) Math.pow(0.8, 0.1);
        assertEquals(expected, velPow, 1e-4f, "Exponential damping must multiply velocity by damping^dt");
        assertNotEquals(velStep, velPow, 1e-3f, "Step factor and exponential damping must produce distinct behaviors");
    }

    // =========================================================================
    // Singularity Protection at r = 0 (Attract, Repel, Vortex)
    // =========================================================================

    @Test
    void testAttractAndRepelSingularityAtZeroDistance() {
        var layout = new ParticleComputeLayout(16);
        layout.particleCount = 2;

        // Particle 0 at (10, 20, 30) exactly coincident with Attract field
        // Particle 1 at (10, 20, 30) exactly coincident with Repel field
        layout.positionFloatView.position(0);
        layout.velocityFloatView.position(0);
        layout.positionFloatView.put(10.0f).put(20.0f).put(30.0f).put(0.1f);
        layout.velocityFloatView.put(0.0f).put(0.0f).put(0.0f).put(10.0f);
        layout.positionFloatView.put(10.0f).put(20.0f).put(30.0f).put(0.1f);
        layout.velocityFloatView.put(0.0f).put(0.0f).put(0.0f).put(10.0f);

        var attractField = new Model.ParticleForceField(
                Model.ParticleForceFieldType.ATTRACT,
                new Model.Vec3(10.0, 20.0, 30.0),
                new Model.Vec3(0, 1, 0),
                5.0, 100.0, 1.0, 0.0, 1
        );
        var repelField = new Model.ParticleForceField(
                Model.ParticleForceFieldType.REPEL,
                new Model.Vec3(10.0, 20.0, 30.0),
                new Model.Vec3(0, 1, 0),
                5.0, 100.0, 1.0, 0.0, 2
        );

        layout.packForceFields(List.of(attractField, repelField), 0.0f, 0.016f, 1.0f);
        boolean ok = ComputeRegistry.stepParticles(layout, 0.016f);
        assertTrue(ok);

        for (int i = 0; i < 2; i++) {
            float vx = layout.velocityFloatView.get(i * 4);
            float vy = layout.velocityFloatView.get(i * 4 + 1);
            float vz = layout.velocityFloatView.get(i * 4 + 2);
            float px = layout.positionFloatView.get(i * 4);
            float py = layout.positionFloatView.get(i * 4 + 1);
            float pz = layout.positionFloatView.get(i * 4 + 2);

            assertFalse(Float.isNaN(vx), "Velocity X must not be NaN at r=0 singularity");
            assertFalse(Float.isNaN(vy), "Velocity Y must not be NaN at r=0 singularity");
            assertFalse(Float.isNaN(vz), "Velocity Z must not be NaN at r=0 singularity");
            assertFalse(Float.isInfinite(vx), "Velocity X must not be Infinite at r=0 singularity");
            assertFalse(Float.isInfinite(vy), "Velocity Y must not be Infinite at r=0 singularity");
            assertFalse(Float.isInfinite(vz), "Velocity Z must not be Infinite at r=0 singularity");

            assertFalse(Float.isNaN(px), "Position X must not be NaN");
            assertFalse(Float.isNaN(py), "Position Y must not be NaN");
            assertFalse(Float.isNaN(pz), "Position Z must not be NaN");
        }
    }

    @Test
    void testVortexSingularityAndCollinearAxis() {
        var layout = new ParticleComputeLayout(16);
        layout.particleCount = 2;

        // Particle 0: at center of vortex (r = 0)
        // Particle 1: along vortex axis (cross product = 0)
        layout.positionFloatView.position(0);
        layout.velocityFloatView.position(0);
        layout.positionFloatView.put(0.0f).put(0.0f).put(0.0f).put(0.0f);
        layout.velocityFloatView.put(0.0f).put(0.0f).put(0.0f).put(5.0f);
        layout.positionFloatView.put(0.0f).put(2.0f).put(0.0f).put(0.0f);
        layout.velocityFloatView.put(0.0f).put(0.0f).put(0.0f).put(5.0f);

        var vortex = new Model.ParticleForceField(
                Model.ParticleForceFieldType.VORTEX,
                new Model.Vec3(0, 0, 0),
                new Model.Vec3(0, 1, 0),
                10.0, 50.0, 1.0, 0.0, 42
        );
        layout.packForceFields(List.of(vortex), 0.0f, 0.016f, 1.0f);

        boolean ok = ComputeRegistry.stepParticles(layout, 0.016f);
        assertTrue(ok);

        for (int i = 0; i < 2; i++) {
            float vx = layout.velocityFloatView.get(i * 4);
            float vy = layout.velocityFloatView.get(i * 4 + 1);
            float vz = layout.velocityFloatView.get(i * 4 + 2);
            assertFalse(Float.isNaN(vx), "Vortex velocity X must not be NaN");
            assertFalse(Float.isNaN(vy), "Vortex velocity Y must not be NaN");
            assertFalse(Float.isNaN(vz), "Vortex velocity Z must not be NaN");
            assertFalse(Float.isInfinite(vx), "Vortex velocity X must not be Inf");
            assertFalse(Float.isInfinite(vy), "Vortex velocity Y must not be Inf");
            assertFalse(Float.isInfinite(vz), "Vortex velocity Z must not be Inf");
        }
    }

    // =========================================================================
    // Shader Uniforms & Layout Sizing (F2 & F3)
    // =========================================================================

    @Test
    void testComputeShaderUniformDeclarations() {
        String glsl = ParticleComputeLayout.COMPUTE_SHADER_GLSL;
        assertNotNull(glsl);
        assertTrue(glsl.contains("uniform uint particleCount;"), "Must declare uniform particleCount");
        assertTrue(glsl.contains("uniform vec3 baseAcceleration;"), "Must declare uniform baseAcceleration");
        assertTrue(glsl.contains("uniform bool integrateAge;"), "Must declare uniform integrateAge");
        assertTrue(glsl.contains("uniform bool dampingIsStepFactor;"), "Must declare uniform dampingIsStepFactor");
        assertTrue(glsl.contains("uniform vec3 noisePhase[32];"), "Must declare uniform noisePhase[32]");
    }

    @Test
    void testComputeShaderWorkgroupSizeCalculation() {
        // Ceiling division formula: (count + 255) / 256
        assertEquals(0, calculateWorkgroups(0));
        assertEquals(1, calculateWorkgroups(1));
        assertEquals(1, calculateWorkgroups(255));
        assertEquals(1, calculateWorkgroups(256));
        assertEquals(2, calculateWorkgroups(257));
        assertEquals(2, calculateWorkgroups(512));
        assertEquals(3, calculateWorkgroups(513));
        assertEquals(16, calculateWorkgroups(4096));
        assertEquals(256, calculateWorkgroups(65536));
    }

    private static int calculateWorkgroups(int count) {
        if (count <= 0) return 0;
        return (count + 255) / 256;
    }

    @Test
    void testComputeBufferLayoutUnalignedArbitraryCapacity() {
        int[] testValues = {0, 1, 15, 16, 17, 31, 32, 63, 64, 65535, 65536};
        int[] alignments = {4, 16, 32};

        for (int align : alignments) {
            for (int val : testValues) {
                int aligned = ComputeBufferLayout.align(val, align);
                assertTrue(aligned >= val, "Aligned value " + aligned + " must be >= " + val);
                assertEquals(0, aligned % align, "Aligned value " + aligned + " must be a multiple of " + align);
            }
        }
    }

    @Test
    void testEnsureCapacityDoesNotShrink() {
        var layout = new ParticleComputeLayout(1024);
        int initialCap = layout.particleCapacity;
        assertTrue(initialCap >= 1024);
        ByteBuffer posBuf = layout.positionBuffer;
        ByteBuffer velBuf = layout.velocityBuffer;

        layout.ensureCapacity(512);
        assertEquals(initialCap, layout.particleCapacity, "Requesting smaller capacity must not shrink capacity");
        assertSame(posBuf, layout.positionBuffer, "Buffer references must remain stable");
        assertSame(velBuf, layout.velocityBuffer, "Buffer references must remain stable");
    }

    @Test
    void testBufferUploadWithZeroParticles() {
        var pool = new GpuParticleBuffer(256);
        pool.aliveCount = 0;

        var layout = new ParticleComputeLayout(256);
        layout.uploadFrom(pool);
        assertEquals(0, layout.particleCount);

        boolean ok = ComputeRegistry.stepParticles(layout, 0.016f);
        assertTrue(ok, "Zero particles step must return true safely");

        layout.downloadTo(pool);
        assertEquals(0, pool.aliveCount);
    }

    // =========================================================================
    // Memory Barrier & Direct Buffer Coherence (F5)
    // =========================================================================

    @Test
    void testDirectBufferPositionAndLimitCoherence() {
        var layout = new ParticleComputeLayout(128);
        layout.particleCount = 64;

        layout.positionFloatView.position(0);
        layout.velocityFloatView.position(0);
        for (int i = 0; i < 64; i++) {
            layout.positionFloatView.put((float) i).put(0.0f).put(0.0f).put(0.1f);
            layout.velocityFloatView.put(1.0f).put(0.0f).put(0.0f).put(10.0f);
        }

        ComputeRegistry.stepParticles(layout, 0.016f);

        // After simulation, exactly 64 particles (256 floats) were written
        assertEquals(64 * 4, layout.positionFloatView.position(), "Position float view position should be at written end (64 * 4)");
        assertEquals(64 * 4, layout.velocityFloatView.position(), "Velocity float view position should be at written end (64 * 4)");
        assertTrue(layout.positionFloatView.limit() >= 64 * 4, "Position float view limit must cover particles");
        assertTrue(layout.velocityFloatView.limit() >= 64 * 4, "Velocity float view limit must cover particles");

        // Verify rewinding allows clean reading without underflow
        layout.positionFloatView.position(0);
        layout.velocityFloatView.position(0);
        for (int i = 0; i < 64; i++) {
            assertFalse(Float.isNaN(layout.positionFloatView.get()));
            assertFalse(Float.isNaN(layout.positionFloatView.get()));
            assertFalse(Float.isNaN(layout.positionFloatView.get()));
            assertFalse(Float.isNaN(layout.positionFloatView.get()));
        }
    }

    @Test
    void testReadbackBufferClearContract() {
        var layout = new ParticleComputeLayout(64);
        layout.particleCount = 32;

        for (int frame = 0; frame < 50; frame++) {
            var staged = layout.stageDispatch();
            assertNotNull(staged);
            assertEquals(layout.particleCount, staged.particleCount);
            layout.commitDispatch(staged);
        }
    }

    @Test
    void testCpuFallbackBypassesMemoryBarriers() {
        var layout = new ParticleComputeLayout(32);
        layout.particleCount = 16;
        layout.accelerationY = -9.81f;

        // Even with no OpenGL context or GPU driver, CPU fallback completes without exception
        assertEquals(ComputeBackend.BackendType.CPU, ComputeRegistry.getActiveBackendType());
        boolean success = ComputeRegistry.stepParticles(layout, 0.016f);
        assertTrue(success, "CPU fallback particle step must succeed without GL barrier calls");
    }

    // =========================================================================
    // Zero-Allocation Hot Loop Verifications (F9)
    // =========================================================================

    @Test
    void testZeroAllocationFluidSimulationSteadyState() {
        FluidComputeLayout layout = new FluidComputeLayout(32);
        float[] px = {0.0f, 0.05f, 0.0f, 0.05f};
        float[] py = {1.0f, 1.0f, 1.05f, 1.05f};
        float[] pz = {0.0f, 0.0f, 0.0f, 0.0f};
        float[] vx = {0, 0, 0, 0};
        float[] vy = {0, 0, 0, 0};
        float[] vz = {0, 0, 0, 0};

        layout.pack(px, py, pz, vx, vy, vz, 4);

        // Warmup 2,000 iterations for JIT compilation
        for (int i = 0; i < 2_000; i++) {
            ComputeRegistry.stepFluid(layout, 0.01f, 2, 0.2f, 1000.0f, 0.02f, 0.1f);
        }

        var threadBean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        org.junit.jupiter.api.Assumptions.assumeTrue(threadBean.isThreadAllocatedMemorySupported(),
                "Thread allocation counters are unavailable on this JVM");
        if (!threadBean.isThreadAllocatedMemoryEnabled()) threadBean.setThreadAllocatedMemoryEnabled(true);

        long threadId = Thread.currentThread().threadId();
        long before = threadBean.getThreadAllocatedBytes(threadId);

        for (int i = 0; i < 100; i++) {
            ComputeRegistry.stepFluid(layout, 0.01f, 2, 0.2f, 1000.0f, 0.02f, 0.1f);
        }

        long after = threadBean.getThreadAllocatedBytes(threadId);
        assertEquals(0L, after - before, "Steady-state fluid simulation must allocate 0 heap bytes");
    }

    @Test
    void testZeroAllocationWithAllSevenForceFieldsActive() {
        var layout = new ParticleComputeLayout(512);
        layout.particleCount = 256;

        for (int i = 0; i < 256; i++) {
            int p = i * 4;
            layout.positionFloatView.put(p, (float) (i % 5)).put(p + 1, (float) (i % 7)).put(p + 2, (float) (i % 3)).put(p + 3, 0.1f);
            layout.velocityFloatView.put(p, 0.0f).put(p + 1, 0.0f).put(p + 2, 0.0f).put(p + 3, 100.0f);
        }

        var allSevenFields = List.of(
                new Model.ParticleForceField(Model.ParticleForceFieldType.ATTRACT, new Model.Vec3(0, 0, 0), new Model.Vec3(0, 1, 0), 10.0, 5.0, 1.0, 0.0, 1),
                new Model.ParticleForceField(Model.ParticleForceFieldType.REPEL, new Model.Vec3(5, 5, 5), new Model.Vec3(0, 1, 0), 10.0, 5.0, 1.0, 0.0, 2),
                new Model.ParticleForceField(Model.ParticleForceFieldType.VORTEX, new Model.Vec3(0, 2, 0), new Model.Vec3(0, 1, 0), 8.0, 15.0, 1.0, 0.0, 3),
                new Model.ParticleForceField(Model.ParticleForceFieldType.WIND, new Model.Vec3(0, 0, 0), new Model.Vec3(1, 0, 0), 20.0, 10.0, 1.0, 0.0, 4),
                new Model.ParticleForceField(Model.ParticleForceFieldType.TURBULENCE, new Model.Vec3(1, 1, 1), new Model.Vec3(0, 1, 0), 6.0, 8.0, 2.0, 1.0, 5),
                new Model.ParticleForceField(Model.ParticleForceFieldType.RIFT_SUCTION, new Model.Vec3(2, 2, 2), new Model.Vec3(0, 1, 0), 8.0, 20.0, 1.0, 0.0, 6),
                new Model.ParticleForceField(Model.ParticleForceFieldType.SUPERSONIC_WAKE, new Model.Vec3(0, 0, 0), new Model.Vec3(0, 0, 1), 12.0, 30.0, 1.0, 1.0, 7)
        );

        layout.packForceFields(allSevenFields, 1.0f, 0.016f, 0.95f);

        // Warmup 5,000 iterations for JIT compilation
        for (int i = 0; i < 5_000; i++) {
            resetParticles(layout, 256);
            ComputeRegistry.stepParticles(layout, 0.016f);
        }

        var threadBean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        org.junit.jupiter.api.Assumptions.assumeTrue(threadBean.isThreadAllocatedMemorySupported(),
                "Thread allocation counters are unavailable on this JVM");
        if (!threadBean.isThreadAllocatedMemoryEnabled()) threadBean.setThreadAllocatedMemoryEnabled(true);

        long threadId = Thread.currentThread().threadId();
        long before = threadBean.getThreadAllocatedBytes(threadId);

        for (int i = 0; i < 100; i++) {
            resetParticles(layout, 256);
            ComputeRegistry.stepParticles(layout, 0.016f);
        }

        long after = threadBean.getThreadAllocatedBytes(threadId);
        assertEquals(0L, after - before, "Steady-state stepping with all 7 forces must allocate 0 heap bytes");
    }

    @Test
    void testZeroAllocationAtZeroParticles() {
        var layout = new ParticleComputeLayout(64);
        layout.particleCount = 0;

        for (int i = 0; i < 2_000; i++) {
            ComputeRegistry.stepParticles(layout, 0.016f);
        }

        var threadBean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        org.junit.jupiter.api.Assumptions.assumeTrue(threadBean.isThreadAllocatedMemorySupported(),
                "Thread allocation counters are unavailable on this JVM");
        if (!threadBean.isThreadAllocatedMemoryEnabled()) threadBean.setThreadAllocatedMemoryEnabled(true);

        long threadId = Thread.currentThread().threadId();
        long before = threadBean.getThreadAllocatedBytes(threadId);

        for (int i = 0; i < 100; i++) {
            ComputeRegistry.stepParticles(layout, 0.016f);
        }

        long after = threadBean.getThreadAllocatedBytes(threadId);
        assertEquals(0L, after - before, "Simulation with 0 particles must allocate 0 heap bytes");
    }

    @Test
    void testZeroAllocationAtMaxCapacity65536() {
        var layout = new ParticleComputeLayout(65536);
        layout.particleCount = 65536;

        resetParticles(layout, 65536);

        // Warmup iterations
        for (int i = 0; i < 2_000; i++) {
            ComputeRegistry.stepParticles(layout, 0.016f);
        }

        var threadBean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        org.junit.jupiter.api.Assumptions.assumeTrue(threadBean.isThreadAllocatedMemorySupported(),
                "Thread allocation counters are unavailable on this JVM");
        if (!threadBean.isThreadAllocatedMemoryEnabled()) threadBean.setThreadAllocatedMemoryEnabled(true);

        long threadId = Thread.currentThread().threadId();
        long before = threadBean.getThreadAllocatedBytes(threadId);

        for (int i = 0; i < 20; i++) {
            ComputeRegistry.stepParticles(layout, 0.016f);
        }

        long after = threadBean.getThreadAllocatedBytes(threadId);
        assertEquals(0L, after - before, "Simulation at max capacity 65536 must allocate 0 heap bytes");
    }

    @Test
    void testZeroAllocationDuringCpuFallbackTransitions() {
        var layout = new ParticleComputeLayout(128);
        layout.particleCount = 64;
        resetParticles(layout, 64);

        // Register mock failing GPU backend
        ComputeRegistry.register(new ComputeBackend() {
            @Override public BackendType backendType() { return BackendType.GPU; }
            @Override public String name() { return "FailingGpuMock"; }
            @Override public boolean isAvailable() { return true; }
            @Override public boolean stepCloth(ClothComputeLayout layout, float dt, int substeps, float gravityY) { return false; }
            @Override public boolean stepFluid(FluidComputeLayout layout, float dt, int substeps, float smoothingRadius, float restDensity, float particleMass, float viscosity) { return false; }
            @Override public boolean stepParticles(ParticleComputeLayout l, float dt) { return false; }
        });

        // Warmup 20,000 iterations for JIT compilation
        for (int i = 0; i < 20_000; i++) {
            resetParticles(layout, 64);
            ComputeRegistry.stepParticles(layout, 0.016f);
        }

        var threadBean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        org.junit.jupiter.api.Assumptions.assumeTrue(threadBean.isThreadAllocatedMemorySupported(),
                "Thread allocation counters are unavailable on this JVM");
        if (!threadBean.isThreadAllocatedMemoryEnabled()) threadBean.setThreadAllocatedMemoryEnabled(true);

        long threadId = Thread.currentThread().threadId();
        long before = threadBean.getThreadAllocatedBytes(threadId);

        for (int i = 0; i < 100; i++) {
            resetParticles(layout, 64);
            ComputeRegistry.stepParticles(layout, 0.016f);
        }

        long after = threadBean.getThreadAllocatedBytes(threadId);
        assertEquals(0L, after - before, "Fallback transition dispatch must allocate 0 heap bytes");
    }

    @Test
    void testZeroAllocationWithZeroDt() {
        var layout = new ParticleComputeLayout(128);
        layout.particleCount = 64;
        resetParticles(layout, 64);

        for (int i = 0; i < 2_000; i++) {
            ComputeRegistry.stepParticles(layout, 0.0f);
        }

        var threadBean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        org.junit.jupiter.api.Assumptions.assumeTrue(threadBean.isThreadAllocatedMemorySupported(),
                "Thread allocation counters are unavailable on this JVM");
        if (!threadBean.isThreadAllocatedMemoryEnabled()) threadBean.setThreadAllocatedMemoryEnabled(true);

        long threadId = Thread.currentThread().threadId();
        long before = threadBean.getThreadAllocatedBytes(threadId);

        for (int i = 0; i < 100; i++) {
            ComputeRegistry.stepParticles(layout, 0.0f);
        }

        long after = threadBean.getThreadAllocatedBytes(threadId);
        assertEquals(0L, after - before, "Stepping with dt=0.0 must allocate 0 heap bytes");
    }

    @Test
    void testZeroAllocationForceFieldRePacking() {
        var layout = new ParticleComputeLayout(64);
        var preallocatedFields = new ArrayList<Model.ParticleForceField>(32);
        for (int i = 0; i < 32; i++) {
            preallocatedFields.add(new Model.ParticleForceField(
                    Model.ParticleForceFieldType.ATTRACT,
                    new Model.Vec3(i, 0, 0),
                    new Model.Vec3(0, 1, 0),
                    5.0, 10.0, 1.0, 0.0, i
            ));
        }

        for (int i = 0; i < 2_000; i++) {
            layout.packForceFields(preallocatedFields, (float) i * 0.016f, 0.016f, 0.95f);
        }

        var threadBean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        org.junit.jupiter.api.Assumptions.assumeTrue(threadBean.isThreadAllocatedMemorySupported(),
                "Thread allocation counters are unavailable on this JVM");
        if (!threadBean.isThreadAllocatedMemoryEnabled()) threadBean.setThreadAllocatedMemoryEnabled(true);

        long threadId = Thread.currentThread().threadId();
        long before = threadBean.getThreadAllocatedBytes(threadId);

        for (int i = 0; i < 100; i++) {
            layout.packForceFields(preallocatedFields, (float) i * 0.016f, 0.016f, 0.95f);
        }

        long after = threadBean.getThreadAllocatedBytes(threadId);
        assertEquals(0L, after - before, "Repeated force field packing must allocate 0 heap bytes");
    }

    private static void resetParticles(ParticleComputeLayout layout, int count) {
        for (int i = 0; i < count; i++) {
            int p = i * 4;
            layout.positionFloatView.put(p, 1.0f).put(p + 1, 2.0f).put(p + 2, 3.0f).put(p + 3, 0.1f);
            layout.velocityFloatView.put(p, 0.1f).put(p + 1, 0.2f).put(p + 2, 0.3f).put(p + 3, 10.0f);
        }
    }
}
