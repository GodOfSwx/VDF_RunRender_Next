package dev.archetype.vfx.core.compute;

import dev.archetype.vfx.core.GpuParticleBuffer;
import dev.archetype.vfx.core.Model;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.management.ManagementFactory;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Tier 4 Real-World Application Scenarios (Pure Engine / Core).
 * Directly tests the 5 production scenarios specified in TEST_INFRA.md:
 * 1. High-density spell burst (4096 particles with gravity, drag, wake & suction fields).
 * 2. Sudden driver crash / context loss mid-playback with seamless CPU fallback.
 * 3. Rapid level unload & reload (50 cycles stress testing buffer reuse and lifecycle reset).
 * 4. Low-end / macOS fallback execution (GL 4.1 hardware emulation).
 * 5. Steady-state long-duration simulation (10,000 continuous frames zero allocation).
 */
class ComputeRealWorldScenariosTest {

    @BeforeEach
    @AfterEach
    void resetState() {
        ComputeRegistry.resetToCpu();
    }

    /**
     * Scenario 1: High-Density Spell Burst
     * 4,096 particles bursting with gravity, drag, supersonic projectile wake,
     * and rift vortex suction across 120 continuous simulation steps.
     */
    @Test
    void testScenario1_HighDensitySpellBurst() {
        var layout = new ParticleComputeLayout(2048);
        layout.ensureCapacity(4096);
        layout.particleCount = 4096;

        layout.accelerationY = -9.81f;
        layout.dampingIsStepFactor = true;

        var burstFields = List.of(
                new Model.ParticleForceField(
                        Model.ParticleForceFieldType.RIFT_SUCTION,
                        new Model.Vec3(0, 10, 0),
                        new Model.Vec3(0, 1, 0),
                        20.0, 40.0, 1.0, 0.0, 101
                ),
                new Model.ParticleForceField(
                        Model.ParticleForceFieldType.SUPERSONIC_WAKE,
                        new Model.Vec3(0, 0, 0),
                        new Model.Vec3(0, 1, 0),
                        30.0, 50.0, 1.0, 1.0, 202
                )
        );

        layout.packForceFields(burstFields, 0.0f, 0.016f, 0.95f);

        // Radial burst pattern
        for (int i = 0; i < 4096; i++) {
            int p = i * 4;
            double angle = (i * 2.0 * Math.PI) / 4096.0;
            float px = (float) (Math.cos(angle) * 5.0);
            float pz = (float) (Math.sin(angle) * 5.0);
            layout.positionFloatView.put(p, px).put(p + 1, 2.0f).put(p + 2, pz).put(p + 3, 0.1f);
            layout.velocityFloatView.put(p, px * 2.0f).put(p + 1, 5.0f).put(p + 2, pz * 2.0f).put(p + 3, 5.0f);
        }

        // Simulate 120 continuous frames (~2 seconds of active spell burst)
        for (int frame = 0; frame < 120; frame++) {
            boolean ok = ComputeRegistry.stepParticles(layout, 0.016f);
            assertTrue(ok, "Spell burst frame " + frame + " must succeed");
        }

        // Verification gates: bounds, no NaNs, finite coordinates
        float minX = Float.MAX_VALUE, maxX = -Float.MAX_VALUE;
        float minY = Float.MAX_VALUE, maxY = -Float.MAX_VALUE;
        float minZ = Float.MAX_VALUE, maxZ = -Float.MAX_VALUE;

        for (int i = 0; i < 4096; i++) {
            int p = i * 4;
            float px = layout.positionFloatView.get(p);
            float py = layout.positionFloatView.get(p + 1);
            float pz = layout.positionFloatView.get(p + 2);

            assertFalse(Float.isNaN(px), "Particle " + i + " posX is NaN");
            assertFalse(Float.isNaN(py), "Particle " + i + " posY is NaN");
            assertFalse(Float.isNaN(pz), "Particle " + i + " posZ is NaN");
            assertFalse(Float.isInfinite(px), "Particle " + i + " posX is Infinite");
            assertFalse(Float.isInfinite(py), "Particle " + i + " posY is Infinite");
            assertFalse(Float.isInfinite(pz), "Particle " + i + " posZ is Infinite");

            minX = Math.min(minX, px); maxX = Math.max(maxX, px);
            minY = Math.min(minY, py); maxY = Math.max(maxY, py);
            minZ = Math.min(minZ, pz); maxZ = Math.max(maxZ, pz);
        }

        assertTrue(maxX > minX, "Spell burst must expand horizontally");
        assertTrue(maxY > minY, "Spell burst must have vertical dispersion");
    }

