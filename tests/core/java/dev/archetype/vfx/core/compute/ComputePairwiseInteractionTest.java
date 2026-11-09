package dev.archetype.vfx.core.compute;

import dev.archetype.vfx.core.Model;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Tier 3 Pairwise Combinatorial Interaction Test Suite.
 * Covers pairwise combinations across execution backends, dynamic capacity expansion,
 * multi-force fields, dynamic availability toggling, boundary conditions, zero-allocation
 * registry lookups, lifecycle resets, damping modes, and linkage error recovery.
 */
class ComputePairwiseInteractionTest {

    @BeforeEach
    @AfterEach
    void resetState() {
        ComputeRegistry.resetToCpu();
    }

    /**
     * P01: GPU Exception x Atomic Staging Rollback
     * GPU backend throws RuntimeException during active simulation.
     * Staging isolation prevents partial writes; CPU fallback seamlessly takes over;
     * authoritative buffers remain uncorrupted; returns true.
     */
    @Test
    void testPairwise_GpuException_With_AtomicStagingRollback() {
        var layout = new ParticleComputeLayout(64);
        layout.particleCount = 10;
        layout.accelerationY = -9.81f;

        for (int i = 0; i < 10; i++) {
            int p = i * 4;
            layout.positionFloatView.put(p, 0.0f).put(p + 1, 100.0f).put(p + 2, 0.0f).put(p + 3, 0.1f);
            layout.velocityFloatView.put(p, 0.0f).put(p + 1, 0.0f).put(p + 2, 0.0f).put(p + 3, 10.0f);
        }

        // Mock GPU backend that corrupts the staged layout and throws an exception
        ComputeRegistry.register(new ComputeBackend() {
            @Override public BackendType backendType() { return BackendType.GPU; }
            @Override public String name() { return "CrashingGpu"; }
            @Override public boolean isAvailable() { return true; }
            @Override public boolean stepCloth(ClothComputeLayout l, float dt, int s, float g) { return false; }
            @Override public boolean stepFluid(FluidComputeLayout l, float dt, int s, float r, float rd, float m, float v) { return false; }

            @Override
            public boolean stepParticles(ParticleComputeLayout stagedLayout, float dt) {
                // Attempt to corrupt staged buffers
                stagedLayout.positionFloatView.put(0, 999999.0f);
                throw new RuntimeException("GPU Driver Context Lost mid-dispatch");
            }
        });

        long initialFallbacks = ComputeRegistry.cpuFallbacks();
        boolean success = ComputeRegistry.stepParticles(layout, 0.016f);
        assertTrue(success, "ComputeRegistry must catch exception and seamlessly fall back to CPU");
        assertTrue(ComputeRegistry.cpuFallbacks() > initialFallbacks, "CPU fallback counter must increment");

        // Authoritative layout must NOT have the corrupted 999999.0f value
        float posX = layout.positionFloatView.get(0);
        float posY = layout.positionFloatView.get(1);
        assertEquals(0.0f, posX, 1e-5f, "Position X must not be corrupted by crashing GPU backend");
        assertTrue(posY < 100.0f, "Position Y must have advanced under CPU gravity fallback");
    }

    /**
     * P02: Buffer Capacity Expansion x Zero-Allocation Buffer Reuse
     * Buffer capacity expanded dynamically to 4096 particles, followed by steady-state steps.
     * Reallocation occurs cleanly once; subsequent 500 steps allocate 0 heap bytes.
     */
    @Test
    void testPairwise_CapacityExpansion_With_BufferReuse() {
        var layout = new ParticleComputeLayout(1024);
        layout.ensureCapacity(4096);
        layout.particleCount = 4096;

        resetParticleGrid(layout, 4096);

        // Warmup 2,000 iterations
        for (int i = 0; i < 2_000; i++) {
            ComputeRegistry.stepParticles(layout, 0.016f);
        }

        var threadBean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        org.junit.jupiter.api.Assumptions.assumeTrue(threadBean.isThreadAllocatedMemorySupported(),
                "Thread allocation counters are unavailable on this JVM");
        if (!threadBean.isThreadAllocatedMemoryEnabled()) threadBean.setThreadAllocatedMemoryEnabled(true);

        long threadId = Thread.currentThread().threadId();
        long before = threadBean.getThreadAllocatedBytes(threadId);

        for (int i = 0; i < 500; i++) {
            ComputeRegistry.stepParticles(layout, 0.016f);
        }

        long after = threadBean.getThreadAllocatedBytes(threadId);
        assertEquals(0L, after - before, "Steady-state stepping after capacity expansion must allocate 0 heap bytes");
    }

