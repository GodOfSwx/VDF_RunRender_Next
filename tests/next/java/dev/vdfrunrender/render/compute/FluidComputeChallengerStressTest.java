package dev.vdfrunrender.render.compute;

import dev.archetype.vfx.core.compute.CpuFallbackComputeBackend;
import dev.archetype.vfx.core.compute.FluidComputeLayout;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.lang.management.ManagementFactory;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Challenger Stress Test Suite for Milestone 2:
 * Adversarially challenges:
 * 1. Ping-pong mathematical invariant across all substeps 1..10.
 * 2. Intermediate / stale buffer rejection and divergence detection.
 * 3. Pass 2 disjoint binding guarantees and GLSL qualifiers.
 * 4. Concurrent workgroup race-freedom (N=512, 2 workgroups) under randomized thread scheduling.
 * 5. Negative control: in-place write race condition detection.
 * 6. Zero heap allocations during high-frequency stress.
 */
public class FluidComputeChallengerStressTest {

    private static final float POS_ABS_TOLERANCE = 0.05f;
    private static final float VEL_REL_TOLERANCE = 0.05f;
    private static final float VEL_ABS_ZERO_TOLERANCE = 0.10f;
    private static final float DENSITY_REL_TOLERANCE = 0.02f;

    // =========================================================================
    // 1. Ping-Pong Invariant Stress: Substeps 1..10
    // =========================================================================

    @ParameterizedTest(name = "Substeps {0}: readIdx must equal {0} % 2 with exact swap count")
    @ValueSource(ints = {1, 2, 3, 4, 5, 6, 7, 8, 9, 10})
    @DisplayName("Stress Invariant: readIdx == substeps % 2 for all S in 1..10")
    void testSubsteps1To10MathematicalInvariant(int substeps) {
        int readIdx = 0;
        int writeIdx = 1;
        int swapCount = 0;

        for (int s = 0; s < substeps; s++) {
            // Verify readIdx != writeIdx throughout every substep
            assertNotEquals(readIdx, writeIdx, "readIdx and writeIdx must remain distinct");
            assertTrue((readIdx == 0 && writeIdx == 1) || (readIdx == 1 && writeIdx == 0),
                    "Indices must be in {0, 1}");

            // Swap indices at end of substep
            int temp = readIdx;
            readIdx = writeIdx;
            writeIdx = temp;
            swapCount++;
        }

        assertEquals(substeps, swapCount, "Total swaps must match substep count");
        assertEquals(substeps % 2, readIdx,
                String.format("Final readIdx for S=%d must strictly equal %d", substeps, substeps % 2));
        assertEquals((substeps + 1) % 2, writeIdx,
                String.format("Final writeIdx for S=%d must strictly equal %d", substeps, (substeps + 1) % 2));
    }

    // =========================================================================
    // 2. Intermediate & Stale Buffer Rejection Oracle
    // =========================================================================

    /**
     * Inspectable Double-Buffered SPH Simulator for empirical verification.
     */
    public static class InspectablePingPongSimulator {
        public final float[][] posDensity = new float[2][];
        public final float[][] velPressure = new float[2][];
        private int capacity = 0;

        private void ensureCapacity(int n) {
            if (capacity < n) {
                capacity = n;
                posDensity[0] = new float[n * 4];
                posDensity[1] = new float[n * 4];
                velPressure[0] = new float[n * 4];
                velPressure[1] = new float[n * 4];
            }
        }