    /**
     * Scenario 2: Sudden Driver Crash / Context Loss Mid-Playback
     * 1,024 active particles in simulation.
     * Frames 0–29 execute on GPU backend.
     * On Frame 30, GPU throws fatal driver crash (context lost).
     * ComputeRegistry catches error; Frame 30 completes seamlessly via CPU fallback;
     * particle positions exhibit zero teleportation/discontinuity;
     * Frames 31–60 continue seamlessly on CPU.
     */
    @Test
    void testScenario2_SuddenDriverCrashMidPlayback() {
        var layout = new ParticleComputeLayout(1024);
        layout.particleCount = 1024;
        layout.accelerationY = -9.81f;

        for (int i = 0; i < 1024; i++) {
            int p = i * 4;
            layout.positionFloatView.put(p, (float) (i % 8)).put(p + 1, 50.0f).put(p + 2, (float) (i % 8)).put(p + 3, 0.1f);
            layout.velocityFloatView.put(p, 1.0f).put(p + 1, 0.0f).put(p + 2, 0.0f).put(p + 3, 10.0f);
        }

        AtomicBoolean driverCrashed = new AtomicBoolean(false);

        ComputeRegistry.register(new ComputeBackend() {
            @Override public BackendType backendType() { return BackendType.GPU; }
            @Override public String name() { return "VolatileGpu"; }
            @Override public boolean isAvailable() { return !driverCrashed.get(); }
            @Override public boolean stepCloth(ClothComputeLayout l, float dt, int s, float g) { return false; }
            @Override public boolean stepFluid(FluidComputeLayout l, float dt, int s, float r, float rd, float m, float v) { return false; }

            @Override
            public boolean stepParticles(ParticleComputeLayout staged, float dt) {
                if (driverCrashed.get()) {
                    throw new IllegalStateException("OpenGL Context Lost: TDR Device Removed");
                }
                return CpuFallbackComputeBackend.INSTANCE.stepParticles(staged, dt);
            }
        });

        // Frames 0–29 execute smoothly on GPU
        for (int frame = 0; frame < 30; frame++) {
            boolean ok = ComputeRegistry.stepParticles(layout, 0.016f);
            assertTrue(ok);
        }

        // Capture Frame 29 state for particle 0
        float p29X = layout.positionFloatView.get(0);
        float p29Y = layout.positionFloatView.get(1);
        float v29X = layout.velocityFloatView.get(0);
        float v29Y = layout.velocityFloatView.get(1);

        // Frame 30: Driver crashes!
        driverCrashed.set(true);
        long fallbacksBefore = ComputeRegistry.cpuFallbacks();

        boolean frame30Ok = ComputeRegistry.stepParticles(layout, 0.016f);
        assertTrue(frame30Ok, "Frame 30 must succeed despite driver crash via CPU fallback");
        assertTrue(ComputeRegistry.cpuFallbacks() > fallbacksBefore, "Fallback counter must increment");

        // Verify continuity on Frame 30: p30 = p29 + v * dt
        float p30X = layout.positionFloatView.get(0);
        float p30Y = layout.positionFloatView.get(1);
        float expectedX = p29X + v29X * 0.016f;
        assertEquals(expectedX, p30X, 1e-3f, "Position X must maintain smooth continuity on crash frame (no teleportation)");
        assertTrue(p30Y < p29Y, "Position Y must continue smooth descent under gravity");

        // Frames 31–60 continue seamlessly on CPU
        for (int frame = 31; frame <= 60; frame++) {
            boolean ok = ComputeRegistry.stepParticles(layout, 0.016f);
            assertTrue(ok, "Subsequent frames must continue on CPU");
        }

        for (int i = 0; i < 1024; i++) {
            float py = layout.positionFloatView.get(i * 4 + 1);
            assertFalse(Float.isNaN(py));
            assertTrue(py < 50.0f);
        }
    }