    /**
     * P03: Multi-Force Complex Interaction x CPU Reference Parity
     * Gravity + Damping + Turbulence + Rift Suction + Supersonic Wake evaluated on layout.
     * Stepping via default ComputeRegistry matches pure CpuFallbackComputeBackend reference exactly.
     */
    @Test
    void testPairwise_MultiForceInteraction_With_CpuFallbackParity() {
        var layoutA = new ParticleComputeLayout(64);
        var layoutB = new ParticleComputeLayout(64);
        layoutA.particleCount = 32;
        layoutB.particleCount = 32;

        layoutA.accelerationY = layoutB.accelerationY = -9.81f;
        layoutA.dampingIsStepFactor = layoutB.dampingIsStepFactor = true;

        var multiForces = List.of(
                new Model.ParticleForceField(Model.ParticleForceFieldType.RIFT_SUCTION, new Model.Vec3(0, 5, 0), new Model.Vec3(0, 1, 0), 10.0, 20.0, 2.0, 0.0, 100),
                new Model.ParticleForceField(Model.ParticleForceFieldType.SUPERSONIC_WAKE, new Model.Vec3(0, 0, 0), new Model.Vec3(1, 0, 0), 15.0, 25.0, 1.0, 1.0, 200),
                new Model.ParticleForceField(Model.ParticleForceFieldType.TURBULENCE, new Model.Vec3(1, 2, 1), new Model.Vec3(0, 1, 0), 8.0, 12.0, 1.5, 0.5, 300)
        );

        layoutA.packForceFields(multiForces, 1.0f, 0.016f, 0.95f);
        layoutB.packForceFields(multiForces, 1.0f, 0.016f, 0.95f);

        for (int i = 0; i < 32; i++) {
            int p = i * 4;
            float px = (float) (i % 4);
            float py = (float) (i % 8);
            float pz = (float) (i % 2);
            layoutA.positionFloatView.put(p, px).put(p + 1, py).put(p + 2, pz).put(p + 3, 0.1f);
            layoutB.positionFloatView.put(p, px).put(p + 1, py).put(p + 2, pz).put(p + 3, 0.1f);
            layoutA.velocityFloatView.put(p, 0.0f).put(p + 1, 0.0f).put(p + 2, 0.0f).put(p + 3, 10.0f);
            layoutB.velocityFloatView.put(p, 0.0f).put(p + 1, 0.0f).put(p + 2, 0.0f).put(p + 3, 10.0f);
        }

        // Advance 10 steps
        for (int step = 0; step < 10; step++) {
            ComputeRegistry.stepParticles(layoutA, 0.016f);
            CpuFallbackComputeBackend.INSTANCE.stepParticles(layoutB, 0.016f);
        }

        for (int i = 0; i < 32; i++) {
            int p = i * 4;
            assertEquals(layoutB.positionFloatView.get(p), layoutA.positionFloatView.get(p), 1e-4f, "Position X parity");
            assertEquals(layoutB.positionFloatView.get(p + 1), layoutA.positionFloatView.get(p + 1), 1e-4f, "Position Y parity");
            assertEquals(layoutB.positionFloatView.get(p + 2), layoutA.positionFloatView.get(p + 2), 1e-4f, "Position Z parity");
            assertEquals(layoutB.velocityFloatView.get(p), layoutA.velocityFloatView.get(p), 1e-4f, "Velocity X parity");
            assertEquals(layoutB.velocityFloatView.get(p + 1), layoutA.velocityFloatView.get(p + 1), 1e-4f, "Velocity Y parity");
            assertEquals(layoutB.velocityFloatView.get(p + 2), layoutA.velocityFloatView.get(p + 2), 1e-4f, "Velocity Z parity");
        }
    }

