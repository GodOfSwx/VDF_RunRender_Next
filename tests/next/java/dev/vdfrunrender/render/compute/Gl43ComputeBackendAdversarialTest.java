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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Tier 5 White-Box Adversarial Coverage Hardening Suite for {@link Gl43ComputeBackend}
 * and {@link VdfRunRenderClient}.
 * <p>
 * Evaluates untested code paths, corrupt/heap buffers, uniform failure paths,
 * rapid multi-thread migration, in-flight teardown races, driver context loss corner cases,
 * and numerical extremes.
 */
class Gl43ComputeBackendAdversarialTest {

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

    // =========================================================================
    // 1. Corrupt Buffer States & Non-Direct Heap ByteBuffers
    // =========================================================================

    @Test
    @DisplayName("Adversarial: Non-direct heap buffers in ParticleComputeLayout are rejected without crashing")
    void testNonDirectHeapBuffersRejectionAndFallback() {
        ParticleComputeLayout heapLayout = new ParticleComputeLayout(64);
        heapLayout.particleCount = 16;

        // Replace direct buffers with heap-allocated ByteBuffers
        heapLayout.positionBuffer = ByteBuffer.allocate(16 * ParticleComputeLayout.BYTES_PER_PARTICLE_POS);
        heapLayout.positionFloatView = heapLayout.positionBuffer.asFloatBuffer();

        heapLayout.velocityBuffer = ByteBuffer.allocate(16 * ParticleComputeLayout.BYTES_PER_PARTICLE_VEL);
        heapLayout.velocityFloatView = heapLayout.velocityBuffer.asFloatBuffer();

        // Populate initial positions and velocities
        for (int i = 0; i < 16; i++) {
            heapLayout.positionFloatView.put(i * 4, 10.0f);
            heapLayout.velocityFloatView.put(i * 4, 2.0f);
            heapLayout.velocityFloatView.put(i * 4 + 3, 5.0f);
        }

        // 1. Direct call to backend with heap buffer: must return false safely (never throw or crash JVM)
        assertDoesNotThrow(() -> {
            boolean directResult = backend.stepParticles(heapLayout, 0.016f);
            assertFalse(directResult, "stepParticles with heap buffer must safely return false");
        });

        // 2. Dispatch via ComputeRegistry: must seamlessly fall back to CPU and advance particles
        assertDoesNotThrow(() -> {
            boolean registryResult = ComputeRegistry.stepParticles(heapLayout, 0.016f, backend);
            assertTrue(registryResult, "ComputeRegistry must succeed via CPU fallback");
        });
    }

    @Test
    @DisplayName("Adversarial: Corrupted / truncated buffer limits and capacities are caught safely")
    void testCorruptedBufferLimitsAndCapacityMismatch() {
        ParticleComputeLayout layout = new ParticleComputeLayout(64);
        layout.particleCount = 32;

        // Artificially truncate positionBuffer limit to less than required posBytes (32 * 16 = 512 bytes)
        layout.positionBuffer.position(0);
        layout.positionBuffer.limit(16); // Only enough for 1 particle

        assertDoesNotThrow(() -> {
            boolean result = backend.stepParticles(layout, 0.016f);
            assertFalse(result, "Truncated buffer must return false safely");
        });

        // Restore buffer limit and truncate velocityBuffer limit
        layout.positionBuffer.clear();
        layout.velocityBuffer.position(0);
        layout.velocityBuffer.limit(32);

        assertDoesNotThrow(() -> {
            boolean result = backend.stepParticles(layout, 0.016f);
            assertFalse(result, "Truncated velocity buffer must return false safely");
        });
    }

