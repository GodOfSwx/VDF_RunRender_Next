package dev.vdfrunrender.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.archetype.vfx.core.CoreFrameInterpolator;
import dev.archetype.vfx.core.Model;
import org.junit.jupiter.api.Test;
import org.joml.Matrix4f;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Independent numeric oracle for the textured annulus helper: literal segment-4 positions and
 * planar UVs, shared-edge closure, the unchanged 4*S / 8*S counts, and cache-hit / zero-budget
 * analytic-fallback parity under signed scale, camera offset and a non-identity basis.
 */
class TexturedAnnulusGeometryTest {
    private static final double[] IDENTITY = {1,0,0, 0,1,0, 0,0,1};
    private static final double[] QUARTER_TURN = {0,1,0, -1,0,0, 0,0,1};
    // width 8, height 4 => half-texel insets .0625 / .125, spans .875 / .75.
    private static final float U0 = .9375f, U1 = .5f, U2 = .5f, U3 = .71875f;
    private static final float V0 = .5f, V1 = .125f, V2 = .3125f, V3 = .5f;

    @Test void fourSegmentQuadsMatchLiteralPositionsAndPlanarUvsOnEveryPlane() {
        assertPlane(Model.GeometryPlane.XY,
                new double[][]{{1,0,0},{0,1,0},{0,.5,0},{.5,0,0}});
        assertPlane(Model.GeometryPlane.XZ,
                new double[][]{{1,0,0},{0,0,1},{0,0,.5},{.5,0,0}});
        assertPlane(Model.GeometryPlane.YZ,
                new double[][]{{0,1,0},{0,0,1},{0,0,.5},{0,.5,0}});
    }

    @Test void holeStaysOpenAndSharedEdgesRepeatExactlyAcrossSegments() {
        var shape = new Model.AnnulusGeometry(.5, 1, Model.GeometryPlane.XY);
        var out = submit(new BasicGeometryRenderer(), shape, 4, sample(.5, 1), IDENTITY, Vec3.ZERO, new Matrix4f());
        assertEquals(16, out.positions.size());
        double minRadius = Double.POSITIVE_INFINITY;
        for (float[] p : out.positions) minRadius = Math.min(minRadius, Math.hypot(p[0], p[1]));
        assertEquals(.5, minRadius, 1e-6, "the annulus hole is geometry, never a filled disk");
        for (int quad = 0; quad < 4; quad++) {
            int next = (quad + 1) % 4;
            assertShared(out, quad * 4 + 1, next * 4, "outer shared edge");
            assertShared(out, quad * 4 + 2, next * 4 + 3, "inner shared edge");
        }
    }

    @Test void cacheHitAndAnalyticFallbackSubmitIdenticalRawVertices() {
        for (Model.GeometryPlane plane : Model.GeometryPlane.values()) {
            var shape = new Model.AnnulusGeometry(.5, 1, plane);
            var renderer = new BasicGeometryRenderer();
            // Warm the SAME backend renderer first, so the recorded submission below is a real cache hit.
            submit(renderer, shape, 4, sample(.5, 1), IDENTITY, Vec3.ZERO, new Matrix4f());
            var cached = submit(renderer, shape, 4, sample(.5, 1), IDENTITY, Vec3.ZERO, new Matrix4f());
            var fallback = submit(new BasicGeometryRenderer(new ParametricBasicMeshCache(0, 0)), shape, 4,
                    sample(.5, 1), IDENTITY, Vec3.ZERO, new Matrix4f());
            assertEquals(cached.positions.size(), fallback.positions.size());
            for (int i = 0; i < cached.positions.size(); i++) {
                for (int axis = 0; axis < 3; axis++)
                    assertEquals(Float.floatToRawIntBits(cached.positions.get(i)[axis]),
                            Float.floatToRawIntBits(fallback.positions.get(i)[axis]), "position " + plane);
                for (int axis = 0; axis < 2; axis++)
                    assertEquals(Float.floatToRawIntBits(cached.uvs.get(i)[axis]),
                            Float.floatToRawIntBits(fallback.uvs.get(i)[axis]), "uv " + plane);
            }
        }
    }

