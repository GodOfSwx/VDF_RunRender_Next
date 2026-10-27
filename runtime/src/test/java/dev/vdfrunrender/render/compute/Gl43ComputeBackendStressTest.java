package dev.vdfrunrender.render.compute;

import dev.archetype.vfx.core.compute.ClothComputeLayout;
import dev.archetype.vfx.core.compute.ComputeBackend;
import dev.archetype.vfx.core.compute.ComputeRegistry;
import dev.archetype.vfx.core.compute.FluidComputeLayout;
import dev.archetype.vfx.core.compute.ParticleComputeLayout;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Empirical stress test suite for {@link Gl43ComputeBackend}.
 * <p>
 * Tests edge conditions: null layout, zero particle count, capacity expansion past 2048,
 * off-render-thread dispatches, headless environments, concurrent dispatches, and teardown idempotency.
 */
class Gl43ComputeBackendStressTest {

    private Gl43ComputeBackend backend;

    @BeforeEach
    void setUp() {
        ComputeRegistry.resetToCpu();
        backend = new Gl43ComputeBackend();
    }

    @AfterEach
    void tearDown() {
        if (backend != null) {
            backend.close();
        }
        ComputeRegistry.resetToCpu();
    }

    @Test
    @DisplayName("Edge Case: Headless environment safely reports unavailable and rejects init without crashing")
    void testHeadlessEnvironmentAvailabilityAndInit() {
        assertNotNull(backend);
        assertEquals(ComputeBackend.BackendType.GPU, backend.backendType());
        assertEquals("OpenGL 4.3 Compute", backend.name());

        // In headless test execution, OpenGL 4.3 is not present
        assertFalse(backend.checkGl43Supported(), "checkGl43Supported must return false in headless");
        assertFalse(Gl43ComputeBackend.isGl43Supported(), "static isGl43Supported must return false in headless");

        boolean initResult = backend.init();
        assertFalse(initResult, "init() must return false when GL4.3 is unsupported");
        assertFalse(backend.isAvailable(), "isAvailable() must be false when GL4.3 is unsupported");
        assertFalse(backend.isInitialized(), "isInitialized() must be false");
        assertTrue(backend.isFailed(), "isFailed() must be true after failed init");

        // Repeated init() calls must remain safe and return false
        assertFalse(backend.init(), "Repeated init() must safely return false");

        // Cloth and Fluid passes must return false to trigger CPU fallback
        ClothComputeLayout cloth = new ClothComputeLayout(4, 1, 1);
        assertFalse(backend.stepCloth(cloth, 0.016f, 1, -9.81f));

        FluidComputeLayout fluid = new FluidComputeLayout(4);
        assertFalse(backend.stepFluid(fluid, 0.016f, 1, 0.2f, 1000f, 10f, 0.1f));
    }

    @Test
    @DisplayName("Edge Case: layout == null must return true without throwing NPE")
    void testNullLayoutHandling() {
        // Direct call on backend
        assertDoesNotThrow(() -> {
            boolean result = backend.stepParticles(null, 0.016f);
            assertTrue(result, "stepParticles(null, dt) must return true");
        });

        // Via ComputeRegistry with backend selected
        assertDoesNotThrow(() -> {
            boolean result = ComputeRegistry.stepParticles(null, 0.016f, backend);
            assertTrue(result, "ComputeRegistry.stepParticles(null, dt, backend) must return true");
        });
    }

    @Test
    @DisplayName("Edge Case: particleCount == 0 or dt <= 0 must return true immediately")
    void testZeroParticleCountAndZeroDtHandling() {
        ParticleComputeLayout layout = new ParticleComputeLayout(64);
        layout.particleCount = 0;

        assertTrue(backend.stepParticles(layout, 0.016f), "Zero particle count must return true");
        assertTrue(backend.stepParticles(layout, 0.0f), "Zero dt must return true");
        assertTrue(backend.stepParticles(layout, -0.016f), "Negative dt must return true");

        layout.particleCount = 10;
        assertTrue(backend.stepParticles(layout, 0.0f), "Zero dt with positive particles must return true");
        assertTrue(backend.stepParticles(layout, -0.05f), "Negative dt with positive particles must return true");
    }

    @Test
    @DisplayName("Edge Case: negative particleCount must return false safely")
    void testNegativeParticleCountHandling() {
        ParticleComputeLayout layout = new ParticleComputeLayout(64);
        layout.particleCount = -5;

        assertFalse(backend.stepParticles(layout, 0.016f), "Negative particle count must return false");
    }