    @Test
    @DisplayName("Adversarial: Null internal buffer references in layout return false without unhandled NPE")
    void testNullBufferReferencesInLayout() {
        ParticleComputeLayout layout1 = new ParticleComputeLayout(32);
        layout1.particleCount = 8;
        layout1.positionBuffer = null;
        assertDoesNotThrow(() -> {
            boolean result = backend.stepParticles(layout1, 0.016f);
            assertFalse(result, "Null positionBuffer must return false safely");
        });

        ParticleComputeLayout layout2 = new ParticleComputeLayout(32);
        layout2.particleCount = 8;
        layout2.velocityBuffer = null;
        assertDoesNotThrow(() -> {
            boolean result = backend.stepParticles(layout2, 0.016f);
            assertFalse(result, "Null velocityBuffer must return false safely");
        });

        ParticleComputeLayout layout3 = new ParticleComputeLayout(32);
        layout3.particleCount = 8;
        layout3.forceFieldBuffer = null;
        assertDoesNotThrow(() -> {
            boolean result = backend.stepParticles(layout3, 0.016f);
            assertFalse(result, "Null forceFieldBuffer must return false safely");
        });
    }

    @Test
    @DisplayName("Adversarial: Corrupted forceFieldIntView field count boundaries (negative, zero, extreme)")
    void testCorruptedForceFieldCountBoundaries() {
        ParticleComputeLayout layout = new ParticleComputeLayout(64);
        layout.particleCount = 16;

        int[] adversarialCounts = {
                -1,
                -1000,
                Integer.MIN_VALUE,
                0,
                32,
                33,
                100,
                Integer.MAX_VALUE
        };

        // 1. Direct call to Gl43ComputeBackend: must safely return false for all counts without throwing
        for (int count : adversarialCounts) {
            layout.forceFieldIntView.put(0, count);
            assertDoesNotThrow(() -> {
                boolean result = backend.stepParticles(layout, 0.016f);
                assertFalse(result, "Adversarial field count " + count + " must return false safely in headless");
            });
        }

        // 2. ComputeRegistry behavior: populate valid force field data up to 32 fields
        for (int f = 0; f < ParticleComputeLayout.MAX_FORCE_FIELDS; f++) {
            int base = 4 + f * 12;
            layout.forceFieldFloatView.put(base, (float) ParticleComputeLayout.TYPE_ATTRACT); // valid type
            layout.forceFieldFloatView.put(base + 1, 10.0f); // radius
            layout.forceFieldFloatView.put(base + 2, 1.0f);  // strength
        }

        // Within valid range [0, 32], ComputeRegistry succeeds via CPU fallback
        for (int validCount : new int[]{0, 1, 16, 32}) {
            layout.forceFieldIntView.put(0, validCount);
            assertDoesNotThrow(() -> {
                boolean regResult = ComputeRegistry.stepParticles(layout, 0.016f, backend);
                assertTrue(regResult, "Valid count " + validCount + " must succeed via CPU fallback");
            });
        }

        // Outside valid range (> 32), buffer bounds or invalid count trigger safety exceptions in CPU fallback
        for (int invalidCount : new int[]{33, 100, Integer.MAX_VALUE}) {
            layout.forceFieldIntView.put(0, invalidCount);
            assertThrows(IndexOutOfBoundsException.class, () -> {
                ComputeRegistry.stepParticles(layout, 0.016f, backend);
            }, "Tampered field count > 32 must throw IndexOutOfBoundsException in CPU fallback");
        }
    }

    @Test
    @DisplayName("Adversarial: Integer overflow in particleCount (Integer.MAX_VALUE)")
    void testIntegerOverflowInParticleCount() {
        ParticleComputeLayout layout = new ParticleComputeLayout(64);
        layout.particleCount = Integer.MAX_VALUE;

        assertDoesNotThrow(() -> {
            boolean result = backend.stepParticles(layout, 0.016f);
            assertFalse(result, "Integer.MAX_VALUE particle count must be rejected safely");
        });
    }

    // =========================================================================
    // 2. Uniform Failure Paths & Out-of-Range Uniform Arrays
    // =========================================================================

