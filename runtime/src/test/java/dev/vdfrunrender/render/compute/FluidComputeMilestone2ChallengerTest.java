package dev.vdfrunrender.render.compute;

import dev.archetype.vfx.core.compute.ComputeRegistry;
import dev.archetype.vfx.core.compute.CpuFallbackComputeBackend;
import dev.archetype.vfx.core.compute.FluidComputeLayout;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Adversarial Challenge Suite for Milestone 2:
 * Deterministic GPU Buffer Ping-Ponging & Compute Kernels.
 * <p>
 * Evaluates:
 * 1. Numerical Parity under complex fluid dynamics (collapsing column, opposing shear streams, chaotic splash)
 *    across 1, 2, and 3 substeps (pos error < 0.05, vel error < 5%, density error < 2%).
 * 2. Edge & Boundary Cases: Coincident particles (r = 0, no division by zero or NaN/Inf), microscopic proximity (r -> 0).
 * 3. Buffer Invariant: Stale buffer divergence proofs (reading wrong buffer produces stale/invalid state).
 * 4. Gl43ComputeBackend Robustness: Buffer deletion, dynamic capacity limits, null/corrupt buffers, and close idempotency.
 */
public class FluidComputeMilestone2ChallengerTest {

    private static final float POS_ABS_TOL = 0.05f;       // max position error < 0.05 blocks
    private static final float VEL_REL_TOL = 0.05f;       // max velocity relative error < 5%
    private static final float VEL_ABS_ZERO_TOL = 0.10f;  // max velocity absolute error < 0.1 m/s near zero
    private static final float DENSITY_REL_TOL = 0.02f;   // max density relative error < 2%

    @BeforeEach
    @AfterEach
    void resetState() {
        ComputeRegistry.resetToCpu();
    }

    private void assertParity(FluidComputeLayout testLayout, FluidComputeLayout refLayout, int count, String scenario) {
        FloatBuffer tPos = testLayout.positionFloatView;
        FloatBuffer tVel = testLayout.velocityFloatView;
        FloatBuffer rPos = refLayout.positionFloatView;
        FloatBuffer rVel = refLayout.velocityFloatView;

        tPos.position(0); tVel.position(0);
        rPos.position(0); rVel.position(0);

        for (int i = 0; i < count; i++) {
            float tx = tPos.get(), ty = tPos.get(), tz = tPos.get(), tRho = tPos.get();
            float rx = rPos.get(), ry = rPos.get(), rz = rPos.get(), rRho = rPos.get();

            float tvx = tVel.get(), tvy = tVel.get(), tvz = tVel.get(), tP = tVel.get();
            float rvx = rVel.get(), rvy = rVel.get(), rvz = rVel.get(), rP = rVel.get();

            // Check non-NaN / non-Inf
            assertFalse(Float.isNaN(tx) || Float.isInfinite(tx), scenario + " Particle " + i + " posX is NaN/Inf");
            assertFalse(Float.isNaN(ty) || Float.isInfinite(ty), scenario + " Particle " + i + " posY is NaN/Inf");
            assertFalse(Float.isNaN(tz) || Float.isInfinite(tz), scenario + " Particle " + i + " posZ is NaN/Inf");
            assertFalse(Float.isNaN(tRho) || Float.isInfinite(tRho), scenario + " Particle " + i + " density is NaN/Inf");

            assertFalse(Float.isNaN(tvx) || Float.isInfinite(tvx), scenario + " Particle " + i + " velX is NaN/Inf");
            assertFalse(Float.isNaN(tvy) || Float.isInfinite(tvy), scenario + " Particle " + i + " velY is NaN/Inf");
            assertFalse(Float.isNaN(tvz) || Float.isInfinite(tvz), scenario + " Particle " + i + " velZ is NaN/Inf");
            assertFalse(Float.isNaN(tP) || Float.isInfinite(tP), scenario + " Particle " + i + " pressure is NaN/Inf");

            // 1. Position error (< 0.05 blocks)
            float dx = Math.abs(tx - rx);
            float dy = Math.abs(ty - ry);
            float dz = Math.abs(tz - rz);
            assertTrue(dx < POS_ABS_TOL, String.format("[%s] Particle %d pos X error %.6f >= %.2f", scenario, i, dx, POS_ABS_TOL));
            assertTrue(dy < POS_ABS_TOL, String.format("[%s] Particle %d pos Y error %.6f >= %.2f", scenario, i, dy, POS_ABS_TOL));
            assertTrue(dz < POS_ABS_TOL, String.format("[%s] Particle %d pos Z error %.6f >= %.2f", scenario, i, dz, POS_ABS_TOL));

            // 2. Velocity relative / absolute error (< 5% or < 0.1 m/s near zero)
            float rSpeed = (float) Math.sqrt(rvx * rvx + rvy * rvy + rvz * rvz);
            float dvx = tvx - rvx, dvy = tvy - rvy, dvz = tvz - rvz;
            float vDiff = (float) Math.sqrt(dvx * dvx + dvy * dvy + dvz * dvz);
            if (rSpeed >= VEL_ABS_ZERO_TOL) {
                float vRelErr = vDiff / rSpeed;
                assertTrue(vRelErr < VEL_REL_TOL,
                        String.format("[%s] Particle %d vel rel error %.4f >= %.2f%% (speed=%.3f)", scenario, i, vRelErr, VEL_REL_TOL * 100, rSpeed));
            } else {
                assertTrue(vDiff < VEL_ABS_ZERO_TOL,
                        String.format("[%s] Particle %d near-zero vel error %.4f >= %.2f m/s", scenario, i, vDiff, VEL_ABS_ZERO_TOL));
            }

            // 3. Density relative error (< 2%)
            float rhoRelErr = Math.abs(tRho - rRho) / rRho;
            assertTrue(rhoRelErr < DENSITY_REL_TOL,
                    String.format("[%s] Particle %d density rel error %.4f >= %.2f%%", scenario, i, rhoRelErr, DENSITY_REL_TOL * 100));
        }
    }

