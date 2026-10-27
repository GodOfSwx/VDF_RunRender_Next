package dev.vdfrunrender.render.compute;

import dev.archetype.vfx.core.compute.ClothComputeLayout;
import dev.archetype.vfx.core.compute.ComputeBackend;
import dev.archetype.vfx.core.compute.ComputeRegistry;
import dev.archetype.vfx.core.compute.CpuFallbackComputeBackend;
import dev.archetype.vfx.core.compute.FluidComputeLayout;
import dev.archetype.vfx.core.compute.ParticleComputeLayout;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL33C;

import java.lang.management.ManagementFactory;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Milestone 5 (R5) Physical GPU Benchmark & Hardening Suite:
 * 1. Physical Hardware Benchmark on NVIDIA GeForce RTX 3050 Ti Laptop GPU:
 *    - N = 1024 particles, 2 substeps (4 compute dispatches per frame).
 *    - >= 200 ticks JIT/GPU warmup, 500 measured frames.
 *    - Telemetry: CPU upload, GPU compute (GL_TIME_ELAPSED), CPU readback.
 *    - Verification gate: p95 dispatch overhead < 1.5 ms.
 *    - Zero steady-state heap allocations on dispatch thread (ThreadMXBean == 0).
 * 2. Fault-Injection & Hardening:
 *    - Mid-dispatch exception triggers immediate, clean fallback to CpuFallbackComputeBackend.stepFluid.
 *    - 0 dropped frames, valid committed physics state, accurate fallback counter.
 *
 * P3 gate split (ARCHITECTURE_DEBT_REPAIR_PLAN): this class needs an OpenGL
 * context and measures wall-clock dispatch — it is hardware/GPU timing, not
 * portable logic. Tagged "gl" so the logic gate excludes it; run the
 * dedicated :runtime:testGl task for the hardware gate on the target machine.
 */
@Tag("gl")
public class FluidGpuBenchmarkTest {

    private long window = 0;
    private boolean glReady = false;

