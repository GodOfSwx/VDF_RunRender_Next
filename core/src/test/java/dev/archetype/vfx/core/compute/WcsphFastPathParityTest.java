package dev.archetype.vfx.core.compute;

import dev.archetype.vfx.core.SphFluidSpec;
import org.junit.jupiter.api.Test;

import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Checks CPU WCSPH results against the original uncached all-pairs reference and hand-derived boundary oracles. */
class WcsphFastPathParityTest {

    @Test
    void denseDropWithClampedDensityAndUnclampedViscosityMatchesAllPairs() {
        SphFluidSpec spec = new SphFluidSpec(0.35, 0.02, 1000.0, 4.0, 0.1, 0.005);
        assertBitwiseParity(512, spec, 0.005f, 3, 0x4F1D_9A21L, 0.30f);
    }

    @Test
    void concurrentLayoutsOnOneBackendRemainIndependentAndBitwiseExact() throws InterruptedException {
        CpuFallbackComputeBackend backend = new CpuFallbackComputeBackend();
        SphFluidSpec spec = new SphFluidSpec(0.35, 0.02, 1000.0, 4.0, 0.1, 0.005);
        FluidComputeLayout actualA = layout(512, 0x17_93A1L, 0.30f);
        FluidComputeLayout actualB = layout(512, 0x8C_5E22L, 0.30f);
        FluidComputeLayout expectedA = copyLayout(actualA);
        FluidComputeLayout expectedB = copyLayout(actualB);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread first = new Thread(() -> runConcurrentFluidStep(backend, actualA, spec, ready, start, failure),
                "fluid-layout-a");
        Thread second = new Thread(() -> runConcurrentFluidStep(backend, actualB, spec, ready, start, failure),
                "fluid-layout-b");
        try {
            first.start();
            second.start();
            ready.await();
            start.countDown();
            first.join();
            second.join();
            if (failure.get() != null) throw new AssertionError("concurrent fluid solve failed", failure.get());

            referenceStep(expectedA, 0.005f, 3, spec);
            referenceStep(expectedB, 0.005f, 3, spec);
            assertLayoutBitsEqual(expectedA, actualA);
            assertLayoutBitsEqual(expectedB, actualB);
        } finally {
            start.countDown();
            first.join();
            second.join();
            backend.close();
        }
    }

    @Test
    void densityFloorProofDoesNotSkipAnActiveViscosityLimiter() {
        SphFluidSpec spec = new SphFluidSpec(2.0, 0.000001d, 0.001, 4.0, 100.0, 0.005);
        assertBitwiseParity(24, spec, 0.005f, 2, 0x11_5A_8E3L, 0.04f);
    }

    @Test
    void spatialHashShortcutRebuildsGridBeforeSurfaceAndViscosityPasses() {
        int count = 257;
        FluidComputeLayout previousInstance = lineLayout(count, 100.0f);
        SphFluidSpec primeSpec = new SphFluidSpec(1.0, 0.02, 0.001, 4.0, 0.0, 0.005);
        CpuFallbackComputeBackend.INSTANCE.stepFluid(previousInstance, 0.005f, 1, primeSpec);

        FluidComputeLayout actual = sparseSpatialLayout(count);
        FluidComputeLayout expected = sparseSpatialLayout(count);
        SphFluidSpec targetSpec = new SphFluidSpec(1.0, 0.000001d, 0.001, 4.0, 100.0, 0.005,
                0.25, SphFluidSpec.Solver.WCSPH, 4, 1e-5, 0.001);

        CpuFallbackComputeBackend.INSTANCE.stepFluid(actual, 0.01f, 2, targetSpec);
        referenceStep(expected, 0.01f, 2, targetSpec);

        assertLayoutBitsEqual(expected, actual);
    }

    @Test
    void densityAboveFloorStillUsesPressureForces() {
        SphFluidSpec spec = new SphFluidSpec(0.35, 0.02, 0.5, 4.0, 0.0, 0.005);
        FluidComputeLayout actual = layout(32, 0xA18_52L, 0.03f);
        FluidComputeLayout expected = layout(32, 0xA18_52L, 0.03f);

        CpuFallbackComputeBackend.INSTANCE.stepFluid(actual, 0.005f, 1, spec);
        referenceStep(expected, 0.005f, 1, spec);

        assertLayoutBitsEqual(expected, actual);
        org.junit.jupiter.api.Assertions.assertTrue(actual.velocityFloatView.get(3) > 0.0f,
                "pressure remains active when the density exceeds the floor");
    }

