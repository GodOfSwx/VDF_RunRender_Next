package dev.vdfrunrender.render.compute;

import dev.archetype.vfx.core.DivergenceFreeTurbulence;
import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.compute.ClothComputeLayout;
import dev.archetype.vfx.core.compute.ComputeBackend;
import dev.archetype.vfx.core.compute.ComputeRegistry;
import dev.archetype.vfx.core.compute.FluidComputeLayout;
import dev.archetype.vfx.core.compute.ParticleComputeLayout;
import dev.archetype.vfx.core.SphFluidSpec;
import dev.archetype.vfx.core.compute.CpuFallbackComputeBackend;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Empirical challenger test suite for {@link Gl43ComputeBackend}.
 * Verifies contract semantics, std430 layout math, uniform indexing, fallback safety, and teardown idempotency.
 */
class Gl43ComputeBackendVerificationTest {

    @AfterEach
    void tearDown() {
        ComputeRegistry.resetToCpu();
    }

    @Test
    @DisplayName("Gl43ComputeBackend metadata and unsupported pass contracts")
    void testBackendMetadataAndUnsupportedPasses() {
        try (Gl43ComputeBackend backend = new Gl43ComputeBackend()) {
            assertEquals(ComputeBackend.BackendType.GPU, backend.backendType(), "Must identify as GPU backend");
            assertEquals("OpenGL 4.3 Compute", backend.name(), "Backend name must match specification");

            // Cloth and Fluid passes must return false for automatic CPU fallback
            ClothComputeLayout clothLayout = new ClothComputeLayout();
            assertFalse(backend.stepCloth(clothLayout, 0.016f, 4, -9.81f),
                    "stepCloth on GPU must return false to trigger CPU fallback");

            FluidComputeLayout fluidLayout = new FluidComputeLayout(64);
            assertFalse(backend.stepFluid(fluidLayout, 0.016f, 2, 1.0f, 1000f, 1.0f, 0.1f),
                    "stepFluid on GPU must return false to trigger CPU fallback");
        }
    }

    @Test
    @DisplayName("Gl43ComputeBackend headless availability and edge case inputs")
    void testHeadlessAvailabilityAndEdgeCases() {
        try (Gl43ComputeBackend backend = new Gl43ComputeBackend()) {
            // Headless / non-render-thread unit test execution
            assertFalse(backend.checkGl43Supported(), "checkGl43Supported must return false without active GL context");
            assertFalse(backend.isAvailable(), "isAvailable must return false without render thread and GL 4.3 context");

            // Edge cases in stepParticles:
            // 1. null layout -> returns true (no-op)
            assertTrue(backend.stepParticles(null, 0.016f), "Null layout must be a safe no-op returning true");

            var layout = new ParticleComputeLayout(64);

            // 2. particleCount == 0 -> returns true (no-op)
            layout.particleCount = 0;
            assertTrue(backend.stepParticles(layout, 0.016f), "Zero particleCount must return true");

            // 3. dt <= 0 -> returns true (no-op)
            layout.particleCount = 10;
            assertTrue(backend.stepParticles(layout, 0.0f), "Zero dt must return true");
            assertTrue(backend.stepParticles(layout, -0.016f), "Negative dt must return true");

            // 4. particleCount < 0 -> returns false (invalid state)
            layout.particleCount = -5;
            assertFalse(backend.stepParticles(layout, 0.016f), "Negative particleCount must return false");

            // 5. Valid particleCount with unavailable GPU -> returns false (delegating to CPU fallback)
            layout.particleCount = 10;
            assertFalse(backend.stepParticles(layout, 0.016f), "Valid layout on unavailable GPU must return false");
        }
    }

