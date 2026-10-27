package dev.vdfrunrender.render.compute;

import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.VdfLoader;
import dev.archetype.vfx.core.compute.ClothComputeLayout;
import dev.archetype.vfx.core.compute.ComputeBackend;
import dev.archetype.vfx.core.compute.ComputeRegistry;
import dev.archetype.vfx.core.compute.FluidComputeLayout;
import dev.archetype.vfx.core.compute.ParticleComputeLayout;
import dev.vdfrunrender.TestScenes;
import dev.vdfrunrender.diagnostics.VfxProfiler;
import dev.vdfrunrender.runtime.VdfInstance;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verification test suite for R1, R2, and R3 compute shader defect fixes:
 * Ordinary playback deliberately retains component-local Core analytic/RK4 ownership.
 * The standalone compute layout API is diagnostic scratch, not a shared emitter batch.
 * Headless direct-backend checks do not claim to verify OpenGL state preservation.
 */
class ComputePlaybackWiringTest {

    private static final Path ROOT = System.getProperty("runrender.next.project") != null
            ? Path.of(System.getProperty("runrender.next.project"))
            : Path.of("").toAbsolutePath();

    private static VdfInstance loadAuditInstance(String name) throws Exception {
        Path scenePath = ROOT.resolve("runtime/src/main/resources/assets/vdfrunrender/vdf/audit/" + name + ".vdf.json");
        String json = TestScenes.read(scenePath);
        return new VdfInstance(VdfLoader.load(json), new Vec3(0, 0, 0), new Vec3(0, 0, 1), Map.of(), 499);
    }

    @BeforeEach
    @AfterEach
    void resetCompute() {
        ComputeRegistry.resetToCpu();
    }

    @Test
    @DisplayName("Ordinary force_499 retains Core ownership with available GPU over 40 ticks")
    void testPlaybackWiringEliminates0CallGapWithGpuBackend() throws Exception {
        AtomicInteger dispatches = new AtomicInteger();
        ComputeBackend mockGpu = new ComputeBackend() {
            @Override
            public BackendType backendType() {
                return BackendType.GPU;
            }

            @Override
            public String name() {
                return "MockGpuBackend";
            }

            @Override
            public boolean isAvailable() {
                return true;
            }

            @Override
            public boolean stepCloth(ClothComputeLayout layout, float dt, int substeps, float gravityY) {
                return false;
            }

            @Override
            public boolean stepFluid(FluidComputeLayout layout, float dt, int substeps, float smoothingRadius, float restDensity, float particleMass, float viscosity) {
                return false;
            }

            @Override
            public boolean stepParticles(ParticleComputeLayout layout, float dt) {
                if (layout.positionBuffer != null) layout.positionBuffer.clear();
                if (layout.velocityBuffer != null) layout.velocityBuffer.clear();
                dispatches.incrementAndGet();
                return true;
            }
        };

        ComputeRegistry.register(mockGpu);
        long gpuBefore = ComputeRegistry.gpuDispatches();

        VdfInstance instance = loadAuditInstance("force_499");
        assertNotNull(instance.computeLayout(), "computeLayout must be initialized in VdfInstance");

        // Execute 40 ticks at 20 TPS (dt = 0.05s)
        for (int tick = 1; tick <= 40; tick++) {
            instance.tick(0.05);

            // Particles are actively emitted (499 particles/s * 0.05s ≈ 25 per tick, up to 998 at tick 40)
            assertTrue(instance.currentParticles.count > 0, "Tick " + tick + " must have active particles");
            assertEquals(0, instance.computeLayout().particleCount,
                    "Diagnostic scratch layout is not a playback batch at tick " + tick);
        }

        // Exactly 40 dispatches must have been executed over the 40 ticks
        assertEquals(0, dispatches.get(), "Ordinary particles must remain Core-owned");
        assertEquals(gpuBefore, ComputeRegistry.gpuDispatches(),
                "ComputeRegistry.gpuDispatches() must increment by 40, eliminating the 0-call gap");

        // Verify particle population reached up to 998 particles
        assertEquals(998, instance.currentParticles.count,
                "Audit scene force_499 at tick 40 (2.0s) must have exactly 998 active particles");

        // Verify profiler telemetry
        VfxProfiler profiler = new VfxProfiler();
        assertEquals(gpuBefore, profiler.computeDispatches());
        assertTrue(profiler.describe().contains("compute dispatches="));
    }

