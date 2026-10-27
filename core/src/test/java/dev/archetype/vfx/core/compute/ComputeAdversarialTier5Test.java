package dev.archetype.vfx.core.compute;

import dev.archetype.vfx.core.Model;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.management.ManagementFactory;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Tier 5 White-Box Adversarial Coverage Hardening Test Suite for Core Compute Engine.
 * Authored by Challenger M4-2.
 *
 * Exhaustively stress-tests:
 * 1. Floating-point denormals / subnormals across coordinates, force fields, and timesteps.
 * 2. Extreme delta times (negative, zero, extreme large, infinity, NaN) and NaN coordinate isolation.
 * 3. Buffer allocation boundaries, overflow/underflow defenses, and capacity expansion.
 * 4. Direct native ByteBuffer memory integrity and raw SSBO corrupt-layout defenses.
 * 5. High-concurrency race condition defenses in ComputeRegistry across mixed backends.
 * 6. Cloth and Fluid boundary robustness under degenerate topology and parameters.
 */
class ComputeAdversarialTier5Test {

    @BeforeEach
    @AfterEach
    void resetState() {
        ComputeRegistry.resetToCpu();
    }

    // =========================================================================
    // Group 1: Floating-Point Denormals & Subnormals
    // =========================================================================

    @Test
    @DisplayName("Tier 5: Particle positions and velocities initialized with subnormal / denormal floats")
    void testSubnormalParticleCoordinates() {
        ParticleComputeLayout layout = new ParticleComputeLayout(16);
        layout.particleCount = 8;
        layout.accelerationY = -9.81f;

        float[] subnormals = {
                Float.MIN_VALUE,
                -Float.MIN_VALUE,
                1.4e-45f,
                -1.4e-45f,
                1.0e-38f,
                -1.0e-38f,
                Float.MIN_NORMAL,
                -Float.MIN_NORMAL
        };

        layout.positionFloatView.position(0);
        layout.velocityFloatView.position(0);
        for (int i = 0; i < 8; i++) {
            float val = subnormals[i];
            layout.positionFloatView.put(val).put(val).put(val).put(0.0f);
            layout.velocityFloatView.put(val).put(val).put(val).put(10.0f);
        }

        // Run 20 simulation steps with subnormal initial coordinates
        for (int step = 0; step < 20; step++) {
            boolean ok = ComputeRegistry.stepParticles(layout, 0.016f);
            assertTrue(ok, "stepParticles must succeed on subnormal inputs at step " + step);
        }

        // Verify that no NaN or Infinity is produced
        for (int i = 0; i < 8; i++) {
            int base = i * 4;
            float px = layout.positionFloatView.get(base);
            float py = layout.positionFloatView.get(base + 1);
            float pz = layout.positionFloatView.get(base + 2);
            float vx = layout.velocityFloatView.get(base);
            float vy = layout.velocityFloatView.get(base + 1);
            float vz = layout.velocityFloatView.get(base + 2);

            assertTrue(Float.isFinite(px), "px must remain finite for particle " + i + " but was " + px);
            assertTrue(Float.isFinite(py), "py must remain finite for particle " + i + " but was " + py);
            assertTrue(Float.isFinite(pz), "pz must remain finite for particle " + i + " but was " + pz);
            assertTrue(Float.isFinite(vx), "vx must remain finite for particle " + i + " but was " + vx);
            assertTrue(Float.isFinite(vy), "vy must remain finite for particle " + i + " but was " + vy);
            assertTrue(Float.isFinite(vz), "vz must remain finite for particle " + i + " but was " + vz);
        }
    }