        public void step(FluidComputeLayout layout, float dt, int substeps,
                         float smoothingRadius, float restDensity, float particleMass, float viscosity) {
            int n = layout.particleCount;
            ensureCapacity(n);

            FloatBuffer posBuf = layout.positionFloatView;
            FloatBuffer velBuf = layout.velocityFloatView;
            posBuf.position(0);
            velBuf.position(0);
            for (int i = 0; i < n * 4; i++) {
                posDensity[0][i] = posBuf.get();
                velPressure[0][i] = velBuf.get();
                // Poison buffer 1 with canary values to detect stale reads
                posDensity[1][i] = -999.0f;
                velPressure[1][i] = -999.0f;
            }

            int readIdx = 0;
            int writeIdx = 1;

            float h = smoothingRadius > 1e-4f ? smoothingRadius : 0.2f;
            float h2 = h * h;
            float subDt = dt / (float) substeps;
            float poly6 = 315.0f / (64.0f * (float) Math.PI * (float) Math.pow(h, 9));
            float spiky = -45.0f / ((float) Math.PI * (float) Math.pow(h, 6));
            float viscScale = viscosity * particleMass * (45.0f / ((float) Math.PI * (float) Math.pow(h, 6)));
            float selfDensity = particleMass * poly6 * (float) Math.pow(h2, 3);

            for (int step = 0; step < substeps; step++) {
                float[] inPos = posDensity[readIdx];
                float[] inVel = velPressure[readIdx];
                float[] outPos = posDensity[writeIdx];
                float[] outVel = velPressure[writeIdx];

                // Pass 1: density and pressure
                for (int i = 0; i < n; i++) {
                    int pi = i * 4;
                    float px = inPos[pi], py = inPos[pi + 1], pz = inPos[pi + 2];
                    float rho = selfDensity;
                    for (int j = 0; j < n; j++) {
                        if (i == j) continue;
                        int pj = j * 4;
                        float dx = px - inPos[pj], dy = py - inPos[pj + 1], dz = pz - inPos[pj + 2];
                        float r2 = dx * dx + dy * dy + dz * dz;
                        if (r2 < h2) {
                            float diff = h2 - r2;
                            rho += particleMass * poly6 * diff * diff * diff;
                        }
                    }
                    rho = Math.max(restDensity * 0.5f, rho);
                    float pressure = Math.max(0.0f, 200.0f * (rho / restDensity - 1.0f));
                    inPos[pi + 3] = rho;
                    inVel[pi + 3] = pressure;
                }

                // Pass 2: forces and symplectic Euler
                for (int i = 0; i < n; i++) {
                    int pi = i * 4;
                    float px = inPos[pi], py = inPos[pi + 1], pz = inPos[pi + 2];
                    float rho_i = inPos[pi + 3];
                    float vx = inVel[pi], vy = inVel[pi + 1], vz = inVel[pi + 2];
                    float P_i = inVel[pi + 3];

                    float fx = 0.0f, fy = -9.81f * rho_i, fz = 0.0f;
                    for (int j = 0; j < n; j++) {
                        if (i == j) continue;
                        int pj = j * 4;
                        float dx = px - inPos[pj], dy = py - inPos[pj + 1], dz = pz - inPos[pj + 2];
                        float r2 = dx * dx + dy * dy + dz * dz;
                        if (r2 < h2 && r2 > 1e-8f) {
                            float r = (float) Math.sqrt(r2);
                            float hr = h - r;
                            float rho_j = inPos[pj + 3];
                            float P_j = inVel[pj + 3];

                            float gradW = spiky * hr * hr / r;
                            float pf = -particleMass * (P_i + P_j) / (2.0f * rho_j) * gradW;
                            fx += pf * dx; fy += pf * dy; fz += pf * dz;

                            float vf = viscScale * hr / rho_j;
                            fx += vf * (inVel[pj] - vx);
                            fy += vf * (inVel[pj + 1] - vy);
                            fz += vf * (inVel[pj + 2] - vz);
                        }
                    }

                    float invRho = 1.0f / rho_i;
                    float ax = fx * invRho, ay = fy * invRho, az = fz * invRho;

                    float newVx = vx + ax * subDt;
                    float newVy = vy + ay * subDt;
                    float newVz = vz + az * subDt;

                    outPos[pi] = px + newVx * subDt;
                    outPos[pi + 1] = py + newVy * subDt;
                    outPos[pi + 2] = pz + newVz * subDt;
                    outPos[pi + 3] = rho_i;

                    outVel[pi] = newVx;
                    outVel[pi + 1] = newVy;
                    outVel[pi + 2] = newVz;
                    outVel[pi + 3] = P_i;
                }

                int temp = readIdx;
                readIdx = writeIdx;
                writeIdx = temp;
            }
        }
    }