    // =========================================================================
    // Challenge 1: Complex Fluid Dynamics Parity Across 1, 2, and 3 Substeps
    // =========================================================================

    @ParameterizedTest(name = "Collapsing Column with {0} substeps")
    @ValueSource(ints = {1, 2, 3})
    @DisplayName("Challenge 1.1: Collapsing tall fluid column parity under gravity & pressure surge")
    void testCollapsingColumnParity(int substeps) {
        int n = 80;
        var simLayout = new FluidComputeLayout(n);
        var cpuLayout = new FluidComputeLayout(n);
        simLayout.particleCount = n;
        cpuLayout.particleCount = n;

        // Tall dense column: 4x4 base x 5 height
        int idx = 0;
        for (int y = 0; y < 5; y++) {
            for (int z = 0; z < 4; z++) {
                for (int x = 0; x < 4; x++) {
                    float px = x * 0.05f;
                    float py = 3.0f + y * 0.05f;
                    float pz = z * 0.05f;

                    simLayout.positionFloatView.put(idx * 4, px).put(idx * 4 + 1, py).put(idx * 4 + 2, pz).put(idx * 4 + 3, 1000f);
                    cpuLayout.positionFloatView.put(idx * 4, px).put(idx * 4 + 1, py).put(idx * 4 + 2, pz).put(idx * 4 + 3, 1000f);

                    simLayout.velocityFloatView.put(idx * 4, 0f).put(idx * 4 + 1, 0f).put(idx * 4 + 2, 0f).put(idx * 4 + 3, 0f);
                    cpuLayout.velocityFloatView.put(idx * 4, 0f).put(idx * 4 + 1, 0f).put(idx * 4 + 2, 0f).put(idx * 4 + 3, 0f);
                    idx++;
                }
            }
        }

        var simulator = new FluidComputePingPongTest.PingPongFluidSimulator();
        float dt = 0.05f;
        float h = 0.25f;
        float restDensity = 1000f;
        float mass = 0.8f;
        float viscosity = 0.15f;

        simulator.stepFluid(simLayout, dt, substeps, h, restDensity, mass, viscosity);
        CpuFallbackComputeBackend.INSTANCE.stepFluid(cpuLayout, dt, substeps, h, restDensity, mass, viscosity);

        assertParity(simLayout, cpuLayout, n, "CollapsingColumn_S" + substeps);
    }