    @Test
    @DisplayName("Tier 5: Subnormal parameters across all 7 force field types in raw SSBO")
    void testSubnormalForceFieldParameters() {
        ParticleComputeLayout layout = new ParticleComputeLayout(16);
        layout.particleCount = 7;

        // Position particles near origin
        layout.positionFloatView.position(0);
        layout.velocityFloatView.position(0);
        for (int i = 0; i < 7; i++) {
            layout.positionFloatView.put(0.1f * (i + 1)).put(0.1f * (i + 1)).put(0.1f * (i + 1)).put(0.0f);
            layout.velocityFloatView.put(0.0f).put(0.0f).put(0.0f).put(10.0f);
        }

        // Manually pack all 7 force fields with subnormal values into raw SSBO
        layout.forceFieldIntView.position(0);
        layout.forceFieldIntView.put(7); // 7 fields

        layout.forceFieldFloatView.position(1);
        layout.forceFieldFloatView.put(1.0f); // globalTime
        layout.forceFieldFloatView.put(0.016f); // dt
        layout.forceFieldFloatView.put(1.0f); // damping

        int floatIdx = 4;
        for (int typeId = 1; typeId <= 7; typeId++) {
            // vec4 param (type, radius, strength, frequency)
            layout.forceFieldFloatView.put(floatIdx, (float) typeId);
            layout.forceFieldFloatView.put(floatIdx + 1, Float.MIN_VALUE); // subnormal radius
            layout.forceFieldFloatView.put(floatIdx + 2, Float.MIN_VALUE); // subnormal strength
            layout.forceFieldFloatView.put(floatIdx + 3, Float.MIN_VALUE); // subnormal frequency

            // vec4 posSpeed
            layout.forceFieldFloatView.put(floatIdx + 4, 0.0f);
            layout.forceFieldFloatView.put(floatIdx + 5, 0.0f);
            layout.forceFieldFloatView.put(floatIdx + 6, 0.0f);
            layout.forceFieldFloatView.put(floatIdx + 7, Float.MIN_VALUE);

            // vec4 axisSeed
            layout.forceFieldFloatView.put(floatIdx + 8, 0.0f);
            layout.forceFieldFloatView.put(floatIdx + 9, 1.0f);
            layout.forceFieldFloatView.put(floatIdx + 10, 0.0f);
            layout.forceFieldIntView.put(floatIdx + 11, 42);

            floatIdx += 12;
        }

        assertDoesNotThrow(() -> {
            boolean ok = ComputeRegistry.stepParticles(layout, 0.016f);
            assertTrue(ok, "Simulation must succeed with subnormal force field parameters");
        });

        // Verify all particles remain finite
        for (int i = 0; i < 7; i++) {
            int base = i * 4;
            assertTrue(Float.isFinite(layout.positionFloatView.get(base)));
            assertTrue(Float.isFinite(layout.positionFloatView.get(base + 1)));
            assertTrue(Float.isFinite(layout.positionFloatView.get(base + 2)));
        }
    }

    @Test
    @DisplayName("Tier 5: Subnormal delta time (Float.MIN_VALUE) integration stability")
    void testSubnormalDeltaTimeIntegration() {
        ParticleComputeLayout layout = new ParticleComputeLayout(8);
        layout.particleCount = 4;
        layout.accelerationY = -9.81f;

        layout.positionFloatView.position(0);
        layout.velocityFloatView.position(0);
        for (int i = 0; i < 4; i++) {
            layout.positionFloatView.put(1.0f).put(2.0f).put(3.0f).put(0.0f);
            layout.velocityFloatView.put(5.0f).put(10.0f).put(-2.0f).put(5.0f);
        }

        // Float.MIN_VALUE > 0.0f, but arithmetic with it underflows
        boolean ok = ComputeRegistry.stepParticles(layout, Float.MIN_VALUE);
        assertTrue(ok, "stepParticles must accept Float.MIN_VALUE as dt without failing");

        for (int i = 0; i < 4; i++) {
            int base = i * 4;
            assertTrue(Float.isFinite(layout.positionFloatView.get(base)));
            assertTrue(Float.isFinite(layout.positionFloatView.get(base + 1)));
            assertTrue(Float.isFinite(layout.positionFloatView.get(base + 2)));
        }
    }

    // =========================================================================
    // Group 2: Extreme Delta Times & IEEE-754 Special Values
    // =========================================================================

    @Test
    @DisplayName("Tier 5: Extreme negative delta times are safely bypassed without state mutation")
    void testExtremeNegativeDeltaTimes() {
        ParticleComputeLayout layout = new ParticleComputeLayout(8);
        layout.particleCount = 4;

        layout.positionFloatView.position(0);
        layout.velocityFloatView.position(0);
        for (int i = 0; i < 4; i++) {
            layout.positionFloatView.put(10.0f).put(20.0f).put(30.0f).put(1.0f);
            layout.velocityFloatView.put(1.0f).put(2.0f).put(3.0f).put(10.0f);
        }

        float[] negativeDts = {-0.0f, -0.016f, -100.0f, -1.0e20f, -Float.MIN_VALUE, -Float.MAX_VALUE};
        for (float dt : negativeDts) {
            boolean ok = ComputeRegistry.stepParticles(layout, dt);
            assertTrue(ok, "stepParticles must return true on negative/zero dt: " + dt);

            // State must not have changed
            for (int i = 0; i < 4; i++) {
                int base = i * 4;
                assertEquals(10.0f, layout.positionFloatView.get(base), 1e-6f);
                assertEquals(20.0f, layout.positionFloatView.get(base + 1), 1e-6f);
                assertEquals(30.0f, layout.positionFloatView.get(base + 2), 1e-6f);
                assertEquals(1.0f, layout.positionFloatView.get(base + 3), 1e-6f);
            }
        }
    }

