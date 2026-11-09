package dev.archetype.vfx.core;

import dev.archetype.vfx.core.compute.CpuFallbackComputeBackend;
import dev.archetype.vfx.core.compute.FluidComputeLayout;
import org.junit.jupiter.api.Test;

import java.io.FileWriter;
import java.io.PrintWriter;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Benchmark for Step 2: Neighbor search scaling on 64, 512, 2048 particles.
 */
class FluidNeighborBenchmarkTest {

    private static final int MAX_BENCH_CAPACITY = 4096;
    private static final float[] refPosX = new float[MAX_BENCH_CAPACITY];
    private static final float[] refPosY = new float[MAX_BENCH_CAPACITY];
    private static final float[] refPosZ = new float[MAX_BENCH_CAPACITY];
    private static final float[] refVelX = new float[MAX_BENCH_CAPACITY];
    private static final float[] refVelY = new float[MAX_BENCH_CAPACITY];
    private static final float[] refVelZ = new float[MAX_BENCH_CAPACITY];
    private static final float[] refDensity = new float[MAX_BENCH_CAPACITY];
    private static final float[] refPressure = new float[MAX_BENCH_CAPACITY];
    private static final float[] refAccelX = new float[MAX_BENCH_CAPACITY];
    private static final float[] refAccelY = new float[MAX_BENCH_CAPACITY];
    private static final float[] refAccelZ = new float[MAX_BENCH_CAPACITY];
    private static final float[] refViscWeight = new float[MAX_BENCH_CAPACITY];

    private static void stepAllPairsLayout(FluidComputeLayout layout, float dt, int substeps, SphFluidSpec spec) {
        int n = layout.particleCount;
        if (n > MAX_BENCH_CAPACITY) throw new IllegalArgumentException("Exceeds benchmark capacity");

        var posBuf = layout.positionFloatView;
        var velBuf = layout.velocityFloatView;
        for (int i = 0; i < n; i++) {
            int base = i * 4;
            refPosX[i] = posBuf.get(base);
            refPosY[i] = posBuf.get(base + 1);
            refPosZ[i] = posBuf.get(base + 2);
            refVelX[i] = velBuf.get(base);
            refVelY[i] = velBuf.get(base + 1);
            refVelZ[i] = velBuf.get(base + 2);
        }

        float h = (float) spec.smoothingRadius();
        float h2 = h * h;
        float subDt = dt / (float) substeps;
        float mass = (float) spec.particleMass();
        float restDensity = (float) spec.restDensity();
        float viscosity = (float) spec.viscosity();
        float stiffness = (float) spec.stiffness();
        float poly6 = 315.0f / (64.0f * (float) Math.PI * (float) Math.pow(h, 9));
        float spiky = 45.0f / ((float) Math.PI * (float) Math.pow(h, 6));
        float selfDensity = mass * poly6 * (float) Math.pow(h2, 3);

        for (int step = 0; step < substeps; step++) {
            // Density
            java.util.Arrays.fill(refDensity, 0, n, selfDensity);
            for (int i = 0; i < n; i++) {
                for (int j = i + 1; j < n; j++) {
                    float rx = refPosX[i] - refPosX[j];
                    float ry = refPosY[i] - refPosY[j];
                    float rz = refPosZ[i] - refPosZ[j];
                    float r2 = rx * rx + ry * ry + rz * rz;
                    if (r2 < h2) {
                        float diff = h2 - r2;
                        float contrib = mass * poly6 * diff * diff * diff;
                        refDensity[i] += contrib;
                        refDensity[j] += contrib;
                    }
                }
            }
            for (int i = 0; i < n; i++) {
                refDensity[i] = Math.max(restDensity * 0.5f, refDensity[i]);
                refPressure[i] = stiffness == 0.0f ? 0.0f : Math.max(0.0f, stiffness * (refDensity[i] - restDensity));
            }

            if (viscosity > 0.0f) {
                java.util.Arrays.fill(refViscWeight, 0, n, 0.0f);
                for (int i = 0; i < n; i++) {
                    for (int j = i + 1; j < n; j++) {
                        float rx = refPosX[i] - refPosX[j];
                        float ry = refPosY[i] - refPosY[j];
                        float rz = refPosZ[i] - refPosZ[j];
                        float r2 = rx * rx + ry * ry + rz * rz;
                        if (r2 < h2 && r2 > 1e-8f) {
                            float r = (float) Math.sqrt(r2);
                            float hr = h - r;
                            float w = viscosity * mass * spiky * hr / (refDensity[i] * refDensity[j]);
                            refViscWeight[i] += w;
                            refViscWeight[j] += w;
                        }
                    }
                }
                for (int i = 0; i < n; i++) {
                    float sw = refViscWeight[i] * subDt;
                    refViscWeight[i] = sw > 0.5f ? 0.5f / sw : 1.0f;
                }
            }

            // Forces
            java.util.Arrays.fill(refAccelX, 0, n, 0.0f);
            java.util.Arrays.fill(refAccelY, 0, n, -9.81f);
            java.util.Arrays.fill(refAccelZ, 0, n, 0.0f);

            for (int i = 0; i < n; i++) {
                for (int j = i + 1; j < n; j++) {
                    float rx = refPosX[i] - refPosX[j];
                    float ry = refPosY[i] - refPosY[j];
                    float rz = refPosZ[i] - refPosZ[j];
                    float r2 = rx * rx + ry * ry + rz * rz;
                    if (r2 < h2 && r2 > 1e-8f) {
                        float r = (float) Math.sqrt(r2);
                        float hr = h - r;
                        float gradW = spiky * hr * hr / r;
                        float force = mass * (refPressure[i] + refPressure[j]) / (2.0f * refDensity[i] * refDensity[j]) * gradW;
                        float visc = viscosity > 0.0f ? (viscosity * mass * spiky * hr / (refDensity[i] * refDensity[j])) * Math.min(refViscWeight[i], refViscWeight[j]) : 0.0f;
                        float fx = force * rx + visc * (refVelX[j] - refVelX[i]);
                        float fy = force * ry + visc * (refVelY[j] - refVelY[i]);
                        float fz = force * rz + visc * (refVelZ[j] - refVelZ[i]);

                        refAccelX[i] += fx; refAccelY[i] += fy; refAccelZ[i] += fz;
                        refAccelX[j] -= fx; refAccelY[j] -= fy; refAccelZ[j] -= fz;
                    }
                }
            }

            for (int i = 0; i < n; i++) {
                refVelX[i] += refAccelX[i] * subDt;
                refVelY[i] += refAccelY[i] * subDt;
                refVelZ[i] += refAccelZ[i] * subDt;
                refPosX[i] += refVelX[i] * subDt;
                refPosY[i] += refVelY[i] * subDt;
                refPosZ[i] += refVelZ[i] * subDt;
            }
        }

        for (int i = 0; i < n; i++) {
            int base = i * 4;
            posBuf.put(base, refPosX[i]);
            posBuf.put(base + 1, refPosY[i]);
            posBuf.put(base + 2, refPosZ[i]);
            posBuf.put(base + 3, refDensity[i]);
            velBuf.put(base, refVelX[i]);
            velBuf.put(base + 1, refVelY[i]);
            velBuf.put(base + 2, refVelZ[i]);
            velBuf.put(base + 3, refPressure[i]);
        }
    }