    @ParameterizedTest(name = "Opposing Viscous Shear Streams with {0} substeps")
    @ValueSource(ints = {1, 2, 3})
    @DisplayName("Challenge 1.2: Opposing high-speed viscous shear streams (+5.0 vs -5.0 m/s)")
    void testOpposingViscousShearStreamsParity(int substeps) {
        int n = 64;
        var simLayout = new FluidComputeLayout(n);
        var cpuLayout = new FluidComputeLayout(n);
        simLayout.particleCount = n;
        cpuLayout.particleCount = n;

        // Two horizontal streams colliding with shear
        for (int i = 0; i < n; i++) {
            float x = (i % 8) * 0.04f;
            float y = ((i / 8) % 4) * 0.04f + 2.0f;
            float z = (i / 32) * 0.04f;

            simLayout.positionFloatView.put(i * 4, x).put(i * 4 + 1, y).put(i * 4 + 2, z).put(i * 4 + 3, 1000f);
            cpuLayout.positionFloatView.put(i * 4, x).put(i * 4 + 1, y).put(i * 4 + 2, z).put(i * 4 + 3, 1000f);

            // Upper half moves +4.0 m/s X, lower half moves -4.0 m/s X
            float vx = (y > 2.06f) ? 4.0f : -4.0f;
            simLayout.velocityFloatView.put(i * 4, vx).put(i * 4 + 1, 0f).put(i * 4 + 2, 0f).put(i * 4 + 3, 0f);
            cpuLayout.velocityFloatView.put(i * 4, vx).put(i * 4 + 1, 0f).put(i * 4 + 2, 0f).put(i * 4 + 3, 0f);
        }

        var simulator = new FluidComputePingPongTest.PingPongFluidSimulator();
        float dt = 0.05f;
        float h = 0.3f;
        float restDensity = 1000f;
        float mass = 1.0f;
        float viscosity = 1.5f; // High viscosity to stress shear dissipation

        simulator.stepFluid(simLayout, dt, substeps, h, restDensity, mass, viscosity);
        CpuFallbackComputeBackend.INSTANCE.stepFluid(cpuLayout, dt, substeps, h, restDensity, mass, viscosity);

        assertParity(simLayout, cpuLayout, n, "OpposingShear_S" + substeps);
    }

    @ParameterizedTest(name = "Chaotic 3D Splash with {0} substeps")
    @ValueSource(ints = {1, 2, 3})
    @DisplayName("Challenge 1.3: Chaotic 3D Splash with pseudo-random velocities and positions")
    void testChaotic3dSplashParity(int substeps) {
        int n = 72;
        var simLayout = new FluidComputeLayout(n);
        var cpuLayout = new FluidComputeLayout(n);
        simLayout.particleCount = n;
        cpuLayout.particleCount = n;

        Random rng = new Random(133742L);
        for (int i = 0; i < n; i++) {
            float px = (rng.nextFloat() - 0.5f) * 0.3f;
            float py = 2.0f + (rng.nextFloat() - 0.5f) * 0.3f;
            float pz = (rng.nextFloat() - 0.5f) * 0.3f;

            float vx = (rng.nextFloat() - 0.5f) * 3.0f;
            float vy = (rng.nextFloat() - 0.5f) * 3.0f;
            float vz = (rng.nextFloat() - 0.5f) * 3.0f;

            simLayout.positionFloatView.put(i * 4, px).put(i * 4 + 1, py).put(i * 4 + 2, pz).put(i * 4 + 3, 1000f);
            cpuLayout.positionFloatView.put(i * 4, px).put(i * 4 + 1, py).put(i * 4 + 2, pz).put(i * 4 + 3, 1000f);

            simLayout.velocityFloatView.put(i * 4, vx).put(i * 4 + 1, vy).put(i * 4 + 2, vz).put(i * 4 + 3, 0f);
            cpuLayout.velocityFloatView.put(i * 4, vx).put(i * 4 + 1, vy).put(i * 4 + 2, vz).put(i * 4 + 3, 0f);
        }

        var simulator = new FluidComputePingPongTest.PingPongFluidSimulator();
        float dt = 0.05f;
        float h = 0.35f;
        float restDensity = 1000f;
        float mass = 0.5f;
        float viscosity = 0.2f;

        simulator.stepFluid(simLayout, dt, substeps, h, restDensity, mass, viscosity);
        CpuFallbackComputeBackend.INSTANCE.stepFluid(cpuLayout, dt, substeps, h, restDensity, mass, viscosity);

        assertParity(simLayout, cpuLayout, n, "ChaoticSplash_S" + substeps);
    }