    @Test
    @DisplayName("Tier 5: Extreme large delta times with continuous vs step damping")
    void testExtremeLargeDeltaTimesWithDamping() {
        ParticleComputeLayout layout = new ParticleComputeLayout(8);
        layout.particleCount = 4;

        layout.positionFloatView.position(0);
        layout.velocityFloatView.position(0);
        for (int i = 0; i < 4; i++) {
            layout.positionFloatView.put(0.0f).put(0.0f).put(0.0f).put(0.0f);
            layout.velocityFloatView.put(10.0f).put(10.0f).put(10.0f).put(100.0f);
        }

        // Damping 0.5 with continuous decay: pow(0.5, 1e10) underflows to 0.0
        layout.forceFieldIntView.position(0);
        layout.forceFieldIntView.put(0); // 0 fields
        layout.forceFieldFloatView.position(1);
        layout.forceFieldFloatView.put(0.0f); // time
        layout.forceFieldFloatView.put(1e10f); // dt
        layout.forceFieldFloatView.put(0.5f); // damping

        boolean ok = ComputeRegistry.stepParticles(layout, 1e10f);
        assertTrue(ok);

        // Velocity should be 0 due to power damping underflow
        for (int i = 0; i < 4; i++) {
            int base = i * 4;
            assertEquals(0.0f, layout.velocityFloatView.get(base), 1e-6f);
            assertEquals(0.0f, layout.velocityFloatView.get(base + 1), 1e-6f);
            assertEquals(0.0f, layout.velocityFloatView.get(base + 2), 1e-6f);
        }
    }

    @Test
    @DisplayName("Tier 5: NaN and Infinite delta times execute without throwing uncaught exceptions")
    void testSpecialIeeeValuesDeltaTime() {
        ParticleComputeLayout layout = new ParticleComputeLayout(8);
        layout.particleCount = 4;

        float[] specialValues = {Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY};
        for (float dt : specialValues) {
            assertDoesNotThrow(() -> {
                ComputeRegistry.stepParticles(layout, dt);
            }, "ComputeRegistry.stepParticles must not throw unhandled exceptions for dt = " + dt);
        }
    }

    @Test
    @DisplayName("Tier 5: NaN coordinates in one particle do NOT contaminate valid neighboring particles")
    void testNanCoordinateIsolation() {
        ParticleComputeLayout layout = new ParticleComputeLayout(8);
        layout.particleCount = 3;

        layout.positionFloatView.position(0);
        layout.velocityFloatView.position(0);

        // Particle 0: Corrupted with NaNs
        layout.positionFloatView.put(Float.NaN).put(Float.NaN).put(Float.NaN).put(0.0f);
        layout.velocityFloatView.put(Float.NaN).put(Float.NaN).put(Float.NaN).put(10.0f);

        // Particle 1: Valid initial state
        layout.positionFloatView.put(10.0f).put(20.0f).put(30.0f).put(0.0f);
        layout.velocityFloatView.put(1.0f).put(2.0f).put(3.0f).put(10.0f);

        // Particle 2: Valid initial state
        layout.positionFloatView.put(-100.0f).put(50.0f).put(0.0f).put(0.0f);
        layout.velocityFloatView.put(0.0f).put(-5.0f).put(0.0f).put(10.0f);

        // Step simulation 10 times with dt = 0.016s and no forces (free ballistic flight)
        for (int s = 0; s < 10; s++) {
            boolean ok = ComputeRegistry.stepParticles(layout, 0.016f);
            assertTrue(ok);
        }

        // Particle 1 must be strictly finite and match exact numerical expectation
        float p1x = layout.positionFloatView.get(4);
        float p1y = layout.positionFloatView.get(5);
        float p1z = layout.positionFloatView.get(6);
        float v1x = layout.velocityFloatView.get(4);
        float v1y = layout.velocityFloatView.get(5);
        float v1z = layout.velocityFloatView.get(6);

        assertTrue(Float.isFinite(p1x), "Particle 1 X must remain finite");
        assertTrue(Float.isFinite(p1y), "Particle 1 Y must remain finite");
        assertTrue(Float.isFinite(p1z), "Particle 1 Z must remain finite");
        assertTrue(Float.isFinite(v1x), "Particle 1 Vx must remain finite");
        assertTrue(Float.isFinite(v1y), "Particle 1 Vy must remain finite");
        assertTrue(Float.isFinite(v1z), "Particle 1 Vz must remain finite");

        // Verify position advanced correctly: x = x0 + v * dt * 10 = 10 + 1 * 0.16 = 10.16
        assertEquals(10.0f + 1.0f * 0.16f, p1x, 1e-4f);
        assertEquals(20.0f + 2.0f * 0.16f, p1y, 1e-4f);
        assertEquals(30.0f + 3.0f * 0.16f, p1z, 1e-4f);

        // Particle 2 must also remain strictly finite
        float p2x = layout.positionFloatView.get(8);
        float p2y = layout.positionFloatView.get(9);
        float p2z = layout.positionFloatView.get(10);
        assertTrue(Float.isFinite(p2x));
        assertTrue(Float.isFinite(p2y));
        assertTrue(Float.isFinite(p2z));
        assertEquals(-100.0f, p2x, 1e-4f);
        assertEquals(50.0f - 5.0f * 0.16f, p2y, 1e-4f);
    }