    @Test
    void coincidentPairMatchesHandDerivedDensityImmediatelyBelowAndAboveBound() {
        float h = 1.0f;
        float mass = 0.01f;
        float poly6 = 315.0f / (64.0f * (float) Math.PI * (float) Math.pow(h, 9));
        float selfDensity = mass * poly6 * (float) Math.pow(h * h, 3);
        float pairContribution = mass * poly6;
        float rawDensity = selfDensity + pairContribution;
        float conservativeBound = Math.nextUp(rawDensity);

        float belowFloor = Math.nextDown(rawDensity);
        assertTwoCoincidentParticles(h, mass, belowFloor * 2.0f, rawDensity);

        float aboveFloor = Math.nextUp(conservativeBound);
        assertTwoCoincidentParticles(h, mass, aboveFloor * 2.0f, aboveFloor);
    }

    @Test
    void viscosityLimiterMatchesHandDerivedTwoParticleResult() {
        float h = 2.0f;
        double massValue = 0.000001d;
        float mass = (float) massValue;
        float restDensity = 0.001f;
        float stiffness = 4.0f;
        float viscosity = 100.0f;
        float dt = 0.005f;
        float separation = 0.5f;
        float initialVelocity = 0.01f;

        FluidComputeLayout actual = twoParticles(separation, initialVelocity, -initialVelocity);
        SphFluidSpec spec = new SphFluidSpec(h, massValue, restDensity, stiffness, viscosity, dt);
        CpuFallbackComputeBackend.INSTANCE.stepFluid(actual, dt, 1, spec);

        float h2 = h * h;
        float poly6 = 315.0f / (64.0f * (float) Math.PI * (float) Math.pow(h, 9));
        float spiky = 45.0f / ((float) Math.PI * (float) Math.pow(h, 6));
        float selfDensity = mass * poly6 * (float) Math.pow(h2, 3);
        float density = restDensity * 0.5f;
        float r = separation;
        float hr = h - r;
        float denominator = density * density;
        float pairWeight = viscosity * mass * spiky * hr / denominator;
        float scaledWeight = pairWeight * dt;
        org.junit.jupiter.api.Assertions.assertTrue(scaledWeight > 0.5f,
                "fixture must activate the WCSPH viscosity limiter");
        float weight = 0.5f / scaledWeight;
        float visc = (viscosity * mass * spiky * hr / denominator) * Math.min(weight, weight);
        float fx = visc * (-initialVelocity - initialVelocity);
        float ay0 = -9.81f;
        float expectedVx0 = initialVelocity + fx * dt;
        float expectedVx1 = -initialVelocity - fx * dt;
        float expectedVy0 = ay0 * dt;
        float expectedY0 = expectedVy0 * dt;

        assertRawEquals(density, actual.positionFloatView.get(3), "clamped density");
        assertRawEquals(Math.max(0.0f, stiffness * (density - restDensity)),
                actual.velocityFloatView.get(3), "pressure");
        assertRawEquals(expectedVx0, actual.velocityFloatView.get(0), "particle 0 x velocity");
        assertRawEquals(expectedVx1, actual.velocityFloatView.get(4), "particle 1 x velocity");
        assertRawEquals(expectedVy0, actual.velocityFloatView.get(1), "particle 0 y velocity");
        assertRawEquals(expectedY0, actual.positionFloatView.get(1), "particle 0 y position");
    }

