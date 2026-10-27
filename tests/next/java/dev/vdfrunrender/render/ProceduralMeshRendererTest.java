package dev.vdfrunrender.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.vdfrunrender.runtime.ProceduralMeshData;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * G6-E/F Phase 2: ProceduralMeshRenderer isolated test suite.
 *
 * Verifies:
 * 1. Exact vertex counts for FILL (3N) and WIRE (6N).
 * 2. Proper emission of all 3 vertices per triangle in FILL mode.
 * 3. Proper emission of 3 edges (6 vertices) without zero-length edges in WIRE mode.
 * 4. Coordinate transforms: column-major rotation, per-axis scale, camera-relative offset.
 * 5. AABB projection into RenderBounds via scalar loop.
 */
class ProceduralMeshRendererTest {

    record Sample(double x, double y, double z,
                  double scaleX, double scaleY, double scaleZ,
                  float colorR, float colorG, float colorB, double opacity)
            implements ProceduralMeshRenderer.ComponentSampleView {}

    private static final Sample DEFAULT_SAMPLE = new Sample(10, 20, 30, 1, 1, 1, 1, 1, 1, 1);
    private static final double[] IDENTITY_M = {1, 0, 0, 0, 1, 0, 0, 0, 1};
    /** Rotation 90° around Y (column-major backend convention): X -> -Z, Z -> X */
    private static final double[] ROT_Y90 = {0, 0, 1, 0, 1, 0, -1, 0, 0};

    private static final class TestPoints implements VertexConsumer {
        final List<float[]> positions = new ArrayList<>();
        final List<float[]> colors = new ArrayList<>();

        @Override
        public VertexConsumer addVertex(float x, float y, float z) {
            positions.add(new float[]{x, y, z});
            return this;
        }

        @Override
        public VertexConsumer setColor(float r, float g, float b, float a) {
            colors.add(new float[]{r, g, b, a});
            return this;
        }

        @Override public VertexConsumer setColor(int r, int g, int b, int a) { return this; }
        @Override public VertexConsumer setUv(float u, float v) { return this; }
        @Override public VertexConsumer setUv1(int u, int v) { return this; }
        @Override public VertexConsumer setUv2(int u, int v) { return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
    }

    @Test
    void qualityVertexCountsMatchFillAndWireConventions() {
        ProceduralMeshRenderer renderer = new ProceduralMeshRenderer();
        ProceduralMeshData mesh = ProceduralMeshData.fixtureMesh(5);

        assertEquals(5 * 3L, renderer.colorVertices(mesh), "5 triangles in fill mode => 15 vertices");
        assertEquals(5 * 6L, renderer.wireVertices(mesh), "5 triangles in wire mode => 30 vertices (3 edges * 2)");
    }

    @Test
    void submitFillModeEmitsThreeVerticesPerTriangle() {
        ProceduralMeshRenderer renderer = new ProceduralMeshRenderer();
        ProceduralMeshData mesh = ProceduralMeshData.fixtureMesh(4);
        TestPoints points = new TestPoints();
        Vec3 camera = new Vec3(0, 0, 0);

        renderer.submit(points, mesh, DEFAULT_SAMPLE, IDENTITY_M, camera, new Matrix4f(), false);

        assertEquals(4 * 3, points.positions.size(), "4 triangles fill => 12 vertices");
        assertEquals(4 * 3, points.colors.size(), "Each vertex receives color");
    }

    @Test
    void submitWireModeEmitsSixVerticesFormingThreeRealEdgesPerTriangle() {
        ProceduralMeshRenderer renderer = new ProceduralMeshRenderer();
        // 1 triangle: corners (0,0,0), (1,0,0), (0,1,0)
        ProceduralMeshData mesh = ProceduralMeshData.fixtureMesh(1);
        TestPoints points = new TestPoints();
        Sample atOrigin = new Sample(0, 0, 0, 1, 1, 1, 1, 1, 1, 1);
        Vec3 camera = new Vec3(0, 0, 0);

        renderer.submit(points, mesh, atOrigin, IDENTITY_M, camera, new Matrix4f(), true);

        assertEquals(6, points.positions.size(), "1 triangle wire => 6 vertices (3 edges * 2)");

        // Verify that no edge has zero length
        for (int e = 0; e < 3; e++) {
            float[] a = points.positions.get(e * 2);
            float[] b = points.positions.get(e * 2 + 1);
            double distSq = (b[0] - a[0]) * (b[0] - a[0]) +
                    (b[1] - a[1]) * (b[1] - a[1]) +
                    (b[2] - a[2]) * (b[2] - a[2]);
            assertTrue(distSq > 1e-6, "Wire edge " + e + " must not have zero length");
        }

        // Edge 0: corner 0 (0,0,0) -> corner 1 (1,0,0)
        float[] p0 = points.positions.get(0);
        float[] p1 = points.positions.get(1);
        assertEquals(0.0f, p0[0], 1e-6f);
        assertEquals(1.0f, p1[0], 1e-6f);

        // Edge 1: corner 1 (1,0,0) -> corner 2 (0,1,0)
        float[] p2 = points.positions.get(2);
        float[] p3 = points.positions.get(3);
        assertEquals(1.0f, p2[0], 1e-6f);
        assertEquals(0.0f, p3[0], 1e-6f);
        assertEquals(1.0f, p3[1], 1e-6f);

        // Edge 2: corner 2 (0,1,0) -> corner 0 (0,0,0)
        float[] p4 = points.positions.get(4);
        float[] p5 = points.positions.get(5);
        assertEquals(1.0f, p4[1], 1e-6f);
        assertEquals(0.0f, p5[1], 1e-6f);
    }

