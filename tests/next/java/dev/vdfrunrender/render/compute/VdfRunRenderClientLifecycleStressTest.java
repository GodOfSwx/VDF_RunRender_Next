package dev.vdfrunrender.render.compute;

import dev.archetype.vfx.core.compute.ClothComputeLayout;
import dev.archetype.vfx.core.compute.ComputeBackend;
import dev.archetype.vfx.core.compute.ComputeRegistry;
import dev.archetype.vfx.core.compute.CpuFallbackComputeBackend;
import dev.archetype.vfx.core.compute.FluidComputeLayout;
import dev.archetype.vfx.core.compute.ParticleComputeLayout;
import dev.vdfrunrender.client.VdfRunRenderClient;
import net.neoforged.neoforge.event.GameShuttingDownEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Empirical stress tests challenging {@link VdfRunRenderClient} lifecycle destruction,
 * repeated world resets (50 consecutive closes), shutdown hooks, and memory leak prevention.
 */
class VdfRunRenderClientLifecycleStressTest {

    @BeforeEach
    @AfterEach
    void resetState() {
        ComputeRegistry.resetToCpu();
    }

    @Test
    @DisplayName("Stress Test: 50 consecutive closes of COMPUTE_BACKEND without exceptions or memory corruption")
    void testFiftyConsecutiveCloses() {
        Gl43ComputeBackend backend = VdfRunRenderClient.computeBackend();
        assertNotNull(backend, "COMPUTE_BACKEND singleton must exist");

        // Execute 50 consecutive close calls simulating repeated world changes
        for (int i = 0; i < 50; i++) {
            assertDoesNotThrow(backend::close, "Close invocation #" + i + " must not throw");
            assertFalse(backend.isAvailable(), "Backend must be unavailable after close #" + i);
            assertFalse(backend.isInitialized(), "Backend must not report initialized after close #" + i);
            assertEquals(0, backend.getProgram(), "Program handle must be 0 after close #" + i);
            assertEquals(0, backend.getGpuCapacity(), "Gpu capacity must be 0 after close #" + i);
        }

        // Verify subsequent init call behaves safely without crashing
        assertFalse(backend.init(), "init() after 50 closes must safely return false in headless environment");
        assertFalse(backend.isAvailable(), "Backend must remain unavailable");

        // Verify simulation passes work seamlessly via ComputeRegistry
        ComputeRegistry.register(backend);
        ParticleComputeLayout layout = new ParticleComputeLayout(64);
        layout.particleCount = 10;
        for (int i = 0; i < 10; i++) {
            layout.positionFloatView.put(i * 4, 10.0f);
            layout.velocityFloatView.put(i * 4, 5.0f);
            layout.velocityFloatView.put(i * 4 + 3, 1.0f);
        }

        boolean stepped = ComputeRegistry.stepParticles(layout, 0.016f);
        assertTrue(stepped, "stepParticles must succeed via CPU fallback");
        assertEquals(10.0f + 5.0f * 0.016f, layout.positionFloatView.get(0), 1e-4f,
                "Particle position must be correctly advanced by CPU fallback");
    }

    @Test
    @DisplayName("Stress Test: Shutdown hook leaves system in pristine state and resets registry to CPU")
    void testShutdownHookPristineState() {
        Gl43ComputeBackend backend = VdfRunRenderClient.computeBackend();
        ComputeRegistry.register(backend);
        assertSame(backend, ComputeRegistry.activeBackend(), "Backend should initially be registered");

        // Trigger GameShuttingDownEvent through the shared cleanup body with an isolated
        // registry owner, so this terminal-lifecycle test does not close the process-wide
        // registry that later tests in the same JVM still need.
        var isolatedOwner = new dev.vdfrunrender.runtime.VdfDefinitionRegistry();
        assertDoesNotThrow(() -> VdfRunRenderClient.GameEvents.shutdown(new GameShuttingDownEvent(), isolatedOwner),
                "shutdown handler must not throw");
        assertTrue(isolatedOwner.proceduralMeshCache().isClosed(),
                "the real shutdown body must close the passed registry owner's procedural cache");

        // Validate pristine state: registry reset to CPU
        assertSame(CpuFallbackComputeBackend.INSTANCE, ComputeRegistry.activeBackend(),
                "activeBackend() must be reset to CpuFallbackComputeBackend.INSTANCE");
        assertSame(CpuFallbackComputeBackend.INSTANCE, ComputeRegistry.getActiveBackend(),
                "getActiveBackend() must return CpuFallbackComputeBackend.INSTANCE");
        assertEquals(ComputeBackend.BackendType.CPU, ComputeRegistry.getActiveBackendType(),
                "getActiveBackendType() must report CPU");

        // Backend must be closed and unavailable
        assertFalse(backend.isAvailable(), "Backend must be unavailable");
        assertFalse(backend.isInitialized(), "Backend must report uninitialized");

        // Verify all physics simulation layouts step cleanly in this pristine state
        ParticleComputeLayout particleLayout = new ParticleComputeLayout(16);
        particleLayout.particleCount = 4;
        assertTrue(ComputeRegistry.stepParticles(particleLayout, 0.016f), "Particles must step cleanly on CPU");

        ClothComputeLayout clothLayout = new ClothComputeLayout(4, 1, 1);
        assertTrue(ComputeRegistry.stepCloth(clothLayout, 0.016f, 1, -9.81f), "Cloth must step cleanly on CPU");

        FluidComputeLayout fluidLayout = new FluidComputeLayout(4);
        assertTrue(ComputeRegistry.stepFluid(fluidLayout, 0.016f, 1, 0.2f, 1000f, 10f, 0.1f), "Fluid must step cleanly on CPU");
    }