    /**
     * P04: Dynamic Capability Toggling x In-Flight Dispatch
     * Backend availability dynamically toggles true/false across 200 consecutive steps.
     * Registry routes seamlessly between GPU and CPU with 0 dropped frames or NaN states.
     */
    @Test
    void testPairwise_DynamicAvailabilityToggle_With_InFlightDispatch() {
        var layout = new ParticleComputeLayout(64);
        layout.particleCount = 16;
        layout.accelerationY = -9.81f;
        resetParticleGrid(layout, 16);

        var dynamicAvailable = new AtomicBoolean(true);

        ComputeRegistry.register(new ComputeBackend() {
            @Override public BackendType backendType() { return BackendType.GPU; }
            @Override public String name() { return "DynamicGpu"; }
            @Override public boolean isAvailable() { return dynamicAvailable.get(); }
            @Override public boolean stepCloth(ClothComputeLayout l, float dt, int s, float g) { return false; }
            @Override public boolean stepFluid(FluidComputeLayout l, float dt, int s, float r, float rd, float m, float v) { return false; }
            @Override public boolean stepParticles(ParticleComputeLayout l, float dt) {
                // When available, delegate to CPU fallback logic
                return CpuFallbackComputeBackend.INSTANCE.stepParticles(l, dt);
            }
        });

        for (int i = 0; i < 200; i++) {
            dynamicAvailable.set(i % 2 == 0);
            boolean ok = ComputeRegistry.stepParticles(layout, 0.016f);
            assertTrue(ok, "Step must succeed regardless of dynamic availability state at step " + i);
        }

        // Verify particles moved smoothly without NaN
        for (int i = 0; i < 16; i++) {
            float py = layout.positionFloatView.get(i * 4 + 1);
            assertFalse(Float.isNaN(py), "Particle Y must not be NaN");
            assertTrue(py < 100.0f, "Particle Y must advance downward");
        }
    }

    /**
     * P05: Zero Particle / Extreme dt Boundary x Active Force Fields
     * Evaluates N=0, dt=0, dt=-0.016, dt=100 with 32 active force fields.
     */
    @Test
    void testPairwise_ZeroParticleAndExtremeDt_With_ActiveForceFields() {
        var layout = new ParticleComputeLayout(64);
        var fields = new ArrayList<Model.ParticleForceField>(32);
        for (int i = 0; i < 32; i++) {
            fields.add(new Model.ParticleForceField(
                    Model.ParticleForceFieldType.ATTRACT,
                    new Model.Vec3(i, 0, 0),
                    new Model.Vec3(0, 1, 0),
                    10.0, 20.0, 1.0, 0.0, i
            ));
        }
        layout.packForceFields(fields, 0.0f, 0.016f, 0.95f);

        // N = 0
        layout.particleCount = 0;
        assertTrue(ComputeRegistry.stepParticles(layout, 0.016f), "N=0 must return true safely");

        // dt = 0.0
        layout.particleCount = 10;
        resetParticleGrid(layout, 10);
        assertTrue(ComputeRegistry.stepParticles(layout, 0.0f), "dt=0 must return true safely");

        // dt = -0.016
        assertTrue(ComputeRegistry.stepParticles(layout, -0.016f), "negative dt must return true safely");

        // dt = 100.0 (extreme timestep)
        boolean extremeOk = ComputeRegistry.stepParticles(layout, 100.0f);
        assertTrue(extremeOk);
        for (int i = 0; i < 10; i++) {
            float px = layout.positionFloatView.get(i * 4);
            float vx = layout.velocityFloatView.get(i * 4);
            assertFalse(Float.isNaN(px), "Extreme dt must not generate NaN position");
            assertFalse(Float.isNaN(vx), "Extreme dt must not generate NaN velocity");
        }
    }