    /**
     * Scenario 3: Rapid Level Unload & Reload
     * 50 consecutive level unload/reload cycles.
     * In each cycle: 1,024 active particles, level unloads (resetToCpu()),
     * level reloads, backend re-registered, and simulation resumes for 5 frames.
     */
    @Test
    void testScenario3_RapidLevelUnloadAndReloadStress() {
        var layout = new ParticleComputeLayout(1024);
        layout.particleCount = 1024;
        layout.accelerationY = -9.81f;

        for (int cycle = 0; cycle < 50; cycle++) {
            // Level active: 5 frames of simulation
            for (int f = 0; f < 5; f++) {
                boolean ok = ComputeRegistry.stepParticles(layout, 0.016f);
                assertTrue(ok);
            }

            // Level unloads
            ComputeRegistry.resetToCpu();
            assertEquals(ComputeBackend.BackendType.CPU, ComputeRegistry.getActiveBackendType());

            // Level reloads: re-register GPU backend
            ComputeRegistry.register(new ComputeBackend() {
                @Override public BackendType backendType() { return BackendType.GPU; }
                @Override public String name() { return "LevelReloadGpu"; }
                @Override public boolean isAvailable() { return true; }
                @Override public boolean stepCloth(ClothComputeLayout l, float dt, int s, float g) { return false; }
                @Override public boolean stepFluid(FluidComputeLayout l, float dt, int s, float r, float rd, float m, float v) { return false; }
                @Override public boolean stepParticles(ParticleComputeLayout l, float dt) {
                    return CpuFallbackComputeBackend.INSTANCE.stepParticles(l, dt);
                }
            });

            assertEquals(ComputeBackend.BackendType.GPU, ComputeRegistry.getActiveBackendType());
        }

        // Final sanity check
        for (int i = 0; i < 1024; i++) {
            float py = layout.positionFloatView.get(i * 4 + 1);
            assertFalse(Float.isNaN(py), "Particle " + i + " posY is NaN after 50 reload cycles");
        }
    }

    /**
     * Scenario 4: Low-End / macOS Fallback Execution (GL 4.1 Emulation)
     * Emulates macOS or older GPU restricted to OpenGL 4.1 (no compute shaders).
     * Asserts isAvailable() == false, getActiveBackendType() == CPU,
     * full particle effect lifecycle runs 100% on CpuFallbackComputeBackend with 0 errors.
     */
    @Test
    void testScenario4_LowEndMacOsFallbackExecution() {
        // Mock backend emulating OpenGL 4.1 hardware (no compute support)
        var macOsBackend = new ComputeBackend() {
            @Override public BackendType backendType() { return BackendType.GPU; }
            @Override public String name() { return "AppleM1_OpenGL41"; }
            @Override public boolean isAvailable() { return false; /* GL 4.1 does not support GL_ARB_compute_shader */ }
            @Override public boolean stepCloth(ClothComputeLayout l, float dt, int s, float g) { return false; }
            @Override public boolean stepFluid(FluidComputeLayout l, float dt, int s, float r, float rd, float m, float v) { return false; }
            @Override public boolean stepParticles(ParticleComputeLayout l, float dt) {
                fail("GL 4.3 stepParticles must never be called on GL 4.1 hardware!");
                return false;
            }
        };

        ComputeRegistry.register(macOsBackend);
        assertEquals(ComputeBackend.BackendType.CPU, ComputeRegistry.getActiveBackendType(), "Must report CPU on GL 4.1 hardware");

        // Full effect lifecycle: Pool -> Layout -> 60 Frames of Simulation -> Pool
        var pool = new GpuParticleBuffer(512);
        pool.aliveCount = 256;
        for (int i = 0; i < 256; i++) {
            pool.posX[i] = (float) i;
            pool.posY[i] = 10.0f;
            pool.posZ[i] = (float) (i * 2);
            pool.velX[i] = 0.5f;
            pool.velY[i] = 0.0f;
            pool.velZ[i] = -0.5f;
            pool.age[i] = 0.0f;
            pool.lifetime[i] = 5.0f;
        }

        var layout = new ParticleComputeLayout(512);
        layout.uploadFrom(pool);
        layout.accelerationY = -9.81f;

        var windField = new Model.ParticleForceField(
                Model.ParticleForceFieldType.WIND,
                new Model.Vec3(0, 0, 0),
                new Model.Vec3(1, 0, 0),
                500.0, 10.0, 1.0, 0.0, 77
        );
        layout.packForceFields(List.of(windField), 0.0f, 0.016f, 0.98f);

        for (int frame = 0; frame < 60; frame++) {
            boolean ok = ComputeRegistry.stepParticles(layout, 0.016f);
            assertTrue(ok);
        }

        layout.downloadTo(pool);

        // Verification: particles advanced under wind and gravity
        for (int i = 0; i < 256; i++) {
            assertTrue(pool.posX[i] > (float) i, "Wind must push particles along +X");
            assertTrue(pool.posY[i] < 10.0f, "Gravity must pull particles down");
            assertTrue(pool.age[i] > 0.9f, "Age must advance ~0.96s");
        }
    }