    @Test
    @DisplayName("Stress Test: 50 cycles of simulated world transitions with active particle simulation")
    void testFiftyCyclesOfWorldTransitionsWithSimulation() {
        Gl43ComputeBackend backend = VdfRunRenderClient.computeBackend();
        ComputeRegistry.register(backend);

        ParticleComputeLayout layout = new ParticleComputeLayout(128);
        layout.particleCount = 32;
        for (int p = 0; p < 32; p++) {
            layout.positionFloatView.put(p * 4, 0.0f);
            layout.velocityFloatView.put(p * 4, 1.0f);
            layout.velocityFloatView.put(p * 4 + 3, 100.0f);
        }

        for (int cycle = 0; cycle < 50; cycle++) {
            // World transition teardown
            backend.close();
            assertFalse(backend.isAvailable(), "Must be unavailable during transition " + cycle);

            // Attempt re-init or check
            backend.isAvailable();

            // Run 5 frames of simulation
            for (int f = 0; f < 5; f++) {
                boolean ok = ComputeRegistry.stepParticles(layout, 0.016f);
                assertTrue(ok, "Simulation pass cycle " + cycle + " frame " + f + " must succeed");
            }

            // Verify particle moved forward continuously without reset or glitch
            float expectedX = (cycle * 5 + 5) * (1.0f * 0.016f);
            assertEquals(expectedX, layout.positionFloatView.get(0), 1e-3f,
                    "Particle X position must advance continuously across world transition " + cycle);
        }
    }

    @Test
    @DisplayName("Stress Test: Concurrent multi-threaded close, register, query, and simulation")
    void testConcurrentCloseAndSimulation() throws Exception {
        int threadCount = 12;
        int iterations = 500;
        ExecutorService executor = Executors.newFixedThreadPool(threadCount);
        CountDownLatch startLatch = new CountDownLatch(1);
        AtomicInteger failureCount = new AtomicInteger(0);

        Gl43ComputeBackend backend = VdfRunRenderClient.computeBackend();

        List<Future<?>> futures = new ArrayList<>();
        for (int t = 0; t < threadCount; t++) {
            final int threadId = t;
            futures.add(executor.submit(() -> {
                try {
                    startLatch.await();
                    ParticleComputeLayout localLayout = new ParticleComputeLayout(16);
                    localLayout.particleCount = 4;

                    for (int i = 0; i < iterations; i++) {
                        switch (threadId % 4) {
                            case 0 -> backend.close();
                            case 1 -> ComputeRegistry.register(backend);
                            case 2 -> {
                                boolean ok = ComputeRegistry.stepParticles(localLayout, 0.016f);
                                if (!ok) failureCount.incrementAndGet();
                            }
                            case 3 -> {
                                ComputeBackend b = ComputeRegistry.getActiveBackend();
                                if (b == null) failureCount.incrementAndGet();
                                ComputeBackend.BackendType type = ComputeRegistry.getActiveBackendType();
                                if (type == null) failureCount.incrementAndGet();
                            }
                        }
                    }
                } catch (Throwable e) {
                    failureCount.incrementAndGet();
                    e.printStackTrace();
                }
            }));
        }

        startLatch.countDown();
        for (Future<?> f : futures) {
            f.get(15, TimeUnit.SECONDS);
        }
        executor.shutdown();
        assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS));

        assertEquals(0, failureCount.get(), "No thread should fail during concurrent lifecycle operations");
    }
}
