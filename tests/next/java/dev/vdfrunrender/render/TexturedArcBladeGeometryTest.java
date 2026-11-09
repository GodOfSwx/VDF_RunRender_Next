package dev.vdfrunrender.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.archetype.vfx.core.CoreFrameInterpolator;
import dev.archetype.vfx.core.Model;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Independent numeric oracle for the textured arc blade: literal first-quad positions and planar
 * UVs on all three planes, fixed authored counts, coincident-vertex UV continuity, cache/fallback
 * parity and bounded UVs for legal subnormal radii. No oracle is derived from the producer.
 */
class TexturedArcBladeGeometryTest {
    private static final double[] IDENTITY = {1,0,0, 0,1,0, 0,0,1};
    private static final double[] QUARTER_TURN = {0,1,0, -1,0,0, 0,0,1};
    private static final double SQRT3_OVER_2 = Math.sqrt(3) / 2;
    private static final float U_OUTER = .9375f, U_INNER_LAST = .64583333f, V_MID = .5f;

    @Test void firstQuadPositionsAndPlanarUvsMatchInteriorOfEnvelopeOnEveryPlane() {
        for (Model.GeometryPlane plane : Model.GeometryPlane.values()) {
            var out = submit(new BasicGeometryRenderer(), flat(plane), sample(1, 1), IDENTITY, Vec3.ZERO, new Matrix4f());
            assertEquals(12, out.vertices, "flat S3 B1 = 3 quads");
            assertEquals(12, out.uvs.size());
            assertEquals(12, out.uv2Count);
            assertEquals(240, out.uv2Value);
            double[][] expected = switch (plane) {
                case XY -> new double[][]{{1.5,0,0},{1.5*SQRT3_OVER_2,.75,0},{.5*SQRT3_OVER_2,.25,0},{.5,0,0}};
                case XZ -> new double[][]{{1.5,0,-0},{1.5*SQRT3_OVER_2,0,-.75},{.5*SQRT3_OVER_2,0,-.25},{.5,0,-0}};
                case YZ -> new double[][]{{0,1.5,0},{0,1.5*SQRT3_OVER_2,.75},{0,.5*SQRT3_OVER_2,.25},{0,.5,0}};
            };
            for (int corner = 0; corner < 4; corner++)
                assertArrayEquals(expected[corner], toDouble(out.positions.get(corner)), 1e-6, plane + " position " + corner);
            // Envelope Rout = r + w/2 = 1.5, so u = .5 + a/3 and v = .5 - b/3, then half-texel inset.
            assertArrayEquals(new float[]{U_OUTER, V_MID}, out.uvs.get(0), 1e-7f, plane + " outer corner");
            assertArrayEquals(new float[]{U_INNER_LAST, V_MID}, out.uvs.get(3), 1e-7f, plane + " inner edge");
        }
    }

    @Test void thickTaperedAndFullSweepVariantsKeepAuthoredTopologyCounts() {
        var renderer = new BasicGeometryRenderer();
        var thick = thick(Model.GeometryPlane.XY, .2, 0, 0, 90);
        assertEquals(14 * 4, submit(renderer, thick, sample(1, 1), IDENTITY, Vec3.ZERO, new Matrix4f()).vertices,
                "thick S3 B1 with both taper-zero caps = 14 quads");
        assertEquals(14 * 8, submit(renderer, thick, sample(1, 1), IDENTITY, Vec3.ZERO, new Matrix4f(), true).vertices);
        var tapered = thick(Model.GeometryPlane.XY, .2, .2, .2, 90);
        assertEquals(12 * 4, submit(renderer, tapered, sample(1, 1), IDENTITY, Vec3.ZERO, new Matrix4f()).vertices,
                "non-zero tapers have no end caps = 12 quads");
        var full = thick(Model.GeometryPlane.XY, .2, 0, 0, 360);
        assertEquals(12 * 4, submit(renderer, full, sample(1, 1), IDENTITY, Vec3.ZERO, new Matrix4f()).vertices,
                "full sweep closes itself, both caps are omitted = 12 quads");
        assertEquals(12 * 8, submit(renderer, full, sample(1, 1), IDENTITY, Vec3.ZERO, new Matrix4f(), true).vertices);
    }