    @Test void signedScaleBasisAndCameraOffsetApplyOnceWhileUvStaysAttachedToRawLocalGeometry() {
        var shape = new Model.AnnulusGeometry(.5, 1, Model.GeometryPlane.XY);
        var sample = sample(.5, 1);
        sample.scaleX = -2; sample.scaleY = 3; sample.scaleZ = 4;
        sample.x = 30_000_010; sample.y = 20; sample.z = 30_000_030;
        var out = submit(new BasicGeometryRenderer(), shape, 4, sample, QUARTER_TURN,
                new Vec3(30_000_002, 3, 30_000_004), new Matrix4f().translation(3, 4, 5));
        // Outer angle zero: (1,0,0) -> scaled(-2,0,0) -> rotated(0,-2,0) -> (8,15,26),
        // then the non-identity view translation(3,4,5) applies exactly once -> (11,19,31).
        assertArrayEquals(new float[]{11, 19, 31}, out.positions.getFirst(), 1e-5f);
        assertArrayEquals(new float[]{U0, V0}, out.uvs.getFirst(), 1e-7f);
        assertEquals(16, out.vertices);
        assertEquals(16, out.uvs.size());
    }

    @Test void wireKeepsColorCountAndEmitsNoTextureCoordinates() {
        var shape = new Model.AnnulusGeometry(.5, 1, Model.GeometryPlane.XY);
        var out = submit(new BasicGeometryRenderer(), shape, 4, sample(.5, 1), IDENTITY, Vec3.ZERO,
                new Matrix4f(), true);
        assertEquals(32, out.vertices);
        assertEquals(0, out.uvs.size());
        assertEquals(0, out.uv2);
        var cached = new BasicGeometryRenderer(new ParametricBasicMeshCache());
        var fallback = new BasicGeometryRenderer(new ParametricBasicMeshCache(0, 0));
        assertEquals(32, submit(cached, shape, 4, sample(.5, 1), IDENTITY, Vec3.ZERO, new Matrix4f(), true).vertices);
        assertEquals(32, submit(fallback, shape, 4, sample(.5, 1), IDENTITY, Vec3.ZERO, new Matrix4f(), true).vertices);
    }

    @Test void legalTinyOuterRadiusKeepsCountAndFiniteUvsForCacheAndFallback() {
        // CorePresentationEvaluator admits any finite inner <= outer; 1e-310 is legal.
        // float geometry collapses to 0, so UVs must not produce 0 * Infinity = NaN.
        var shape = new Model.AnnulusGeometry(0, 1e-310, Model.GeometryPlane.XY);
        for (var renderer : new BasicGeometryRenderer[]{
                new BasicGeometryRenderer(), new BasicGeometryRenderer(new ParametricBasicMeshCache(0, 0))}) {
            var out = submit(renderer, shape, 4, sample(0, 1e-310), IDENTITY, Vec3.ZERO, new Matrix4f());
            assertEquals(16, out.vertices);
            for (int i = 0; i < out.uvs.size(); i++) {
                assertTrue(Float.isFinite(out.uvs.get(i)[0]) && Float.isFinite(out.uvs.get(i)[1]),
                        "tiny-radius UV must stay finite");
                assertEquals(.5f, out.uvs.get(i)[0], 1e-7f);
                assertEquals(.5f, out.uvs.get(i)[1], 1e-7f);
            }
        }
    }

    @Test void subnormalOuterRadiusKeepsUvsInsideTheHalfTexelInterior() {
        // outer=1e-45 is legal; the outer position rounds up to Float.MIN_VALUE (~1.401e-45),
        // so the raw ratio a/outer slightly exceeds 1 and the normalized UV must still clamp.
        var shape = new Model.AnnulusGeometry(0, 1e-45, Model.GeometryPlane.XY);
        for (var renderer : new BasicGeometryRenderer[]{
                new BasicGeometryRenderer(), new BasicGeometryRenderer(new ParametricBasicMeshCache(0, 0))}) {
            var out = submit(renderer, shape, 4, sample(0, 1e-45), IDENTITY, Vec3.ZERO, new Matrix4f());
            assertEquals(16, out.vertices);
            for (float[] uv : out.uvs) {
                assertTrue(Float.isFinite(uv[0]) && Float.isFinite(uv[1]), "subnormal-radius UV must stay finite");
                assertTrue(uv[0] >= .0625f && uv[0] <= .9375f, "u inside width-8 half-texel interior: " + uv[0]);
                assertTrue(uv[1] >= .125f && uv[1] <= .875f, "v inside height-4 half-texel interior: " + uv[1]);
            }
        }
    }