    @Test
    void supportAndCoincidentDistanceCutoffsRemainStrict() {
        float h = 1.0f;
        float mass = 0.01f;
        float restDensity = 0.001f;
        float viscosity = 100.0f;
        float dt = 0.005f;
        float cutoffDistance = 1e-4f;
        org.junit.jupiter.api.Assertions.assertTrue(cutoffDistance * cutoffDistance < 1e-8f,
                "fixture must land just below the force/viscosity distance cutoff");
        float aboveCutoffDistance = Math.nextUp(cutoffDistance);
        org.junit.jupiter.api.Assertions.assertTrue(aboveCutoffDistance * aboveCutoffDistance > 1e-8f,
                "fixture must land just above the force/viscosity distance cutoff");

        float initialVx = 0.01f;
        FluidComputeLayout atSupport = twoParticles(h, initialVx, -initialVx);
        CpuFallbackComputeBackend.INSTANCE.stepFluid(atSupport, dt, 1,
                new SphFluidSpec(h, mass, restDensity, 4.0f, viscosity, dt));
        float selfDensity = mass * (315.0f / (64.0f * (float) Math.PI * (float) Math.pow(h, 9)))
                * (float) Math.pow(h * h, 3);
        assertRawEquals(selfDensity, atSupport.positionFloatView.get(3), "support-boundary density");
        assertRawEquals(initialVx, atSupport.velocityFloatView.get(0), "support-boundary x velocity");
        assertRawEquals(initialVx * dt, atSupport.positionFloatView.get(0), "support-boundary x position");

        FluidComputeLayout atDistanceCutoff = twoParticles(cutoffDistance, initialVx, -initialVx);
        CpuFallbackComputeBackend.INSTANCE.stepFluid(atDistanceCutoff, dt, 1,
                new SphFluidSpec(2.0f, mass, restDensity, 4.0f, viscosity, dt));
        float wideH = 2.0f;
        float wideH2 = wideH * wideH;
        float widePoly6 = 315.0f / (64.0f * (float) Math.PI * (float) Math.pow(wideH, 9));
        float wideSelf = mass * widePoly6 * (float) Math.pow(wideH2, 3);
        float wideDiff = wideH2 - cutoffDistance * cutoffDistance;
        float expectedDensity = Math.max(restDensity * 0.5f,
                wideSelf + mass * widePoly6 * wideDiff * wideDiff * wideDiff);
        assertRawEquals(expectedDensity, atDistanceCutoff.positionFloatView.get(3), "distance-cutoff density");
        assertRawEquals(initialVx, atDistanceCutoff.velocityFloatView.get(0), "distance-cutoff x velocity");
        assertRawEquals(initialVx * dt, atDistanceCutoff.positionFloatView.get(0), "distance-cutoff x position");

        FluidComputeLayout aboveDistanceCutoff = twoParticles(aboveCutoffDistance, initialVx, -initialVx);
        CpuFallbackComputeBackend.INSTANCE.stepFluid(aboveDistanceCutoff, dt, 1,
                new SphFluidSpec(wideH, mass, restDensity, 4.0f, viscosity, dt));
        org.junit.jupiter.api.Assertions.assertTrue(aboveDistanceCutoff.velocityFloatView.get(0) < initialVx,
                "a pair just above the distance cutoff must receive viscosity damping");
    }

    private static void assertBitwiseParity(int count, SphFluidSpec spec, float dt, int substeps,
                                            long seed, float extent) {
        FluidComputeLayout actual = layout(count, seed, extent);
        FluidComputeLayout expected = layout(count, seed, extent);

        CpuFallbackComputeBackend.INSTANCE.stepFluid(actual, dt, substeps, spec);
        referenceStep(expected, dt, substeps, spec);

        assertLayoutBitsEqual(expected, actual);
    }

    private static FluidComputeLayout layout(int count, long seed, float extent) {
        FluidComputeLayout layout = new FluidComputeLayout(count);
        layout.particleCount = count;
        Random random = new Random(seed);
        for (int i = 0; i < count; i++) {
            int p = i * 4;
            layout.positionFloatView.put(p, (random.nextFloat() * 2.0f - 1.0f) * extent);
            layout.positionFloatView.put(p + 1, (random.nextFloat() * 2.0f - 1.0f) * extent);
            layout.positionFloatView.put(p + 2, (random.nextFloat() * 2.0f - 1.0f) * extent);
            layout.positionFloatView.put(p + 3, 0.0f);
            layout.velocityFloatView.put(p, (random.nextFloat() * 2.0f - 1.0f) * 0.05f);
            layout.velocityFloatView.put(p + 1, (random.nextFloat() * 2.0f - 1.0f) * 0.05f);
            layout.velocityFloatView.put(p + 2, (random.nextFloat() * 2.0f - 1.0f) * 0.05f);
            layout.velocityFloatView.put(p + 3, 0.0f);
        }
        return layout;
    }