    @Test
    @DisplayName("Gl43ComputeBackend seamless CPU fallback via ComputeRegistry")
    void testComputeRegistrySeamlessFallback() {
        try (Gl43ComputeBackend backend = new Gl43ComputeBackend()) {
            ComputeRegistry.register(backend);
            assertSame(backend, ComputeRegistry.activeBackend());

            var layout = new ParticleComputeLayout(128);
            layout.particleCount = 64;

            // Initialize particles at y = 0
            layout.positionFloatView.position(0);
            layout.velocityFloatView.position(0);
            for (int i = 0; i < 64; i++) {
                layout.positionFloatView.put(0.0f).put(0.0f).put(0.0f).put(0.1f);
                layout.velocityFloatView.put(0.0f).put(0.0f).put(0.0f).put(5.0f);
            }

            // Apply gravity / base acceleration in +Y
            layout.accelerationY = 10.0f;

            long fallbacksBefore = ComputeRegistry.cpuFallbacks();

            // Execute compute step
            boolean ok = ComputeRegistry.stepParticles(layout, 0.1f);
            assertTrue(ok, "ComputeRegistry must succeed via CPU fallback");

            long fallbacksAfter = ComputeRegistry.cpuFallbacks();
            assertEquals(fallbacksBefore + 1, fallbacksAfter, "CPU fallbacks counter must increment on fallback");

            // Verify particles were actually simulated by CPU fallback
            layout.positionFloatView.position(0);
            layout.velocityFloatView.position(0);

            float vy0 = layout.velocityFloatView.get(1); // velY of particle 0
            float py0 = layout.positionFloatView.get(1); // posY of particle 0

            assertTrue(vy0 > 0.0f, "Particle velY must be positive after acceleration");
            assertTrue(py0 > 0.0f, "Particle posY must be positive after simulation");
        }
    }

    @Test
    @DisplayName("std430 layout math, struct sizes, and field seed offset verification")
    void testStd430LayoutMathAndUniformPhaseIndexing() {
        assertEquals(16, ParticleComputeLayout.BYTES_PER_PARTICLE_POS, "vec4 posAge is 16 bytes in std430");
        assertEquals(16, ParticleComputeLayout.BYTES_PER_PARTICLE_VEL, "vec4 velLife is 16 bytes in std430");
        assertEquals(48, ParticleComputeLayout.BYTES_PER_FIELD_STRUCT, "ForceField struct (3x vec4) is 48 bytes in std430");
        assertEquals(16, ParticleComputeLayout.HEADER_BYTES, "Header (uint + 3 floats) is 16 bytes in std430");
        assertEquals(1552, ParticleComputeLayout.FORCE_FIELD_BUFFER_BYTES,
                "ForceFieldBuffer is 16 + 32 * 48 = 1552 bytes in std430");

        var layout = new ParticleComputeLayout(32);

        // Verify force field seed indexing for all 32 fields
        // In packForceFields: header has 4 ints/floats.
        // Each field struct has 12 ints/floats.
        // Field f's seed is at int view index: 4 + f * 12 + 11.
        for (int f = 0; f < ParticleComputeLayout.MAX_FORCE_FIELDS; f++) {
            int expectedSeedIdx = 4 + f * 12 + 11;
            int byteOffset = expectedSeedIdx * 4;

            // Offset must be within the 1552 byte buffer
            assertTrue(byteOffset + 4 <= ParticleComputeLayout.FORCE_FIELD_BUFFER_BYTES,
                    "Seed index " + expectedSeedIdx + " must be within buffer bounds");

            // Struct index check
            int structStartByte = 16 + f * 48;
            int seedByteInStruct = structStartByte + 44; // 11 floats into struct = 44 bytes
            assertEquals(seedByteInStruct, byteOffset,
                    "Seed byte offset must match std430 axisSeed.w position");
        }

        // Verify phase calculation consistency across axes
        int[] testSeeds = { 0, 1, 42, -999, 123456789, Integer.MIN_VALUE, Integer.MAX_VALUE };
        for (int seed : testSeeds) {
            double p0 = DivergenceFreeTurbulence.phase(seed, 0);
            double p1 = DivergenceFreeTurbulence.phase(seed, 1);
            double p2 = DivergenceFreeTurbulence.phase(seed, 2);

            assertFalse(Double.isNaN(p0));
            assertFalse(Double.isNaN(p1));
            assertFalse(Double.isNaN(p2));

            // Phases are angles in [0, 2pi)
            assertTrue(p0 >= 0.0 && p0 < 2 * Math.PI + 1e-9);
            assertTrue(p1 >= 0.0 && p1 < 2 * Math.PI + 1e-9);
            assertTrue(p2 >= 0.0 && p2 < 2 * Math.PI + 1e-9);
        }
    }