    @Test void geometryKeepsItsCutoutHoleAndTaperShape() {
        var flat = submit(new BasicGeometryRenderer(), flat(Model.GeometryPlane.XY), sample(1, 1), IDENTITY, Vec3.ZERO, new Matrix4f());
        double minRadius = Double.POSITIVE_INFINITY;
        for (float[] p : flat.positions) {
            double angle = Math.toDegrees(Math.atan2(p[1], p[0]));
            assertTrue(angle >= -1e-6 && angle <= 90 + 1e-6, "partial 0..90 degree cutout is real geometry: " + angle);
            minRadius = Math.min(minRadius, Math.hypot(p[0], p[1]));
        }
        assertEquals(.5, minRadius, 1e-6, "the center hole is real geometry, never a filled wedge");
        // Hand-derived taper: at t=1/3 smoothstep(2/3)=20/27, so outer r=37/27, inner r=17/27,
        // front axial z=10/27 at the 60 degree sample of a 180 degree sweep. The test does not
        // call the shared taper helper to build its own expectation.
        var tapered = new Model.ArcBladeGeometry(1, 1, 0, 180, 3, 1, .5, .5, 1, Model.GeometryPlane.XY);
        var shaped = submit(new BasicGeometryRenderer(), tapered, sample(1, 1), IDENTITY, Vec3.ZERO, new Matrix4f());
        double outerRadial = 37.0 / 27.0, innerRadial = 17.0 / 27.0, axial = 10.0 / 27.0;
        double c = outerRadial * .5, s = outerRadial * SQRT3_OVER_2;
        double ci = innerRadial * .5, si = innerRadial * SQRT3_OVER_2;
        assertArrayEquals(new double[]{1, 0, 0}, toDouble(shaped.positions.get(0)), 1e-6, "taper start width is zero");
        assertArrayEquals(new double[]{c, s, axial}, toDouble(shaped.positions.get(1)), 1e-6, "outer tapered at 1/3");
        assertArrayEquals(new double[]{ci, si, axial}, toDouble(shaped.positions.get(2)), 1e-6, "inner tapered at 1/3");
        assertArrayEquals(new double[]{1, 0, 0}, toDouble(shaped.positions.get(3)), 1e-6, "inner start width is zero");
        // Third front quad (segment 2, front face) ends at t=1 with taper 0 and the 180 degree angle.
        assertArrayEquals(new double[]{-1, 0, 0}, toDouble(shaped.positions.get(8 * 4 + 1)), 1e-6,
                "taper end collapses to the centerline at 180 degrees");
    }

    @Test void coincidentPositionsAcrossBodyWallsAndCapsShareOneUvAndTheFullSweepSeamMatches() {
        var renderer = new BasicGeometryRenderer();
        var thick = thick(Model.GeometryPlane.XY, .2, 0, 0, 180);
        var out = submit(renderer, thick, sample(1, 1), IDENTITY, Vec3.ZERO, new Matrix4f());
        Map<String, String> uvByPosition = new HashMap<>();
        int coincident = 0;
        for (int i = 0; i < out.positions.size(); i++) {
            String key = bits(out.positions.get(i));
            String uv = bits(out.uvs.get(i));
            String previous = uvByPosition.putIfAbsent(key, uv);
            if (previous != null) {
                coincident++;
                assertEquals(previous, uv, "coincident XYZ must share one projected UV");
            }
        }
        assertTrue(coincident > 0, "walls/caps must actually coincide with body vertices in this fixture");

        var full = thick(Model.GeometryPlane.XY, .2, 0, 0, 360);
        var seam = submit(renderer, full, sample(1, 1), IDENTITY, Vec3.ZERO, new Matrix4f());
        // Thick segments emit 4 quads each (front, back, outer wall, inner wall); no caps at 360.
        // Segment 2's front t1 corner (quad 8, corner 1) wraps to angle 0 and must coincide with
        // segment 0's front t0 outer corner.
        int wrapped = 8 * 4 + 1;
        assertArrayEquals(seam.positions.get(0), seam.positions.get(wrapped), 0f, "full-sweep seam positions coincide");
        assertArrayEquals(seam.uvs.get(0), seam.uvs.get(wrapped), 0f, "seam shares one projected UV");
    }

    @Test void wireKeepsColorOnlyCountsAndEmitsNoTextureCoordinates() {
        var renderer = new BasicGeometryRenderer();
        var out = submit(renderer, flat(Model.GeometryPlane.XY), sample(1, 1), IDENTITY, Vec3.ZERO, new Matrix4f(), true);
        assertEquals(24, out.vertices, "wire doubles every quad as line pairs");
        assertEquals(0, out.uvs.size());
        assertEquals(0, out.uv2Count);
        var fallback = new BasicGeometryRenderer(new ParametricBasicMeshCache(0, 0));
        assertEquals(24, submit(fallback, flat(Model.GeometryPlane.XY), sample(1, 1), IDENTITY, Vec3.ZERO, new Matrix4f(), true).vertices);
    }

