package dev.archetype.vfx.core.compute;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Adversarial stress tests challenging {@link ComputeRegistry#getActiveBackend()}
 * and {@link ComputeRegistry#getActiveBackendType()} under high concurrency,
 * throwing availability checks, null registrations, and mid-dispatch resets.
 */
class ComputeRegistryAdversarialStressTest {

    @BeforeEach
    @AfterEach
    void resetState() {
        ComputeRegistry.resetToCpu();
    }

    // =========================================================================
    // 1. Throwing isAvailable() edge cases
    // =========================================================================

    @Test
    @DisplayName("Challenger Test: Backend throwing RuntimeException in isAvailable()")
    void testThrowingIsAvailableRuntimeException() {
        ComputeBackend throwingBackend = new MockBackend(ComputeBackend.BackendType.GPU, "ThrowingRuntime") {
            @Override
            public boolean isAvailable() {
                throw new IllegalStateException("Simulated OpenGL Context Lost / No GL Context");
            }
        };

        ComputeRegistry.register(throwingBackend);

        // Verification of stepParticles recovery
        ParticleComputeLayout layout = new ParticleComputeLayout(8);
        assertDoesNotThrow(() -> {
            boolean result = ComputeRegistry.stepParticles(layout, 0.016f);
            assertTrue(result, "stepParticles must seamlessly fall back to CPU when isAvailable() throws");
        }, "stepParticles must handle throwing isAvailable() gracefully");

        // Now test getActiveBackend() and getActiveBackendType()
        // If getActiveBackend() is resilient like stepParticles, it should return CPU fallback.
        // If it throws, we record the exact exception.
        try {
            ComputeBackend active = ComputeRegistry.getActiveBackend();
            assertSame(CpuFallbackComputeBackend.INSTANCE, active,
                    "getActiveBackend() should fall back to CPU when isAvailable() throws");
            assertEquals(ComputeBackend.BackendType.CPU, ComputeRegistry.getActiveBackendType(),
                    "getActiveBackendType() should report CPU when isAvailable() throws");
        } catch (Throwable t) {
            System.err.println("[CHALLENGER OBSERVATION] getActiveBackend() threw: " + t);
            // Re-throw or assert to expose whether the implementation handles it
            fail("VULNERABILITY CONFIRMED: getActiveBackend() threw uncaught " + t.getClass().getName() + ": " + t.getMessage());
        }
    }

    @Test
    @DisplayName("Challenger Test: Backend throwing LinkageError in isAvailable()")
    void testThrowingIsAvailableLinkageError() {
        ComputeBackend throwingBackend = new MockBackend(ComputeBackend.BackendType.GPU, "ThrowingLinkage") {
            @Override
            public boolean isAvailable() {
                throw new UnsatisfiedLinkError("Simulated missing lwjgl_opengl.dll native library");
            }
        };

        ComputeRegistry.register(throwingBackend);

        // Verification of stepParticles recovery
        ParticleComputeLayout layout = new ParticleComputeLayout(8);
        assertDoesNotThrow(() -> {
            boolean result = ComputeRegistry.stepParticles(layout, 0.016f);
            assertTrue(result, "stepParticles must seamlessly fall back to CPU when isAvailable() throws LinkageError");
        });

        // Test getActiveBackend() resilience
        try {
            ComputeBackend active = ComputeRegistry.getActiveBackend();
            assertSame(CpuFallbackComputeBackend.INSTANCE, active,
                    "getActiveBackend() should fall back to CPU when isAvailable() throws LinkageError");
        } catch (Throwable t) {
            System.err.println("[CHALLENGER OBSERVATION] getActiveBackend() threw LinkageError: " + t);
            fail("VULNERABILITY CONFIRMED: getActiveBackend() threw uncaught LinkageError: " + t.getMessage());
        }
    }

    @Test
    @DisplayName("Challenger Test: Backend throwing RuntimeException in backendType()")
    void testThrowingBackendType() {
        ComputeBackend throwingBackend = new MockBackend(ComputeBackend.BackendType.GPU, "ThrowingType") {
            @Override
            public BackendType backendType() {
                throw new IllegalStateException("Simulated driver capability query crash");
            }
        };

        ComputeRegistry.register(throwingBackend);

        try {
            ComputeBackend.BackendType type = ComputeRegistry.getActiveBackendType();
            assertEquals(ComputeBackend.BackendType.CPU, type,
                    "getActiveBackendType() should fall back to CPU when backendType() throws");
        } catch (Throwable t) {
            System.err.println("[CHALLENGER OBSERVATION] getActiveBackendType() threw: " + t);
            fail("VULNERABILITY CONFIRMED: getActiveBackendType() threw uncaught " + t.getClass().getName() + ": " + t.getMessage());
        }
    }

    // =========================================================================
    // 2. Multi-threaded concurrency stress test
    // =========================================================================

    @Test
    @DisplayName("Challenger Test: High-concurrency registration, query, and dispatch across multiple threads")
    void testConcurrentRegistrationAndDispatch() throws Exception {
        final int THREAD_COUNT = 16;
        final int ITERATIONS_PER_THREAD = 2000;
        final ExecutorService executor = Executors.newFixedThreadPool(THREAD_COUNT);
        final CountDownLatch startLatch = new CountDownLatch(1);
        final AtomicBoolean running = new AtomicBoolean(true);
        final AtomicInteger errors = new AtomicInteger(0);

        MockBackend gpu1 = new MockBackend(ComputeBackend.BackendType.GPU, "GPU-1", true);
        MockBackend gpu2 = new MockBackend(ComputeBackend.BackendType.GPU, "GPU-2", false);

        Future<?>[] futures = new Future<?>[THREAD_COUNT];

        for (int t = 0; t < THREAD_COUNT; t++) {
            final int threadId = t;
            futures[t] = executor.submit(() -> {
                try {
                    startLatch.await();
                    ParticleComputeLayout localLayout = new ParticleComputeLayout(4);

                    for (int i = 0; i < ITERATIONS_PER_THREAD; i++) {
                        switch (threadId % 5) {
                            case 0 -> ComputeRegistry.register(gpu1);
                            case 1 -> ComputeRegistry.register(gpu2);
                            case 2 -> ComputeRegistry.resetToCpu();
                            case 3 -> {
                                ComputeBackend b = ComputeRegistry.getActiveBackend();
                                assertNotNull(b);
                                ComputeBackend.BackendType type = ComputeRegistry.getActiveBackendType();
                                assertNotNull(type);
                            }
                            case 4 -> {
                                boolean ok = ComputeRegistry.stepParticles(localLayout, 0.01f);
                                assertTrue(ok);
                            }
                        }
                    }
                } catch (Throwable e) {
                    errors.incrementAndGet();
                    e.printStackTrace();
                }
            });
        }

        startLatch.countDown();
        for (Future<?> f : futures) {
            f.get(10, TimeUnit.SECONDS);
        }
        executor.shutdown();
        assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS));

        assertEquals(0, errors.get(), "No thread should encounter exceptions during concurrent stress test");
    }

    // =========================================================================
    // 3. Null registration edge cases
    // =========================================================================

    @Test
    @DisplayName("Challenger Test: Null registration safety under single and multi-threaded invocations")
    void testNullRegistrationSafety() {
        assertDoesNotThrow(() -> ComputeRegistry.register(null));
        assertSame(CpuFallbackComputeBackend.INSTANCE, ComputeRegistry.activeBackend());
        assertSame(CpuFallbackComputeBackend.INSTANCE, ComputeRegistry.getActiveBackend());
        assertEquals(ComputeBackend.BackendType.CPU, ComputeRegistry.getActiveBackendType());

        // Repeated null registrations
        for (int i = 0; i < 100; i++) {
            ComputeRegistry.register(null);
            assertSame(CpuFallbackComputeBackend.INSTANCE, ComputeRegistry.getActiveBackend());
        }
    }

    // =========================================================================
    // 4. Mid-dispatch resetToCpu
    // =========================================================================

    @Test
    @DisplayName("Challenger Test: resetToCpu invoked concurrently while dispatch is executing")
    void testResetToCpuMidDispatch() throws Exception {
        final CountDownLatch insideDispatch = new CountDownLatch(1);
        final CountDownLatch canProceed = new CountDownLatch(1);

        MockBackend blockingGpu = new MockBackend(ComputeBackend.BackendType.GPU, "BlockingGPU", true) {
            @Override
            public boolean stepParticles(ParticleComputeLayout layout, float dt) {
                insideDispatch.countDown();
                try {
                    canProceed.await(2, TimeUnit.SECONDS);
                } catch (InterruptedException ignored) {}
                return true;
            }
        };

        ComputeRegistry.register(blockingGpu);

        ExecutorService executor = Executors.newSingleThreadExecutor();
        Future<Boolean> dispatchFuture = executor.submit(() -> {
            ParticleComputeLayout layout = new ParticleComputeLayout(4);
            return ComputeRegistry.stepParticles(layout, 0.016f);
        });

        // Wait until dispatch is in-flight inside blockingGpu.stepParticles
        assertTrue(insideDispatch.await(2, TimeUnit.SECONDS), "Dispatch should enter stepParticles");

        // Mid-dispatch: resetToCpu() is called on another thread
        ComputeRegistry.resetToCpu();
        assertSame(CpuFallbackComputeBackend.INSTANCE, ComputeRegistry.activeBackend());

        // Allow dispatch to proceed
        canProceed.countDown();

        Boolean result = dispatchFuture.get(2, TimeUnit.SECONDS);
        assertTrue(result, "Dispatch that started before resetToCpu must complete cleanly");

        // Next dispatch must see CPU fallback
        assertSame(CpuFallbackComputeBackend.INSTANCE, ComputeRegistry.getActiveBackend());
        assertEquals(ComputeBackend.BackendType.CPU, ComputeRegistry.getActiveBackendType());

        executor.shutdown();
    }

    // =========================================================================
    // Helper Mock Backend
    // =========================================================================

    private static class MockBackend implements ComputeBackend {
        private final BackendType type;
        private final String name;
        private final boolean available;

        MockBackend(BackendType type, String name) {
            this(type, name, true);
        }

        MockBackend(BackendType type, String name, boolean available) {
            this.type = type;
            this.name = name;
            this.available = available;
        }

        @Override public BackendType backendType() { return type; }
        @Override public String name() { return name; }
        @Override public boolean isAvailable() { return available; }
        @Override public boolean stepCloth(ClothComputeLayout l, float dt, int s, float g) { return true; }
        @Override public boolean stepFluid(FluidComputeLayout l, float dt, int s, float sr, float rd, float pm, float v) { return true; }
        @Override public boolean stepParticles(ParticleComputeLayout l, float dt) { return true; }
    }
}