    // =========================================================================
    // Group 3: Buffer Overflow, Underflow & Boundary Defenses
    // =========================================================================

    @Test
    @DisplayName("Tier 5: ComputeBufferLayout rejects non-positive capacities and creates direct buffers")
    void testComputeBufferLayoutAllocationBoundaries() {
        assertThrows(IllegalArgumentException.class, () -> ComputeBufferLayout.allocateDirectBuffer(0),
                "Capacity 0 must be rejected");
        assertThrows(IllegalArgumentException.class, () -> ComputeBufferLayout.allocateDirectBuffer(-1),
                "Capacity -1 must be rejected");
        assertThrows(IllegalArgumentException.class, () -> ComputeBufferLayout.allocateDirectBuffer(-1024),
                "Negative capacity must be rejected");
        assertThrows(IllegalArgumentException.class, () -> ComputeBufferLayout.allocateDirectBuffer(Integer.MIN_VALUE),
                "Integer.MIN_VALUE capacity must be rejected");

        ByteBuffer buf = ComputeBufferLayout.allocateDirectBuffer(128);
        assertNotNull(buf);
        assertTrue(buf.isDirect(), "Allocated buffer must be direct native memory");
        assertEquals(ByteOrder.nativeOrder(), buf.order(), "Allocated buffer must have native byte order");
        assertEquals(128, buf.capacity());
    }

    @Test
    @DisplayName("Tier 5: ComputeBufferLayout checkCopy defenses against underflow, overflow, and read-only targets")
    void testComputeBufferLayoutCheckCopyDefenses() {
        ByteBuffer src = ComputeBufferLayout.allocateDirectBuffer(64);
        ByteBuffer dst = ComputeBufferLayout.allocateDirectBuffer(64);
        src.limit(32); // Limit reduced to 32 bytes

        // 1. Negative bytes
        assertThrows(IllegalArgumentException.class, () -> ComputeBufferLayout.checkCopy(src, dst, -1),
                "Negative byte count must throw IllegalArgumentException");

        // 2. Source limit smaller than requested bytes
        assertThrows(IllegalArgumentException.class, () -> ComputeBufferLayout.checkCopy(src, dst, 48),
                "Source limit < bytes must throw IllegalArgumentException");

        // 3. Destination capacity smaller than requested bytes
        ByteBuffer smallDst = ComputeBufferLayout.allocateDirectBuffer(16);
        assertThrows(IllegalArgumentException.class, () -> ComputeBufferLayout.checkCopy(src, smallDst, 32),
                "Destination capacity < bytes must throw IllegalArgumentException");

        // 4. Read-only destination
        ByteBuffer readOnlyDst = dst.asReadOnlyBuffer();
        assertThrows(IllegalArgumentException.class, () -> ComputeBufferLayout.checkCopy(src, readOnlyDst, 16),
                "Read-only destination buffer must throw IllegalArgumentException");

        // 5. Zero-byte copy is valid
        assertDoesNotThrow(() -> ComputeBufferLayout.checkCopy(src, dst, 0));
        assertDoesNotThrow(() -> ComputeBufferLayout.copy(src, dst, 0));
    }

    @Test
    @DisplayName("Tier 5: ParticleComputeLayout capacity expansion and zero particle count behavior")
    void testParticleComputeLayoutCapacityExpansionEdgeCases() {
        ParticleComputeLayout layout = new ParticleComputeLayout(0);
        assertTrue(layout.particleCapacity >= 256, "Initial capacity should pad to at least 256");

        // Request larger capacity
        layout.ensureCapacity(2000);
        assertTrue(layout.particleCapacity >= 2000, "Expanded capacity must meet or exceed requested");
        assertTrue(layout.positionBuffer.isDirect(), "Position buffer must remain direct after expansion");
        assertTrue(layout.velocityBuffer.isDirect(), "Velocity buffer must remain direct after expansion");

        // Zero count simulation
        layout.particleCount = 0;
        boolean ok = ComputeRegistry.stepParticles(layout, 0.016f);
        assertTrue(ok, "Zero-count particles should return true with no work");
    }

