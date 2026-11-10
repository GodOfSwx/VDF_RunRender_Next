package dev.archetype.vfx.core.compute;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.*;

class ComputePipelineTest {

    @BeforeEach
    @AfterEach
    void resetRegistry() {
        ComputeRegistry.resetToCpu();
    }

    @Test
    void testComputeBufferLayoutAlignment() {
        assertEquals(0, ComputeBufferLayout.align(0, 16));
        assertEquals(16, ComputeBufferLayout.align(1, 16));
        assertEquals(16, ComputeBufferLayout.align(16, 16));
        assertEquals(32, ComputeBufferLayout.align(17, 16));

        ByteBuffer buf = ComputeBufferLayout.allocateDirectBuffer(128);
        assertTrue(buf.isDirect());
        assertEquals(128, buf.capacity());
    }

    @Test
    void testClothComputeLayoutPackUnpack() {
        ClothComputeLayout layout = new ClothComputeLayout(16, 16, 16);

        double[] px = {0, 1};
        double[] py = {2, 3};
        double[] pz = {4, 5};
        double[] prevX = {0, 1};
        double[] prevY = {2, 3};
        double[] prevZ = {4, 5};
        double[] vx = {0.1, 0.2};
        double[] vy = {0.3, 0.4};
        double[] vz = {0.5, 0.6};
        double[] invMass = {0.0, 1.0}; // vertex 0 pinned

        layout.packVertices(px, py, pz, prevX, prevY, prevZ, vx, vy, vz, invMass, 2);
        assertEquals(2, layout.vertexCount);

        int[] v1 = {0};
        int[] v2 = {1};
        double[] restLen = {1.5};
        layout.packDistanceConstraints(v1, v2, restLen, 0.001, 1);
        assertEquals(1, layout.distanceConstraintCount);

        double[] outPx = new double[2];
        double[] outPy = new double[2];
        double[] outPz = new double[2];
        double[] outVx = new double[2];
        double[] outVy = new double[2];
        double[] outVz = new double[2];

        layout.unpackVertices(outPx, outPy, outPz, outVx, outVy, outVz, 2);
        assertEquals(0.0, outPx[0], 1e-5);
        assertEquals(1.0, outPx[1], 1e-5);
        assertEquals(2.0, outPy[0], 1e-5);
        assertEquals(3.0, outPy[1], 1e-5);
        assertEquals(0.1, outVx[0], 1e-5);
        assertEquals(0.4, outVy[1], 1e-5);
    }

    @Test
    void testFluidComputeLayoutPackUnpack() {
        FluidComputeLayout layout = new FluidComputeLayout(32);

        float[] px = {1.0f, 2.0f};
        float[] py = {3.0f, 4.0f};
        float[] pz = {5.0f, 6.0f};
        float[] vx = {0.1f, 0.2f};
        float[] vy = {-0.3f, -0.4f};
        float[] vz = {0.5f, 0.6f};

        layout.pack(px, py, pz, vx, vy, vz, 2);
        assertEquals(2, layout.particleCount);

        float[] outPx = new float[2];
        float[] outPy = new float[2];
        float[] outPz = new float[2];
        float[] outVx = new float[2];
        float[] outVy = new float[2];
        float[] outVz = new float[2];

        layout.unpack(outPx, outPy, outPz, outVx, outVy, outVz, 2);
        assertEquals(1.0f, outPx[0], 1e-5f);
        assertEquals(4.0f, outPy[1], 1e-5f);
        assertEquals(-0.3f, outVy[0], 1e-5f);
    }

    @Test
    void testCpuClothStepSimulation() {
        ClothComputeLayout layout = new ClothComputeLayout(2, 1, 0);

        // Two vertices: vertex 0 pinned at (0, 2, 0), vertex 1 free at (0, 1, 0)
        double[] px = {0, 0};
        double[] py = {2, 1};
        double[] pz = {0, 0};
        double[] prevX = {0, 0};
        double[] prevY = {2, 1};
        double[] prevZ = {0, 0};
        double[] vx = {0, 0};
        double[] vy = {0, 0};
        double[] vz = {0, 0};
        double[] invMass = {0.0, 1.0}; // Vertex 0 is pinned

        layout.packVertices(px, py, pz, prevX, prevY, prevZ, vx, vy, vz, invMass, 2);
        layout.packDistanceConstraints(new int[]{0}, new int[]{1}, new double[]{1.0}, 0.0, 1);

        // Step simulation for 10 ticks
        for (int i = 0; i < 10; i++) {
            boolean success = ComputeRegistry.stepCloth(layout, 0.01f, 4, -9.81f);
            assertTrue(success);
        }

        layout.unpackVertices(px, py, pz, vx, vy, vz, 2);

        // Vertex 0 should remain fixed at (0, 2, 0)
        assertEquals(0.0, px[0], 1e-4);
        assertEquals(2.0, py[0], 1e-4);
        assertEquals(0.0, pz[0], 1e-4);

        // Distance between vertex 0 and 1 should remain ~ 1.0 (rest length)
        double dist = Math.sqrt((px[0]-px[1])*(px[0]-px[1]) + (py[0]-py[1])*(py[0]-py[1]) + (pz[0]-pz[1])*(pz[0]-pz[1]));
        assertEquals(1.0, dist, 0.05, "Distance constraint must maintain rest length");
    }

