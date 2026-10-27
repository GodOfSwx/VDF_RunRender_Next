package dev.archetype.vfx.core.compute;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Global Registry and Execution Bridge for Simulation Compute Backends.
 * <p>
 * Decouples the Core engine from platform-specific GPU runtimes (e.g. RunRender OpenGL 4.3 / Vulkan Compute).
 * Automatically handles seamless fallback to {@link CpuFallbackComputeBackend} when GPU is unavailable,
 * disabled, or encounters a dispatch error.
 */
public final class ComputeRegistry {

    private static volatile ComputeBackend activeBackend = CpuFallbackComputeBackend.INSTANCE;
    private static final AtomicLong gpuDispatches = new AtomicLong();
    private static final AtomicLong fluidInvocations = new AtomicLong();
    private static final AtomicLong glDispatchCalls = new AtomicLong();
    private static final AtomicLong cpuFallbacks = new AtomicLong();

    private ComputeRegistry() {}

    /**
     * Registers a custom simulation compute backend (e.g. GPU compute shader backend from RunRender).
     */
    public static void register(ComputeBackend backend) {
        activeBackend = Objects.requireNonNullElse(backend, CpuFallbackComputeBackend.INSTANCE);
    }

    /**
     * Resets active backend to default CPU fallback.
     */
    public static void resetToCpu() {
        activeBackend = CpuFallbackComputeBackend.INSTANCE;
    }

    /**
     * Returns the active compute backend if available, or the CPU fallback backend.
     */
    public static ComputeBackend getActiveBackend() {
        ComputeBackend backend = activeBackend;
        if (backend == null || backend == CpuFallbackComputeBackend.INSTANCE) {
            return CpuFallbackComputeBackend.INSTANCE;
        }
        try {
            return backend.isAvailable() ? backend : CpuFallbackComputeBackend.INSTANCE;
        } catch (RuntimeException | LinkageError ignored) {
            return CpuFallbackComputeBackend.INSTANCE;
        }
    }

    public static ComputeBackend.BackendType getActiveBackendType() {
        try {
            return getActiveBackend().backendType();
        } catch (RuntimeException | LinkageError ignored) {
            return ComputeBackend.BackendType.CPU;
        }
    }

    /**
     * Returns currently registered active compute backend.
     */
    public static ComputeBackend activeBackend() {
        return activeBackend;
    }

    public static long gpuDispatches() {
        return gpuDispatches.get();
    }

    public static long fluidInvocations() {
        return fluidInvocations.get();
    }

    public static long glDispatchCalls() {
        return glDispatchCalls.get();
    }

    public static void recordGlDispatch() {
        glDispatchCalls.incrementAndGet();
    }

    public static void recordGlDispatches(int count) {
        if (count > 0) glDispatchCalls.addAndGet(count);
    }

    public static void resetMetrics() {
        gpuDispatches.set(0);
        fluidInvocations.set(0);
        glDispatchCalls.set(0);
        cpuFallbacks.set(0);
    }

    public static long cpuFallbacks() {
        return cpuFallbacks.get();
    }

    /**
     * Executes XPBD cloth simulation with automatic CPU fallback.
     */
    public static boolean stepCloth(ClothComputeLayout layout, float dt, int substeps, float gravityY) {
        if (layout == null) return true;
        synchronized (layout) {
            ComputeBackend backend = activeBackend;
            if (backend != CpuFallbackComputeBackend.INSTANCE) {
                try {
                    ComputeBackend.BackendType type = backend.backendType();
                    if (backend.isAvailable()) {
                        ClothComputeLayout staged = layout.stageDispatch();
                        if (backend.stepCloth(staged, dt, substeps, gravityY)) {
                            layout.commitDispatch(staged);
                            if (type == ComputeBackend.BackendType.GPU) gpuDispatches.incrementAndGet();
                            return true;
                        }
                    }
                } catch (RuntimeException | LinkageError ignored) {
                    // Recoverable backend/context errors. Authoritative buffers were never dispatched.
                }
                cpuFallbacks.incrementAndGet();
            }
            return CpuFallbackComputeBackend.INSTANCE.stepCloth(layout, dt, substeps, gravityY);
        }
    }