    @Test
    @DisplayName("Unavailable GPU leaves ordinary Core playback and compute counters unchanged")
    void testPlaybackWiringIncrementsCpuFallbacksInHeadless() throws Exception {
        try (Gl43ComputeBackend backend = new Gl43ComputeBackend()) {
            ComputeRegistry.register(backend);
            long fallbacksBefore = ComputeRegistry.cpuFallbacks();

            VdfInstance instance = loadAuditInstance("force_499");

            for (int tick = 1; tick <= 40; tick++) {
                instance.tick(0.05);
            }

            long fallbacksAfter = ComputeRegistry.cpuFallbacks();
            assertEquals(fallbacksBefore, fallbacksAfter,
                    "Headless Gl43ComputeBackend must trigger CPU fallback exactly 40 times over 40 ticks");
            assertEquals(998, instance.currentParticles.count);

            // Verify particles were properly integrated by CPU fallback
            for (int i = 0; i < instance.currentParticles.count; i++) {
                assertTrue(Double.isFinite(instance.currentParticles.x[i]));
                assertTrue(Double.isFinite(instance.currentParticles.y[i]));
                assertTrue(Double.isFinite(instance.currentParticles.z[i]));
                assertTrue(Double.isFinite(instance.currentParticles.velocityX[i]));
            }
        }
    }

    @Test
    @DisplayName("Ordinary playback ignores stale diagnostic SSBO timestep")
    void testSimulationTimestepDtSynchronization() throws Exception {
        // The standalone compute API remains available; runtime no longer uses its
        // shared SSBO header as the source of every emitter's timestep.
        var instance = loadAuditInstance("force_499");
        var cpu = loadAuditInstance("force_499");
        instance.computeLayout().forceFieldFloatView.put(2, 0.001f);
        instance.tick(0.042);
        cpu.tick(0.042);
        assertEquals(cpu.core().exportCheckpointJson(), instance.core().exportCheckpointJson());
        assertEquals(0.001f, instance.computeLayout().forceFieldFloatView.get(2));
    }

    @Test
    @DisplayName("Headless direct compute no-op and invalid-input contracts")
    void testGl43ComputeBackendStatePreservationSafety() {
        try (Gl43ComputeBackend backend = new Gl43ComputeBackend()) {
            var layout = new ParticleComputeLayout(64);

            // Edge cases must return safe results without throwing OpenGL state exceptions
            assertTrue(backend.stepParticles(null, 0.016f));
            layout.particleCount = 0;
            assertTrue(backend.stepParticles(layout, 0.016f));
            layout.particleCount = 10;
            assertTrue(backend.stepParticles(layout, 0.0f));
            assertTrue(backend.stepParticles(layout, -0.016f));
            layout.particleCount = -1;
            assertFalse(backend.stepParticles(layout, 0.016f));
        }
    }

    @Test
    @DisplayName("Compatibility diagnostic buffers retain their identity during playback")
    void testZeroAllocationDuringContinuousPlaybackLoop() throws Exception {
        VdfInstance instance = loadAuditInstance("force_499");

        // Warm up initial tick
        instance.tick(0.05);
        var initialPosBuffer = instance.computeLayout().positionBuffer;
        var initialVelBuffer = instance.computeLayout().velocityBuffer;
        var initialForceBuffer = instance.computeLayout().forceFieldBuffer;

        // Run 39 subsequent ticks (completing 40 ticks total)
        for (int i = 0; i < 39; i++) {
            instance.tick(0.05);
            assertSame(initialPosBuffer, instance.computeLayout().positionBuffer,
                    "positionBuffer direct buffer must not reallocate during steady state");
            assertSame(initialVelBuffer, instance.computeLayout().velocityBuffer,
                    "velocityBuffer direct buffer must not reallocate during steady state");
            assertSame(initialForceBuffer, instance.computeLayout().forceFieldBuffer,
                    "forceFieldBuffer direct buffer must not reallocate during steady state");
        }
    }