    @Test
    @DisplayName("Tier 5: Commit dispatch detects particle count tampering by rogue backend and recovers")
    void testCommitDispatchTopologyDefense() {
        ParticleComputeLayout layout = new ParticleComputeLayout(16);
        layout.particleCount = 8;

        // Rogue backend that alters particleCount during dispatch
        ComputeBackend rogueBackend = new MockBackend(ComputeBackend.BackendType.GPU, "RogueBackend", true) {
            @Override
            public boolean stepParticles(ParticleComputeLayout staged, float dt) {
                staged.particleCount = 12; // Tamper with particle count
                return true;
            }
        };

        ComputeRegistry.register(rogueBackend);

        long beforeFallbacks = ComputeRegistry.cpuFallbacks();
        boolean ok = ComputeRegistry.stepParticles(layout, 0.016f);
        assertTrue(ok, "stepParticles must succeed via CPU fallback when rogue backend tampers with count");

        // Must have recorded a CPU fallback due to commitDispatch rejecting the changed particleCount
        assertTrue(ComputeRegistry.cpuFallbacks() > beforeFallbacks,
                "Rogue tampering must increment cpuFallbacks");
        assertEquals(8, layout.particleCount, "Authoritative particle count must remain untampered");
    }

    @Test
    @DisplayName("Tier 5: packForceFields boundary constraints (0, 32, and 33 fields)")
    void testPackForceFieldsBoundaryDefenses() {
        ParticleComputeLayout layout = new ParticleComputeLayout(16);

        // 1. Null fields
        layout.packForceFields(null, 1.0f, 0.016f, 1.0f);
        assertEquals(0, layout.forceFieldIntView.get(0), "Null fields should pack count = 0");

        // 2. Empty list
        layout.packForceFields(List.of(), 1.0f, 0.016f, 1.0f);
        assertEquals(0, layout.forceFieldIntView.get(0), "Empty list should pack count = 0");

        // 3. Exactly 32 fields (MAX_FORCE_FIELDS)
        List<Model.ParticleForceField> maxFields = new ArrayList<>();
        for (int i = 0; i < ParticleComputeLayout.MAX_FORCE_FIELDS; i++) {
            maxFields.add(new Model.ParticleForceField(
                    Model.ParticleForceFieldType.WIND,
                    new Model.Vec3(0, 0, 0),
                    new Model.Vec3(0, 1, 0),
                    10.0, 1.0
            ));
        }
        assertDoesNotThrow(() -> layout.packForceFields(maxFields, 1.0f, 0.016f, 1.0f));
        assertEquals(32, layout.forceFieldIntView.get(0), "32 fields must pack cleanly");

        // 4. 33 fields (exceeding MAX_FORCE_FIELDS)
        List<Model.ParticleForceField> overflowFields = new ArrayList<>(maxFields);
        overflowFields.add(new Model.ParticleForceField(
                Model.ParticleForceFieldType.ATTRACT,
                new Model.Vec3(0, 0, 0),
                new Model.Vec3(0, 1, 0),
                5.0, 2.0
        ));
        assertThrows(IllegalArgumentException.class, () -> layout.packForceFields(overflowFields, 1.0f, 0.016f, 1.0f),
                "Packing > 32 fields must throw IllegalArgumentException");
    }

    // =========================================================================
    // Group 4: Direct Native Memory Integrity & SSBO Corruption Defenses
    // =========================================================================