    /**
     * P06: Registry Query x Zero-Allocation Hot Path
     * Repeatedly calling getActiveBackend(), getActiveBackendType(), and stepParticles()
     * produces 0 heap allocations.
     */
    @Test
    void testPairwise_RegistryLookup_With_ZeroAllocation() {
        var layout = new ParticleComputeLayout(64);
        layout.particleCount = 32;
        resetParticleGrid(layout, 32);

        for (int i = 0; i < 2_000; i++) {
            ComputeRegistry.getActiveBackend();
            ComputeRegistry.getActiveBackendType();
            ComputeRegistry.stepParticles(layout, 0.016f);
        }

        var threadBean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        org.junit.jupiter.api.Assumptions.assumeTrue(threadBean.isThreadAllocatedMemorySupported(),
                "Thread allocation counters are unavailable on this JVM");
        if (!threadBean.isThreadAllocatedMemoryEnabled()) threadBean.setThreadAllocatedMemoryEnabled(true);

        long threadId = Thread.currentThread().threadId();
        long before = threadBean.getThreadAllocatedBytes(threadId);

        for (int i = 0; i < 500; i++) {
            ComputeRegistry.getActiveBackend();
            ComputeRegistry.getActiveBackendType();
            ComputeRegistry.stepParticles(layout, 0.016f);
        }

        long after = threadBean.getThreadAllocatedBytes(threadId);
        assertEquals(0L, after - before, "Registry lookups and stepping must allocate 0 heap bytes");
    }

    /**
     * P07: Direct Buffer Layout x Rapid Lifecycle Reset
     * Direct buffers remain valid and uncorrupted when ComputeRegistry.resetToCpu()
     * is called repeatedly between simulation frames.
     */
    @Test
    void testPairwise_DirectBufferReuse_With_RapidLevelReset() {
        var layout = new ParticleComputeLayout(64);
        layout.particleCount = 16;
        layout.accelerationY = -9.81f;
        resetParticleGrid(layout, 16);

        for (int cycle = 0; cycle < 50; cycle++) {
            boolean ok1 = ComputeRegistry.stepParticles(layout, 0.016f);
            assertTrue(ok1);

            ComputeRegistry.resetToCpu();
            assertEquals(ComputeBackend.BackendType.CPU, ComputeRegistry.getActiveBackendType());

            boolean ok2 = ComputeRegistry.stepParticles(layout, 0.016f);
            assertTrue(ok2);
        }

        for (int i = 0; i < 16; i++) {
            float py = layout.positionFloatView.get(i * 4 + 1);
            assertFalse(Float.isNaN(py));
            assertTrue(py < 100.0f);
        }
    }

    /**
     * P08: Particle Lifecycle Decay x Damping Modes & Zero Allocation
     * Validates dead particle skipping (age >= life) under both damping modes
     * and verifies 0 heap allocations.
     */
    @Test
    void testPairwise_ParticleLifecycleDecay_With_DampingModes() {
        var layout = new ParticleComputeLayout(64);
        layout.particleCount = 32;

        // Half alive, half expired
        for (int i = 0; i < 32; i++) {
            int p = i * 4;
            float age = (i < 16) ? 0.1f : 5.0f;
            float life = 2.0f;
            layout.positionFloatView.put(p, 0.0f).put(p + 1, 10.0f).put(p + 2, 0.0f).put(p + 3, age);
            layout.velocityFloatView.put(p, 1.0f).put(p + 1, 0.0f).put(p + 2, 0.0f).put(p + 3, life);
        }

        layout.dampingIsStepFactor = true;
        layout.packForceFields(List.of(), 0.0f, 0.016f, 0.9f);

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
        assertEquals(0L, after - before, "Lifecycle decay stepping must allocate 0 heap bytes");

        // Expired particles (index >= 16) must have stayed at pos Y = 10.0f and pos X = 0.0f
        for (int i = 16; i < 32; i++) {
            int p = i * 4;
            assertEquals(0.0f, layout.positionFloatView.get(p), 1e-5f, "Expired particle posX unchanged");
            assertEquals(10.0f, layout.positionFloatView.get(p + 1), 1e-5f, "Expired particle posY unchanged");
        }
    }