    // =========================================================================
    // Challenge 2: Coincident & Microscopic Proximity Particles (r = 0, no NaN/Inf)
    // =========================================================================

    @Test
    @DisplayName("Challenge 2.1: Quadruple coincident particles (r = 0) produce zero NaN/Inf or DivByZero")
    void testQuadrupleCoincidentParticles() {
        int n = 8;
        var layout = new FluidComputeLayout(n);
        layout.particleCount = n;

        // Particles 0, 1, 2, 3 are exactly at (2.5, 4.0, 1.5)
        for (int i = 0; i < 4; i++) {
            layout.positionFloatView.put(i * 4, 2.5f).put(i * 4 + 1, 4.0f).put(i * 4 + 2, 1.5f).put(i * 4 + 3, 1000f);
            layout.velocityFloatView.put(i * 4, 0f).put(i * 4 + 1, 0f).put(i * 4 + 2, 0f).put(i * 4 + 3, 0f);
        }
        // Particles 4, 5, 6, 7 are nearby
        for (int i = 4; i < 8; i++) {
            layout.positionFloatView.put(i * 4, 2.5f + (i - 4) * 0.1f).put(i * 4 + 1, 4.1f).put(i * 4 + 2, 1.5f).put(i * 4 + 3, 1000f);
            layout.velocityFloatView.put(i * 4, 0f).put(i * 4 + 1, 0f).put(i * 4 + 2, 0f).put(i * 4 + 3, 0f);
        }

        var simulator = new FluidComputePingPongTest.PingPongFluidSimulator();
        // Multi-substep ping pong with coincident particles
        simulator.stepFluid(layout, 0.05f, 3, 0.4f, 1000f, 1.0f, 0.1f);

        layout.positionFloatView.position(0);
        layout.velocityFloatView.position(0);

        for (int i = 0; i < n; i++) {
            float px = layout.positionFloatView.get();
            float py = layout.positionFloatView.get();
            float pz = layout.positionFloatView.get();
            float rho = layout.positionFloatView.get();

            float vx = layout.velocityFloatView.get();
            float vy = layout.velocityFloatView.get();
            float vz = layout.velocityFloatView.get();
            float p = layout.velocityFloatView.get();

            assertTrue(Float.isFinite(px), "Particle " + i + " posX must be finite: " + px);
            assertTrue(Float.isFinite(py), "Particle " + i + " posY must be finite: " + py);
            assertTrue(Float.isFinite(pz), "Particle " + i + " posZ must be finite: " + pz);
            assertTrue(Float.isFinite(rho), "Particle " + i + " density must be finite: " + rho);
            assertTrue(rho >= 500f, "Particle " + i + " density must be clamped >= 0.5 * restDensity: " + rho);

            assertTrue(Float.isFinite(vx), "Particle " + i + " velX must be finite: " + vx);
            assertTrue(Float.isFinite(vy), "Particle " + i + " velY must be finite: " + vy);
            assertTrue(Float.isFinite(vz), "Particle " + i + " velZ must be finite: " + vz);
            assertTrue(Float.isFinite(p), "Particle " + i + " pressure must be finite: " + p);
            assertTrue(p >= 0.0f, "Particle " + i + " pressure must be non-negative: " + p);
        }
    }