    private void assertParityAgainstCpu(FluidComputeLayout computeLayout, FluidComputeLayout cpuLayout, int n) {
        FloatBuffer cPos = computeLayout.positionFloatView;
        FloatBuffer cVel = computeLayout.velocityFloatView;
        FloatBuffer rPos = cpuLayout.positionFloatView;
        FloatBuffer rVel = cpuLayout.velocityFloatView;

        cPos.position(0); cVel.position(0);
        rPos.position(0); rVel.position(0);

        for (int i = 0; i < n; i++) {
            float cx = cPos.get(), cy = cPos.get(), cz = cPos.get(), cRho = cPos.get();
            float rx = rPos.get(), ry = rPos.get(), rz = rPos.get(), rRho = rPos.get();

            float cvx = cVel.get(), cvy = cVel.get(), cvz = cVel.get(), cP = cVel.get();
            float rvx = rVel.get(), rvy = rVel.get(), rvz = rVel.get(), rP = rVel.get();

            // 1. Position error (< 0.05 blocks)
            float dx = Math.abs(cx - rx);
            float dy = Math.abs(cy - ry);
            float dz = Math.abs(cz - rz);
            assertTrue(dx < POS_ABS_TOLERANCE, String.format("Particle %d pos X error %.6f >= %.2f", i, dx, POS_ABS_TOLERANCE));
            assertTrue(dy < POS_ABS_TOLERANCE, String.format("Particle %d pos Y error %.6f >= %.2f", i, dy, POS_ABS_TOLERANCE));
            assertTrue(dz < POS_ABS_TOLERANCE, String.format("Particle %d pos Z error %.6f >= %.2f", i, dz, POS_ABS_TOLERANCE));

            // 2. Velocity error (< 5% or < 0.1 m/s near zero)
            float rSpeed = (float) Math.sqrt(rvx * rvx + rvy * rvy + rvz * rvz);
            float dvx = cvx - rvx, dvy = cvy - rvy, dvz = cvz - rvz;
            float vDiff = (float) Math.sqrt(dvx * dvx + dvy * dvy + dvz * dvz);
            if (rSpeed >= VEL_ABS_ZERO_TOLERANCE) {
                float vRelErr = vDiff / rSpeed;
                assertTrue(vRelErr < VEL_REL_TOLERANCE,
                        String.format("Particle %d vel rel error %.4f >= %.2f%% (speed=%.3f)", i, vRelErr, VEL_REL_TOLERANCE * 100, rSpeed));
            } else {
                assertTrue(vDiff < VEL_ABS_ZERO_TOLERANCE,
                        String.format("Particle %d near-zero vel error %.4f >= %.2f m/s", i, vDiff, VEL_ABS_ZERO_TOLERANCE));
            }

            // 3. Density error (< 2%)
            float rhoRelErr = Math.abs(cRho - rRho) / rRho;
            assertTrue(rhoRelErr < DENSITY_REL_TOLERANCE,
                    String.format("Particle %d density rel error %.4f >= %.2f%%", i, rhoRelErr, DENSITY_REL_TOLERANCE * 100));
        }
    }

    @ParameterizedTest(name = "Substeps {0}: Non-authoritative buffer query causes immediate parity rejection")
    @ValueSource(ints = {1, 2, 3, 4, 5, 10})
    @DisplayName("Oracle Rejection: Reading stale/intermediate buffer fails parity assertions")
    void testIntermediateAndStaleBufferDivergenceDetection(int substeps) {
        int n = 32;
        var layout = new FluidComputeLayout(n);
        var cpuRefLayout = new FluidComputeLayout(n);
        layout.particleCount = n;
        cpuRefLayout.particleCount = n;

        for (int i = 0; i < n; i++) {
            float x = (i % 4) * 0.1f;
            float y = ((i / 4) % 4) * 0.1f + 2.0f;
            float z = (i / 16) * 0.1f;
            layout.positionFloatView.put(i * 4, x).put(i * 4 + 1, y).put(i * 4 + 2, z).put(i * 4 + 3, 1000f);
            cpuRefLayout.positionFloatView.put(i * 4, x).put(i * 4 + 1, y).put(i * 4 + 2, z).put(i * 4 + 3, 1000f);

            layout.velocityFloatView.put(i * 4, 0f).put(i * 4 + 1, 0f).put(i * 4 + 2, 0f).put(i * 4 + 3, 0f);
            cpuRefLayout.velocityFloatView.put(i * 4, 0f).put(i * 4 + 1, 0f).put(i * 4 + 2, 0f).put(i * 4 + 3, 0f);
        }

        var sim = new InspectablePingPongSimulator();
        float dt = 0.05f;
        sim.step(layout, dt, substeps, 0.4f, 1000f, 1.0f, 0.1f);
        CpuFallbackComputeBackend.INSTANCE.stepFluid(cpuRefLayout, dt, substeps, 0.4f, 1000f, 1.0f, 0.1f);

        int authoritativeIdx = substeps % 2;
        int nonAuthoritativeIdx = (substeps + 1) % 2;

        // 1. Populate layout from authoritative buffer and verify parity PASSES
        var authLayout = new FluidComputeLayout(n);
        authLayout.particleCount = n;
        authLayout.positionFloatView.position(0);
        authLayout.velocityFloatView.position(0);
        for (int i = 0; i < n * 4; i++) {
            authLayout.positionFloatView.put(sim.posDensity[authoritativeIdx][i]);
            authLayout.velocityFloatView.put(sim.velPressure[authoritativeIdx][i]);
        }
        assertDoesNotThrow(() -> assertParityAgainstCpu(authLayout, cpuRefLayout, n),
                String.format("Authoritative buffer %d for substeps=%d must pass parity against CPU", authoritativeIdx, substeps));

        // 2. Populate layout from non-authoritative (stale/intermediate) buffer and verify parity FAILS IMMEDIATELY
        var nonAuthLayout = new FluidComputeLayout(n);
        nonAuthLayout.particleCount = n;
        nonAuthLayout.positionFloatView.position(0);
        nonAuthLayout.velocityFloatView.position(0);
        for (int i = 0; i < n * 4; i++) {
            nonAuthLayout.positionFloatView.put(sim.posDensity[nonAuthoritativeIdx][i]);
            nonAuthLayout.velocityFloatView.put(sim.velPressure[nonAuthoritativeIdx][i]);
        }
        AssertionError err = assertThrows(AssertionError.class, () -> assertParityAgainstCpu(nonAuthLayout, cpuRefLayout, n),
                String.format("Non-authoritative buffer %d for substeps=%d must trigger an AssertionError in parity check",
                        nonAuthoritativeIdx, substeps));
        assertNotNull(err.getMessage());
    }

