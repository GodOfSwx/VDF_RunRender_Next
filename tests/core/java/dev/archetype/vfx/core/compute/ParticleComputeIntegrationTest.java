package dev.archetype.vfx.core.compute;

import dev.archetype.vfx.core.GpuParticleBuffer;
import dev.archetype.vfx.core.Model;
import org.junit.jupiter.api.Test;

import java.lang.management.ManagementFactory;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ParticleComputeIntegrationTest {

    @Test
    void std430LayoutAndStrideIntegrityTest() {
        assertEquals(16, ParticleComputeLayout.BYTES_PER_PARTICLE_POS);
        assertEquals(16, ParticleComputeLayout.BYTES_PER_PARTICLE_VEL);
        assertEquals(48, ParticleComputeLayout.BYTES_PER_FIELD_STRUCT);
        assertEquals(16, ParticleComputeLayout.HEADER_BYTES);

        int capacity = 65536;
        var layout = new ParticleComputeLayout(capacity);
        assertNotNull(layout.positionBuffer);
        assertNotNull(layout.velocityBuffer);
        assertNotNull(layout.forceFieldBuffer);

        assertTrue(layout.positionBuffer.isDirect());
        assertTrue(layout.velocityBuffer.isDirect());
        assertTrue(layout.forceFieldBuffer.isDirect());

        assertTrue(layout.positionBuffer.capacity() >= capacity * 16);
        assertTrue(layout.velocityBuffer.capacity() >= capacity * 16);
        assertEquals(ParticleComputeLayout.FORCE_FIELD_BUFFER_BYTES, layout.forceFieldBuffer.capacity());

        // Pool upload / download round-trip
        var pool = new GpuParticleBuffer(1024);
        pool.aliveCount = 512;
        for (int i = 0; i < 512; i++) {
            pool.posX[i] = (float) i;
            pool.posY[i] = (float) (i * 2);
            pool.posZ[i] = (float) (i * 3);
            pool.age[i] = 0.5f;
            pool.velX[i] = 1.0f;
            pool.velY[i] = 2.0f;
            pool.velZ[i] = 3.0f;
            pool.lifetime[i] = 2.0f;
        }

        layout.uploadFrom(pool);
        assertEquals(512, layout.particleCount);

        // Clear pool
        for (int i = 0; i < 512; i++) {
            pool.posX[i] = pool.posY[i] = pool.posZ[i] = 0.0f;
        }

        layout.downloadTo(pool);
        for (int i = 0; i < 512; i++) {
            assertEquals((float) i, pool.posX[i], 1e-5f);
            assertEquals((float) (i * 2), pool.posY[i], 1e-5f);
            assertEquals((float) (i * 3), pool.posZ[i], 1e-5f);
            assertEquals(0.5f, pool.age[i], 1e-5f);
            assertEquals(1.0f, pool.velX[i], 1e-5f);
        }
    }

    @Test
    void glslComputeShaderKernelSourceIntegrityTest() {
        String glsl = ParticleComputeLayout.COMPUTE_SHADER_GLSL;
        assertNotNull(glsl);
        assertTrue(glsl.contains("#version 430 core"));
        assertTrue(glsl.contains("layout(local_size_x = 256) in;"));
        assertTrue(glsl.contains("layout(std430, binding = 0) buffer PositionAgeBuffer"));
        assertTrue(glsl.contains("layout(std430, binding = 1) buffer VelocityLifeBuffer"));
        assertTrue(glsl.contains("layout(std430, binding = 2) buffer ForceFieldBuffer"));

        // Formulas
        assertTrue(glsl.contains("dist * dist + 1e-4"), "Must have regularized non-singular denominator");
        assertTrue(glsl.contains("RIFT_SUCTION"));
        assertTrue(glsl.contains("compactWake("));
        assertTrue(glsl.contains("cross(d, fAxis)"), "Must match Core's swirl convention");
    }

    @Test
    void riftSuctionAcceleratesParticlesInwardWithoutSingularity() {
        var layout = new ParticleComputeLayout(256);
        layout.particleCount = 4;

        // Particle 0: at (0, 0, 0)
        // Particle 1: at (0, 1.0, 0)
        // Particle 2: at (0, 10.0, 0) (outside 5.0m radius)
        // Particle 3: at exactly (0, 2.0, 0) (coincident with field position: r = 0 singularity test)
        layout.positionFloatView.position(0);
        layout.positionFloatView.put(0).put(0).put(0).put(0);
        layout.positionFloatView.put(0).put(1.0f).put(0).put(0);
        layout.positionFloatView.put(0).put(10.0f).put(0).put(0);
        layout.positionFloatView.put(0).put(2.0f).put(0).put(0);

        layout.velocityFloatView.position(0);
        for (int i = 0; i < 4; i++) {
            layout.velocityFloatView.put(0).put(0).put(0).put(5.0f); // lifetime 5.0s
        }

        var fields = List.of(
                new Model.ParticleForceField(
                        Model.ParticleForceFieldType.RIFT_SUCTION,
                        new Model.Vec3(0, 2.0, 0),
                        new Model.Vec3(0, 1.0, 0),
                        5.0, 50.0, 2.0, 0.0, 12
                )
        );

        layout.packForceFields(fields, 0.0f, 0.016f, 0.98f);

        boolean ok = ComputeRegistry.stepParticles(layout, 0.016f);
        assertTrue(ok);

        layout.positionFloatView.position(0);
        layout.velocityFloatView.position(0);

        // Particle 0 at y=0 pulled towards y=2.0 -> velY > 0
        float vy0 = layout.velocityFloatView.get(1);
        assertTrue(vy0 > 0.0f, "Particle below rift must be pulled upward");

        // Particle 1 at y=1 pulled towards y=2.0 -> velY > 0
        float vy1 = layout.velocityFloatView.get(5);
        assertTrue(vy1 > 0.0f);

        // Particle 2 at y=10 (outside radius 5.0) -> velY == 0
        float vy2 = layout.velocityFloatView.get(9);
        assertEquals(0.0f, vy2, 0.0f, "Particle outside radius must receive 0 velocity");

        // Particle 3 coincident at field position -> r=0 -> strictly finite, no NaN/Inf
        float vx3 = layout.velocityFloatView.get(12);
        float vy3 = layout.velocityFloatView.get(13);
        float vz3 = layout.velocityFloatView.get(14);
        assertFalse(Float.isNaN(vx3));
        assertFalse(Float.isNaN(vy3));
        assertFalse(Float.isNaN(vz3));
        assertFalse(Float.isInfinite(vx3));
        assertFalse(Float.isInfinite(vy3));
        assertFalse(Float.isInfinite(vz3));
    }

    @Test
    void supersonicWakeAcceleratesParticlesInForwardJet() {
        var layout = new ParticleComputeLayout(64);
        layout.particleCount = 2;

        layout.positionFloatView.position(0);
        layout.positionFloatView.put(0).put(0).put(-4.0f).put(0); // middle of the tube behind the projectile
        layout.positionFloatView.put(0).put(0).put(20.0f).put(0); // outside radius 8.0

        layout.velocityFloatView.position(0);
        layout.velocityFloatView.put(0).put(0).put(0).put(5.0f);
        layout.velocityFloatView.put(0).put(0).put(0).put(5.0f);

        var fields = List.of(
                new Model.ParticleForceField(
                        Model.ParticleForceFieldType.SUPERSONIC_WAKE,
                        new Model.Vec3(0, 0, 0),
                        new Model.Vec3(0, 0, 1.0), // jet axis along +Z
                        8.0, 60.0, 1.5, 2.0, 44
                )
        );

        layout.packForceFields(fields, 0.2f, 0.016f, 1.0f);

        boolean ok = ComputeRegistry.stepParticles(layout, 0.016f);
        assertTrue(ok);

        layout.velocityFloatView.position(0);
        float vz0 = layout.velocityFloatView.get(2);
        assertTrue(vz0 > 0.0f, "Supersonic wake must accelerate particle along +Z axis");

        float vz1 = layout.velocityFloatView.get(6);
        assertEquals(0.0f, vz1, 0.0f, "Outside radius must receive 0 velocity");
    }

    @Test
    void steadyStateZeroHeapAllocationGate() {
        var layout = new ParticleComputeLayout(1024);
        layout.particleCount = 512;

        layout.positionFloatView.position(0);
        layout.velocityFloatView.position(0);
        for (int i = 0; i < 512; i++) {
            layout.positionFloatView.put((float) (i % 5)).put((float) (i % 7)).put((float) (i % 3)).put(0.1f);
            layout.velocityFloatView.put(0.0f).put(0.0f).put(0.0f).put(1_000_000.0f);
        }

        var fields = List.of(
                new Model.ParticleForceField(
                        Model.ParticleForceFieldType.RIFT_SUCTION,
                        new Model.Vec3(1.0, 2.0, 1.0),
                        new Model.Vec3(0, 1.0, 0),
                        6.0, 40.0, 1.0, 0.0, 1
                ),
                new Model.ParticleForceField(
                        Model.ParticleForceFieldType.SUPERSONIC_WAKE,
                        new Model.Vec3(0, 0, 0),
                        new Model.Vec3(0, 0, 1.0),
                        10.0, 30.0, 1.0, 1.0, 2
                )
        );

        layout.packForceFields(fields, 0.5f, 0.016f, 0.98f);

        var threadBean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        org.junit.jupiter.api.Assumptions.assumeTrue(threadBean.isThreadAllocatedMemorySupported(),
                "Thread allocation counters are unavailable on this JVM");
        if (!threadBean.isThreadAllocatedMemoryEnabled()) threadBean.setThreadAllocatedMemoryEnabled(true);
        long threadId = Thread.currentThread().threadId();
        threadBean.getThreadAllocatedBytes(threadId);

        // Warmup 20,000 iterations for JIT compilation
        for (int i = 0; i < 20_000; i++) {
            resetLiveParticles(layout);
            ComputeRegistry.stepParticles(layout, 0.016f);
        }
        threadBean.getThreadAllocatedBytes(threadId);

        long before = threadBean.getThreadAllocatedBytes(threadId);

        for (int i = 0; i < 100; i++) {
            resetLiveParticles(layout);
            ComputeRegistry.stepParticles(layout, 0.016f);
        }

        long after = threadBean.getThreadAllocatedBytes(threadId);
        assertEquals(0L, after - before, "Steady-state particle compute dispatch must allocate 0 heap bytes");
    }

    private static void resetLiveParticles(ParticleComputeLayout layout) {
        for (int i=0;i<layout.particleCount;i++) {
            int p=i*4;
            layout.positionFloatView.put(p,1.5f).put(p+1,1.5f).put(p+2,1.5f).put(p+3,0.1f);
            layout.velocityFloatView.put(p,0).put(p+1,0).put(p+2,0);
        }
    }
}