    /**
     * Scenario 5: Steady-State Long-Duration Simulation
     * 2,048 active particles in a looping emitter running continuously for 10,000 frames
     * (~2.7 minutes of 60 FPS gameplay) with gravity, drag, and analytical turbulence fields.
     * Verifies ZERO heap allocations across 10,000 frames and long-term numerical stability.
     */
    @Test
    void testScenario5_SteadyStateLongDurationSimulation() {
        var layout = new ParticleComputeLayout(2048);
        layout.particleCount = 2048;
        layout.accelerationY = -9.81f;
        layout.dampingIsStepFactor = true;

        for (int i = 0; i < 2048; i++) {
            int p = i * 4;
            layout.positionFloatView.put(p, (float) (i % 16)).put(p + 1, 20.0f).put(p + 2, (float) (i % 16)).put(p + 3, 0.1f);
            layout.velocityFloatView.put(p, 0.1f).put(p + 1, 0.0f).put(p + 2, 0.1f).put(p + 3, 10000.0f);
        }

        var turbulence = new Model.ParticleForceField(
                Model.ParticleForceFieldType.TURBULENCE,
                new Model.Vec3(8, 10, 8),
                new Model.Vec3(0, 1, 0),
                30.0, 5.0, 1.0, 0.5, 999
        );
        layout.packForceFields(List.of(turbulence), 0.0f, 0.016f, 0.99f);

        // Warmup 2,000 iterations for JIT compilation
        for (int i = 0; i < 2_000; i++) {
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
        assertEquals(0L, after - before, "10,000 continuous frames must allocate exactly 0 heap bytes");

        // Numerical stability check: bounded velocities and positions, no divergence, no NaNs
        for (int i = 0; i < 2048; i++) {
            int p = i * 4;
            float px = layout.positionFloatView.get(p);
            float py = layout.positionFloatView.get(p + 1);
            float pz = layout.positionFloatView.get(p + 2);
            float vx = layout.velocityFloatView.get(p);
            float vy = layout.velocityFloatView.get(p + 1);
            float vz = layout.velocityFloatView.get(p + 2);

            assertFalse(Float.isNaN(px), "Particle " + i + " posX is NaN after 10,000 frames");
            assertFalse(Float.isNaN(py), "Particle " + i + " posY is NaN after 10,000 frames");
            assertFalse(Float.isNaN(pz), "Particle " + i + " posZ is NaN after 10,000 frames");

            assertFalse(Float.isInfinite(vx), "Particle " + i + " velX is Inf after 10,000 frames");
            assertFalse(Float.isInfinite(vy), "Particle " + i + " velY is Inf after 10,000 frames");
            assertFalse(Float.isInfinite(vz), "Particle " + i + " velZ is Inf after 10,000 frames");
        }
    }
}