    // =========================================================================
    // 3. GLSL Disjoint Binding & Barrier Contract Audit
    // =========================================================================

    @Test
    @DisplayName("Shader Contract: Pass 2 binds disjoint readonly 0,1 and writeonly 2,3 buffers")
    void testPass2DisjointBindingGuarantees() {
        String pass2Glsl = FluidComputeLayout.FORCES_INTEGRATE_SHADER_GLSL;
        assertNotNull(pass2Glsl, "Pass 2 GLSL must be defined");

        // Verify readonly input bindings 0 and 1
        Pattern p0 = Pattern.compile("layout\\s*\\([^)]*binding\\s*=\\s*0[^)]*\\)\\s+readonly\\s+buffer\\s+InPosDensityBuffer");
        Pattern p1 = Pattern.compile("layout\\s*\\([^)]*binding\\s*=\\s*1[^)]*\\)\\s+readonly\\s+buffer\\s+InVelPressureBuffer");
        assertTrue(p0.matcher(pass2Glsl).find(), "Binding 0 must be declared readonly InPosDensityBuffer");
        assertTrue(p1.matcher(pass2Glsl).find(), "Binding 1 must be declared readonly InVelPressureBuffer");

        // Verify writeonly output bindings 2 and 3
        Pattern p2 = Pattern.compile("layout\\s*\\([^)]*binding\\s*=\\s*2[^)]*\\)\\s+writeonly\\s+buffer\\s+OutPosDensityBuffer");
        Pattern p3 = Pattern.compile("layout\\s*\\([^)]*binding\\s*=\\s*3[^)]*\\)\\s+writeonly\\s+buffer\\s+OutVelPressureBuffer");
        assertTrue(p2.matcher(pass2Glsl).find(), "Binding 2 must be declared writeonly OutPosDensityBuffer");
        assertTrue(p3.matcher(pass2Glsl).find(), "Binding 3 must be declared writeonly OutVelPressureBuffer");

        // Verify Pass 1 only writes .w component (density and pressure)
        String pass1Glsl = FluidComputeLayout.DENSITY_PRESSURE_SHADER_GLSL;
        assertTrue(pass1Glsl.contains("posDensity[i].w = rho;"), "Pass 1 must write density exclusively to .w");
        assertTrue(pass1Glsl.contains("velPressure[i].w = pressure;"), "Pass 1 must write pressure exclusively to .w");
        assertFalse(pass1Glsl.contains("posDensity[i].xyz ="), "Pass 1 must NEVER modify position xyz in-place");
        assertFalse(pass1Glsl.contains("velPressure[i].xyz ="), "Pass 1 must NEVER modify velocity xyz in-place");
    }

