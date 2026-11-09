package dev.vdfrunrender.render.compute;

import dev.archetype.vfx.core.compute.ComputeBackend;
import dev.archetype.vfx.core.compute.ComputeRegistry;
import dev.archetype.vfx.core.compute.CpuFallbackComputeBackend;
import dev.vdfrunrender.client.VdfRunRenderClient;
import dev.vdfrunrender.runtime.VdfDefinitionRegistry;
import net.neoforged.neoforge.event.GameShuttingDownEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Integration test verifying {@link Gl43ComputeBackend} lifecycle wiring in {@link VdfRunRenderClient},
 * registration with {@link ComputeRegistry}, shutdown cleanup, and headless environment fallback reporting.
 */
class ComputeBackendIntegrationTest {

    @BeforeEach
    @AfterEach
    void resetState() {
        ComputeRegistry.resetToCpu();
    }

    @Test
    @DisplayName("VdfRunRenderClient exposes a non-null Gl43ComputeBackend singleton")
    void testComputeBackendSingleton() {
        Gl43ComputeBackend backend = VdfRunRenderClient.computeBackend();
        assertNotNull(backend, "VdfRunRenderClient.computeBackend() must never be null");
        assertSame(backend, VdfRunRenderClient.computeBackend(), "computeBackend() must be a stable singleton");
        assertEquals(ComputeBackend.BackendType.GPU, backend.backendType(), "Must identify as GPU backend");
        assertEquals("OpenGL 4.3 Compute", backend.name(), "Name must match OpenGL 4.3 Compute");
    }

    @Test
    @DisplayName("Gl43ComputeBackend registration in headless test environment falls back to CPU")
    void testHeadlessRegistrationAndReporting() {
        Gl43ComputeBackend backend = VdfRunRenderClient.computeBackend();

        // In headless unit test environment without GL context:
        assertFalse(backend.checkGl43Supported(), "checkGl43Supported must report false in headless tests");
        assertFalse(backend.isAvailable(), "isAvailable must report false in headless tests");

        // Register client compute backend
        ComputeRegistry.register(backend);

        // Raw registered backend is the Gl43ComputeBackend singleton
        assertSame(backend, ComputeRegistry.activeBackend(),
                "activeBackend() must return registered Gl43ComputeBackend");

        // Effective active backend falls back seamlessly to CPU
        assertSame(CpuFallbackComputeBackend.INSTANCE, ComputeRegistry.getActiveBackend(),
                "getActiveBackend() must transparently fall back to CPU when GPU backend is unavailable");
        assertEquals(ComputeBackend.BackendType.CPU, ComputeRegistry.getActiveBackendType(),
                "getActiveBackendType() must report CPU when GPU backend is unavailable");
    }

    @Test
    @DisplayName("Client shutdown event safely cleans up resources and resets ComputeRegistry to CPU")
    void testClientShutdownLifecycle() {
        Gl43ComputeBackend backend = VdfRunRenderClient.computeBackend();
        ComputeRegistry.register(backend);
        assertSame(backend, ComputeRegistry.activeBackend());

        // Simulate GameShuttingDownEvent with an isolated owner: the real cleanup body runs,
        // without closing the process-wide registry that later tests still use.
        VdfRunRenderClient.GameEvents.shutdown(new GameShuttingDownEvent(), new VdfDefinitionRegistry());

        // ComputeRegistry must be reset to CPU
        assertSame(CpuFallbackComputeBackend.INSTANCE, ComputeRegistry.activeBackend(),
                "Shutdown must reset activeBackend() to CPU fallback");
        assertSame(CpuFallbackComputeBackend.INSTANCE, ComputeRegistry.getActiveBackend(),
                "Shutdown must reset getActiveBackend() to CPU fallback");
        assertEquals(ComputeBackend.BackendType.CPU, ComputeRegistry.getActiveBackendType(),
                "Shutdown must reset getActiveBackendType() to CPU");

        // Backend itself is closed and unavailable
        assertFalse(backend.isAvailable(), "Gl43ComputeBackend must be unavailable after shutdown");
    }

    @Test
    @DisplayName("ComputeBackend close can be invoked safely during world level transitions")
    void testWorldLevelTransitionTeardown() {
        Gl43ComputeBackend backend = VdfRunRenderClient.computeBackend();

        // Invoking close repeatedly (as triggered by world transitions) must be safe and idempotent
        assertDoesNotThrow(backend::close, "Backend close must succeed without exceptions");
        assertDoesNotThrow(backend::close, "Subsequent backend close must be idempotent");
        assertFalse(backend.isAvailable(), "Backend must remain unavailable after close in headless test");
    }

    @Test
    @DisplayName("Re-registration after shutdown restores registered reference cleanly")
    void testReRegistrationAfterShutdown() {
        Gl43ComputeBackend backend = VdfRunRenderClient.computeBackend();
        ComputeRegistry.register(backend);
        assertSame(backend, ComputeRegistry.activeBackend());

        // Trigger shutdown with an isolated owner (see testClientShutdownLifecycle)
        VdfRunRenderClient.GameEvents.shutdown(new GameShuttingDownEvent(), new VdfDefinitionRegistry());
        assertSame(CpuFallbackComputeBackend.INSTANCE, ComputeRegistry.activeBackend());

        // Re-register
        ComputeRegistry.register(backend);
        assertSame(backend, ComputeRegistry.activeBackend());
        assertSame(CpuFallbackComputeBackend.INSTANCE, ComputeRegistry.getActiveBackend());
        assertEquals(ComputeBackend.BackendType.CPU, ComputeRegistry.getActiveBackendType());
    }
}