    @ParameterizedTest(name = "Microscopic distance delta: {0}")
    @ValueSource(floats = {1e-3f, 1e-4f, 1e-5f, 1e-6f, 1e-7f, 1e-8f})
    @DisplayName("Challenge 2.2: Extreme microscopic proximity boundary (r2 -> 1e-8 cutoff)")
    void testMicroscopicProximityStability(float delta) {
        int n = 2;
        var layout = new FluidComputeLayout(n);
        layout.particleCount = n;

        // Particle 0 at origin, Particle 1 at (delta, 0, 0)
        layout.positionFloatView.put(0, 0.0f).put(1, 0.0f).put(2, 0.0f).put(3, 1000f);
        layout.positionFloatView.put(4, delta).put(5, 0.0f).put(6, 0.0f).put(7, 1000f);

        layout.velocityFloatView.put(0, 0f).put(1, 0f).put(2, 0f).put(3, 0f);
        layout.velocityFloatView.put(4, 0f).put(5, 0f).put(6, 0f).put(7, 0f);

        var simulator = new FluidComputePingPongTest.PingPongFluidSimulator();
        simulator.stepFluid(layout, 0.05f, 2, 0.3f, 1000f, 1.0f, 0.1f);

        layout.positionFloatView.position(0);
        layout.velocityFloatView.position(0);

        for (int i = 0; i < n; i++) {
            float px = layout.positionFloatView.get();
            float py = layout.positionFloatView.get();
            float pz = layout.positionFloatView.get();
            float rho = layout.positionFloatView.get();

            float vx = layout.velocityFloatView.get();
            float vy = layout.velocityFloatView.get();
            float vz = layout.velocityFloatView.get();
            float p = layout.velocityFloatView.get();

            assertTrue(Float.isFinite(px), "delta=" + delta + " Particle " + i + " px not finite: " + px);
            assertTrue(Float.isFinite(py), "delta=" + delta + " Particle " + i + " py not finite: " + py);
            assertTrue(Float.isFinite(pz), "delta=" + delta + " Particle " + i + " pz not finite: " + pz);
            assertTrue(Float.isFinite(rho), "delta=" + delta + " Particle " + i + " rho not finite: " + rho);
            assertTrue(Float.isFinite(vx), "delta=" + delta + " Particle " + i + " vx not finite: " + vx);
            assertTrue(Float.isFinite(vy), "delta=" + delta + " Particle " + i + " vy not finite: " + vy);
            assertTrue(Float.isFinite(vz), "delta=" + delta + " Particle " + i + " vz not finite: " + vz);
            assertTrue(Float.isFinite(p), "delta=" + delta + " Particle " + i + " p not finite: " + p);
        }
    }

    // =========================================================================
    // Challenge 3: Stale Buffer Detection & Invariant Divergence Proof
    // =========================================================================

    @ParameterizedTest(name = "Substeps: {0}")
    @ValueSource(ints = {1, 2, 3, 5, 7, 10})
    @DisplayName("Challenge 3.1: Mathematical Invariant and Stale Buffer Divergence Proof")
    void testStaleBufferDivergenceProof(int substeps) {
        // Run state model
        FluidComputePingPongTest.PingPongStateModel model = new FluidComputePingPongTest.PingPongStateModel();
        model.execute(substeps);

        int authoritativeBuffer = substeps % 2;
        int staleBuffer = (substeps + 1) % 2;

        assertEquals(authoritativeBuffer, model.finalReadbackBuffer,
                "Authoritative readback buffer must match substeps % 2");
        assertNotEquals(staleBuffer, model.finalReadbackBuffer,
                "Stale buffer must never be chosen for readback");
    }

    // =========================================================================
    // Challenge 4: Gl43ComputeBackend Robustness & Lifecycle Safety
    // =========================================================================