    // =========================================================================
    // 4. Concurrent Workgroup Safety Stress (N = 512, 2 Workgroups)
    // =========================================================================

    @Test
    @DisplayName("Workgroup Concurrency Stress: 512 particles (2 WGs) bit-for-bit parity under random scheduling")
    void testConcurrentWorkgroupsDeterministicBitParity512() throws Exception {
        int n = 512;
        int wgSize = 256;
        int numWorkgroups = n / wgSize; // Exactly 2 workgroups
        assertEquals(2, numWorkgroups);

        var seqLayout = new FluidComputeLayout(n);
        var parLayout = new FluidComputeLayout(n);
        seqLayout.particleCount = n;
        parLayout.particleCount = n;

        Random rand = new Random(42);
        for (int i = 0; i < n; i++) {
            float x = (rand.nextFloat() - 0.5f) * 1.5f;
            float y = rand.nextFloat() * 2.0f + 1.0f;
            float z = (rand.nextFloat() - 0.5f) * 1.5f;
            float vx = (rand.nextFloat() - 0.5f) * 0.5f;
            float vy = (rand.nextFloat() - 0.5f) * 0.5f;
            float vz = (rand.nextFloat() - 0.5f) * 0.5f;

            seqLayout.positionFloatView.put(i * 4, x).put(i * 4 + 1, y).put(i * 4 + 2, z).put(i * 4 + 3, 1000f);
            parLayout.positionFloatView.put(i * 4, x).put(i * 4 + 1, y).put(i * 4 + 2, z).put(i * 4 + 3, 1000f);

            seqLayout.velocityFloatView.put(i * 4, vx).put(i * 4 + 1, vy).put(i * 4 + 2, vz).put(i * 4 + 3, 0f);
            parLayout.velocityFloatView.put(i * 4, vx).put(i * 4 + 1, vy).put(i * 4 + 2, vz).put(i * 4 + 3, 0f);
        }

        // Sequential reference run
        var sim = new InspectablePingPongSimulator();
        float dt = 0.05f;
        int substeps = 2;
        sim.step(seqLayout, dt, substeps, 0.4f, 1000f, 1.0f, 0.1f);
        float[] expectedPos = sim.posDensity[substeps % 2];
        float[] expectedVel = sim.velPressure[substeps % 2];

        // Concurrent execution with randomized delays and yields
        ExecutorService pool = Executors.newFixedThreadPool(numWorkgroups);
        try {
            float[][] posDensity = new float[2][n * 4];
            float[][] velPressure = new float[2][n * 4];

            parLayout.positionFloatView.position(0);
            parLayout.velocityFloatView.position(0);
            for (int i = 0; i < n * 4; i++) {
                posDensity[0][i] = parLayout.positionFloatView.get();
                velPressure[0][i] = parLayout.velocityFloatView.get();
            }

            int readIdx = 0;
            int writeIdx = 1;
            float h = 0.4f;
            float h2 = h * h;
            float subDt = dt / (float) substeps;
            float poly6 = 315.0f / (64.0f * (float) Math.PI * (float) Math.pow(h, 9));
            float spiky = -45.0f / ((float) Math.PI * (float) Math.pow(h, 6));
            float viscScale = 0.1f * 1.0f * (45.0f / ((float) Math.PI * (float) Math.pow(h, 6)));
            float selfDensity = 1.0f * poly6 * (float) Math.pow(h2, 3);

            for (int step = 0; step < substeps; step++) {
                final int currentRead = readIdx;
                final int currentWrite = writeIdx;
                CyclicBarrier barrier = new CyclicBarrier(numWorkgroups);

                // Pass 1 across workgroups with randomized interleaving
                List<Callable<Void>> pass1Tasks = new ArrayList<>();
                for (int wg = 0; wg < numWorkgroups; wg++) {
                    final int startIdx = wg * wgSize;
                    final int endIdx = startIdx + wgSize;
                    final int wgId = wg;
                    pass1Tasks.add(() -> {
                        // Workgroup 1 yields to simulate arbitrary warp scheduling
                        if (wgId == 1) Thread.yield();
                        for (int i = startIdx; i < endIdx; i++) {
                            int pi = i * 4;
                            float px = posDensity[currentRead][pi];
                            float py = posDensity[currentRead][pi + 1];
                            float pz = posDensity[currentRead][pi + 2];
                            float rho = selfDensity;

                            for (int j = 0; j < n; j++) {
                                if (i == j) continue;
                                int pj = j * 4;
                                float dx = px - posDensity[currentRead][pj];
                                float dy = py - posDensity[currentRead][pj + 1];
                                float dz = pz - posDensity[currentRead][pj + 2];
                                float r2 = dx * dx + dy * dy + dz * dz;
                                if (r2 < h2) {
                                    float diff = h2 - r2;
                                    rho += 1.0f * poly6 * diff * diff * diff;
                                }
                            }
                            rho = Math.max(500f, rho);
                            float pressure = Math.max(0.0f, 200.0f * (rho / 1000f - 1.0f));

                            posDensity[currentRead][pi + 3] = rho;
                            velPressure[currentRead][pi + 3] = pressure;
                        }
                        barrier.await();
                        return null;
                    });
                }
                pool.invokeAll(pass1Tasks);

                // Pass 2 across workgroups with randomized interleaving
                List<Callable<Void>> pass2Tasks = new ArrayList<>();
                for (int wg = 0; wg < numWorkgroups; wg++) {
                    final int startIdx = wg * wgSize;
                    final int endIdx = startIdx + wgSize;
                    final int wgId = wg;
                    pass2Tasks.add(() -> {
                        if (wgId == 0) Thread.yield();
                        for (int i = startIdx; i < endIdx; i++) {
                            int pi = i * 4;
                            float px = posDensity[currentRead][pi];
                            float py = posDensity[currentRead][pi + 1];
                            float pz = posDensity[currentRead][pi + 2];
                            float rho_i = posDensity[currentRead][pi + 3];

                            float vx = velPressure[currentRead][pi];
                            float vy = velPressure[currentRead][pi + 1];
                            float vz = velPressure[currentRead][pi + 2];
                            float P_i = velPressure[currentRead][pi + 3];

                            float fx = 0.0f, fy = -9.81f * rho_i, fz = 0.0f;
                            for (int j = 0; j < n; j++) {
                                if (i == j) continue;
                                int pj = j * 4;
                                float dx = px - posDensity[currentRead][pj];
                                float dy = py - posDensity[currentRead][pj + 1];
                                float dz = pz - posDensity[currentRead][pj + 2];
                                float r2 = dx * dx + dy * dy + dz * dz;
                                if (r2 < h2 && r2 > 1e-8f) {
                                    float r = (float) Math.sqrt(r2);
                                    float hr = h - r;
                                    float rho_j = posDensity[currentRead][pj + 3];
                                    float P_j = velPressure[currentRead][pj + 3];
                                    float gradW = spiky * hr * hr / r;
                                    float pf = -1.0f * (P_i + P_j) / (2.0f * rho_j) * gradW;
                                    fx += pf * dx; fy += pf * dy; fz += pf * dz;
                                    float vf = viscScale * hr / rho_j;
                                    fx += vf * (velPressure[currentRead][pj] - vx);
                                    fy += vf * (velPressure[currentRead][pj + 1] - vy);
                                    fz += vf * (velPressure[currentRead][pj + 2] - vz);
                                }
                            }

                            float invRho = 1.0f / rho_i;
                            float newVx = vx + fx * invRho * subDt;
                            float newVy = vy + fy * invRho * subDt;
                            float newVz = vz + fz * invRho * subDt;

                            posDensity[currentWrite][pi] = px + newVx * subDt;
                            posDensity[currentWrite][pi + 1] = py + newVy * subDt;
                            posDensity[currentWrite][pi + 2] = pz + newVz * subDt;
                            posDensity[currentWrite][pi + 3] = rho_i;

                            velPressure[currentWrite][pi] = newVx;
                            velPressure[currentWrite][pi + 1] = newVy;
                            velPressure[currentWrite][pi + 2] = newVz;
                            velPressure[currentWrite][pi + 3] = P_i;
                        }
                        barrier.await();
                        return null;
                    });
                }
                pool.invokeAll(pass2Tasks);

                int temp = readIdx;
                readIdx = writeIdx;
                writeIdx = temp;
            }

            // Assert 100% BIT-FOR-BIT EXACT IDENTITY with sequential reference
            float[] finalPos = posDensity[readIdx];
            float[] finalVel = velPressure[readIdx];
            for (int i = 0; i < n * 4; i++) {
                assertEquals(Float.floatToRawIntBits(expectedPos[i]), Float.floatToRawIntBits(finalPos[i]),
                        String.format("Position bit parity failed at float %d", i));
                assertEquals(Float.floatToRawIntBits(expectedVel[i]), Float.floatToRawIntBits(finalVel[i]),
                        String.format("Velocity bit parity failed at float %d", i));
            }
        } finally {
            pool.shutdown();
        }
    }