    @Test
    void cameraRelativeOffsetAndRotationTransformsAccurately() {
        ProceduralMeshRenderer renderer = new ProceduralMeshRenderer();
        ProceduralMeshData mesh = ProceduralMeshData.fixtureMesh(1); // has corner (1,0,0)
        TestPoints points = new TestPoints();
        Sample sample = new Sample(100, 50, 20, 1, 1, 1, 1, 1, 1, 1);
        Vec3 camera = new Vec3(90, 50, 10); // offset = (10, 0, 10)

        // Rotate 90° Y: corner (1,0,0) -> (0,0,1)
        // With offset (10, 0, 10) -> expected (10, 0, 11)
        renderer.submit(points, mesh, sample, ROT_Y90, camera, new Matrix4f(), false);

        boolean sawRotated = false;
        for (float[] p : points.positions) {
            if (Math.abs(p[0] - 10.0f) < 1e-4f &&
                    Math.abs(p[1] - 0.0f) < 1e-4f &&
                    Math.abs(p[2] - 11.0f) < 1e-4f) {
                sawRotated = true;
            }
        }
        assertTrue(sawRotated, "Corner (1,0,0) rotated 90° around Y with camera offset must land at (10, 0, 11)");
    }

    @Test
    void perAxisScaleAndNegativeScaleApplyCorrectly() {
        ProceduralMeshRenderer renderer = new ProceduralMeshRenderer();
        ProceduralMeshData mesh = ProceduralMeshData.fixtureMesh(1); // corner (1,0,0) and (0,1,0)
        TestPoints points = new TestPoints();
        Sample scaled = new Sample(0, 0, 0, -2.0, 3.0, 1.0, 1, 1, 1, 1);
        Vec3 camera = new Vec3(0, 0, 0);

        renderer.submit(points, mesh, scaled, IDENTITY_M, camera, new Matrix4f(), false);

        boolean sawXScaled = false;
        boolean sawYScaled = false;
        for (float[] p : points.positions) {
            if (Math.abs(p[0] - (-2.0f)) < 1e-5f && Math.abs(p[1]) < 1e-5f) sawXScaled = true;
            if (Math.abs(p[0]) < 1e-5f && Math.abs(p[1] - 3.0f) < 1e-5f) sawYScaled = true;
        }
        assertTrue(sawXScaled, "Corner (1,0,0) with scaleX=-2 must reach (-2, 0, 0)");
        assertTrue(sawYScaled, "Corner (0,1,0) with scaleY=3 must reach (0, 3, 0)");
    }

    @Test
    void boundsIntoExpandsAllEightCornersCorrectly() {
        ProceduralMeshRenderer renderer = new ProceduralMeshRenderer();
        // fixtureMesh(1): x in [0, 1], y in [0, 1], z in [0, 0]
        ProceduralMeshData mesh = ProceduralMeshData.fixtureMesh(1);
        RenderBounds bounds = new RenderBounds();
        Vec3 position = new Vec3(10, 20, 30);

        renderer.boundsInto(bounds, mesh, position, IDENTITY_M, 2.0, 3.0, 1.0);

        // Expected bounds: x in [10 + 0*2, 10 + 1*2] = [10, 12]
        // y in [20 + 0*3, 20 + 1*3] = [20, 23]
        // z in [30 + 0, 30 + 0] = [30, 30]
        assertEquals(10.0, bounds.minX(), 1e-6);
        assertEquals(12.0, bounds.maxX(), 1e-6);
        assertEquals(20.0, bounds.minY(), 1e-6);
        assertEquals(23.0, bounds.maxY(), 1e-6);
        assertEquals(30.0, bounds.minZ(), 1e-6);
        assertEquals(30.0, bounds.maxZ(), 1e-6);
    }
}