    @Test
    void benchmarkFluidWorkloads() throws Exception {
        int[] counts = {64, 512, 2048};
        SphFluidSpec spec = new SphFluidSpec(0.45, 0.02, 1000.0, 4.0, 0.1, 0.005);
        long seed = 53017L;

        java.io.File logFile = new java.io.File("D:/VFX-Test/VDF_RunRender_Next/.tmp/fluid-neighbor-benchmark.log");
        if (logFile.getParentFile() != null) logFile.getParentFile().mkdirs();

        try (PrintWriter pw = new PrintWriter(new FileWriter(logFile, false))) {
            pw.println("=== Rigorous Apples-to-Apples Fluid Neighbor Search Benchmark (Seed: " + seed + ") ===");
            pw.printf("%-18s | %-10s | %-16s | %-16s | %-10s | %-10s%n", "Workload", "Particles", "All-Pairs (us)", "SpatialHash (us)", "Speedup", "Time Saved");
            pw.println("--------------------------------------------------------------------------------------------------");

            System.out.println("=== Rigorous Apples-to-Apples Fluid Neighbor Search Benchmark (Seed: " + seed + ") ===");
            System.out.printf("%-18s | %-10s | %-16s | %-16s | %-10s | %-10s%n", "Workload", "Particles", "All-Pairs (us)", "SpatialHash (us)", "Speedup", "Time Saved");
            System.out.println("--------------------------------------------------------------------------------------------------");

            for (String workload : new String[]{"Sparse / Spray", "Multi-Cluster", "Dense Cluster"}) {
                for (int count : counts) {
                    FluidComputeLayout layoutRef = new FluidComputeLayout(count);
                    layoutRef.particleCount = count;
                    FluidComputeLayout layoutOpt = new FluidComputeLayout(count);
                    layoutOpt.particleCount = count;

                    Random rng = new Random(seed);
                    for (int i = 0; i < count; i++) {
                        float px, py, pz;
                        if (workload.equals("Sparse / Spray")) {
                            px = (rng.nextFloat() - 0.5f) * 8.0f;
                            py = (rng.nextFloat() - 0.5f) * 8.0f;
                            pz = (rng.nextFloat() - 0.5f) * 8.0f;
                        } else if (workload.equals("Multi-Cluster")) {
                            int cluster = i % 4;
                            float cx = (cluster == 0 || cluster == 1) ? -2.0f : 2.0f;
                            float cz = (cluster == 0 || cluster == 2) ? -2.0f : 2.0f;
                            px = cx + (rng.nextFloat() - 0.5f) * 1.0f;
                            py = (rng.nextFloat() - 0.5f) * 1.0f;
                            pz = cz + (rng.nextFloat() - 0.5f) * 1.0f;
                        } else {
                            px = (rng.nextFloat() - 0.5f) * 2.0f;
                            py = (rng.nextFloat() - 0.5f) * 2.0f;
                            pz = (rng.nextFloat() - 0.5f) * 2.0f;
                        }

                        layoutRef.positionFloatView.put(i * 4, px).put(i * 4 + 1, py).put(i * 4 + 2, pz).put(i * 4 + 3, 1000.0f);
                        layoutRef.velocityFloatView.put(i * 4, 0.0f).put(i * 4 + 1, 0.0f).put(i * 4 + 2, 0.0f).put(i * 4 + 3, 0.0f);

                        layoutOpt.positionFloatView.put(i * 4, px).put(i * 4 + 1, py).put(i * 4 + 2, pz).put(i * 4 + 3, 1000.0f);
                        layoutOpt.velocityFloatView.put(i * 4, 0.0f).put(i * 4 + 1, 0.0f).put(i * 4 + 2, 0.0f).put(i * 4 + 3, 0.0f);
                    }

                    int iters = count == 64 ? 200 : count == 512 ? 80 : 25;

                    // Warm up both
                    for (int w = 0; w < 20; w++) {
                        stepAllPairsLayout(layoutRef, 0.005f, 1, spec);
                        CpuFallbackComputeBackend.INSTANCE.stepFluid(layoutOpt, 0.005f, 1, spec);
                    }

                    // Measure All-Pairs Baseline
                    long startRef = System.nanoTime();
                    for (int it = 0; it < iters; it++) {
                        stepAllPairsLayout(layoutRef, 0.005f, 1, spec);
                    }
                    long elapsedRef = System.nanoTime() - startRef;
                    double usRef = (elapsedRef / (double) iters) / 1000.0;

                    // Measure SpatialHashGrid Optimized
                    long startOpt = System.nanoTime();
                    for (int it = 0; it < iters; it++) {
                        CpuFallbackComputeBackend.INSTANCE.stepFluid(layoutOpt, 0.005f, 1, spec);
                    }
                    long elapsedOpt = System.nanoTime() - startOpt;
                    double usOpt = (elapsedOpt / (double) iters) / 1000.0;

                    double speedup = usRef / usOpt;
                    double pctReduction = ((usRef - usOpt) / usRef) * 100.0;

                    String row = String.format("%-18s | %-10d | %13.2f us | %13.2f us | %9.2fx | %9.2f%%",
                            workload, count, usRef, usOpt, speedup, pctReduction);
                    pw.println(row);
                    System.out.println(row);
                }
            }
        }
    }