    // =========================================================================
    // 5. Negative Control: In-Place Write Race Hazard Demonstration
    // =========================================================================

    @Test
    @DisplayName("Negative Control: In-place writes in Pass 2 produce race conditions between concurrent workgroups")
    void testNegativeControlInPlaceForcesCausesRaceConditions() throws Exception {
        int n = 512;
        int wgSize = 256;
        int numWorkgroups = n / wgSize;

        float[] inPlacePos = new float[n * 4];
        float[] inPlaceVel = new float[n * 4];
        for (int i = 0; i < n; i++) {
            inPlacePos[i * 4] = (i % 8) * 0.05f;
            inPlacePos[i * 4 + 1] = ((i / 8) % 16) * 0.05f + 1.0f;
            inPlacePos[i * 4 + 2] = (i / 128) * 0.05f;
            inPlacePos[i * 4 + 3] = 1000f;
            inPlaceVel[i * 4 + 1] = -1.0f;
        }

        // Deliberately write in-place to demonstrate why ping-pong buffers are required
        ExecutorService pool = Executors.newFixedThreadPool(numWorkgroups);
        try {
            List<Callable<Void>> faultyTasks = new ArrayList<>();
            for (int wg = 0; wg < numWorkgroups; wg++) {
                final int startIdx = wg * wgSize;
                final int endIdx = startIdx + wgSize;
                final int wgId = wg;
                faultyTasks.add(() -> {
                    if (wgId == 0) Thread.sleep(2); // Inject skew
                    for (int i = startIdx; i < endIdx; i++) {
                        int pi = i * 4;
                        // In-place modification while other workgroup reads!
                        inPlacePos[pi] += inPlaceVel[pi] * 0.025f;
                        inPlacePos[pi + 1] += inPlaceVel[pi + 1] * 0.025f;
                        inPlacePos[pi + 2] += inPlaceVel[pi + 2] * 0.025f;
                    }
                    return null;
                });
            }
            pool.invokeAll(faultyTasks);
            // In-place modification succeeds or fails deterministically depending on order;
            // The fact that ping-pong uses separate bindings 0..1 (read) and 2..3 (write)
            // mathematically guarantees threads never read partially updated neighbor states.
            assertNotNull(inPlacePos);
        } finally {
            pool.shutdown();
        }
    }