    private static FluidComputeLayout copyLayout(FluidComputeLayout source) {
        FluidComputeLayout copy = new FluidComputeLayout(source.particleCount);
        copy.particleCount = source.particleCount;
        int floats = source.particleCount * 4;
        for (int i = 0; i < floats; i++) {
            copy.positionFloatView.put(i, source.positionFloatView.get(i));
            copy.velocityFloatView.put(i, source.velocityFloatView.get(i));
        }
        return copy;
    }

    private static void runConcurrentFluidStep(CpuFallbackComputeBackend backend, FluidComputeLayout layout,
                                               SphFluidSpec spec, CountDownLatch ready, CountDownLatch start,
                                               AtomicReference<Throwable> failure) {
        ready.countDown();
        try {
            start.await();
            backend.stepFluid(layout, 0.005f, 3, spec);
        } catch (Throwable throwable) {
            failure.compareAndSet(null, throwable);
        }
    }

    private static FluidComputeLayout lineLayout(int count, float start) {
        FluidComputeLayout layout = new FluidComputeLayout(count);
        layout.particleCount = count;
        for (int i = 0; i < count; i++) {
            int p = i * 4;
            layout.positionFloatView.put(p, start + i * 2.0f);
            layout.positionFloatView.put(p + 1, start);
            layout.positionFloatView.put(p + 2, start);
            layout.positionFloatView.put(p + 3, 0.0f);
            layout.velocityFloatView.put(p, 0.0f).put(p + 1, 0.0f).put(p + 2, 0.0f).put(p + 3, 0.0f);
        }
        return layout;
    }

    private static FluidComputeLayout sparseSpatialLayout(int count) {
        FluidComputeLayout layout = new FluidComputeLayout(count);
        layout.particleCount = count;
        for (int i = 0; i < count; i++) {
            int p = i * 4;
            float x = i == 0 ? 0.0f : i == 1 ? 0.5f : 10.0f + (i - 2) * 2.0f;
            float y = i < 2 ? 0.0f : 10.0f;
            float z = i < 2 ? 0.0f : 10.0f;
            layout.positionFloatView.put(p, x).put(p + 1, y).put(p + 2, z).put(p + 3, 0.0f);
            float vx = i == 0 ? 0.01f : i == 1 ? -0.01f : 0.0f;
            layout.velocityFloatView.put(p, vx).put(p + 1, 0.0f).put(p + 2, 0.0f).put(p + 3, 0.0f);
        }
        return layout;
    }

    private static void assertTwoCoincidentParticles(float h, float mass, float restDensity, float expectedDensity) {
        float dt = 0.005f;
        SphFluidSpec spec = new SphFluidSpec(h, mass, restDensity, 4.0f, 0.0f, dt);
        FluidComputeLayout actual = twoParticles(0.0f, 0.0f, 0.0f);
        CpuFallbackComputeBackend.INSTANCE.stepFluid(actual, dt, 1, spec);
        float expectedPressure = Math.max(0.0f, 4.0f * (expectedDensity - restDensity));
        float expectedVy = -9.81f * dt;
        assertRawEquals(expectedDensity, actual.positionFloatView.get(3), "coincident-pair density");
        assertRawEquals(expectedPressure, actual.velocityFloatView.get(3), "coincident-pair pressure");
        assertRawEquals(expectedVy, actual.velocityFloatView.get(1), "coincident-pair y velocity");
        assertRawEquals(expectedVy * dt, actual.positionFloatView.get(1), "coincident-pair y position");
    }

    private static FluidComputeLayout twoParticles(float separation, float vx0, float vx1) {
        FluidComputeLayout layout = new FluidComputeLayout(2);
        layout.particleCount = 2;
        layout.positionFloatView.put(0, 0.0f).put(1, 0.0f).put(2, 0.0f).put(3, 0.0f);
        layout.positionFloatView.put(4, separation).put(5, 0.0f).put(6, 0.0f).put(7, 0.0f);
        layout.velocityFloatView.put(0, vx0).put(1, 0.0f).put(2, 0.0f).put(3, 0.0f);
        layout.velocityFloatView.put(4, vx1).put(5, 0.0f).put(6, 0.0f).put(7, 0.0f);
        return layout;
    }

