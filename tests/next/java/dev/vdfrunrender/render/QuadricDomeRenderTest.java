package dev.vdfrunrender.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.archetype.vfx.core.wake.QuadricDomeMeshBuffer;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class QuadricDomeRenderTest {

    private static class RecordedVertexConsumer implements VertexConsumer {
        final List<float[]> positions = new ArrayList<>();
        final List<float[]> colors = new ArrayList<>();

        @Override
        public VertexConsumer addVertex(float x, float y, float z) {
            positions.add(new float[]{x, y, z});
            return this;
        }

        @Override
        public VertexConsumer addVertex(Matrix4f matrix, float x, float y, float z) {
            positions.add(new float[]{x, y, z});
            return this;
        }

        @Override
        public VertexConsumer setColor(int r, int g, int b, int a) {
            colors.add(new float[]{r / 255.0f, g / 255.0f, b / 255.0f, a / 255.0f});
            return this;
        }

        @Override
        public VertexConsumer setColor(float r, float g, float b, float a) {
            colors.add(new float[]{r, g, b, a});
            return this;
        }

        @Override public VertexConsumer setUv(float u, float v) { return this; }
        @Override public VertexConsumer setUv1(int u, int v) { return this; }
        @Override public VertexConsumer setUv2(int u, int v) { return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
    }

    @Test
    @DisplayName("Right-handed basis: forward motion produces rearward-pointing local +Z axis")
    void testRightHandedOrthonormalBasisRearwardZ() {
        var renderer = new QuadricDomeRenderer();
        var mesh = new QuadricDomeMeshBuffer(4, 8);
        mesh.generateMesh(1.0, 1.0, 2.0, 0.4, 4, 8, 1, 1, 1, 0.2f, 1.0f);

        var consumer = new RecordedVertexConsumer();
        // Moving along +Z (0, 0, 1). Apex at (0, 0, 10). Camera at (0, 0, 0).
        // Since motion is +Z, rearward is -Z. Local +Z (dome base at z=2.0) must transform to world z = 10 - 2 = 8!
        renderer.renderDome(consumer, mesh, 0, 0, 10, 0, 0, 1, 1.0, 1.0, Vec3.ZERO, new Matrix4f(), 1.0f, false);

        assertFalse(consumer.positions.isEmpty());
        assertEquals(mesh.getTriangleCount() * 3, consumer.positions.size());

        // Find vertices corresponding to base of dome (maximum local Z)
        float minZ = Float.POSITIVE_INFINITY;
        float maxZ = Float.NEGATIVE_INFINITY;
        for (float[] p : consumer.positions) {
            minZ = Math.min(minZ, p[2]);
            maxZ = Math.max(maxZ, p[2]);
        }

        // Apex is at z = 10. Base extends rearward to z = 8.
        assertEquals(10.0f, maxZ, 1e-4f, "Apex must be at front (max Z = 10)");
        assertEquals(8.0f, minZ, 1e-4f, "Base must flare rearward (min Z = 8)");
    }

    @Test
    @DisplayName("High world coordinates maintain precision without float jitter via double-precision camera subtraction")
    void testHighWorldCoordinatesPrecision() {
        var renderer = new QuadricDomeRenderer();
        var mesh = new QuadricDomeMeshBuffer(4, 8);
        mesh.generateMesh(1.0, 1.0, 2.0, 0.4, 4, 8, 1, 1, 1, 0.2f, 1.0f);

        // Apex at 500,000 blocks away
        Vec3 apex = new Vec3(500_000.0, 100.0, -500_000.0);
        Vec3 camera = apex.add(2.0, 1.0, 5.0);

        var consumer = new RecordedVertexConsumer();
        renderer.renderDome(consumer, mesh, apex.x, apex.y, apex.z, 1, 0, 0, 1.0, 1.0, camera, new Matrix4f(), 1.0f, false);

        // First vertex of first triangle (apex at local 0,0,0)
        // Camera-relative position should be exactly apex - camera = (-2, -1, -5)
        float[] p0 = consumer.positions.getFirst();
        assertEquals(-2.0f, p0[0], 1e-4f);
        assertEquals(-1.0f, p0[1], 1e-4f);
        assertEquals(-5.0f, p0[2], 1e-4f);
    }

    @Test
    @DisplayName("Collinear vertical velocity produces valid orthonormal basis without NaN")
    void testCollinearVerticalVelocityNoNaN() {
        var renderer = new QuadricDomeRenderer();
        var mesh = new QuadricDomeMeshBuffer(4, 8);
        mesh.generateMesh(1.0, 1.0, 2.0, 0.4, 4, 8, 1, 1, 1, 0.2f, 1.0f);

        // Moving straight UP: (0, 1, 0)
        var consumerUp = new RecordedVertexConsumer();
        renderer.renderDome(consumerUp, mesh, 0, 50, 0, 0, 1, 0, 1.0, 1.0, Vec3.ZERO, new Matrix4f(), 1.0f, false);
        for (float[] p : consumerUp.positions) {
            assertTrue(Float.isFinite(p[0]) && Float.isFinite(p[1]) && Float.isFinite(p[2]), "Coordinates must be finite for UP");
        }

        // Moving straight DOWN: (0, -1, 0)
        var consumerDown = new RecordedVertexConsumer();
        renderer.renderDome(consumerDown, mesh, 0, 50, 0, 0, -1, 0, 1.0, 1.0, Vec3.ZERO, new Matrix4f(), 1.0f, false);
        for (float[] p : consumerDown.positions) {
            assertTrue(Float.isFinite(p[0]) && Float.isFinite(p[1]) && Float.isFinite(p[2]), "Coordinates must be finite for DOWN");
        }
    }

    @Test
    @DisplayName("Wireframe mode submits 3 line segments (6 vertices) per triangle")
    void testWireframeSubmission() {
        var renderer = new QuadricDomeRenderer();
        var mesh = new QuadricDomeMeshBuffer(4, 8);
        mesh.generateMesh(1.0, 1.0, 2.0, 0.4, 4, 8, 1, 1, 1, 0.2f, 1.0f);

        var consumer = new RecordedVertexConsumer();
        renderer.renderDome(consumer, mesh, 0, 0, 0, 0, 0, 1, 1.0, 1.0, Vec3.ZERO, new Matrix4f(), 1.0f, true);

        assertEquals(mesh.getTriangleCount() * 6, consumer.positions.size());
    }

    @Test
    @DisplayName("Zero allocation during steady-state rendering")
    void testZeroAllocationDuringRendering() {
        var renderer = new QuadricDomeRenderer();
        var mesh = new QuadricDomeMeshBuffer(8, 16);
        mesh.generateMesh(1.0, 1.0, 2.0, 0.4, 8, 16, 1, 1, 1, 0.2f, 1.0f);

        var consumer = new VertexConsumer() {
            @Override public VertexConsumer addVertex(float x, float y, float z) { return this; }
            @Override public VertexConsumer addVertex(Matrix4f matrix, float x, float y, float z) { return this; }
            @Override public VertexConsumer setColor(int r, int g, int b, int a) { return this; }
            @Override public VertexConsumer setColor(float r, float g, float b, float a) { return this; }
            @Override public VertexConsumer setUv(float u, float v) { return this; }
            @Override public VertexConsumer setUv1(int u, int v) { return this; }
            @Override public VertexConsumer setUv2(int u, int v) { return this; }
            @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
        };

        Matrix4f view = new Matrix4f();
        Vec3 camera = new Vec3(10, 20, 30);

        // Warm up JIT
        for (int i = 0; i < 20_000; i++) {
            renderer.renderDome(consumer, mesh, 100, 50, -200, 0.5, 0.2, 0.8, 1.2, 1.5, camera, view, 0.8f, false);
        }

        ThreadMXBean mxBean = ManagementFactory.getThreadMXBean();
        if (!(mxBean instanceof com.sun.management.ThreadMXBean sunBean) || !sunBean.isThreadAllocatedMemorySupported()) {
            org.junit.jupiter.api.Assumptions.abort("Thread allocation tracking is unavailable on this JVM");
            return;
        }
        sunBean.setThreadAllocatedMemoryEnabled(true);
        long beforeBytes = sunBean.getCurrentThreadAllocatedBytes();

        for (int i = 0; i < 1_000; i++) {
            renderer.renderDome(consumer, mesh, 100, 50, -200, 0.5, 0.2, 0.8, 1.2, 1.5, camera, view, 0.8f, false);
        }

        long afterBytes = sunBean.getCurrentThreadAllocatedBytes();
        org.junit.jupiter.api.Assertions.assertTrue(beforeBytes >= 0L, "Allocation counter returned no reading");
        long allocated = afterBytes - beforeBytes;

        assertEquals(0L, allocated, "renderDome() must allocate 0 bytes in steady state, but allocated: " + allocated);
    }
}
