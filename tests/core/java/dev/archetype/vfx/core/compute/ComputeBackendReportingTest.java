package dev.archetype.vfx.core.compute;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests verifying active compute backend reporting, dynamic availability transitions,
 * and transparent CPU fallback in {@link ComputeRegistry}.
 */
class ComputeBackendReportingTest {

    @BeforeEach
    @AfterEach
    void resetRegistry() {
        ComputeRegistry.resetToCpu();
    }

    @Test
    @DisplayName("Default registry state reports CpuFallbackComputeBackend and CPU type")
    void testDefaultBackendIsCpuFallback() {
        assertSame(CpuFallbackComputeBackend.INSTANCE, ComputeRegistry.activeBackend(),
                "activeBackend() must default to CpuFallbackComputeBackend.INSTANCE");
        assertSame(CpuFallbackComputeBackend.INSTANCE, ComputeRegistry.getActiveBackend(),
                "getActiveBackend() must default to CpuFallbackComputeBackend.INSTANCE");
        assertEquals(ComputeBackend.BackendType.CPU, ComputeRegistry.getActiveBackendType(),
                "getActiveBackendType() must default to CPU");
    }

    @Test
    @DisplayName("Available GPU backend is reported by getActiveBackend() and getActiveBackendType()")
    void testAvailableGpuBackendReporting() {
        TestComputeBackend gpuBackend = new TestComputeBackend(ComputeBackend.BackendType.GPU, "TestGPU", true);
        ComputeRegistry.register(gpuBackend);

        assertSame(gpuBackend, ComputeRegistry.activeBackend(),
                "activeBackend() must return the registered backend");
        assertSame(gpuBackend, ComputeRegistry.getActiveBackend(),
                "getActiveBackend() must return the available GPU backend");
        assertEquals(ComputeBackend.BackendType.GPU, ComputeRegistry.getActiveBackendType(),
                "getActiveBackendType() must report GPU when backend is available");
    }

    @Test
    @DisplayName("Unavailable GPU backend transparently falls back to CPU backend")
    void testUnavailableGpuBackendFallsBackToCpu() {
        TestComputeBackend unavailableGpu = new TestComputeBackend(ComputeBackend.BackendType.GPU, "UnavailableGPU", false);
        ComputeRegistry.register(unavailableGpu);

        assertSame(unavailableGpu, ComputeRegistry.activeBackend(),
                "activeBackend() returns registered backend regardless of availability");
        assertSame(CpuFallbackComputeBackend.INSTANCE, ComputeRegistry.getActiveBackend(),
                "getActiveBackend() must fall back to CpuFallbackComputeBackend when backend is unavailable");
        assertEquals(ComputeBackend.BackendType.CPU, ComputeRegistry.getActiveBackendType(),
                "getActiveBackendType() must fall back to CPU when backend is unavailable");
    }

    @Test
    @DisplayName("Dynamic availability transitions dynamically toggle active backend and type")
    void testDynamicAvailabilityTransitions() {
        TestComputeBackend dynamicBackend = new TestComputeBackend(ComputeBackend.BackendType.GPU, "DynamicGPU", true);
        ComputeRegistry.register(dynamicBackend);

        // Initially available
        assertSame(dynamicBackend, ComputeRegistry.getActiveBackend());
        assertEquals(ComputeBackend.BackendType.GPU, ComputeRegistry.getActiveBackendType());

        // Becomes unavailable (e.g. context lost or level unload)
        dynamicBackend.setAvailable(false);
        assertSame(CpuFallbackComputeBackend.INSTANCE, ComputeRegistry.getActiveBackend(),
                "Must immediately fall back to CPU when availability drops to false");
        assertEquals(ComputeBackend.BackendType.CPU, ComputeRegistry.getActiveBackendType());

        // Restores availability (e.g. context reinitialized)
        dynamicBackend.setAvailable(true);
        assertSame(dynamicBackend, ComputeRegistry.getActiveBackend(),
                "Must restore GPU backend when availability returns to true");
        assertEquals(ComputeBackend.BackendType.GPU, ComputeRegistry.getActiveBackendType());
    }

    @Test
    @DisplayName("Registering null defaults to CpuFallbackComputeBackend and CPU type")
    void testRegisterNullDefaultsToCpuFallback() {
        TestComputeBackend gpuBackend = new TestComputeBackend(ComputeBackend.BackendType.GPU, "TestGPU", true);
        ComputeRegistry.register(gpuBackend);
        assertSame(gpuBackend, ComputeRegistry.getActiveBackend());

        ComputeRegistry.register(null);
        assertSame(CpuFallbackComputeBackend.INSTANCE, ComputeRegistry.activeBackend());
        assertSame(CpuFallbackComputeBackend.INSTANCE, ComputeRegistry.getActiveBackend());
        assertEquals(ComputeBackend.BackendType.CPU, ComputeRegistry.getActiveBackendType());
    }

    @Test
    @DisplayName("resetToCpu restores default CPU fallback backend")
    void testResetToCpu() {
        TestComputeBackend gpuBackend = new TestComputeBackend(ComputeBackend.BackendType.GPU, "TestGPU", true);
        ComputeRegistry.register(gpuBackend);
        assertSame(gpuBackend, ComputeRegistry.getActiveBackend());
        assertEquals(ComputeBackend.BackendType.GPU, ComputeRegistry.getActiveBackendType());

        ComputeRegistry.resetToCpu();
        assertSame(CpuFallbackComputeBackend.INSTANCE, ComputeRegistry.activeBackend());
        assertSame(CpuFallbackComputeBackend.INSTANCE, ComputeRegistry.getActiveBackend());
        assertEquals(ComputeBackend.BackendType.CPU, ComputeRegistry.getActiveBackendType());
    }

    private static final class TestComputeBackend implements ComputeBackend {
        private final BackendType type;
        private final String name;
        private volatile boolean available;

        TestComputeBackend(BackendType type, String name, boolean available) {
            this.type = type;
            this.name = name;
            this.available = available;
        }

        void setAvailable(boolean available) {
            this.available = available;
        }

        @Override
        public BackendType backendType() {
            return type;
        }

        @Override
        public String name() {
            return name;
        }

        @Override
        public boolean isAvailable() {
            return available;
        }

        @Override
        public boolean stepCloth(ClothComputeLayout layout, float dt, int substeps, float gravityY) {
            return false;
        }

        @Override
        public boolean stepFluid(FluidComputeLayout layout, float dt, int substeps,
                                 float smoothingRadius, float restDensity, float particleMass, float viscosity) {
            return false;
        }

        @Override
        public boolean stepParticles(ParticleComputeLayout layout, float dt) {
            return false;
        }
    }
}