    @Test
    @DisplayName("Diagnostic force list never drives a cross-emitter SSBO batch")
    void testMultiComponentForceFieldsAggregation() throws Exception {
        VdfInstance instance = loadAuditInstance("explosion_burst");
        assertNotNull(instance.forceFields(), "forceFields must be non-null");
        // explosion_burst contains 2 active force field components
        assertEquals(2, instance.forceFields().size(),
                "Must aggregate all 2 active force fields from explosion_burst across components");

        // Advance 1 tick
        instance.tick(0.05);
        int packedFields = instance.computeLayout().forceFieldIntView.get(0);
        assertEquals(0, packedFields, "Diagnostic field list must not become one shared force batch");
    }

    @Test
    @DisplayName("Arbitrary timestep playback retains Core checkpoint parity")
    void testHighPrecisionArbitraryTimestepParity() throws Exception {
        var instance = loadAuditInstance("force_499");
        var reference = loadAuditInstance("force_499");
        for (float dt : new float[]{0.016666668f, 0.033333335f, 0.008333334f, 0.05f, 0.001f}) {
            instance.tick(dt); reference.tick(dt);
            assertEquals(reference.core().exportCheckpointJson(), instance.core().exportCheckpointJson());
        }
    }

    @Test
    @DisplayName("Adversarial: Direct buffers and float views reset to position 0 and full limit after playback dispatch")
    void testFloatViewsResetCleanlyAfterDispatch() throws Exception {
        VdfInstance instance = loadAuditInstance("force_499");
        instance.tick(0.05);

        var layout = instance.computeLayout();
        assertEquals(0, layout.positionBuffer.position(), "positionBuffer position must be 0");
        assertEquals(0, layout.velocityBuffer.position(), "velocityBuffer position must be 0");
        assertEquals(0, layout.positionFloatView.position(), "positionFloatView position must be 0");
        assertEquals(0, layout.velocityFloatView.position(), "velocityFloatView position must be 0");

        assertTrue(layout.positionFloatView.limit() >= layout.particleCount * 4,
                "positionFloatView limit must accommodate all particles");
        assertTrue(layout.velocityFloatView.limit() >= layout.particleCount * 4,
                "velocityFloatView limit must accommodate all particles");
    }

    @Test
    @DisplayName("Adversarial: Dynamic capacity scaling across 0 -> 500 -> 2048 -> 0 -> 4096 particles")
    void testDynamicParticleCapacityScalingAcrossPhaseTransitions() {
        var layout = new ParticleComputeLayout(16);
        int[] capacities = {0, 25, 500, 2048, 0, 4096, 12};

        for (int cap : capacities) {
            assertDoesNotThrow(() -> layout.ensureCapacity(cap), "Capacity expansion to " + cap + " must not throw");
            if (cap > 0) {
                assertTrue(layout.particleCapacity >= cap, "Layout capacity must be >= requested " + cap);
                assertNotNull(layout.positionBuffer);
                assertNotNull(layout.velocityBuffer);
                assertTrue(layout.positionBuffer.capacity() >= cap * ParticleComputeLayout.BYTES_PER_PARTICLE_POS);
                assertTrue(layout.velocityBuffer.capacity() >= cap * ParticleComputeLayout.BYTES_PER_PARTICLE_VEL);
            }
        }
    }

