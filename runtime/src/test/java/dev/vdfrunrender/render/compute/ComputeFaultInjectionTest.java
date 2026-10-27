package dev.vdfrunrender.render.compute;

import dev.archetype.vfx.core.compute.ComputeBackend;
import dev.archetype.vfx.core.compute.ComputeRegistry;
import dev.archetype.vfx.core.compute.ClothComputeLayout;
import dev.archetype.vfx.core.compute.FluidComputeLayout;
import dev.archetype.vfx.core.compute.ParticleComputeLayout;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

/**
 * P3 gate split (ARCHITECTURE_DEBT_REPAIR_PLAN): the mid-dispatch fault-injection
 * and CPU-fallback hardening contract needs no OpenGL context and no wall-clock
 * timing, so it stays in the portable logic gate. Only the hardware benchmark
 * itself (FluidGpuBenchmarkTest, tag "gl") belongs to the GL/timing gate.
 */
class ComputeFaultInjectionTest {

    @BeforeEach
    void reset() {
        ComputeRegistry.resetToCpu();
        ComputeRegistry.resetMetrics();
    }

    @AfterEach
    void cleanup() {
        ComputeRegistry.resetToCpu();
        ComputeRegistry.resetMetrics();
    }

    @Test
    @DisplayName("R5.2: Mid-Dispatch Fault-Injection & Hardening - Automatic Recovery, 0 Dropped Frames, Valid Fallback Physics")
    void testMidDispatchFaultInjectionAndRecovery() {
        AtomicBoolean failNext = new AtomicBoolean(false);
        ComputeBackend failingGpu = new ComputeBackend() {
            @Override public BackendType backendType() { return BackendType.GPU; }
            @Override public String name() { return "FaultInjectionBackend"; }
            @Override public boolean isAvailable() { return true; }
            @Override public boolean stepCloth(ClothComputeLayout layout, float dt, int substeps, float gravityY) { return false; }
            @Override public boolean stepFluid(FluidComputeLayout layout, float dt, int substeps, float smoothingRadius, float restDensity, float particleMass, float viscosity) {
                if (failNext.get()) {
                    // Simulate partial corruption / crash mid-dispatch
                    layout.positionFloatView.put(0, Float.NaN);
                    throw new RuntimeException("Simulated GPU OpenGL Driver Timeout/Fault mid-dispatch!");
                }
                return true;
            }
            @Override public boolean stepParticles(ParticleComputeLayout layout, float dt) { return false; }
        };

        ComputeRegistry.register(failingGpu);

        int n = 64;
        FluidComputeLayout layout = new FluidComputeLayout(n);
        layout.particleCount = n;
        for (int i = 0; i < n; i++) {
            layout.positionFloatView.put(i * 4, 1.0f).put(i * 4 + 1, 5.0f).put(i * 4 + 2, 1.0f).put(i * 4 + 3, 1000f);
            layout.velocityFloatView.put(i * 4, 0f).put(i * 4 + 1, 0f).put(i * 4 + 2, 0f).put(i * 4 + 3, 0f);
        }

        // Frame 0: normal step
        assertTrue(ComputeRegistry.stepFluid(layout, 0.016f, 2, 0.35f, 1000f, 0.02f, 0.1f));

        // Frame 1: INJECT FAULT
        failNext.set(true);
        long fallbacksBefore = ComputeRegistry.cpuFallbacks();

        boolean recovered = ComputeRegistry.stepFluid(layout, 0.016f, 2, 0.35f, 1000f, 0.02f, 0.1f);
        assertTrue(recovered, "Simulation must recover seamlessly via CPU fallback");
        assertEquals(fallbacksBefore + 1, ComputeRegistry.cpuFallbacks(), "Fallback counter must increment by 1");

        // Verify authoritative layout is NOT corrupted by the staged crash
        float y0 = layout.positionFloatView.get(1);
        assertFalse(Float.isNaN(y0), "Particle Y position must never be corrupted by failed GPU dispatch");
        assertTrue(y0 < 5.0f, "Particle must continue falling under gravity during CPU fallback");
    }
}