    @Test
    @DisplayName("Gl43ComputeBackend lifecycle teardown idempotency")
    void testLifecycleTeardownSafety() {
        Gl43ComputeBackend backend = new Gl43ComputeBackend();
        assertFalse(backend.isAvailable());

        // Repeated close calls must be safe and idempotent
        assertDoesNotThrow(backend::close, "First close must succeed cleanly");
        assertDoesNotThrow(backend::close, "Subsequent close must be idempotent");
        assertFalse(backend.isAvailable(), "Must remain unavailable after close");
    }

    @Test
    @DisplayName("Gl43ComputeBackend refuses unsupported solvers (PBF, surface tension)")
    void testGl43ComputeBackendUnsupportedRefusal() {
        try (Gl43ComputeBackend backend = new Gl43ComputeBackend()) {
            var layout = new FluidComputeLayout(8);
            layout.particleCount = 8;
            var pbfSpec = new SphFluidSpec(0.45, 0.02, 1000.0, 4.0, 0.1, 0.005, 0.0, SphFluidSpec.Solver.PBF, 4, 1e-5, 0.0);
            assertFalse(backend.stepFluid(layout, 0.005f, 1, pbfSpec),
                    "Gl43ComputeBackend must return false for PBF solver to delegate to CPU fallback");
            var tensionSpec = new SphFluidSpec(0.45, 0.02, 1000.0, 4.0, 0.1, 0.005, 10.0, SphFluidSpec.Solver.WCSPH, 1, 1e-5, 0.0);
            assertFalse(backend.stepFluid(layout, 0.005f, 1, tensionSpec),
                    "Gl43ComputeBackend must return false for surface tension > 0 to delegate to CPU fallback");
        }
    }

    @Test
    @DisplayName("Gl43 accepts only viscosity-free WCSPH in the complete fluid specification")
    void completeFluidSpecCapabilityRejectsViscosityWithoutAnOpenGlContext() {
        var zeroViscosity = new SphFluidSpec(0.45, 0.02, 1000.0, 4.0, 0.0, 0.005,
                0.0, SphFluidSpec.Solver.WCSPH, 1, 1e-5, 0.0);
        var viscous = new SphFluidSpec(0.45, 0.02, 1000.0, 4.0, 0.1, 0.005,
                0.0, SphFluidSpec.Solver.WCSPH, 1, 1e-5, 0.0);
        var minimallyViscous = new SphFluidSpec(0.45, 0.02, 1000.0, 4.0, Double.MIN_VALUE, 0.005,
                0.0, SphFluidSpec.Solver.WCSPH, 1, 1e-5, 0.0);
        var pbf = new SphFluidSpec(0.45, 0.02, 1000.0, 4.0, 0.0, 0.005,
                0.0, SphFluidSpec.Solver.PBF, 1, 1e-5, 0.0);
        var surfaceTension = new SphFluidSpec(0.45, 0.02, 1000.0, 4.0, 0.0, 0.005,
                10.0, SphFluidSpec.Solver.WCSPH, 1, 1e-5, 0.0);

        assertTrue(Gl43ComputeBackend.supportsFluidSpec(zeroViscosity),
                "Zero-viscosity WCSPH remains eligible for the existing GPU path");
        assertFalse(Gl43ComputeBackend.supportsFluidSpec(viscous),
                "Viscosity must be refused before checking GL availability so the registry uses CPU semantics");
        assertFalse(Gl43ComputeBackend.supportsFluidSpec(minimallyViscous),
                "Every positive viscosity must be refused, even if conversion to float would round it to zero");
        assertFalse(Gl43ComputeBackend.supportsFluidSpec(pbf), "PBF remains unsupported by this GPU kernel");
        assertFalse(Gl43ComputeBackend.supportsFluidSpec(surfaceTension),
                "Surface tension remains unsupported by this GPU kernel");
    }

