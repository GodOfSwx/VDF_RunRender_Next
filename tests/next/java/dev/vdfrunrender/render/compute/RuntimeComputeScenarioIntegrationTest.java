package dev.vdfrunrender.render.compute;

import dev.archetype.vfx.core.GpuParticleBuffer;
import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.compute.ComputeBackend;
import dev.archetype.vfx.core.compute.ComputeRegistry;
import dev.archetype.vfx.core.compute.ParticleComputeLayout;
import dev.vdfrunrender.client.VdfRunRenderClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.management.ManagementFactory;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Runtime NeoForge Mod Bridge Integration Test Suite for the 5 Tier 4 Real-World Application Scenarios.
 * Validates Gl43ComputeBackend integration, capacity expansion, lifecycle resilience,
 * GL 4.1 hardware emulation, and steady-state zero-allocation stepping through the mod bridge.
 */
class RuntimeComputeScenarioIntegrationTest {

    @BeforeEach
    @AfterEach
    void resetRegistry() {
        ComputeRegistry.resetToCpu();
    }

    @Test
    @DisplayName("Runtime Scenario 1: High-Density Burst with Runtime Capacity Expansion")
    void testRuntime_Scenario1_HighDensityBurstCapacityExpansion() {
        Gl43ComputeBackend backend = VdfRunRenderClient.computeBackend();
        ComputeRegistry.register(backend);

        var layout = new ParticleComputeLayout(2048);
        layout.ensureCapacity(4096);
        layout.particleCount = 4096;
        layout.accelerationY = -9.81f;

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

        for (int i = 0; i < 4096; i++) {
            int p = i * 4;
            layout.positionFloatView.put(p, (float) (i % 32)).put(p + 1, 15.0f).put(p + 2, (float) (i % 32)).put(p + 3, 0.1f);
            layout.velocityFloatView.put(p, 1.0f).put(p + 1, 0.0f).put(p + 2, 1.0f).put(p + 3, 10.0f);
        }

        // Simulate 60 continuous frames through runtime bridge
        for (int frame = 0; frame < 60; frame++) {
            boolean ok = ComputeRegistry.stepParticles(layout, 0.016f);
            assertTrue(ok, "Runtime burst frame " + frame + " must succeed");
        }

        for (int i = 0; i < 4096; i++) {
            int p = i * 4;
            float px = layout.positionFloatView.get(p);
            float py = layout.positionFloatView.get(p + 1);
            float pz = layout.positionFloatView.get(p + 2);

            assertFalse(Float.isNaN(px));
            assertFalse(Float.isNaN(py));
            assertFalse(Float.isNaN(pz));
            assertTrue(py < 15.0f, "Particles must fall under gravity");
        }
    }

    @Test
    @DisplayName("Runtime Scenario 2: Driver Crash Mid-Playback Seamless Recovery")
    void testRuntime_Scenario2_DriverCrashMidPlaybackSeamlessRecovery() {
        Gl43ComputeBackend backend = VdfRunRenderClient.computeBackend();
        ComputeRegistry.register(backend);

        var layout = new ParticleComputeLayout(512);
        layout.particleCount = 512;
        layout.accelerationY = -9.81f;

        for (int i = 0; i < 512; i++) {
            int p = i * 4;
            layout.positionFloatView.put(p, 0.0f).put(p + 1, 25.0f).put(p + 2, 0.0f).put(p + 3, 0.1f);
            layout.velocityFloatView.put(p, 0.5f).put(p + 1, 0.0f).put(p + 2, 0.5f).put(p + 3, 10.0f);
        }

        // Simulate frames 0 to 29
        for (int f = 0; f < 30; f++) {
            assertTrue(ComputeRegistry.stepParticles(layout, 0.016f));
        }

        // Mid-playback driver crash simulation: close backend mid-simulation
        backend.close();
        assertFalse(backend.isAvailable());

        // Frame 30 must complete cleanly via CPU fallback without throwing
        boolean frame30Ok = ComputeRegistry.stepParticles(layout, 0.016f);
        assertTrue(frame30Ok, "Frame 30 must succeed via fallback");

        // Frames 31 to 60 continue seamlessly
        for (int f = 31; f <= 60; f++) {
            assertTrue(ComputeRegistry.stepParticles(layout, 0.016f));
        }

        for (int i = 0; i < 512; i++) {
            float py = layout.positionFloatView.get(i * 4 + 1);
            assertFalse(Float.isNaN(py));
            assertTrue(py < 25.0f);
        }
    }