    @Test
    @DisplayName("Tier 5: Direct buffer memory allocation across Particle, Cloth, and Fluid layouts")
    void testDirectBufferEnforcementAcrossAllLayouts() {
        // Particle Layout
        ParticleComputeLayout particleLayout = new ParticleComputeLayout(64);
        assertTrue(particleLayout.positionBuffer.isDirect(), "Particle position buffer must be direct");
        assertTrue(particleLayout.velocityBuffer.isDirect(), "Particle velocity buffer must be direct");
        assertTrue(particleLayout.forceFieldBuffer.isDirect(), "Particle forceField buffer must be direct");
        assertEquals(ByteOrder.nativeOrder(), particleLayout.positionBuffer.order());
        assertEquals(ByteOrder.nativeOrder(), particleLayout.velocityBuffer.order());
        assertEquals(ByteOrder.nativeOrder(), particleLayout.forceFieldBuffer.order());

        // Cloth Layout
        ClothComputeLayout clothLayout = new ClothComputeLayout(64, 64, 64);
        assertTrue(clothLayout.positionBuffer.isDirect(), "Cloth position buffer must be direct");
        assertTrue(clothLayout.prevPositionBuffer.isDirect(), "Cloth prevPosition buffer must be direct");
        assertTrue(clothLayout.kinematicsBuffer.isDirect(), "Cloth kinematics buffer must be direct");
        assertTrue(clothLayout.distanceConstraintsBuffer.isDirect(), "Cloth distanceConstraints buffer must be direct");
        assertTrue(clothLayout.bendingConstraintsBuffer.isDirect(), "Cloth bendingConstraints buffer must be direct");

        // Fluid Layout
        FluidComputeLayout fluidLayout = new FluidComputeLayout(64);
        assertTrue(fluidLayout.positionBuffer.isDirect(), "Fluid position buffer must be direct");
        assertTrue(fluidLayout.velocityBuffer.isDirect(), "Fluid velocity buffer must be direct");
        assertTrue(fluidLayout.gridBuffer.isDirect(), "Fluid grid buffer must be direct");
    }

    @Test
    @DisplayName("Tier 5: Raw SSBO corrupted force type ID is rejected by CpuFallbackComputeBackend")
    void testRawSsboCorruptForceTypeIdDefense() {
        ParticleComputeLayout layout = new ParticleComputeLayout(8);
        layout.particleCount = 2;

        layout.forceFieldIntView.position(0);
        layout.forceFieldIntView.put(1); // 1 field

        layout.forceFieldFloatView.position(1);
        layout.forceFieldFloatView.put(0.0f).put(0.016f).put(1.0f);

        // Invalid typeId: 0
        layout.forceFieldFloatView.put(4, 0.0f);
        assertThrows(IllegalArgumentException.class, () -> {
            CpuFallbackComputeBackend.INSTANCE.stepParticles(layout, 0.016f);
        }, "Force type ID 0 must be rejected");

        // Invalid typeId: 99
        layout.forceFieldFloatView.put(4, 99.0f);
        assertThrows(IllegalArgumentException.class, () -> {
            CpuFallbackComputeBackend.INSTANCE.stepParticles(layout, 0.016f);
        }, "Force type ID 99 must be rejected");

        // Invalid typeId: -5
        layout.forceFieldFloatView.put(4, -5.0f);
        assertThrows(IllegalArgumentException.class, () -> {
            CpuFallbackComputeBackend.INSTANCE.stepParticles(layout, 0.016f);
        }, "Negative force type ID must be rejected");
    }

    // =========================================================================
    // Group 5: High-Concurrency Race Conditions in ComputeRegistry
    // =========================================================================

    @Test
    @DisplayName("Tier 5: 16 concurrent threads stressing register, reset, dispatch, and availability")
    void testConcurrentRegistryOperationsUnderHighContention() throws Exception {
        final int THREADS = 16;
        final int ITERATIONS = 300;
        final ExecutorService executor = Executors.newFixedThreadPool(THREADS);
        final CountDownLatch startLatch = new CountDownLatch(1);
        final CountDownLatch doneLatch = new CountDownLatch(THREADS);
        final AtomicBoolean failed = new AtomicBoolean(false);
        final AtomicReference<Throwable> failureReason = new AtomicReference<>();

        ComputeBackend goodGpu = new MockBackend(ComputeBackend.BackendType.GPU, "GoodGpu", true);
        ComputeBackend throwingGpu = new MockBackend(ComputeBackend.BackendType.GPU, "ThrowingGpu", true) {
            @Override
            public boolean stepParticles(ParticleComputeLayout layout, float dt) {
                throw new IllegalStateException("Simulated transient GPU fault");
            }
        };

        for (int t = 0; t < THREADS; t++) {
            final int threadId = t;
            executor.submit(() -> {
                try {
                    startLatch.await();
                    ParticleComputeLayout localLayout = new ParticleComputeLayout(8);
                    localLayout.particleCount = 4;
                    ClothComputeLayout clothLayout = new ClothComputeLayout(16, 16, 16);
                    clothLayout.vertexCount = 4;
                    FluidComputeLayout fluidLayout = new FluidComputeLayout(16);
                    fluidLayout.particleCount = 4;

                    for (int i = 0; i < ITERATIONS; i++) {
                        switch (threadId % 6) {
                            case 0 -> {
                                ComputeRegistry.register(goodGpu);
                                ComputeRegistry.getActiveBackend();
                            }
                            case 1 -> {
                                ComputeRegistry.register(throwingGpu);
                                ComputeRegistry.getActiveBackendType();
                            }
                            case 2 -> {
                                ComputeRegistry.resetToCpu();
                                ComputeRegistry.getActiveBackend();
                            }
                            case 3 -> {
                                boolean ok = ComputeRegistry.stepParticles(localLayout, 0.016f);
                                assertTrue(ok);
                            }
                            case 4 -> {
                                boolean ok = ComputeRegistry.stepCloth(clothLayout, 0.016f, 2, -9.81f);
                                assertTrue(ok);
                            }
                            case 5 -> {
                                boolean ok = ComputeRegistry.stepFluid(fluidLayout, 0.016f, 2, 0.2f, 1000f, 0.02f, 0.001f);
                                assertTrue(ok);
                            }
                        }
                    }
                } catch (Throwable ex) {
                    failed.set(true);
                    failureReason.set(ex);
                } finally {
                    doneLatch.countDown();
                }
            });
        }

        startLatch.countDown();
        boolean finishedInTime = doneLatch.await(15, TimeUnit.SECONDS);
        executor.shutdownNow();

        assertTrue(finishedInTime, "Concurrent registry operations must complete within 15 seconds without deadlock");
        assertFalse(failed.get(), "No thread should have encountered an uncaught exception: " + failureReason.get());

        // Final sanity check
        ComputeRegistry.resetToCpu();
        assertSame(CpuFallbackComputeBackend.INSTANCE, ComputeRegistry.getActiveBackend());
        assertEquals(ComputeBackend.BackendType.CPU, ComputeRegistry.getActiveBackendType());
    }