    /**
     * Executes SPH fluid simulation with automatic CPU fallback.
     */
    public static boolean stepFluid(FluidComputeLayout layout, float dt, int substeps, dev.archetype.vfx.core.SphFluidSpec spec) {
        if (layout == null) return true;
        if (spec == null) return false;
        synchronized (layout) {
            ComputeBackend backend = activeBackend;
            if (backend != CpuFallbackComputeBackend.INSTANCE) {
                try {
                    ComputeBackend.BackendType type = backend.backendType();
                    if (backend.isAvailable()) {
                        FluidComputeLayout staged = layout.stageDispatch();
                        if (backend.stepFluid(staged, dt, substeps, spec)) {
                            layout.commitDispatch(staged);
                            if (type == ComputeBackend.BackendType.GPU) {
                                gpuDispatches.incrementAndGet();
                                fluidInvocations.incrementAndGet();
                            }
                            return true;
                        }
                    }
                } catch (RuntimeException | LinkageError ignored) {
                }
                cpuFallbacks.incrementAndGet();
            }
            return CpuFallbackComputeBackend.INSTANCE.stepFluid(layout, dt, substeps, spec);
        }
    }

    public static boolean stepFluid(FluidComputeLayout layout, float dt, int substeps,
                                    float smoothingRadius, float restDensity, float particleMass, float viscosity) {
        if (layout == null) return true;
        synchronized (layout) {
            ComputeBackend backend = activeBackend;
            if (backend != CpuFallbackComputeBackend.INSTANCE) {
                try {
                    ComputeBackend.BackendType type = backend.backendType();
                    if (backend.isAvailable()) {
                        FluidComputeLayout staged = layout.stageDispatch();
                        if (backend.stepFluid(staged, dt, substeps, smoothingRadius, restDensity, particleMass, viscosity)) {
                            layout.commitDispatch(staged);
                            if (type == ComputeBackend.BackendType.GPU) {
                                gpuDispatches.incrementAndGet();
                                fluidInvocations.incrementAndGet();
                            }
                            return true;
                        }
                    }
                } catch (RuntimeException | LinkageError ignored) {
                    // Availability checks and dispatch/readback use the same recovery boundary.
                }
                cpuFallbacks.incrementAndGet();
            }
            return CpuFallbackComputeBackend.INSTANCE.stepFluid(layout, dt, substeps, smoothingRadius, restDensity, particleMass, viscosity);
        }
    }

    /**
     * Executes GPU particle simulation pass with automatic CPU fallback.
     */
    public static boolean stepParticles(ParticleComputeLayout layout, float dt) {
        return stepParticles(layout,dt,activeBackend);
    }
    /** Instance-selected backend without changing the process-wide registry. */
    public static boolean stepParticles(ParticleComputeLayout layout, float dt, ComputeBackend selectedBackend) {
        if (layout == null) return true;
        synchronized (layout) {
            ComputeBackend backend = selectedBackend == null ? CpuFallbackComputeBackend.INSTANCE : selectedBackend;
            if (backend != CpuFallbackComputeBackend.INSTANCE) {
                try {
                    ComputeBackend.BackendType type = backend.backendType();
                    if (backend.isAvailable()) {
                        ParticleComputeLayout staged = layout.stageDispatch();
                        if (backend.stepParticles(staged, dt)) {
                            layout.commitDispatch(staged);
                            if (type == ComputeBackend.BackendType.GPU) gpuDispatches.incrementAndGet();
                            return true;
                        }
                    }
                } catch (RuntimeException | LinkageError ignored) {
                    // Availability checks and dispatch/readback use the same recovery boundary.
                }
                cpuFallbacks.incrementAndGet();
            }
            return CpuFallbackComputeBackend.INSTANCE.stepParticles(layout, dt);
        }
    }
}

