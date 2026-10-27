package dev.archetype.vfx.core.compute;

import dev.archetype.vfx.core.SphFluidSpec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.lang.management.ManagementFactory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Steady-state heap contract for the integrated WCSPH CPU paths. On a
 * single-processor JVM the production worker policy disables gather, so the
 * dense fixture then measures its scalar fallback; the helper's worker path
 * is covered independently by {@link FluidParticleForceGatherPoolTest}.
 */
class FluidWcsphIntegrationAllocationTest {
    private static final int WARMUP_CYCLES = 800;
    private static final int MEASURED_CYCLES = 100;
    private static final float DT = 0.005f;
    private static final float H = 0.35f;
    private static final SphFluidSpec SPEC = new SphFluidSpec(
            H, 0.02, 10_000.0, 4.0, 0.1, DT);
    private static final RejectingGpuBackend REJECTING_GPU = new RejectingGpuBackend();

    @AfterEach
    void restoreCpuBackend() {
        ComputeRegistry.resetToCpu();
        ComputeRegistry.resetMetrics();
    }

    @Test
    void warmedDenseSparseOverflowAndGpuRejectedWcsphPathsAllocateNoHeap() {
        var bean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        assumeTrue(bean.isThreadAllocatedMemorySupported(),
                "ThreadMXBean allocation counter unavailable; steady-state heap contract was not measured");
        if (!bean.isThreadAllocatedMemoryEnabled()) bean.setThreadAllocatedMemoryEnabled(true);

        FluidComputeLayout denseCpu = gridLayout(512, 8, 8, 8, H * 0.5f);
        FluidComputeLayout denseRejectedGpu = gridLayout(512, 8, 8, 8, H * 0.5f);
        FluidComputeLayout sparseHash = lineLayout(257, H * 2.0f);
        FluidComputeLayout oversizedAllPairs = gridLayout(1025, 11, 11, 9, H * 0.45f);

        // At rho0=10,000 the conservative density bound for 1,025 particles is
        // below the 5,000 floor; the viscosity bound times DT is far below 0.5.
        // Thus these layouts exercise the WCSPH floor/limiter shortcuts. Their
        // extents select all-pairs for dense512 (using gather when the production
        // worker policy enables it), spatial hash for sparse257, and scalar
        // all-pairs for n=1025, which exceeds the gather limit.
        assertShortcutBounds(1025);
        assertTrue(spatialCellVolume(denseCpu) < 150.0f);
        assertTrue(spatialCellVolume(sparseHash) >= 150.0f);
        assertTrue(spatialCellVolume(oversizedAllPairs) < 150.0f);

        long threadId = Thread.currentThread().threadId();
        bean.getThreadAllocatedBytes(threadId); // prime the management counter before warmup
        ComputeRegistry.resetMetrics();
        try {
            for (int i = 0; i < WARMUP_CYCLES; i++) {
                ComputeRegistry.resetToCpu();
                ComputeRegistry.stepFluid(denseCpu, DT, 1, SPEC);
                ComputeRegistry.resetToCpu();
                ComputeRegistry.stepFluid(sparseHash, DT, 1, SPEC);
                ComputeRegistry.register(REJECTING_GPU);
                ComputeRegistry.stepFluid(denseRejectedGpu, DT, 1, SPEC);
                ComputeRegistry.resetToCpu();
                ComputeRegistry.stepFluid(oversizedAllPairs, DT, 1, SPEC);
            }

            long fallbackBefore = ComputeRegistry.cpuFallbacks();
            int gpuAttemptsBefore = REJECTING_GPU.fluidAttempts;
            long before = bean.getThreadAllocatedBytes(threadId);
            for (int i = 0; i < MEASURED_CYCLES; i++) {
                // Two independent dense instances are interleaved through the
                // explicit CPU and available-but-rejecting GPU registry paths.
                ComputeRegistry.resetToCpu();
                ComputeRegistry.stepFluid(denseCpu, DT, 1, SPEC);
                ComputeRegistry.resetToCpu();
                ComputeRegistry.stepFluid(sparseHash, DT, 1, SPEC);
                ComputeRegistry.register(REJECTING_GPU);
                ComputeRegistry.stepFluid(denseRejectedGpu, DT, 1, SPEC);
                ComputeRegistry.resetToCpu();
                ComputeRegistry.stepFluid(oversizedAllPairs, DT, 1, SPEC);
            }
            long after = bean.getThreadAllocatedBytes(threadId);
            long fallbackDelta = ComputeRegistry.cpuFallbacks() - fallbackBefore;
            int gpuAttemptDelta = REJECTING_GPU.fluidAttempts - gpuAttemptsBefore;
            ComputeRegistry.resetToCpu();

            assertEquals(0L, after - before,
                    "warmed WCSPH dense/sparse/overflow and staged GPU-reject paths must allocate no heap bytes");
            assertEquals(MEASURED_CYCLES, fallbackDelta,
                    "each staged GPU rejection must execute one CPU fallback");
            assertEquals(MEASURED_CYCLES, gpuAttemptDelta,
                    "the interleaved GPU path must attempt the full fluid specification each cycle");
            assertEquals(0L, ComputeRegistry.gpuDispatches(),
                    "a rejected GPU step must not be counted as a successful dispatch");
            assertEquals(0L, ComputeRegistry.fluidInvocations(),
                    "a rejected GPU step must not be counted as a GPU fluid invocation");
            assertLayoutRemainsHealthy(denseCpu, 512);
            assertLayoutRemainsHealthy(denseRejectedGpu, 512);
            assertLayoutRemainsHealthy(sparseHash, 257);
            assertLayoutRemainsHealthy(oversizedAllPairs, 1025);
        } finally {
            ComputeRegistry.resetToCpu();
        }
    }