    @Test
    @DisplayName("Edge Case: Off-render-thread dispatches are safely rejected and fall back to CPU")
    void testOffRenderThreadDispatchAndCpuFallback() throws Exception {
        ParticleComputeLayout layout = new ParticleComputeLayout(128);
        layout.particleCount = 10;
        for (int i = 0; i < 10; i++) {
            layout.positionFloatView.put(i * 4, 1.0f);
            layout.velocityFloatView.put(i * 4, 2.0f);
            layout.velocityFloatView.put(i * 4 + 3, 5.0f); // lifetime
        }

        long initialFallbacks = ComputeRegistry.cpuFallbacks();

        // Run off render thread
        CompletableFuture<Boolean> offThreadDirect = CompletableFuture.supplyAsync(() ->
                backend.stepParticles(layout, 0.016f)
        );
        boolean directResult = offThreadDirect.get(5, TimeUnit.SECONDS);
        assertFalse(directResult, "Direct off-render-thread call must return false");

        // Run through ComputeRegistry with Gl43ComputeBackend selected
        CompletableFuture<Boolean> offThreadRegistry = CompletableFuture.supplyAsync(() ->
                ComputeRegistry.stepParticles(layout, 0.016f, backend)
        );
        boolean registryResult = offThreadRegistry.get(5, TimeUnit.SECONDS);
        assertTrue(registryResult, "ComputeRegistry must fall back to CPU and return true");
        assertTrue(ComputeRegistry.cpuFallbacks() > initialFallbacks, "CPU fallback counter must increment");

        // Verify simulation actually stepped via CPU fallback (position changed by vel * dt = 2.0 * 0.016 = 0.032)
        float newPosX = layout.positionFloatView.get(0);
        assertEquals(1.0f + 2.0f * 0.016f, newPosX, 1e-4f, "Particle position must be updated by CPU fallback");
    }

    @Test
    @DisplayName("Stress Test: Capacity expansion past 2048 (4096 and 65536 particles)")
    void testCapacityExpansionPast2048() {
        int[] capacities = {2048, 4096, 65536};

        for (int count : capacities) {
            ParticleComputeLayout layout = new ParticleComputeLayout(count);
            layout.particleCount = count;

            // Fill particles
            for (int i = 0; i < count; i++) {
                int p = i * 4;
                layout.positionFloatView.put(p, (float) i);
                layout.positionFloatView.put(p + 1, (float) i);
                layout.positionFloatView.put(p + 2, (float) i);
                layout.positionFloatView.put(p + 3, 0.0f);

                layout.velocityFloatView.put(p, 1.0f);
                layout.velocityFloatView.put(p + 1, 0.0f);
                layout.velocityFloatView.put(p + 2, 0.0f);
                layout.velocityFloatView.put(p + 3, 10.0f);
            }

            // Direct call returns false in headless (no GL context)
            boolean directOk = backend.stepParticles(layout, 0.016f);
            assertFalse(directOk, "Direct call must return false in headless environment without crashing");

            // Through ComputeRegistry, transparent fallback handles full 65536 particles cleanly
            boolean registryOk = ComputeRegistry.stepParticles(layout, 0.016f, backend);
            assertTrue(registryOk, "ComputeRegistry must succeed via fallback for " + count + " particles");

            // Verify first and last particle positions advanced correctly
            assertEquals(1.0f * 0.016f, layout.positionFloatView.get(0), 1e-4f);
            int lastP = (count - 1) * 4;
            assertEquals((float) (count - 1) + 1.0f * 0.016f, layout.positionFloatView.get(lastP), 1e-3f);
        }
    }

    @Test
    @DisplayName("Stress Test: Concurrent multi-threaded access does not crash or corrupt state")
    void testConcurrentMultiThreadedAccess() throws Exception {
        int threadCount = 8;
        int iterationsPerThread = 100;
        ExecutorService executor = Executors.newFixedThreadPool(threadCount);

        try {
            List<Callable<Boolean>> tasks = new ArrayList<>();
            for (int t = 0; t < threadCount; t++) {
                final int threadId = t;
                tasks.add(() -> {
                    ParticleComputeLayout localLayout = new ParticleComputeLayout(64);
                    localLayout.particleCount = 32;
                    for (int i = 0; i < 32; i++) {
                        localLayout.positionFloatView.put(i * 4, (float) threadId);
                        localLayout.velocityFloatView.put(i * 4, 1.0f);
                        localLayout.velocityFloatView.put(i * 4 + 3, 5.0f);
                    }

                    for (int it = 0; it < iterationsPerThread; it++) {
                        // Concurrent direct stepParticles call (must return false safely)
                        assertFalse(backend.stepParticles(localLayout, 0.016f));

                        // Concurrent registry fallback call (must succeed)
                        boolean ok = ComputeRegistry.stepParticles(localLayout, 0.016f, backend);
                        if (!ok) return false;
                    }
                    return true;
                });
            }

            List<Future<Boolean>> futures = executor.invokeAll(tasks);
            for (Future<Boolean> f : futures) {
                assertTrue(f.get(10, TimeUnit.SECONDS), "All concurrent tasks must complete successfully");
            }
        } finally {
            executor.shutdown();
            assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS));
        }
    }

    @Test
    @DisplayName("Teardown & Idempotency: Repeated close() calls on render and worker threads")
    void testCloseIdempotency() {
        assertDoesNotThrow(() -> {
            backend.close();
            backend.close();
            assertFalse(backend.isAvailable());
        });

        // Close from another thread
        CompletableFuture<Void> offThreadClose = CompletableFuture.runAsync(() -> {
            assertDoesNotThrow(() -> backend.close());
        });
        assertDoesNotThrow(() -> offThreadClose.get(5, TimeUnit.SECONDS));
    }
}