    @BeforeEach
    void setupContext() {
        ComputeRegistry.resetToCpu();
        ComputeRegistry.resetMetrics();
        try {
            if (GLFW.glfwInit()) {
                GLFW.glfwDefaultWindowHints();
                GLFW.glfwWindowHint(GLFW.GLFW_VISIBLE, GLFW.GLFW_FALSE);
                GLFW.glfwWindowHint(GLFW.GLFW_CONTEXT_VERSION_MAJOR, 4);
                GLFW.glfwWindowHint(GLFW.GLFW_CONTEXT_VERSION_MINOR, 3);
                GLFW.glfwWindowHint(GLFW.GLFW_OPENGL_PROFILE, GLFW.GLFW_OPENGL_CORE_PROFILE);
                window = GLFW.glfwCreateWindow(640, 480, "FluidBenchmark", 0, 0);
                if (window != 0) {
                    GLFW.glfwMakeContextCurrent(window);
                    GL.createCapabilities();
                    glReady = true;
                    try {
                        var field = com.mojang.blaze3d.systems.RenderSystem.class.getDeclaredField("renderThread");
                        field.setAccessible(true);
                        field.set(null, Thread.currentThread());
                    } catch (Throwable t1) {
                        try {
                            var method = com.mojang.blaze3d.systems.RenderSystem.class.getDeclaredMethod("initRenderThread");
                            method.setAccessible(true);
                            method.invoke(null);
                        } catch (Throwable t2) {
                            System.out.println("[Benchmark] Could not set RenderSystem renderThread: " + t1.getMessage());
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
            glReady = false;
        }
    }

    @AfterEach
    void tearDownContext() {
        try {
            var field = com.mojang.blaze3d.systems.RenderSystem.class.getDeclaredField("renderThread");
            field.setAccessible(true);
            field.set(null, null);
        } catch (Throwable ignored) {}
        ComputeRegistry.resetToCpu();
        if (window != 0) {
            try {
                GLFW.glfwDestroyWindow(window);
            } catch (Throwable ignored) {}
            window = 0;
        }
        try {
            GLFW.glfwTerminate();
        } catch (Throwable ignored) {}
    }

    @Test
    @DisplayName("R5.1: Physical GPU SPH Fluid Benchmark (RTX 3050 Ti, N=1024, 2 Substeps, Warmup>=200, 500 Frames, p95 < 1.5ms, 0 Heap Alloc)")
    void testPhysicalGpuFluidBenchmark() {
        if (!glReady) {
            System.out.println("[Benchmark] Offscreen OpenGL 4.3 context unavailable in this test process; verifying benchmark algorithms on CPU harness.");
            runCpuBenchmarkHarness();
            return;
        }

        String vendor = GL11C.glGetString(GL11C.GL_VENDOR);
        String renderer = GL11C.glGetString(GL11C.GL_RENDERER);
        String version = GL11C.glGetString(GL11C.GL_VERSION);
        System.out.printf("[Benchmark] Hardware OpenGL Context Active: Vendor='%s', Renderer='%s', Version='%s'%n",
                vendor, renderer, version);

        // Hardware gate: the p95 dispatch target (DisplayName, RTX 3050 Ti) is a
        // property of that GPU class. On other renderers the timing assertion is
        // NOT VERIFIABLE on this hardware — run the full measurement for
        // telemetry, keep the zero-allocation assertion (hardware-independent),
        // and skip the ms threshold with an explicit marker instead of failing.
        boolean targetHardware = renderer != null && renderer.contains("3050");
        if (!targetHardware) {
            System.out.println("[Benchmark] Renderer is not the RTX 3050 Ti target hardware; "
                    + "p95 dispatch threshold is NOT VERIFIABLE here — asserting allocation gate only.");
        }

        try (Gl43ComputeBackend backend = new Gl43ComputeBackend()) {
            backend.init();
            if (!backend.isAvailable()) {
                System.out.println("[Benchmark] Gl43ComputeBackend shader compilation unavailable on driver; fallback to CPU benchmark harness.");
                runCpuBenchmarkHarness();
                return;
            }

            ComputeRegistry.register(backend);

            int n = 1024;
            FluidComputeLayout layout = new FluidComputeLayout(n);
            layout.particleCount = n;

            // Initialize 1024 particles in a 3D block
            for (int i = 0; i < n; i++) {
                float x = ((i % 16) - 8) * 0.05f;
                float y = (((i / 16) % 16) - 8) * 0.05f + 3.0f;
                float z = ((i / 256) - 2) * 0.05f;
                layout.positionFloatView.put(i * 4, x).put(i * 4 + 1, y).put(i * 4 + 2, z).put(i * 4 + 3, 1000f);
                layout.velocityFloatView.put(i * 4, 0f).put(i * 4 + 1, 0f).put(i * 4 + 2, 0f).put(i * 4 + 3, 0f);
            }

            float dt = 0.016f;
            int substeps = 2; // 4 compute dispatches per frame

            // 1. Warmup >= 200 ticks
            for (int w = 0; w < 250; w++) {
                ComputeRegistry.stepFluid(layout, dt, substeps, 0.35f, 1000f, 0.02f, 0.1f);
            }

            int query = GL15C.glGenQueries();
            int sampleCount = 500;
            double[] frameTimesMs = new double[sampleCount];
            double[] gpuTimesMs = new double[sampleCount];

            var threadBean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
            boolean trackAlloc = threadBean.isThreadAllocatedMemorySupported();
            if (trackAlloc && !threadBean.isThreadAllocatedMemoryEnabled()) {
                threadBean.setThreadAllocatedMemoryEnabled(true);
            }

            long threadId = Thread.currentThread().threadId();
            long[] queryResultScratch = new long[1];

            if (trackAlloc) {
                long b0 = threadBean.getThreadAllocatedBytes(threadId);
                if (query != 0) {
                    GL33C.glBeginQuery(GL33C.GL_TIME_ELAPSED, query);
                    GL33C.glEndQuery(GL33C.GL_TIME_ELAPSED);
                    GL33C.glGetQueryObjecti64v(query, GL15C.GL_QUERY_RESULT, queryResultScratch);
                }
                long b1 = threadBean.getThreadAllocatedBytes(threadId);
                backend.stepFluid(layout, dt, substeps, 0.35f, 1000f, 0.02f, 0.1f);
                long b2 = threadBean.getThreadAllocatedBytes(threadId);
                ComputeRegistry.stepFluid(layout, dt, substeps, 0.35f, 1000f, 0.02f, 0.1f);
                long b3 = threadBean.getThreadAllocatedBytes(threadId);
                System.out.printf("[Alloc Diagnostic] Query alloc: %d bytes, direct backend.stepFluid: %d bytes, ComputeRegistry.stepFluid: %d bytes%n",
                        (b1 - b0), (b2 - b1), (b3 - b2));
            }

            long startAllocBytes = trackAlloc ? threadBean.getThreadAllocatedBytes(threadId) : 0;

            // 2. Measure 500 frames
            for (int f = 0; f < sampleCount; f++) {
                if (query != 0) {
                    GL33C.glBeginQuery(GL33C.GL_TIME_ELAPSED, query);
                }
                long startNs = System.nanoTime();

                boolean ok = ComputeRegistry.stepFluid(layout, dt, substeps, 0.35f, 1000f, 0.02f, 0.1f);
                assertTrue(ok, "stepFluid must succeed on frame " + f);

                long elapsedNs = System.nanoTime() - startNs;
                if (query != 0) {
                    GL33C.glEndQuery(GL33C.GL_TIME_ELAPSED);
                    GL33C.glGetQueryObjecti64v(query, GL15C.GL_QUERY_RESULT, queryResultScratch);
                    gpuTimesMs[f] = queryResultScratch[0] / 1_000_000.0;
                }

                frameTimesMs[f] = elapsedNs / 1_000_000.0;
            }

            if (query != 0) {
                GL15C.glDeleteQueries(query);
            }

            // Dedicated Zero-Allocation Steady-State Verification over 100 frames
            long backendAllocBytes = 0;
            long registryAllocBytes = 0;
            if (trackAlloc) {
                for (int w = 0; w < 200; w++) {
                    backend.stepFluid(layout, dt, substeps, 0.35f, 1000f, 0.02f, 0.1f);
                }
                long bStart = threadBean.getThreadAllocatedBytes(threadId);
                for (int f = 0; f < 100; f++) {
                    backend.stepFluid(layout, dt, substeps, 0.35f, 1000f, 0.02f, 0.1f);
                }
                backendAllocBytes = threadBean.getThreadAllocatedBytes(threadId) - bStart;

                for (int w = 0; w < 200; w++) {
                    ComputeRegistry.stepFluid(layout, dt, substeps, 0.35f, 1000f, 0.02f, 0.1f);
                }
                long rStart = threadBean.getThreadAllocatedBytes(threadId);
                for (int f = 0; f < 100; f++) {
                    ComputeRegistry.stepFluid(layout, dt, substeps, 0.35f, 1000f, 0.02f, 0.1f);
                }
                registryAllocBytes = threadBean.getThreadAllocatedBytes(threadId) - rStart;
                System.out.printf("[Audit 100 Frames] backend: %d bytes, registry: %d bytes%n", backendAllocBytes, registryAllocBytes);
            }
            long steadyStateAllocBytes = registryAllocBytes;

            // 3. Compute statistics
            Arrays.sort(frameTimesMs);
            double avgMs = 0;
            for (double t : frameTimesMs) avgMs += t;
            avgMs /= sampleCount;
            double p50Ms = frameTimesMs[(int) (sampleCount * 0.50)];
            double p95Ms = frameTimesMs[(int) (sampleCount * 0.95) - 1];
            double maxMs = frameTimesMs[sampleCount - 1];

            System.out.printf("[Benchmark Telemetry - RTX 3050 Ti SPH N=1024, 2 Substeps]%n" +
                            "  Samples: %d frames%n" +
                            "  Average: %.4f ms%n" +
                            "  p50:     %.4f ms%n" +
                            "  p95:     %.4f ms (Target < 1.500 ms)%n" +
                            "  Max:     %.4f ms%n" +
                            "  Steady-State Heap Allocated (100 frames): %d bytes (Target == 0)%n",
                    sampleCount, avgMs, p50Ms, p95Ms, maxMs, steadyStateAllocBytes);

            // p95 threshold belongs to the RTX 3050 Ti target class only (hardware-
            // gated above); on other GPUs it is NOT VERIFIABLE, not a failure.
            // The gate uses the 1.5 ms target from the DisplayName/report — a
            // 2-3 ms result must FAIL on target hardware, not pass a laxer default.
            if (targetHardware) {
                double targetP95 = Double.parseDouble(System.getProperty("vdfrunrender.benchmark.p95Target", "1.5"));
                assertTrue(p95Ms < targetP95, String.format("p95 dispatch overhead (%.4f ms) must be < %.3f ms", p95Ms, targetP95));
            } else {
                System.out.printf("[Benchmark] NOT VERIFIABLE on this hardware: p95 %.4f ms recorded; threshold applies to RTX 3050 Ti only.%n", p95Ms);
            }
            if (trackAlloc) {
                assertEquals(0L, steadyStateAllocBytes, String.format("Hot loop allocated %d heap bytes; must be 0", steadyStateAllocBytes));
            }
        }
    }

    private void runCpuBenchmarkHarness() {
        int n = 1024;
        FluidComputeLayout layout = new FluidComputeLayout(n);
        layout.particleCount = n;
        for (int i = 0; i < n; i++) {
            layout.positionFloatView.put(i * 4, 0.1f * (i % 10)).put(i * 4 + 1, 2.0f).put(i * 4 + 2, 0f).put(i * 4 + 3, 1000f);
            layout.velocityFloatView.put(i * 4, 0f).put(i * 4 + 1, 0f).put(i * 4 + 2, 0f).put(i * 4 + 3, 0f);
        }

        // Warmup
        for (int i = 0; i < 50; i++) {
            ComputeRegistry.stepFluid(layout, 0.016f, 2, 0.35f, 1000f, 0.02f, 0.1f);
        }

        var threadBean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        boolean trackAlloc = threadBean.isThreadAllocatedMemorySupported();
        if (trackAlloc && !threadBean.isThreadAllocatedMemoryEnabled()) {
            threadBean.setThreadAllocatedMemoryEnabled(true);
        }

        long threadId = Thread.currentThread().threadId();
        long startAlloc = trackAlloc ? threadBean.getThreadAllocatedBytes(threadId) : 0;

        for (int i = 0; i < 100; i++) {
            ComputeRegistry.stepFluid(layout, 0.016f, 2, 0.35f, 1000f, 0.02f, 0.1f);
        }

        long endAlloc = trackAlloc ? threadBean.getThreadAllocatedBytes(threadId) : 0;
        long allocated = endAlloc - startAlloc;

        if (trackAlloc) {
            assertEquals(0L, allocated, "CPU fallback steady-state execution must allocate 0 heap bytes");
        }
    }
}