    private static FluidComputeLayout gridLayout(int count, int columns, int rows, int layers, float spacing) {
        float[] px = new float[count];
        float[] py = new float[count];
        float[] pz = new float[count];
        float[] vx = new float[count];
        float[] vy = new float[count];
        float[] vz = new float[count];
        for (int i = 0; i < count; i++) {
            px[i] = (i % columns) * spacing;
            py[i] = ((i / columns) % rows) * spacing;
            pz[i] = (i / (columns * rows)) * spacing;
        }
        FluidComputeLayout layout = new FluidComputeLayout(count);
        layout.pack(px, py, pz, vx, vy, vz, count);
        return layout;
    }

    private static FluidComputeLayout lineLayout(int count, float spacing) {
        float[] px = new float[count];
        float[] zero = new float[count];
        for (int i = 0; i < count; i++) px[i] = i * spacing;
        FluidComputeLayout layout = new FluidComputeLayout(count);
        layout.pack(px, zero, zero, zero, zero, zero, count);
        return layout;
    }

    private static float spatialCellVolume(FluidComputeLayout layout) {
        float minX = Float.POSITIVE_INFINITY, minY = Float.POSITIVE_INFINITY, minZ = Float.POSITIVE_INFINITY;
        float maxX = Float.NEGATIVE_INFINITY, maxY = Float.NEGATIVE_INFINITY, maxZ = Float.NEGATIVE_INFINITY;
        for (int i = 0; i < layout.particleCount; i++) {
            int base = i * 4;
            float x = layout.positionFloatView.get(base);
            float y = layout.positionFloatView.get(base + 1);
            float z = layout.positionFloatView.get(base + 2);
            minX = Math.min(minX, x); maxX = Math.max(maxX, x);
            minY = Math.min(minY, y); maxY = Math.max(maxY, y);
            minZ = Math.min(minZ, z); maxZ = Math.max(maxZ, z);
        }
        float x = Math.max(1.0f, (maxX - minX) / H);
        float y = Math.max(1.0f, (maxY - minY) / H);
        float z = Math.max(1.0f, (maxZ - minZ) / H);
        return x * y * z;
    }

    private static void assertShortcutBounds(int count) {
        float h2 = H * H;
        float mass = (float) SPEC.particleMass();
        float restDensity = (float) SPEC.restDensity();
        float poly6 = 315.0f / (64.0f * (float) Math.PI * (float) Math.pow(H, 9));
        float selfDensity = mass * poly6 * (float) Math.pow(h2, 3);
        float maxContribution = mass * poly6;
        maxContribution *= h2;
        maxContribution *= h2;
        maxContribution *= h2;
        float densityUpperBound = selfDensity;
        for (int neighbor = 1; neighbor < count; neighbor++) {
            densityUpperBound = Math.nextUp(densityUpperBound + maxContribution);
        }
        assertTrue(densityUpperBound < restDensity * 0.5f,
                "fixture must keep the conservative WCSPH density bound below the floor");

        float spiky = 45.0f / ((float) Math.PI * (float) Math.pow(H, 6));
        float densityProductFloor = (restDensity * 0.5f) * (restDensity * 0.5f);
        float maxWeight = (float) SPEC.viscosity() * mass * spiky * H / densityProductFloor;
        float rowWeightUpperBound = 0.0f;
        for (int neighbor = 1; neighbor < count; neighbor++) {
            rowWeightUpperBound = Math.nextUp(rowWeightUpperBound + maxWeight);
        }
        float scaledWeightUpperBound = Math.nextUp(rowWeightUpperBound * DT);
        assertTrue(scaledWeightUpperBound < 0.5f,
                "fixture must keep the conservative WCSPH viscosity limiter below its active threshold");
    }

    private static void assertLayoutRemainsHealthy(FluidComputeLayout layout, int expectedCount) {
        assertEquals(expectedCount, layout.particleCount);
        for (int i = 0; i < expectedCount; i++) {
            int base = i * 4;
            assertEquals(5_000.0f, layout.positionFloatView.get(base + 3),
                    "density remains clamped at the authored floor");
            assertEquals(0.0f, layout.velocityFloatView.get(base + 3),
                    "pressure remains zero below rest density");
            assertTrue(Float.isFinite(layout.positionFloatView.get(base + 1))
                            && Float.isFinite(layout.velocityFloatView.get(base + 1)),
                    "interleaved steps must retain finite state");
        }
    }

    private static final class RejectingGpuBackend implements ComputeBackend {
        private int fluidAttempts;

        @Override public BackendType backendType() { return BackendType.GPU; }
        @Override public String name() { return "rejecting-fluid-gpu"; }
        @Override public boolean isAvailable() { return true; }
        @Override public boolean stepCloth(ClothComputeLayout layout, float dt, int substeps, float gravityY) { return false; }
        @Override public boolean stepFluid(FluidComputeLayout layout, float dt, int substeps,
                                           float smoothingRadius, float restDensity, float particleMass, float viscosity) {
            return false;
        }
        @Override public boolean stepFluid(FluidComputeLayout layout, float dt, int substeps, SphFluidSpec spec) {
            fluidAttempts++;
            return false;
        }
    }
}