    @Test
    @DisplayName("Viscous full-spec refusal leaves caller buffers untouched and registry falls back exactly to CPU")
    void viscousFullSpecRefusalFallsBackToDirectCpuResult() {
        var viscous = new SphFluidSpec(0.45, 0.02, 1000.0, 4.0, 0.1, 0.005,
                0.0, SphFluidSpec.Solver.WCSPH, 1, 1e-5, 0.0);
        FluidComputeLayout refusalLayout = fluidFixture();
        float[] initialPositions = readActive(refusalLayout.positionFloatView, refusalLayout.particleCount * 4);
        float[] initialVelocities = readActive(refusalLayout.velocityFloatView, refusalLayout.particleCount * 4);
        try (Gl43ComputeBackend backend = new Gl43ComputeBackend()) {
            assertFalse(backend.stepFluid(refusalLayout, 0.005f, 1, viscous));
        }
        assertArrayEquals(initialPositions,
                readActive(refusalLayout.positionFloatView, refusalLayout.particleCount * 4),
                "A refused full-spec dispatch must leave caller positions, density, and buffer contents unchanged");
        assertArrayEquals(initialVelocities,
                readActive(refusalLayout.velocityFloatView, refusalLayout.particleCount * 4),
                "A refused full-spec dispatch must leave caller velocities and pressure unchanged");

        FluidComputeLayout expectedCpu = fluidFixture();
        FluidComputeLayout registryLayout = fluidFixture();
        assertTrue(CpuFallbackComputeBackend.INSTANCE.stepFluid(expectedCpu, 0.005f, 1, viscous));

        try (Gl43ComputeBackend gl = new Gl43ComputeBackend()) {
            ComputeBackend availableGpuThatRefusesViscosity = new ComputeBackend() {
                @Override public BackendType backendType() { return BackendType.GPU; }
                @Override public String name() { return "test GPU spec adapter"; }
                @Override public boolean isAvailable() { return true; }
                @Override public boolean stepCloth(ClothComputeLayout layout, float dt, int substeps, float gravityY) {
                    return false;
                }
                @Override public boolean stepFluid(FluidComputeLayout layout, float dt, int substeps,
                                                   float smoothingRadius, float restDensity, float particleMass, float viscosity) {
                    return false;
                }
                @Override public boolean stepFluid(FluidComputeLayout layout, float dt, int substeps, SphFluidSpec spec) {
                    // A failed backend may have written only its staged copy; the registry must discard it.
                    layout.positionFloatView.put(0, 12345.0f);
                    layout.velocityFloatView.put(0, -12345.0f);
                    return gl.stepFluid(layout, dt, substeps, spec);
                }
                @Override public boolean stepParticles(ParticleComputeLayout layout, float dt) { return false; }
            };
            ComputeRegistry.resetMetrics();
            ComputeRegistry.register(availableGpuThatRefusesViscosity);
            assertTrue(ComputeRegistry.stepFluid(registryLayout, 0.005f, 1, viscous));
        }

        assertArrayEquals(readActive(expectedCpu.positionFloatView, expectedCpu.particleCount * 4),
                readActive(registryLayout.positionFloatView, registryLayout.particleCount * 4), 0.0f,
                "Registry CPU fallback positions and densities must match a direct CPU step exactly");
        assertArrayEquals(readActive(expectedCpu.velocityFloatView, expectedCpu.particleCount * 4),
                readActive(registryLayout.velocityFloatView, registryLayout.particleCount * 4), 0.0f,
                "Registry CPU fallback velocities and pressures must match a direct CPU step exactly");
        assertEquals(1, ComputeRegistry.cpuFallbacks(), "Refused viscosity configuration must count one CPU fallback");
        assertEquals(0, ComputeRegistry.gpuDispatches(), "A refused spec must not count a GPU dispatch");
        assertEquals(0, ComputeRegistry.fluidInvocations(), "A refused spec must not count a GPU fluid invocation");
        assertEquals(0, ComputeRegistry.glDispatchCalls(), "Refusal occurs before any GL dispatch");
    }

    private static FluidComputeLayout fluidFixture() {
        FluidComputeLayout layout = new FluidComputeLayout(8);
        layout.particleCount = 4;
        float[] posX = {-0.12f, 0.0f, 0.12f, 0.02f};
        float[] posY = {0.01f, 0.0f, -0.02f, 0.13f};
        float[] posZ = {0.0f, 0.02f, -0.01f, 0.04f};
        float[] velX = {0.2f, -0.1f, 0.0f, 0.05f};
        float[] velY = {0.0f, 0.1f, -0.05f, 0.02f};
        float[] velZ = {1.0f, -0.5f, 0.25f, -0.1f};
        layout.pack(posX, posY, posZ, velX, velY, velZ, layout.particleCount);
        return layout;
    }

    private static float[] readActive(java.nio.FloatBuffer buffer, int length) {
        float[] values = new float[length];
        for (int i = 0; i < length; i++) values[i] = buffer.get(i);
        return values;
    }
}