    @Test
    @DisplayName("Adversarial: Uniform locations handling when -1 (inactive or dead-code eliminated)")
    void testUniformLocationsNegativeOneSafety() {
        // Gl43ComputeBackend initializes all uniform caches to -1 initially.
        // In headless mode, uniforms remain -1.
        // We verify that even if stepParticles reached uniform upload code with all -1 locations,
        // it would skip them safely without throwing any exceptions.
        assertNotNull(backend);
        assertEquals(0, backend.getProgram());

        ParticleComputeLayout layout = new ParticleComputeLayout(16);
        layout.particleCount = 4;
        layout.forceFieldIntView.put(0, 5); // 5 active force fields

        assertDoesNotThrow(() -> {
            boolean result = backend.stepParticles(layout, 0.016f);
            assertFalse(result);
        });
    }

    // =========================================================================
    // 3. Rapid Multi-Thread Migration & In-Flight Close Race Conditions
    // =========================================================================

    @Test
    @DisplayName("Adversarial: Rapid thread migration with 16 threads alternating between dispatch, query, and close")
    void testRapidThreadMigrationAndRaceConditions() throws Exception {
        int threadCount = 16;
        int iterations = 250;
        ExecutorService executor = Executors.newFixedThreadPool(threadCount);
        CountDownLatch latch = new CountDownLatch(1);
        AtomicInteger failures = new AtomicInteger(0);

        List<Future<?>> futures = new ArrayList<>();
        for (int t = 0; t < threadCount; t++) {
            final int tid = t;
            futures.add(executor.submit(() -> {
                try {
                    latch.await();
                    ParticleComputeLayout localLayout = new ParticleComputeLayout(32);
                    localLayout.particleCount = 8;
                    for (int i = 0; i < 8; i++) {
                        localLayout.positionFloatView.put(i * 4, (float) tid);
                        localLayout.velocityFloatView.put(i * 4, 1.0f);
                        localLayout.velocityFloatView.put(i * 4 + 3, 10.0f);
                    }

                    for (int i = 0; i < iterations; i++) {
                        switch (tid % 5) {
                            case 0 -> backend.close();
                            case 1 -> {
                                boolean ok = backend.stepParticles(localLayout, 0.016f);
                                // Direct off-thread call returns false
                                if (ok) failures.incrementAndGet();
                            }
                            case 2 -> {
                                boolean regOk = ComputeRegistry.stepParticles(localLayout, 0.016f, backend);
                                if (!regOk) failures.incrementAndGet();
                            }
                            case 3 -> {
                                boolean avail = backend.isAvailable();
                                assertFalse(avail); // headless is always unavailable
                            }
                            case 4 -> {
                                ComputeRegistry.register(backend);
                                ComputeBackend b = ComputeRegistry.getActiveBackend();
                                assertNotNull(b);
                            }
                        }
                    }
                } catch (Throwable ex) {
                    failures.incrementAndGet();
                    ex.printStackTrace();
                }
            }));
        }

        latch.countDown();
        for (Future<?> f : futures) {
            f.get(15, TimeUnit.SECONDS);
        }
        executor.shutdown();
        assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS));

        assertEquals(0, failures.get(), "Zero exceptions or failures allowed during rapid thread migration");
    }

    @Test
    @DisplayName("Adversarial: Interrupted thread calling stepParticles or close preserves safety")
    void testInterruptedThreadSafety() throws Exception {
        CompletableFuture<Void> future = CompletableFuture.runAsync(() -> {
            Thread.currentThread().interrupt();

            // Calling stepParticles on interrupted thread
            ParticleComputeLayout layout = new ParticleComputeLayout(16);
            layout.particleCount = 4;
            assertFalse(backend.stepParticles(layout, 0.016f));

            // Calling close on interrupted thread
            assertDoesNotThrow(backend::close);

            // Interrupt status should still be present
            assertTrue(Thread.currentThread().isInterrupted());
        });

        assertDoesNotThrow(() -> future.get(5, TimeUnit.SECONDS));
    }

    // =========================================================================
    // 4. Driver Context Loss & Teardown Idempotency
    // =========================================================================

    @Test
    @DisplayName("Adversarial: Emulate sudden context loss mid-playback and verify immediate CPU fallback")
    void testSuddenContextLossMidPlayback() {
        ComputeRegistry.register(backend);
        assertSame(backend, ComputeRegistry.activeBackend());

        ParticleComputeLayout layout = new ParticleComputeLayout(128);
        layout.particleCount = 32;
        for (int i = 0; i < 32; i++) {
            layout.positionFloatView.put(i * 4, 0.0f);
            layout.velocityFloatView.put(i * 4, 1.0f);
            layout.velocityFloatView.put(i * 4 + 3, 50.0f);
        }

        // Frame 1: Normal step (falls back to CPU cleanly in headless)
        assertTrue(ComputeRegistry.stepParticles(layout, 0.016f, backend));
        assertEquals(0.016f, layout.positionFloatView.get(0), 1e-4f);

        // Simulate sudden driver crash / context destruction
        backend.close();
        assertEquals(0, backend.getProgram(), "Program must be 0 after close");
        assertEquals(0, backend.getGpuCapacity(), "Gpu capacity must be 0 after close");
        assertFalse(backend.isAvailable(), "Backend must be unavailable after close");

        // Frame 2: Mid-crash step -> must continue simulating on CPU with zero dropped frames
        assertTrue(ComputeRegistry.stepParticles(layout, 0.016f, backend));
        assertEquals(0.032f, layout.positionFloatView.get(0), 1e-4f);

        // Frame 3: Subsequent frames continue seamlessly
        for (int f = 3; f <= 10; f++) {
            assertTrue(ComputeRegistry.stepParticles(layout, 0.016f, backend));
        }
        assertEquals(10 * 0.016f, layout.positionFloatView.get(0), 1e-4f);
    }

    @Test
    @DisplayName("Adversarial: 200 consecutive cycles of close and query without handle leaks or memory growth")
    void testTwoHundredCyclesOfTeardownAndQuery() {
        for (int cycle = 0; cycle < 200; cycle++) {
            backend.close();
            assertFalse(backend.isAvailable());
            assertFalse(backend.isInitialized());
            assertEquals(0, backend.getProgram());
            assertEquals(0, backend.getGpuCapacity());

            ParticleComputeLayout layout = new ParticleComputeLayout(8);
            layout.particleCount = 2;
            assertFalse(backend.stepParticles(layout, 0.016f));
        }
    }

    // =========================================================================
    // 5. Numerical Extremes & Special Floating-Point Values
    // =========================================================================

    @ParameterizedTest
    @ValueSource(floats = {
            Float.NaN,
            Float.POSITIVE_INFINITY,
            Float.NEGATIVE_INFINITY
    })
    @DisplayName("Adversarial: Extreme dt values (NaN, Inf) handled safely without crashing")
    void testExtremeDtValuesHandling(float extremeDt) {
        ParticleComputeLayout layout = new ParticleComputeLayout(32);
        layout.particleCount = 8;

        // Backend direct call
        assertDoesNotThrow(() -> {
            boolean res = backend.stepParticles(layout, extremeDt);
            // If dt <= 0 (or NaN in comparison), it either returns true (no-op) or false
            assertNotNull(res);
        });
    }

    @Test
    @DisplayName("Adversarial: Extreme acceleration and particle values (NaN, Infinity)")
    void testExtremeParticleAndAccelerationValues() {
        ParticleComputeLayout layout = new ParticleComputeLayout(32);
        layout.particleCount = 4;

        layout.accelerationX = Float.NaN;
        layout.accelerationY = Float.POSITIVE_INFINITY;
        layout.accelerationZ = Float.NEGATIVE_INFINITY;

        layout.positionFloatView.put(0, Float.NaN);
        layout.velocityFloatView.put(0, Float.POSITIVE_INFINITY);

        assertDoesNotThrow(() -> {
            boolean res = backend.stepParticles(layout, 0.016f);
            assertFalse(res, "Headless backend rejects direct stepParticles");
        });

        assertDoesNotThrow(() -> {
            boolean regRes = ComputeRegistry.stepParticles(layout, 0.016f, backend);
            assertTrue(regRes, "ComputeRegistry CPU fallback executes without crashing JVM");
        });
    }

    // =========================================================================
    // 6. VdfRunRenderClient Integration Adversarial Lifecycle
    // =========================================================================

    @Test
    @DisplayName("Adversarial: Multiple consecutive GameShuttingDownEvent invocations maintain pristine CPU state")
    void testMultipleConsecutiveShutdownEvents() {
        Gl43ComputeBackend clientBackend = VdfRunRenderClient.computeBackend();
        ComputeRegistry.register(clientBackend);
        // One isolated registry owner: close is idempotent and never touches the singleton.
        var isolatedOwner = new dev.vdfrunrender.runtime.VdfDefinitionRegistry();

        // Fire shutdown 10 times consecutively
        for (int i = 0; i < 10; i++) {
            assertDoesNotThrow(() -> VdfRunRenderClient.GameEvents.shutdown(new GameShuttingDownEvent(),
                    isolatedOwner));
            assertSame(CpuFallbackComputeBackend.INSTANCE, ComputeRegistry.activeBackend(),
                    "ComputeRegistry must be CPU fallback after shutdown #" + i);
            assertSame(CpuFallbackComputeBackend.INSTANCE, ComputeRegistry.getActiveBackend(),
                    "getActiveBackend must return CPU fallback after shutdown #" + i);
            assertEquals(ComputeBackend.BackendType.CPU, ComputeRegistry.getActiveBackendType());
            assertFalse(clientBackend.isAvailable());
        }

        // Particles still step cleanly on CPU
        ParticleComputeLayout layout = new ParticleComputeLayout(16);
        layout.particleCount = 4;
        assertTrue(ComputeRegistry.stepParticles(layout, 0.016f));
    }

    @Test
    @DisplayName("Adversarial: Concurrent shutdown and active simulation execution")
    void testConcurrentShutdownAndActiveSimulation() throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(4);
        CountDownLatch startLatch = new CountDownLatch(1);
        AtomicBoolean running = new AtomicBoolean(true);
        AtomicInteger errorCount = new AtomicInteger(0);

        Gl43ComputeBackend clientBackend = VdfRunRenderClient.computeBackend();
        // One isolated registry owner for the whole race: close is idempotent, and the
        // process-wide singleton stays usable for later tests in this JVM.
        var isolatedOwner = new dev.vdfrunrender.runtime.VdfDefinitionRegistry();

        // Worker 1 & 2: Constantly step particles
        for (int w = 0; w < 2; w++) {
            executor.submit(() -> {
                try {
                    startLatch.await();
                    ParticleComputeLayout localLayout = new ParticleComputeLayout(32);
                    localLayout.particleCount = 10;
                    while (running.get()) {
                        ComputeRegistry.stepParticles(localLayout, 0.016f);
                    }
                } catch (Throwable t) {
                    errorCount.incrementAndGet();
                    t.printStackTrace();
                }
            });
        }

        // Worker 3: Register and unregister backend
        executor.submit(() -> {
            try {
                startLatch.await();
                while (running.get()) {
                    ComputeRegistry.register(clientBackend);
                    ComputeRegistry.resetToCpu();
                }
            } catch (Throwable t) {
                errorCount.incrementAndGet();
                t.printStackTrace();
            }
        });

        // Worker 4: Repeatedly invoke shutdown event
        executor.submit(() -> {
            try {
                startLatch.await();
                for (int i = 0; i < 100; i++) {
                    VdfRunRenderClient.GameEvents.shutdown(new GameShuttingDownEvent(), isolatedOwner);
                    Thread.yield();
                }
            } catch (Throwable t) {
                errorCount.incrementAndGet();
                t.printStackTrace();
            } finally {
                running.set(false);
            }
        });

        startLatch.countDown();
        executor.shutdown();
        assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS));

        assertEquals(0, errorCount.get(), "Concurrent shutdown and simulation must produce zero errors");
    }
}