    @Test
    void testCpuFluidStepSimulation() {
        FluidComputeLayout layout = new FluidComputeLayout(16);

        // 4 fluid particles close to each other
        float[] px = {0.0f, 0.05f, 0.0f, 0.05f};
        float[] py = {1.0f, 1.0f, 1.05f, 1.05f};
        float[] pz = {0.0f, 0.0f, 0.0f, 0.0f};
        float[] vx = {0, 0, 0, 0};
        float[] vy = {0, 0, 0, 0};
        float[] vz = {0, 0, 0, 0};

        layout.pack(px, py, pz, vx, vy, vz, 4);

        for (int i = 0; i < 10; i++) {
            boolean success = ComputeRegistry.stepFluid(layout, 0.01f, 2, 0.2f, 1000.0f, 0.02f, 0.1f);
            assertTrue(success);
        }

        layout.unpack(px, py, pz, vx, vy, vz, 4);
        // Particles should have moved under gravity and pressure
        for (int i = 0; i < 4; i++) {
            assertTrue(py[i] < 1.05f, "Particles should accelerate downward under gravity");
        }
    }

    @Test
    void testComputeRegistryGpuFallback() {
        // Register a mock failing GPU backend
        ComputeBackend failingGpu = new ComputeBackend() {
            @Override public BackendType backendType() { return BackendType.GPU; }
            @Override public String name() { return "MockFailedGPU"; }
            @Override public boolean isAvailable() { return true; }
            @Override public boolean stepCloth(ClothComputeLayout layout, float dt, int substeps, float gravityY) {
                return false; // simulate GPU driver failure
            }
            @Override public boolean stepFluid(FluidComputeLayout layout, float dt, int substeps,
                                               float smoothingRadius, float restDensity, float particleMass, float viscosity) {
                throw new RuntimeException("GPU context lost");
            }
        };

        ComputeRegistry.register(failingGpu);
        assertEquals(failingGpu, ComputeRegistry.activeBackend());

        ClothComputeLayout clothLayout = new ClothComputeLayout(2, 0, 0);
        clothLayout.packVertices(new double[]{0, 0}, new double[]{1, 1}, new double[]{0, 0},
                                 new double[]{0, 0}, new double[]{1, 1}, new double[]{0, 0},
                                 new double[]{0, 0}, new double[]{0, 0}, new double[]{0, 0},
                                 new double[]{1, 1}, 2);

        // When GPU returns false, ComputeRegistry must automatically execute CPU fallback and return true
        boolean clothSuccess = ComputeRegistry.stepCloth(clothLayout, 0.01f, 1, -9.81f);
        assertTrue(clothSuccess, "Cloth step must succeed via fallback");
        assertTrue(ComputeRegistry.cpuFallbacks() > 0, "CPU fallback count must increment");

        FluidComputeLayout fluidLayout = new FluidComputeLayout(2);
        fluidLayout.pack(new float[]{0, 0}, new float[]{1, 1}, new float[]{0, 0},
                         new float[]{0, 0}, new float[]{0, 0}, new float[]{0, 0}, 2);

        // When GPU throws, ComputeRegistry must catch and seamlessly fallback
        boolean fluidSuccess = ComputeRegistry.stepFluid(fluidLayout, 0.01f, 1, 0.2f, 1000f, 0.02f, 0.1f);
        assertTrue(fluidSuccess, "Fluid step must succeed via fallback");
    }

    @Test
    void testZeroAllocationAtSteadyState() {
        ClothComputeLayout clothLayout = new ClothComputeLayout(32, 32, 0);
        double[] px = new double[16];
        double[] py = new double[16];
        double[] pz = new double[16];
        double[] invM = new double[16];
        for (int i = 0; i < 16; i++) { py[i] = i * 0.1; invM[i] = 1.0; }
        clothLayout.packVertices(px, py, pz, px, py, pz, px, py, pz, invM, 16);

        java.lang.management.ThreadMXBean threadBean = java.lang.management.ManagementFactory.getThreadMXBean();
        if (!(threadBean instanceof com.sun.management.ThreadMXBean sunBean) || !sunBean.isThreadAllocatedMemorySupported()) {
            org.junit.jupiter.api.Assumptions.abort("Thread allocation tracking is unavailable on this JVM");
            return;
        }
        sunBean.setThreadAllocatedMemoryEnabled(true);
        long threadId = Thread.currentThread().threadId();

        // Warm up to ensure C2 JIT compilation completes before measurement
        for (int i = 0; i < 2000; i++) {
            ComputeRegistry.stepCloth(clothLayout, 0.01f, 2, -9.81f);
        }

        long startBytes = sunBean.getThreadAllocatedBytes(threadId);
        for (int i = 0; i < 100; i++) {
            ComputeRegistry.stepCloth(clothLayout, 0.01f, 2, -9.81f);
        }
        long endBytes = sunBean.getThreadAllocatedBytes(threadId);
        org.junit.jupiter.api.Assertions.assertTrue(startBytes >= 0L, "Allocation counter returned no reading");
        assertEquals(0, endBytes - startBytes, "Compute step must allocate 0 bytes at steady state");
    }
}