    @Test
    void testSteadyStateZeroAllocation() {
        var threadBean = (com.sun.management.ThreadMXBean) java.lang.management.ManagementFactory.getThreadMXBean();
        org.junit.jupiter.api.Assumptions.assumeTrue(threadBean.isThreadAllocatedMemorySupported(),
                "Thread allocation counters are unavailable on this JVM");
        if (!threadBean.isThreadAllocatedMemoryEnabled()) threadBean.setThreadAllocatedMemoryEnabled(true);
        long threadId = Thread.currentThread().threadId();

        int count = 512;
        SphFluidSpec spec = new SphFluidSpec(0.45, 0.02, 1000.0, 4.0, 0.1, 0.005);
        FluidComputeLayout layoutRef = new FluidComputeLayout(count);
        layoutRef.particleCount = count;
        FluidComputeLayout layoutOpt = new FluidComputeLayout(count);
        layoutOpt.particleCount = count;

        // Warmup
        for (int w = 0; w < 50; w++) {
            stepAllPairsLayout(layoutRef, 0.005f, 1, spec);
            CpuFallbackComputeBackend.INSTANCE.stepFluid(layoutOpt, 0.005f, 1, spec);
        }

        // Measure all-pairs
        long beforeRef = threadBean.getThreadAllocatedBytes(threadId);
        for (int i = 0; i < 50; i++) {
            stepAllPairsLayout(layoutRef, 0.005f, 1, spec);
        }
        long afterRef = threadBean.getThreadAllocatedBytes(threadId);
        org.junit.jupiter.api.Assertions.assertEquals(0L, afterRef - beforeRef,
                "stepAllPairsLayout steady-state must allocate 0 bytes; was " + (afterRef - beforeRef));

        // Measure SpatialHash (production CPU fallback)
        long beforeOpt = threadBean.getThreadAllocatedBytes(threadId);
        for (int i = 0; i < 50; i++) {
            CpuFallbackComputeBackend.INSTANCE.stepFluid(layoutOpt, 0.005f, 1, spec);
        }
        long afterOpt = threadBean.getThreadAllocatedBytes(threadId);
        org.junit.jupiter.api.Assertions.assertEquals(0L, afterOpt - beforeOpt,
                "CpuFallbackComputeBackend.stepFluid steady-state must allocate 0 bytes; was " + (afterOpt - beforeOpt));
    }
}