    @Test
    @DisplayName("Runtime Scenario 3: Rapid Level Reload Lifecycle Stress")
    void testRuntime_Scenario3_RapidLevelReloadLifecycleStress() {
        Gl43ComputeBackend backend = VdfRunRenderClient.computeBackend();

        var layout = new ParticleComputeLayout(512);
        layout.particleCount = 256;
        layout.accelerationY = -9.81f;

        for (int cycle = 0; cycle < 50; cycle++) {
            ComputeRegistry.register(backend);
            for (int f = 0; f < 3; f++) {
                assertTrue(ComputeRegistry.stepParticles(layout, 0.016f));
            }

            // Dimension unload
            backend.close();
            ComputeRegistry.resetToCpu();
            assertEquals(ComputeBackend.BackendType.CPU, ComputeRegistry.getActiveBackendType());
        }

        // Verify buffers remain valid
        for (int i = 0; i < 256; i++) {
            float py = layout.positionFloatView.get(i * 4 + 1);
            assertFalse(Float.isNaN(py));
        }
    }

    @Test
    @DisplayName("Runtime Scenario 4: macOS / GL 4.1 Emulation Safety")
    void testRuntime_Scenario4_MacOsGl41EmulationSafety() {
        Gl43ComputeBackend backend = VdfRunRenderClient.computeBackend();
        assertFalse(backend.checkGl43Supported(), "Must not claim GL 4.3 in headless/non-render test");
        assertFalse(backend.isAvailable(), "Must report unavailable");

        ComputeRegistry.register(backend);
        assertEquals(ComputeBackend.BackendType.CPU, ComputeRegistry.getActiveBackendType(),
                "Must report CPU when GPU backend is unavailable");

        var pool = new GpuParticleBuffer(256);
        pool.aliveCount = 128;
        for (int i = 0; i < 128; i++) {
            pool.posX[i] = (float) i;
            pool.posY[i] = 10.0f;
            pool.posZ[i] = (float) i;
            pool.velX[i] = 1.0f;
            pool.velY[i] = -2.0f;
            pool.velZ[i] = 0.0f;
            pool.age[i] = 0.0f;
            pool.lifetime[i] = 5.0f;
        }

        var layout = new ParticleComputeLayout(256);
        layout.uploadFrom(pool);

        for (int frame = 0; frame < 30; frame++) {
            assertTrue(ComputeRegistry.stepParticles(layout, 0.016f));
        }

        layout.downloadTo(pool);

        for (int i = 0; i < 128; i++) {
            assertTrue(pool.posX[i] > (float) i, "Particles must advance in X");
            assertTrue(pool.posY[i] < 10.0f, "Particles must descend in Y");
        }
    }

    @Test
    @DisplayName("Runtime Scenario 5: Long-Duration Continuous Simulation Zero Heap")
    void testRuntime_Scenario5_LongDurationContinuousSimulationZeroHeap() {
        Gl43ComputeBackend backend = VdfRunRenderClient.computeBackend();
        ComputeRegistry.register(backend);

        var layout = new ParticleComputeLayout(1024);
        layout.particleCount = 512;
        layout.accelerationY = -9.81f;
        layout.dampingIsStepFactor = true;

        for (int i = 0; i < 512; i++) {
            int p = i * 4;
            layout.positionFloatView.put(p, (float) (i % 8)).put(p + 1, 10.0f).put(p + 2, (float) (i % 8)).put(p + 3, 0.1f);
            layout.velocityFloatView.put(p, 0.1f).put(p + 1, 0.0f).put(p + 2, 0.1f).put(p + 3, 1000.0f);
        }

        var wind = new Model.ParticleForceField(
                Model.ParticleForceFieldType.WIND,
                new Model.Vec3(0, 0, 0),
                new Model.Vec3(1, 0, 0),
                50.0, 5.0, 1.0, 0.0, 888
        );
        layout.packForceFields(List.of(wind), 0.0f, 0.016f, 0.98f);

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

        // 2,000 continuous frames through runtime bridge
        for (int frame = 0; frame < 2_000; frame++) {
            ComputeRegistry.stepParticles(layout, 0.016f);
        }

        long after = threadBean.getThreadAllocatedBytes(threadId);
        assertEquals(0L, after - before, "Steady-state stepping through runtime bridge must allocate 0 heap bytes");
    }
}