    @Test void warmedCacheHitAndZeroBudgetAnalyticFallbackSubmitIdenticalRawVertices() {
        for (Model.GeometryPlane plane : Model.GeometryPlane.values()) {
            var shape = thick(plane, .2, .15, .15, 180);
            var renderer = new BasicGeometryRenderer();
            submit(renderer, shape, sample(1, .6), IDENTITY, Vec3.ZERO, new Matrix4f()); // warm the SAME backend
            var cached = submit(renderer, shape, sample(1, .6), IDENTITY, Vec3.ZERO, new Matrix4f());
            var fallback = submit(new BasicGeometryRenderer(new ParametricBasicMeshCache(0, 0)), shape,
                    sample(1, .6), IDENTITY, Vec3.ZERO, new Matrix4f());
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

    @Test void signedScaleBasisAndViewApplyOnceWhileUvUsesRawLocalCoordinates() {
        var sample = sample(1, 1);
        sample.scaleX = -2; sample.scaleY = 3; sample.scaleZ = 4;
        sample.x = 30_000_010; sample.y = 20; sample.z = 30_000_030;
        var out = submit(new BasicGeometryRenderer(), flat(Model.GeometryPlane.XY), sample, QUARTER_TURN,
                new Vec3(30_000_002, 3, 30_000_004), new Matrix4f().translation(3, 4, 5));
        // Outer angle zero: (1.5,0,0) -> scaled(-3,0,0) -> rotated(0,-3,0) -> (8,14,26) -> view (11,18,31).
        assertArrayEquals(new float[]{11, 18, 31}, out.positions.getFirst(), 1e-5f);
        assertArrayEquals(new float[]{U_OUTER, V_MID}, out.uvs.getFirst(), 1e-7f);
        assertEquals(12, out.vertices);
    }

    @Test void legalTinyAndSubnormalRadiiKeepFiniteBoundedUvsWithCollapsedFloatGeometry() {
        for (double[] radii : new double[][]{{1e-310, 1e-311}, {1e-45, 2e-46}}) {
            var shape = thick(Model.GeometryPlane.XY, .2, 0, 0, 180);
            for (var renderer : new BasicGeometryRenderer[]{
                    new BasicGeometryRenderer(), new BasicGeometryRenderer(new ParametricBasicMeshCache(0, 0))}) {
                var out = submit(renderer, shape, sample(radii[0], radii[1]), IDENTITY, Vec3.ZERO, new Matrix4f());
                assertEquals(14 * 4, out.vertices, "count never depends on the sampled radius");
                for (float[] uv : out.uvs) {
                    assertTrue(Float.isFinite(uv[0]) && Float.isFinite(uv[1]), "tiny-radius UV must stay finite");
                    assertTrue(uv[0] >= .0625f && uv[0] <= .9375f, "u inside width-8 half-texel interior: " + uv[0]);
                    assertTrue(uv[1] >= .125f && uv[1] <= .875f, "v inside height-4 half-texel interior: " + uv[1]);
                }
            }
        }
    }

    private static Model.ArcBladeGeometry flat(Model.GeometryPlane plane) {
        return new Model.ArcBladeGeometry(1, 1, 0, 90, 3, 1, 0, 0, 0, plane);
    }

    private static Model.ArcBladeGeometry thick(Model.GeometryPlane plane, double thickness,
                                                double taperStart, double taperEnd, double sweep) {
        return new Model.ArcBladeGeometry(1, 1, 0, sweep, 3, 1, taperStart, taperEnd, thickness, plane);
    }

    private static String bits(float[] values) {
        var text = new StringBuilder();
        for (float value : values) text.append(Float.floatToRawIntBits(value)).append(',');
        return text.toString();
    }

    private static double[] toDouble(float[] values) {
        return new double[]{values[0], values[1], values[2]};
    }

    private static CoreFrameInterpolator.ComponentSample sample(double radius, double width) {
        var sample = new CoreFrameInterpolator.ComponentSample();
        sample.geomParam0 = radius;
        sample.geomParam1 = width;
        sample.scaleX = sample.scaleY = sample.scaleZ = sample.opacity = 1;
        sample.colorR = sample.colorG = sample.colorB = 1;
        return sample;
    }

    private static Recorded submit(BasicGeometryRenderer renderer, Model.ArcBladeGeometry shape,
                                   CoreFrameInterpolator.ComponentSample sample, double[] matrix, Vec3 camera,
                                   Matrix4f view) {
        return submit(renderer, shape, sample, matrix, camera, view, false);
    }

    private static Recorded submit(BasicGeometryRenderer renderer, Model.ArcBladeGeometry shape,
                                   CoreFrameInterpolator.ComponentSample sample, double[] matrix, Vec3 camera,
                                   Matrix4f view, boolean wire) {
        var out = new Recorded();
        renderer.submitTextured(out, shape, 0, sample, matrix, camera, view, 8, 4, wire);
        return out;
    }

    private static final class Recorded implements VertexConsumer {
        final List<float[]> positions = new ArrayList<>();
        final List<float[]> uvs = new ArrayList<>();
        int vertices, uv2Count;
        int uv2Value = -1;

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
        @Override public VertexConsumer setUv2(int u, int v) { uv2Count++; uv2Value = u; return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
    }
}