    @Test
    @DisplayName("Challenge 4.1: Gl43ComputeBackend rejects invalid/heap buffers safely without JVM crash")
    void testGl43ComputeBackendInvalidBufferRejection() {
        try (Gl43ComputeBackend backend = new Gl43ComputeBackend()) {
            assertFalse(backend.isAvailable(), "Headless backend must report unavailable");

            // In headless environment without render thread/GL43, direct stepFluid returns false
            assertFalse(backend.stepFluid(null, 0.05f, 2, 0.3f, 1000f, 1.0f, 0.1f));

            // ComputeRegistry with null layout returns true
            assertTrue(ComputeRegistry.stepFluid(null, 0.05f, 2, 0.3f, 1000f, 1.0f, 0.1f));

            // Direct stepFluid with layout when unavailable returns false
            FluidComputeLayout layout = new FluidComputeLayout(32);
            layout.particleCount = 0;
            assertFalse(backend.stepFluid(layout, 0.05f, 2, 0.3f, 1000f, 1.0f, 0.1f));

            // Layout with negative particleCount -> returns false
            layout.particleCount = -5;
            assertFalse(backend.stepFluid(layout, 0.05f, 2, 0.3f, 1000f, 1.0f, 0.1f));

            // Layout with non-direct heap buffers -> returns false
            layout.particleCount = 10;
            layout.positionBuffer = ByteBuffer.allocate(10 * FluidComputeLayout.BYTES_PER_PARTICLE_POS);
            layout.velocityBuffer = ByteBuffer.allocate(10 * FluidComputeLayout.BYTES_PER_PARTICLE_VEL);
            assertFalse(backend.stepFluid(layout, 0.05f, 2, 0.3f, 1000f, 1.0f, 0.1f));

            // Layout with truncated direct buffer -> returns false
            FluidComputeLayout directLayout = new FluidComputeLayout(64);
            directLayout.particleCount = 50;
            directLayout.positionBuffer.position(0).limit(16); // Truncated to 1 particle
            assertFalse(backend.stepFluid(directLayout, 0.05f, 2, 0.3f, 1000f, 1.0f, 0.1f));
        }
    }

    @Test
    @DisplayName("Challenge 4.2: Close idempotency and resource nullification")
    void testCloseIdempotencyAndStateReset() {
        Gl43ComputeBackend backend = new Gl43ComputeBackend();
        assertDoesNotThrow(backend::close, "First close() must not throw");
        assertDoesNotThrow(backend::close, "Second close() must be idempotent");
        assertDoesNotThrow(backend::close, "Third close() must be idempotent");

        // Verify state is clean
        assertFalse(backend.isAvailable(), "Closed backend must not be available");
        assertEquals(0, backend.getFluidGpuCapacity(), "Fluid GPU capacity must reset to 0");
        assertArrayEquals(new int[]{0, 0}, backend.getFluidPosDensitySsbo(), "SSBO handles must be 0");
        assertArrayEquals(new int[]{0, 0}, backend.getFluidVelPressureSsbo(), "SSBO handles must be 0");
        assertEquals(0, backend.getFluidDensityPressureProgram(), "Pass 1 program must be 0");
        assertEquals(0, backend.getFluidForcesIntegrateProgram(), "Pass 2 program must be 0");
    }

    @Test
    @DisplayName("Challenge 4.3: Pack and unpack fidelity preserves fluid positions and velocities")
    void testPackUnpackFidelity() {
        int n = 16;
        float[] posX = new float[n], posY = new float[n], posZ = new float[n];
        float[] velX = new float[n], velY = new float[n], velZ = new float[n];

        for (int i = 0; i < n; i++) {
            posX[i] = 1.0f + i * 0.2f;
            posY[i] = 2.0f + i * 0.3f;
            posZ[i] = 3.0f + i * 0.4f;

            velX[i] = 0.5f * i;
            velY[i] = -0.2f * i;
            velZ[i] = 0.1f * i;
        }

        FluidComputeLayout layout = new FluidComputeLayout(n);
        layout.pack(posX, posY, posZ, velX, velY, velZ, n);

        float[] outPosX = new float[n], outPosY = new float[n], outPosZ = new float[n];
        float[] outVelX = new float[n], outVelY = new float[n], outVelZ = new float[n];

        layout.unpack(outPosX, outPosY, outPosZ, outVelX, outVelY, outVelZ, n);

        for (int i = 0; i < n; i++) {
            assertEquals(posX[i], outPosX[i], 1e-6f, "Particle " + i + " posX mismatch");
            assertEquals(posY[i], outPosY[i], 1e-6f, "Particle " + i + " posY mismatch");
            assertEquals(posZ[i], outPosZ[i], 1e-6f, "Particle " + i + " posZ mismatch");
            assertEquals(velX[i], outVelX[i], 1e-6f, "Particle " + i + " velX mismatch");
            assertEquals(velY[i], outVelY[i], 1e-6f, "Particle " + i + " velY mismatch");
            assertEquals(velZ[i], outVelZ[i], 1e-6f, "Particle " + i + " velZ mismatch");
        }
    }
}