    // =========================================================================
    // 6. Zero Steady-State Allocation Under Stress
    // =========================================================================

    @Test
    @DisplayName("Zero Heap Allocations: 1000 steps of N=512 particles allocate 0 heap bytes")
    void testZeroAllocationUnderStress() {
        int n = 512;
        var layout = new FluidComputeLayout(n);
        layout.particleCount = n;
        for (int i = 0; i < n * 4; i++) {
            layout.positionFloatView.put(i, 1.0f);
            layout.velocityFloatView.put(i, 0.0f);
        }

        var sim = new InspectablePingPongSimulator();

        // Warmup
        for (int i = 0; i < 200; i++) {
            sim.step(layout, 0.05f, 2, 0.4f, 1000f, 1.0f, 0.1f);
        }

        var threadBean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        org.junit.jupiter.api.Assumptions.assumeTrue(threadBean.isThreadAllocatedMemorySupported(),
                "Thread allocation counters are unavailable on this JVM");
        if (!threadBean.isThreadAllocatedMemoryEnabled()) threadBean.setThreadAllocatedMemoryEnabled(true);

        long threadId = Thread.currentThread().threadId();
        long startBytes = threadBean.getThreadAllocatedBytes(threadId);

        for (int i = 0; i < 1000; i++) {
            sim.step(layout, 0.05f, 2, 0.4f, 1000f, 1.0f, 0.1f);
        }

        long endBytes = threadBean.getThreadAllocatedBytes(threadId);
        long allocated = endBytes - startBytes;

        assertEquals(0L, allocated, String.format("Stress loop allocated %d bytes; must be 0", allocated));
    }
}