    @Test void collapsedZeroOuterRadiusKeepsCountAndFiniteCenterUvs() {
        var shape = new Model.AnnulusGeometry(0, 0, Model.GeometryPlane.XY);
        var out = submit(new BasicGeometryRenderer(), shape, 4, sample(0, 0), IDENTITY, Vec3.ZERO, new Matrix4f());
        assertEquals(16, out.vertices);
        for (int i = 0; i < out.positions.size(); i++) {
            assertArrayEquals(new float[]{0, 0, 0}, out.positions.get(i), 0);
            assertTrue(Float.isFinite(out.uvs.get(i)[0]) && Float.isFinite(out.uvs.get(i)[1]));
            assertEquals(.5f, out.uvs.get(i)[0], 1e-7f);
            assertEquals(.5f, out.uvs.get(i)[1], 1e-7f);
        }
    }

    private static void assertPlane(Model.GeometryPlane plane, double[][] quad) {
        var shape = new Model.AnnulusGeometry(.5, 1, plane);
        var out = submit(new BasicGeometryRenderer(), shape, 4, sample(.5, 1), IDENTITY, Vec3.ZERO, new Matrix4f());
        assertEquals(16, out.positions.size());
        assertEquals(16, out.uvs.size());
        float[][] expectedUv = {{U0,V0},{U1,V1},{U2,V2},{U3,V3}};
        for (int corner = 0; corner < 4; corner++) {
            assertArrayEquals(toDouble(out.positions.get(corner)), quad[corner], 1e-6, plane + " position " + corner);
            assertArrayEquals(expectedUv[corner], out.uvs.get(corner), 1e-7f, plane + " uv " + corner);
        }
        // The remaining segments are rotations of the same quad; UV closure is asserted elsewhere.
        double minRadius = out.positions.stream()
                .mapToDouble(p -> Math.hypot(p[plane == Model.GeometryPlane.YZ ? 1 : 0],
                        p[plane == Model.GeometryPlane.XY ? 1 : 2])).min().orElseThrow();
        assertEquals(.5, minRadius, 1e-6);
    }

    private static void assertShared(Recorded out, int first, int second, String message) {
        for (int axis = 0; axis < 3; axis++)
            assertEquals(Float.floatToRawIntBits(out.positions.get(first)[axis]),
                    Float.floatToRawIntBits(out.positions.get(second)[axis]), message + " position");
        for (int axis = 0; axis < 2; axis++)
            assertEquals(Float.floatToRawIntBits(out.uvs.get(first)[axis]),
                    Float.floatToRawIntBits(out.uvs.get(second)[axis]), message + " uv");
    }

    private static double[] toDouble(float[] values) {
        return new double[]{values[0], values[1], values[2]};
    }

    private static CoreFrameInterpolator.ComponentSample sample(double inner, double outer) {
        var sample = new CoreFrameInterpolator.ComponentSample();
        sample.geomParam0 = inner;
        sample.geomParam1 = outer;
        sample.scaleX = sample.scaleY = sample.scaleZ = sample.opacity = 1;
        sample.colorR = sample.colorG = sample.colorB = 1;
        return sample;
    }

    private static Recorded submit(BasicGeometryRenderer renderer, Model.AnnulusGeometry shape, int detail,
                                   CoreFrameInterpolator.ComponentSample sample, double[] matrix, Vec3 camera,
                                   Matrix4f view) {
        return submit(renderer, shape, detail, sample, matrix, camera, view, false);
    }

    private static Recorded submit(BasicGeometryRenderer renderer, Model.AnnulusGeometry shape, int detail,
                                   CoreFrameInterpolator.ComponentSample sample, double[] matrix, Vec3 camera,
                                   Matrix4f view, boolean wire) {
        var out = new Recorded();
        renderer.submitTextured(out, shape, detail, sample, matrix, camera, view, 8, 4, wire);
        return out;
    }

    private static final class Recorded implements VertexConsumer {
        final List<float[]> positions = new ArrayList<>();
        final List<float[]> uvs = new ArrayList<>();
        int vertices, uv2;

        @Override public VertexConsumer addVertex(float x, float y, float z) {
            assertTrue(Float.isFinite(x) && Float.isFinite(y) && Float.isFinite(z));
            vertices++;
            positions.add(new float[]{x, y, z});
            return this;
        }
        @Override public VertexConsumer setColor(float r, float g, float b, float a) { return this; }
        @Override public VertexConsumer setColor(int r, int g, int b, int a) { return this; }
        @Override public VertexConsumer setUv(float u, float v) {
            assertTrue(Float.isFinite(u) && Float.isFinite(v));
            uvs.add(new float[]{u, v});
            return this;
        }
        @Override public VertexConsumer setUv1(int u, int v) { return this; }
        @Override public VertexConsumer setUv2(int u, int v) { uv2++; return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
    }
}