    /**
     * P09: Max Force Fields (32) x Full Particle Capacity (4096)
     * Exactly 32 force fields packed with 4,096 particles.
     * All 32 field headers and structs fit within 1552-byte SSBO; force accumulation computes properly.
     */
    @Test
    void testPairwise_MaxForceFields32_With_FullParticleCapacity() {
        var layout = new ParticleComputeLayout(4096);
        layout.particleCount = 4096;
        resetParticleGrid(layout, 4096);

        var fields = new ArrayList<Model.ParticleForceField>(32);
        for (int i = 0; i < 32; i++) {
            Model.ParticleForceFieldType type = switch (i % 7) {
                case 0 -> Model.ParticleForceFieldType.ATTRACT;
                case 1 -> Model.ParticleForceFieldType.REPEL;
                case 2 -> Model.ParticleForceFieldType.VORTEX;
                case 3 -> Model.ParticleForceFieldType.WIND;
                case 4 -> Model.ParticleForceFieldType.TURBULENCE;
                case 5 -> Model.ParticleForceFieldType.RIFT_SUCTION;
                default -> Model.ParticleForceFieldType.SUPERSONIC_WAKE;
            };
            fields.add(new Model.ParticleForceField(
                    type,
                    new Model.Vec3(i * 2.0, 0, 0),
                    new Model.Vec3(0, 1, 0),
                    10.0, 15.0, 1.0, 0.5, i
            ));
        }

        layout.packForceFields(fields, 0.0f, 0.016f, 0.98f);
        assertEquals(32, layout.forceFieldIntView.get(0), "Field count header must be 32");

        for (int step = 0; step < 5; step++) {
            boolean ok = ComputeRegistry.stepParticles(layout, 0.016f);
            assertTrue(ok);
        }

        // Verify all 4096 particles have valid finite coordinates
        for (int i = 0; i < 4096; i++) {
            int p = i * 4;
            float px = layout.positionFloatView.get(p);
            float py = layout.positionFloatView.get(p + 1);
            float pz = layout.positionFloatView.get(p + 2);
            assertFalse(Float.isNaN(px), "Particle " + i + " posX is NaN");
            assertFalse(Float.isNaN(py), "Particle " + i + " posY is NaN");
            assertFalse(Float.isNaN(pz), "Particle " + i + " posZ is NaN");
        }
    }

    /**
     * P10: Capability Detection x UnsatisfiedLinkError Recovery
     * Simulates unlinked native symbols throwing UnsatisfiedLinkError.
     * Caught by ComputeRegistry (LinkageError handler); transparent fallback to CPU.
     */
    @Test
    void testPairwise_UnsatisfiedLinkError_With_FallbackRecovery() {
        var layout = new ParticleComputeLayout(64);
        layout.particleCount = 8;
        resetParticleGrid(layout, 8);

        ComputeRegistry.register(new ComputeBackend() {
            @Override public BackendType backendType() { return BackendType.GPU; }
            @Override public String name() { return "BrokenNativeLinkGpu"; }
            @Override public boolean isAvailable() {
                throw new UnsatisfiedLinkError("lwjgl_opengl.dll: The specified module could not be found");
            }
            @Override public boolean stepCloth(ClothComputeLayout l, float dt, int s, float g) { return false; }
            @Override public boolean stepFluid(FluidComputeLayout l, float dt, int s, float r, float rd, float m, float v) { return false; }
            @Override public boolean stepParticles(ParticleComputeLayout l, float dt) { return false; }
        });

        // Step simulation should catch LinkageError during isAvailable() and fallback to CPU
        boolean ok = ComputeRegistry.stepParticles(layout, 0.016f);
        assertTrue(ok, "Must fallback seamlessly to CPU upon UnsatisfiedLinkError");
        assertEquals(ComputeBackend.BackendType.CPU, ComputeRegistry.getActiveBackendType(), "Active backend must now report CPU");
    }

    private static void resetParticleGrid(ParticleComputeLayout layout, int count) {
        for (int i = 0; i < count; i++) {
            int p = i * 4;
            layout.positionFloatView.put(p, (float) (i % 10)).put(p + 1, 100.0f).put(p + 2, (float) (i % 5)).put(p + 3, 0.1f);
            layout.velocityFloatView.put(p, 0.0f).put(p + 1, 0.0f).put(p + 2, 0.0f).put(p + 3, 100.0f);
        }
    }
}