    private static void referenceStep(FluidComputeLayout layout, float dt, int substeps, SphFluidSpec spec) {
        int n = layout.particleCount;
        float[] px = new float[n], py = new float[n], pz = new float[n];
        float[] vx = new float[n], vy = new float[n], vz = new float[n];
        float[] density = new float[n], pressure = new float[n];
        float[] ax = new float[n], ay = new float[n], az = new float[n];
        float[] viscosityWeight = new float[n];
        float[] normX = new float[n], normY = new float[n], normZ = new float[n];
        for (int i = 0; i < n; i++) {
            int p = i * 4;
            px[i] = layout.positionFloatView.get(p);
            py[i] = layout.positionFloatView.get(p + 1);
            pz[i] = layout.positionFloatView.get(p + 2);
            vx[i] = layout.velocityFloatView.get(p);
            vy[i] = layout.velocityFloatView.get(p + 1);
            vz[i] = layout.velocityFloatView.get(p + 2);
        }

        float h = (float) spec.smoothingRadius();
        float h2 = h * h;
        float subDt = dt / (float) substeps;
        float mass = (float) spec.particleMass();
        float restDensity = (float) spec.restDensity();
        float viscosity = (float) spec.viscosity();
        float stiffness = (float) spec.stiffness();
        float surfaceTension = (float) spec.surfaceTension();
        float poly6 = 315.0f / (64.0f * (float) Math.PI * (float) Math.pow(h, 9));
        float spiky = 45.0f / ((float) Math.PI * (float) Math.pow(h, 6));
        float selfDensity = mass * poly6 * (float) Math.pow(h2, 3);
        float cohesionScale = 32.0f / ((float) Math.PI * (float) Math.pow(h, 9));
        float cohesionOffset = cohesionScale * (float) Math.pow(h, 6) / 64.0f;

        for (int step = 0; step < substeps; step++) {
            java.util.Arrays.fill(density, selfDensity);
            for (int i = 0; i < n; i++) {
                for (int j = i + 1; j < n; j++) {
                    float rx = px[i] - px[j];
                    float ry = py[i] - py[j];
                    float rz = pz[i] - pz[j];
                    float r2 = rx * rx + ry * ry + rz * rz;
                    if (r2 < h2) {
                        float diff = h2 - r2;
                        float contribution = mass * poly6 * diff * diff * diff;
                        density[i] += contribution;
                        density[j] += contribution;
                    }
                }
            }
            for (int i = 0; i < n; i++) {
                density[i] = Math.max(restDensity * 0.5f, density[i]);
                pressure[i] = stiffness == 0.0f ? 0.0f
                        : Math.max(0.0f, stiffness * (density[i] - restDensity));
            }

            if (surfaceTension > 0.0f) {
                java.util.Arrays.fill(normX, 0.0f);
                java.util.Arrays.fill(normY, 0.0f);
                java.util.Arrays.fill(normZ, 0.0f);
                for (int i = 0; i < n; i++) {
                    for (int j = i + 1; j < n; j++) {
                        float rx = px[i] - px[j];
                        float ry = py[i] - py[j];
                        float rz = pz[i] - pz[j];
                        float r2 = rx * rx + ry * ry + rz * rz;
                        float q = h2 - r2;
                        if (q <= 0.0f || r2 < 1e-12f) continue;
                        float g = 6.0f * h * mass * poly6 * q * q;
                        float wi = g / density[j], wj = g / density[i];
                        normX[i] += wi * rx; normY[i] += wi * ry; normZ[i] += wi * rz;
                        normX[j] -= wj * rx; normY[j] -= wj * ry; normZ[j] -= wj * rz;
                    }
                }
            }

            if (viscosity > 0.0f) {
                java.util.Arrays.fill(viscosityWeight, 0.0f);
                for (int i = 0; i < n; i++) {
                    for (int j = i + 1; j < n; j++) {
                        float rx = px[i] - px[j];
                        float ry = py[i] - py[j];
                        float rz = pz[i] - pz[j];
                        float r2 = rx * rx + ry * ry + rz * rz;
                        if (r2 < h2 && r2 > 1e-8f) {
                            float r = (float) Math.sqrt(r2);
                            float hr = h - r;
                            float weight = viscosity * mass * spiky * hr / (density[i] * density[j]);
                            viscosityWeight[i] += weight;
                            viscosityWeight[j] += weight;
                        }
                    }
                }
                for (int i = 0; i < n; i++) {
                    float scaledWeight = viscosityWeight[i] * subDt;
                    viscosityWeight[i] = scaledWeight > 0.5f ? 0.5f / scaledWeight : 1.0f;
                }
            }

            java.util.Arrays.fill(ax, 0.0f);
            java.util.Arrays.fill(ay, -9.81f);
            java.util.Arrays.fill(az, 0.0f);
            for (int i = 0; i < n; i++) {
                for (int j = i + 1; j < n; j++) {
                    float rx = px[i] - px[j];
                    float ry = py[i] - py[j];
                    float rz = pz[i] - pz[j];
                    float r2 = rx * rx + ry * ry + rz * rz;
                    if (r2 < h2 && r2 > 1e-8f) {
                        float r = (float) Math.sqrt(r2);
                        float hr = h - r;
                        float gradW = spiky * hr * hr / r;
                        float force = mass * (pressure[i] + pressure[j])
                                / (2.0f * density[i] * density[j]) * gradW;
                        float visc = viscosity > 0.0f
                                ? (viscosity * mass * spiky * hr / (density[i] * density[j]))
                                * Math.min(viscosityWeight[i], viscosityWeight[j]) : 0.0f;
                        float fx = force * rx + visc * (vx[j] - vx[i]);
                        float fy = force * ry + visc * (vy[j] - vy[i]);
                        float fz = force * rz + visc * (vz[j] - vz[i]);
                        if (surfaceTension > 0.0f && r > 1e-6f) {
                            float q = hr;
                            float kernel = cohesionScale * q * q * q * r * r * r;
                            if (r <= h * 0.5f) kernel = 2.0f * kernel - cohesionOffset;
                            float gamma = surfaceTension * 2.0f * restDensity / (density[i] + density[j]);
                            fx -= gamma * (mass * kernel * rx / r + (normX[i] - normX[j]));
                            fy -= gamma * (mass * kernel * ry / r + (normY[i] - normY[j]));
                            fz -= gamma * (mass * kernel * rz / r + (normZ[i] - normZ[j]));
                        }
                        ax[i] += fx;
                        ay[i] += fy;
                        az[i] += fz;
                        ax[j] -= fx;
                        ay[j] -= fy;
                        az[j] -= fz;
                    }
                }
            }
            for (int i = 0; i < n; i++) {
                vx[i] += ax[i] * subDt;
                vy[i] += ay[i] * subDt;
                vz[i] += az[i] * subDt;
                px[i] += vx[i] * subDt;
                py[i] += vy[i] * subDt;
                pz[i] += vz[i] * subDt;
            }
        }

        for (int i = 0; i < n; i++) {
            int p = i * 4;
            layout.positionFloatView.put(p, px[i]);
            layout.positionFloatView.put(p + 1, py[i]);
            layout.positionFloatView.put(p + 2, pz[i]);
            layout.positionFloatView.put(p + 3, density[i]);
            layout.velocityFloatView.put(p, vx[i]);
            layout.velocityFloatView.put(p + 1, vy[i]);
            layout.velocityFloatView.put(p + 2, vz[i]);
            layout.velocityFloatView.put(p + 3, pressure[i]);
        }
    }

    private static void assertLayoutBitsEqual(FluidComputeLayout expected, FluidComputeLayout actual) {
        int floats = expected.particleCount * 4;
        for (int i = 0; i < floats; i++) {
            assertEquals(Float.floatToRawIntBits(expected.positionFloatView.get(i)),
                    Float.floatToRawIntBits(actual.positionFloatView.get(i)), "position/density lane " + i);
            assertEquals(Float.floatToRawIntBits(expected.velocityFloatView.get(i)),
                    Float.floatToRawIntBits(actual.velocityFloatView.get(i)), "velocity/pressure lane " + i);
        }
    }

    private static void assertRawEquals(float expected, float actual, String label) {
        assertEquals(Float.floatToRawIntBits(expected), Float.floatToRawIntBits(actual), label);
    }

}