    @Test
    @DisplayName("Tier 5: Distinct ParticleComputeLayout instances stepped concurrently maintain bitwise parity with serial execution")
    void testConcurrentIndependentParticleLayoutSimulations() throws Exception {
        final int THREADS = 8;
        final int PARTICLES = 64;
        final int STEPS = 30;

        // Baseline: run a layout serially
        ParticleComputeLayout serialLayout = new ParticleComputeLayout(PARTICLES);
        serialLayout.particleCount = PARTICLES;
        serialLayout.accelerationY = -9.81f;
        for (int i = 0; i < PARTICLES; i++) {
            int base = i * 4;
            serialLayout.positionFloatView.put(base, i * 1.5f);
            serialLayout.positionFloatView.put(base + 1, i * 2.5f);
            serialLayout.positionFloatView.put(base + 2, i * 0.5f);
            serialLayout.positionFloatView.put(base + 3, 0.0f);
            serialLayout.velocityFloatView.put(base, 1.0f);
            serialLayout.velocityFloatView.put(base + 1, 2.0f);
            serialLayout.velocityFloatView.put(base + 2, 3.0f);
            serialLayout.velocityFloatView.put(base + 3, 100.0f);
        }
        for (int s = 0; s < STEPS; s++) {
            ComputeRegistry.stepParticles(serialLayout, 0.016f);
        }

        // Now run 8 threads each executing the exact same workload concurrently on separate layouts
        ExecutorService executor = Executors.newFixedThreadPool(THREADS);
        List<ParticleComputeLayout> threadLayouts = new ArrayList<>();
        for (int t = 0; t < THREADS; t++) {
            ParticleComputeLayout tl = new ParticleComputeLayout(PARTICLES);
            tl.particleCount = PARTICLES;
            tl.accelerationY = -9.81f;
            for (int i = 0; i < PARTICLES; i++) {
                int base = i * 4;
                tl.positionFloatView.put(base, i * 1.5f);
                tl.positionFloatView.put(base + 1, i * 2.5f);
                tl.positionFloatView.put(base + 2, i * 0.5f);
                tl.positionFloatView.put(base + 3, 0.0f);
                tl.velocityFloatView.put(base, 1.0f);
                tl.velocityFloatView.put(base + 1, 2.0f);
                tl.velocityFloatView.put(base + 2, 3.0f);
                tl.velocityFloatView.put(base + 3, 100.0f);
            }
            threadLayouts.add(tl);
        }

        CountDownLatch latch = new CountDownLatch(THREADS);
        for (int t = 0; t < THREADS; t++) {
            final ParticleComputeLayout tl = threadLayouts.get(t);
            executor.submit(() -> {
                try {
                    for (int s = 0; s < STEPS; s++) {
                        ComputeRegistry.stepParticles(tl, 0.016f);
                    }
                } finally {
                    latch.countDown();
                }
            });
        }

        assertTrue(latch.await(10, TimeUnit.SECONDS), "Concurrent independent steps must complete");
        executor.shutdown();

        // Validate bitwise equality of positions and velocities across all concurrent runs vs serial run
        for (int t = 0; t < THREADS; t++) {
            ParticleComputeLayout tl = threadLayouts.get(t);
            for (int i = 0; i < PARTICLES; i++) {
                int base = i * 4;
                assertEquals(serialLayout.positionFloatView.get(base), tl.positionFloatView.get(base), 1e-6f,
                        "Thread " + t + " Particle " + i + " posX diverged from serial");
                assertEquals(serialLayout.positionFloatView.get(base + 1), tl.positionFloatView.get(base + 1), 1e-6f,
                        "Thread " + t + " Particle " + i + " posY diverged from serial");
                assertEquals(serialLayout.positionFloatView.get(base + 2), tl.positionFloatView.get(base + 2), 1e-6f,
                        "Thread " + t + " Particle " + i + " posZ diverged from serial");
                assertEquals(serialLayout.velocityFloatView.get(base), tl.velocityFloatView.get(base), 1e-6f,
                        "Thread " + t + " Particle " + i + " velX diverged from serial");
                assertEquals(serialLayout.velocityFloatView.get(base + 1), tl.velocityFloatView.get(base + 1), 1e-6f,
                        "Thread " + t + " Particle " + i + " velY diverged from serial");
                assertEquals(serialLayout.velocityFloatView.get(base + 2), tl.velocityFloatView.get(base + 2), 1e-6f,
                        "Thread " + t + " Particle " + i + " velZ diverged from serial");
            }
        }
    }