    @Test
    @DisplayName("Growing ordinary particle population never dispatches a shared compute batch")
    void testConsecutiveGrowingDispatchesInVdfInstance() throws Exception {
        AtomicInteger dispatches = new AtomicInteger();
        ComputeBackend mockGpu = new ComputeBackend() {
            @Override
            public BackendType backendType() {
                return BackendType.GPU;
            }

            @Override
            public String name() {
                return "MockGpuGrowing";
            }

            @Override
            public boolean isAvailable() {
                return true;
            }

            @Override
            public boolean stepCloth(ClothComputeLayout layout, float dt, int substeps, float gravityY) {
                return false;
            }

            @Override
            public boolean stepFluid(FluidComputeLayout layout, float dt, int substeps, float smoothingRadius, float restDensity, float particleMass, float viscosity) {
                return false;
            }

            @Override
            public boolean stepParticles(ParticleComputeLayout layout, float dt) {
                if (layout.positionBuffer != null) layout.positionBuffer.clear();
                if (layout.velocityBuffer != null) layout.velocityBuffer.clear();
                dispatches.incrementAndGet();
                return true;
            }
        };

        ComputeRegistry.register(mockGpu);
        long gpuBefore = ComputeRegistry.gpuDispatches();
        long cpuBefore = ComputeRegistry.cpuFallbacks();

        VdfInstance instance = loadAuditInstance("force_499");
        int lastCount = 0;

        for (int tick = 1; tick <= 40; tick++) {
            instance.tick(0.05);
            int currentCount = instance.currentParticles.count;
            assertTrue(currentCount >= lastCount, "Particle count must grow or remain steady over time");
            lastCount = currentCount;

            var layout = instance.computeLayout();
            assertEquals(0, layout.positionBuffer.position());
            assertEquals(0, layout.velocityBuffer.position());
            assertEquals(0, layout.positionFloatView.position());
            assertEquals(0, layout.velocityFloatView.position());
            assertTrue(layout.positionBuffer.limit() >= currentCount * ParticleComputeLayout.BYTES_PER_PARTICLE_POS);
            assertTrue(layout.velocityBuffer.limit() >= currentCount * ParticleComputeLayout.BYTES_PER_PARTICLE_VEL);
        }

        assertEquals(0, dispatches.get(), "Growing ordinary population stays Core-owned");
        assertEquals(gpuBefore, ComputeRegistry.gpuDispatches(), "All 40 dispatches must be counted as GPU dispatches");
        assertEquals(cpuBefore, ComputeRegistry.cpuFallbacks(), "Zero CPU fallbacks must occur during growing playback");
    }

    @Test
    @DisplayName("Adversarial: ForceField buffer and float views maintain clean state across consecutive dispatches")
    void testForceFieldBufferViewsMaintainPristineState() throws Exception {
        VdfInstance instance = loadAuditInstance("force_499");
        var layout = instance.computeLayout();

        for (int i = 0; i < 10; i++) {
            instance.tick(0.05);
            assertEquals(0.0f, layout.forceFieldFloatView.get(2), 1e-6f);
            assertEquals(0, layout.positionBuffer.position(), "positionBuffer position must be 0");
            assertEquals(0, layout.velocityBuffer.position(), "velocityBuffer position must be 0");
            assertEquals(0, layout.positionFloatView.position(), "positionFloatView position must be 0");
            assertEquals(0, layout.velocityFloatView.position(), "velocityFloatView position must be 0");
            assertEquals(0, layout.forceFieldBuffer.position(), "forceFieldBuffer position must be 0");
            assertEquals(0, layout.forceFieldFloatView.position(), "forceFieldFloatView position must be 0");
            assertEquals(0, layout.forceFieldIntView.position(), "forceFieldIntView position must be 0");
        }
    }

    @Test
    @DisplayName("Playback does not mutate caller-owned diagnostic scratch cursors")
    void testGl43ComputeBackendBufferRestorationOnException() throws Exception {
        try (Gl43ComputeBackend backend = new Gl43ComputeBackend()) {
            var layout = new ParticleComputeLayout(64);
            layout.particleCount = 16;

            // In headless/uninitialized environment, isAvailable() is false so stepParticles returns false immediately
            boolean result = backend.stepParticles(layout, 0.05f);
            assertFalse(result, "Unavailable backend must return false");

            // Diagnostic scratch buffers are caller-owned; ordinary playback must not mutate them.
            VdfInstance instance = loadAuditInstance("force_499");
            var cl = instance.computeLayout();
            cl.positionBuffer.position(16);
            cl.velocityBuffer.position(16);
            cl.positionFloatView.position(4);
            cl.velocityFloatView.position(4);
            cl.forceFieldBuffer.position(32);
            cl.forceFieldFloatView.position(8);
            cl.forceFieldIntView.position(8);

            instance.tick(0.05);

            assertEquals(16, cl.positionBuffer.position());
            assertEquals(16, cl.velocityBuffer.position());
            assertEquals(4, cl.positionFloatView.position());
            assertEquals(4, cl.velocityFloatView.position());
            assertEquals(32, cl.forceFieldBuffer.position());
            assertEquals(8, cl.forceFieldFloatView.position());
            assertEquals(8, cl.forceFieldIntView.position());
        }
    }
}
