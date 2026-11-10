package dev.vdfrunrender.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.archetype.vfx.core.wake.TrajectoryPolyline;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ContinuousSheathRendererTest {

    private static class RecordedVertexConsumer implements VertexConsumer {
        final List<float[]> positions = new ArrayList<>();
        final List<float[]> colors = new ArrayList<>();

        void clear() {
            positions.clear();
            colors.clear();
        }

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
    @DisplayName("Empty or single-point polyline emits strictly 0 vertices")
    void testUnderflowPolylineEmitsZeroVertices() {
        var renderer = new ContinuousSheathRenderer();
        var consumer = new RecordedVertexConsumer();
        var polyline = new TrajectoryPolyline(16);

        // 0 points
        renderer.renderSheath(consumer, polyline, 0.3, Vec3.ZERO, new Matrix4f(), 1.0f, false);
        assertEquals(0, consumer.positions.size());

        // 1 point
        polyline.addPoint(0, 0, 0, 1.0, 1, 0, 0, 0.0);
        polyline.finalizePolyline();
        renderer.renderSheath(consumer, polyline, 0.3, Vec3.ZERO, new Matrix4f(), 1.0f, false);
        assertEquals(0, consumer.positions.size());
    }

    @Test
    @DisplayName("Polyline with N >= 2 points generates continuous cylindrical ribbon with sectors")
    void testContinuousRibbonGeneration() {
        var renderer = new ContinuousSheathRenderer(8); // 8 sectors
        var consumer = new RecordedVertexConsumer();
        var polyline = new TrajectoryPolyline(16);

        // 3 points along Z axis: z = 10, 8, 5
        polyline.addPoint(0, 0, 10, 1.0, 0, 0, 1, 0.0);  // Head
        polyline.addPoint(0, 0, 8, 0.9, 0, 0, 1, 2.0);   // Mid
        polyline.addPoint(0, 0, 5, 0.7, 0, 0, 1, 5.0);   // Tail
        polyline.finalizePolyline();

        renderer.renderSheath(consumer, polyline, 0.25, Vec3.ZERO, new Matrix4f(), 1.0f, false);

        assertFalse(consumer.positions.isEmpty());
        // For 2 segments (3 rings), 8 sectors per ring:
        // 2 segments * 8 quads * 2 triangles * 3 vertices = 96 vertices
        assertEquals(2 * 8 * 2 * 3, consumer.positions.size());
    }

    @Test
    @DisplayName("Knife-edge alpha gradient: head has peak alpha, tail decays toward zero")
    void testKnifeEdgeAlphaGradient() {
        var renderer = new ContinuousSheathRenderer(6);
        var consumer = new RecordedVertexConsumer();
        var polyline = new TrajectoryPolyline(16);

        polyline.addPoint(0, 0, 10, 1.0, 0, 0, 1, 0.0); // Head (u = 0.0)
        polyline.addPoint(0, 0, 5, 0.8, 0, 0, 1, 5.0);  // Mid (u = 0.5)
        polyline.addPoint(0, 0, 0, 0.6, 0, 0, 1, 10.0); // Tail (u = 1.0)
        polyline.finalizePolyline();

        renderer.renderSheath(consumer, polyline, 0.2, Vec3.ZERO, new Matrix4f(), 1.0f, false);

        // Check vertex colors: head vertices should have high alpha, tail vertices should have zero/minimal alpha
        float maxAlpha = 0.0f;
        float minAlpha = 1.0f;

        for (float[] c : consumer.colors) {
            float a = c[3];
            maxAlpha = Math.max(maxAlpha, a);
            minAlpha = Math.min(minAlpha, a);
        }

        assertTrue(maxAlpha >= 0.8f, "Head must have peak knife-edge alpha, got: " + maxAlpha);
        assertEquals(0.0f, minAlpha, 1e-4f, "Tail must smoothly decay to zero alpha");
    }

    @Test
    @DisplayName("High world coordinates maintain precision without jitter via double-precision camera subtraction")
    void testHighWorldCoordinatesPrecision() {
        var renderer = new ContinuousSheathRenderer(6);
        var consumer = new RecordedVertexConsumer();
        var polyline = new TrajectoryPolyline(16);

        double worldBaseX = 800_000.0;
        double worldBaseY = 120.0;
        double worldBaseZ = -600_000.0;

        polyline.addPoint(worldBaseX, worldBaseY, worldBaseZ, 1.0, 1, 0, 0, 0.0);
        polyline.addPoint(worldBaseX - 5.0, worldBaseY, worldBaseZ, 0.9, 1, 0, 0, 5.0);
        polyline.finalizePolyline();

        Vec3 camera = new Vec3(worldBaseX + 1.0, worldBaseY + 2.0, worldBaseZ + 3.0);
        renderer.renderSheath(consumer, polyline, 0.2, camera, new Matrix4f(), 1.0f, false);

        assertFalse(consumer.positions.isEmpty());
        for (float[] p : consumer.positions) {
            assertTrue(Math.abs(p[0]) < 10.0f, "Camera-relative coordinates must be small, got x=" + p[0]);
            assertTrue(Math.abs(p[1]) < 10.0f, "Camera-relative coordinates must be small, got y=" + p[1]);
            assertTrue(Math.abs(p[2]) < 10.0f, "Camera-relative coordinates must be small, got z=" + p[2]);
        }
    }

    @Test
    @DisplayName("Zero heap allocation in steady-state sheath rendering")
    void testZeroAllocationSteadyState() {
        var renderer = new ContinuousSheathRenderer(8);
        var consumer = new VertexConsumer() {
            @Override public VertexConsumer addVertex(float x, float y, float z) { return this; }
            @Override public VertexConsumer addVertex(Matrix4f m, float x, float y, float z) { return this; }
            @Override public VertexConsumer setColor(int r, int g, int b, int a) { return this; }
            @Override public VertexConsumer setColor(float r, float g, float b, float a) { return this; }
            @Override public VertexConsumer setUv(float u, float v) { return this; }
            @Override public VertexConsumer setUv1(int u, int v) { return this; }
            @Override public VertexConsumer setUv2(int u, int v) { return this; }
            @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
        };

        var polyline = new TrajectoryPolyline(32);
        for (int i = 0; i < 10; i++) {
            polyline.addPoint(i * 2.0, 10.0, 0.0, 1.0 - i * 0.05, 1, 0, 0, i * 2.0);
        }
        polyline.finalizePolyline();

        var camera = new Vec3(10.0, 10.0, 5.0);
        var view = new Matrix4f();

        // Warmup
        for (int i = 0; i < 1000; i++) {
            renderer.renderSheath(consumer, polyline, 0.3, camera, view, 1.0f, false);
            renderer.renderSheath(consumer, polyline, 0.3, camera, view, 1.0f, true);
        }

        var threadBean = java.lang.management.ManagementFactory.getThreadMXBean();
        if (!(threadBean instanceof com.sun.management.ThreadMXBean sunBean) || !sunBean.isThreadAllocatedMemorySupported()) {
            org.junit.jupiter.api.Assumptions.abort("Thread allocation tracking is unavailable on this JVM");
            return;
        }
        sunBean.setThreadAllocatedMemoryEnabled(true);
        long before = sunBean.getCurrentThreadAllocatedBytes();
        for (int i = 0; i < 10_000; i++) {
            renderer.renderSheath(consumer, polyline, 0.3, camera, view, 1.0f, false);
            renderer.renderSheath(consumer, polyline, 0.3, camera, view, 1.0f, true);
        }
        long after = sunBean.getCurrentThreadAllocatedBytes();
        org.junit.jupiter.api.Assertions.assertTrue(before >= 0L, "Allocation counter returned no reading");
        assertEquals(0L, after - before, "ContinuousSheathRenderer must produce strictly 0 heap allocations");
    }
}