    // =========================================================================
    // Group 6: Cloth and Fluid Boundary Robustness
    // =========================================================================

    @Test
    @DisplayName("Tier 5: Cloth solver boundary robustness under degenerate vertex counts, substeps, and dt")
    void testClothBoundaryRobustness() {
        ClothComputeLayout layout = new ClothComputeLayout(16, 16, 16);

        // 1. vertexCount = 0
        layout.vertexCount = 0;
        assertTrue(ComputeRegistry.stepCloth(layout, 0.016f, 4, -9.81f));

        // 2. dt <= 0
        layout.vertexCount = 4;
        assertTrue(ComputeRegistry.stepCloth(layout, 0.0f, 4, -9.81f));
        assertTrue(ComputeRegistry.stepCloth(layout, -0.016f, 4, -9.81f));

        // 3. substeps <= 0
        assertTrue(ComputeRegistry.stepCloth(layout, 0.016f, 0, -9.81f));
        assertTrue(ComputeRegistry.stepCloth(layout, 0.016f, -2, -9.81f));

        // 4. Null layout
        assertTrue(ComputeRegistry.stepCloth(null, 0.016f, 4, -9.81f));
    }

    @Test
    @DisplayName("Tier 5: Fluid solver boundary robustness under degenerate particle counts and smoothing radii")
    void testFluidBoundaryRobustness() {
        FluidComputeLayout layout = new FluidComputeLayout(16);

        // 1. particleCount = 0
        layout.particleCount = 0;
        assertTrue(ComputeRegistry.stepFluid(layout, 0.016f, 2, 0.2f, 1000f, 0.02f, 0.001f));

        // 2. dt <= 0
        layout.particleCount = 4;
        assertTrue(ComputeRegistry.stepFluid(layout, 0.0f, 2, 0.2f, 1000f, 0.02f, 0.001f));
        assertTrue(ComputeRegistry.stepFluid(layout, -0.016f, 2, 0.2f, 1000f, 0.02f, 0.001f));

        // 3. substeps <= 0
        assertTrue(ComputeRegistry.stepFluid(layout, 0.016f, 0, 0.2f, 1000f, 0.02f, 0.001f));
        assertTrue(ComputeRegistry.stepFluid(layout, 0.016f, -1, 0.2f, 1000f, 0.02f, 0.001f));

        // 4. Degenerate smoothing radius <= 0 (must clamp to 0.2f default without crash)
        assertTrue(ComputeRegistry.stepFluid(layout, 0.016f, 2, 0.0f, 1000f, 0.02f, 0.001f));
        assertTrue(ComputeRegistry.stepFluid(layout, 0.016f, 2, -1.0f, 1000f, 0.02f, 0.001f));

        // 5. Null layout
        assertTrue(ComputeRegistry.stepFluid(null, 0.016f, 2, 0.2f, 1000f, 0.02f, 0.001f));
    }

    // =========================================================================
    // Helper Mock Backend
    // =========================================================================

    private static class MockBackend implements ComputeBackend {
        private final BackendType type;
        private final String name;
        private final boolean available;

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
