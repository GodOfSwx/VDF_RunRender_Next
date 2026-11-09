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
 * Independent numeric oracle for the textured RING_SHELL helper: literal DOME/TORUS first-quad
 * positions on all three planes, literal planar UVs of the stable radial envelope, fixed authored
 * counts, coincident cap/body and seam UV continuity, cache/fallback parity and bounded UVs for
 * legal subnormal sampled radii. No expectation is derived from the producer.
 */
class TexturedRingShellGeometryTest {
    private static final double[] IDENTITY = {1,0,0, 0,1,0, 0,0,1};
    private static final double[] QUARTER_TURN = {0,1,0, -1,0,0, 0,0,1};

    // width 8, height 4 => half-texel insets .0625 / .125, spans .875 / .75.
    private static final float[][] DOME_UV = {
            {.64583333f, .5f}, {.79166667f, .5f}, {.5f, .25f}, {.5f, .375f}};
    private static final float[][] TORUS_UV = {
            {.9375f, .5f}, {.5f, .125f}, {.5f, .25f}, {.79166667f, .5f}};

    @Test void domeFirstQuadMatchesLiteralPositionsAndEnvelopeUvsOnEveryPlane() {
        assertPlane(Model.RingShellTopology.DOME, new double[][]{
                {.5,0,0},{1,0,1},{0,1,1},{0,.5,0}}, DOME_UV);
    }

    @Test void torusFirstQuadMatchesLiteralPositionsAndEnvelopeUvsOnEveryPlane() {
        assertPlane(Model.RingShellTopology.TORUS, new double[][]{
                {1.5,0,0},{0,1.5,0},{0,1,.5},{1,0,.5}}, TORUS_UV);
    }

    @Test void domeTopologyCountsStayFixedForOpenAndClosedBottom() {
        var renderer = new BasicGeometryRenderer();
        var open = dome(false);
        assertEquals(8, BasicGeometryTopology.vertexCount(open, 0, false) / 4, "DOME S4 P2 = 8 body quads");
        assertEquals(32, submit(renderer, open, sample(1, 1), IDENTITY, Vec3.ZERO, new Matrix4f()).vertices);
        assertEquals(64, submit(renderer, open, sample(1, 1), IDENTITY, Vec3.ZERO, new Matrix4f(), true).vertices);
        var closed = dome(true);
        assertEquals(12, BasicGeometryTopology.vertexCount(closed, 0, false) / 4, "closed DOME adds 4 cap quads");
        assertEquals(48, submit(renderer, closed, sample(1, 1), IDENTITY, Vec3.ZERO, new Matrix4f()).vertices);
        assertEquals(96, submit(renderer, closed, sample(1, 1), IDENTITY, Vec3.ZERO, new Matrix4f(), true).vertices);
    }

    @Test void torusTopologyCountsStayFixedAndClosedBottomHasNoEffect() {
        var renderer = new BasicGeometryRenderer();
        assertEquals(16, BasicGeometryTopology.vertexCount(torus(false), 0, false) / 4, "TORUS S4 P4 = 16 quads");
        assertEquals(64, submit(renderer, torus(false), sample(1, 1), IDENTITY, Vec3.ZERO, new Matrix4f()).vertices);
        assertEquals(128, submit(renderer, torus(false), sample(1, 1), IDENTITY, Vec3.ZERO, new Matrix4f(), true).vertices);
        assertEquals(64, submit(renderer, torus(true), sample(1, 1), IDENTITY, Vec3.ZERO, new Matrix4f()).vertices,
                "closedBottom is meaningless for a closed TORUS");
    }

    @Test void hollowCenterAndAuthoredHeightRemainRealGeometry() {
        var domeOpen = submit(new BasicGeometryRenderer(), dome(false), sample(1, 1), IDENTITY, Vec3.ZERO, new Matrix4f());
        assertRadial(domeOpen, .5, 1.5, "DOME keeps the hollow center");
        double maxZ = Double.NEGATIVE_INFINITY, minZ = Double.POSITIVE_INFINITY;
        for (float[] p : domeOpen.positions) { maxZ = Math.max(maxZ, p[2]); minZ = Math.min(minZ, p[2]); }
        assertEquals(1.0, maxZ, 1e-6, "DOME rises by the authored height");
        assertEquals(0.0, minZ, 1e-6, "open DOME has no bottom cap");

        var domeClosed = submit(new BasicGeometryRenderer(), dome(true), sample(1, 1), IDENTITY, Vec3.ZERO, new Matrix4f());
        assertRadial(domeClosed, .5, 1.5, "closed DOME keeps the hollow center");
        int capAtBase = 0;
        for (float[] p : domeClosed.positions) if (Math.abs(p[2]) < 1e-6) capAtBase++;
        assertTrue(capAtBase >= 12, "closed DOME adds an actual annular bottom cap");

        var torus = submit(new BasicGeometryRenderer(), torus(false), sample(1, 1), IDENTITY, Vec3.ZERO, new Matrix4f());
        assertRadial(torus, .5, 1.5, "TORUS keeps the hollow center");
        double torusMaxZ = Double.NEGATIVE_INFINITY, torusMinZ = Double.POSITIVE_INFINITY;
        for (float[] p : torus.positions) { torusMaxZ = Math.max(torusMaxZ, p[2]); torusMinZ = Math.min(torusMinZ, p[2]); }
        assertEquals(.5, torusMaxZ, 1e-6, "TORUS half-height");
        assertEquals(-.5, torusMinZ, 1e-6, "TORUS half-height");
    }

    @Test void coincidentCapBodyAndBothTorusSeamsShareOneProjectedUv() {
        var renderer = new BasicGeometryRenderer();
        var dome = submit(renderer, dome(true), sample(1, 1), IDENTITY, Vec3.ZERO, new Matrix4f());
        // Cap quad 8 (capRing 0) corner 0 is the outer base point (1.5,0,0); the DOME body
        // reaches that same point at quad 1 (ring 0, profile 1) corner 1.
        assertArrayEquals(dome.positions.get(8 * 4), dome.positions.get(1 * 4 + 1), 0f, "cap/body coincidence");
        assertArrayEquals(dome.uvs.get(8 * 4), dome.uvs.get(1 * 4 + 1), 0f, "cap shares the projected body UV");
        // Cap quad 8 corner 1 is (.5,0,0); body quad 0 corner 0 is the same inner base point.
        assertArrayEquals(dome.positions.get(8 * 4 + 1), dome.positions.get(0), 0f, "inner cap/body coincidence");
        assertArrayEquals(dome.uvs.get(8 * 4 + 1), dome.uvs.get(0), 0f, "inner cap shares the projected body UV");

        var torusOut = submit(renderer, torus(false), sample(1, 1), IDENTITY, Vec3.ZERO, new Matrix4f());
        // Ring seam: quad 12 (ring 3, profile 0) corner 1 wraps its ring index to 0 and coincides
        // with quad 0 corner 0 (ring 0, profile 0).
        int ringSeam = 12 * 4 + 1, ringOrigin = 0;
        assertArrayEquals(torusOut.positions.get(ringSeam), torusOut.positions.get(ringOrigin), 0f,
                "assert the actual ring seam positions coincide before their UVs");
        assertArrayEquals(torusOut.uvs.get(ringSeam), torusOut.uvs.get(ringOrigin), 0f, "ring seam shares one UV");
        // Profile seam: quad 3 (ring 0, profile 3) corner 3 wraps its profile index to 0 and
        // coincides with quad 0 corner 0.
        int profileSeam = 3 * 4 + 3;
        assertArrayEquals(torusOut.positions.get(profileSeam), torusOut.positions.get(0), 0f,
                "assert the actual profile seam positions coincide before their UVs");
        assertArrayEquals(torusOut.uvs.get(profileSeam), torusOut.uvs.get(0), 0f, "profile seam shares one UV");
    }

    @Test void cacheHitAndZeroBudgetFallbackSubmitIdenticalRawVertices() {
        for (Model.RingShellTopology topology : Model.RingShellTopology.values()) {
            for (Model.GeometryPlane plane : Model.GeometryPlane.values()) {
                var shape = new Model.RingShellGeometry(1, 1, 1, topology, topology == Model.RingShellTopology.DOME,
                        4, topology == Model.RingShellTopology.DOME ? 2 : 4, plane);
                var renderer = new BasicGeometryRenderer();
                submit(renderer, shape, sample(.6, .3), IDENTITY, Vec3.ZERO, new Matrix4f()); // real cache hit
                var cached = submit(renderer, shape, sample(.6, .3), IDENTITY, Vec3.ZERO, new Matrix4f());
                var fallback = submit(new BasicGeometryRenderer(new ParametricBasicMeshCache(0, 0)), shape,
                        sample(.6, .3), IDENTITY, Vec3.ZERO, new Matrix4f());
                assertEquals(cached.positions.size(), fallback.positions.size());
                for (int i = 0; i < cached.positions.size(); i++) {
                    for (int axis = 0; axis < 3; axis++)
                        assertEquals(Float.floatToRawIntBits(cached.positions.get(i)[axis]),
                                Float.floatToRawIntBits(fallback.positions.get(i)[axis]),
                                topology + " " + plane + " position " + i);
                    for (int axis = 0; axis < 2; axis++)
                        assertEquals(Float.floatToRawIntBits(cached.uvs.get(i)[axis]),
                                Float.floatToRawIntBits(fallback.uvs.get(i)[axis]),
                                topology + " " + plane + " uv " + i);
                }
            }
        }
    }

    @Test void wireKeepsColorOnlyCountsAndEmitsNoTextureCoordinates() {
        var out = submit(new BasicGeometryRenderer(), dome(true), sample(1, 1), IDENTITY, Vec3.ZERO,
                new Matrix4f(), true);
        assertEquals(96, out.vertices);
        assertEquals(0, out.uvs.size());
        assertEquals(0, out.uv2Count);
        var fallback = new BasicGeometryRenderer(new ParametricBasicMeshCache(0, 0));
        assertEquals(96, submit(fallback, dome(true), sample(1, 1), IDENTITY, Vec3.ZERO, new Matrix4f(), true).vertices);
    }

    @Test void signedScaleBasisAndViewApplyOnceWhileUvUsesRawLocalCoordinates() {
        var sample = sample(1, 1);
        sample.scaleX = -2; sample.scaleY = 3; sample.scaleZ = 4;
        sample.x = 30_000_010; sample.y = 20; sample.z = 30_000_030;
        var out = submit(new BasicGeometryRenderer(), dome(false), sample, QUARTER_TURN,
                new Vec3(30_000_002, 3, 30_000_004), new Matrix4f().translation(3, 4, 5));
        // First DOME corner (x,y,axial)=(.5,0,0) -> scaled(-1,0,0) -> rotated(0,-1,0)
        // -> camera-relative (8,16,26) -> view translation (3,4,5) -> (11,20,31).
        assertArrayEquals(new float[]{11, 20, 31}, out.positions.getFirst(), 1e-5f);
        assertArrayEquals(DOME_UV[0], out.uvs.getFirst(), 1e-7f);
        assertEquals(32, out.vertices);
    }

    @Test void legalTinyAndSubnormalSampledRadiiKeepFiniteBoundedUvsForCacheAndFallback() {
        for (double[] radii : new double[][]{{1e-310, 1e-311}, {1e-45, 2e-46}, {1e-45, 1e-45}}) {
            for (Model.RingShellTopology topology : Model.RingShellTopology.values()) {
                var shape = new Model.RingShellGeometry(1, 1, 1, topology, false,
                        4, topology == Model.RingShellTopology.DOME ? 2 : 4, Model.GeometryPlane.XY);
                // Literal fixed authored fill counts: open DOME 4x2 = 32, TORUS 4x4 = 64.
                int expectedVertices = topology == Model.RingShellTopology.DOME ? 32 : 64;
                for (var renderer : new BasicGeometryRenderer[]{
                        new BasicGeometryRenderer(), new BasicGeometryRenderer(new ParametricBasicMeshCache(0, 0))}) {
                    var out = submit(renderer, shape, sample(radii[0], radii[1]), IDENTITY, Vec3.ZERO, new Matrix4f());
                    assertEquals(expectedVertices, out.vertices, "count never depends on the sampled radius");
                    for (float[] uv : out.uvs) {
                        assertTrue(Float.isFinite(uv[0]) && Float.isFinite(uv[1]), "tiny-radius UV must stay finite");
                        assertTrue(uv[0] >= .0625f && uv[0] <= .9375f, "u inside width-8 half-texel interior: " + uv[0]);
                        assertTrue(uv[1] >= .125f && uv[1] <= .875f, "v inside height-4 half-texel interior: " + uv[1]);
                    }
                }
            }
        }
    }

    private static void assertPlane(Model.RingShellTopology topology, double[][] local, float[][] expectedUv) {
        int profiles = topology == Model.RingShellTopology.DOME ? 2 : 4;
        for (Model.GeometryPlane plane : Model.GeometryPlane.values()) {
            var shapeForPlane = new Model.RingShellGeometry(1, 1, 1, topology, false, 4, profiles, plane);
            var out = submit(new BasicGeometryRenderer(), shapeForPlane, sample(1, 1), IDENTITY, Vec3.ZERO,
                    new Matrix4f());
            assertEquals((4 * profiles) * 4, out.vertices, topology + " " + plane + " fixed authored fill count");
            for (int corner = 0; corner < 4; corner++) {
                assertArrayEquals(mapPlane(plane, local[corner]), toDouble(out.positions.get(corner)), 1e-6,
                        topology + " " + plane + " position " + corner);
                assertArrayEquals(expectedUv[corner], out.uvs.get(corner), 1e-7f,
                        topology + " " + plane + " uv " + corner);
            }
        }
    }

    /** Declared plane axes, not the shared production mapping helper. */
    private static double[] mapPlane(Model.GeometryPlane plane, double[] xyz) {
        double x = xyz[0], y = xyz[1], axial = xyz[2];
        return switch (plane) {
            case XY -> new double[]{x, y, axial};
            case XZ -> new double[]{x, axial, -y};
            case YZ -> new double[]{axial, x, y};
        };
    }

    private static Model.RingShellGeometry dome(boolean closedBottom) {
        return new Model.RingShellGeometry(1, 1, 1, Model.RingShellTopology.DOME, closedBottom,
                4, 2, Model.GeometryPlane.XY);
    }

    private static Model.RingShellGeometry torus(boolean closedBottom) {
        return new Model.RingShellGeometry(1, 1, 1, Model.RingShellTopology.TORUS, closedBottom,
                4, 4, Model.GeometryPlane.XY);
    }

    private static void assertRadial(Recorded out, double min, double max, String message) {
        double actualMin = Double.POSITIVE_INFINITY, actualMax = Double.NEGATIVE_INFINITY;
        for (float[] p : out.positions) {
            double radial = Math.hypot(p[0], p[1]);
            actualMin = Math.min(actualMin, radial);
            actualMax = Math.max(actualMax, radial);
        }
        assertEquals(min, actualMin, 1e-6, message);
        assertEquals(max, actualMax, 1e-6, message);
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

    private static Recorded submit(BasicGeometryRenderer renderer, Model.RingShellGeometry shape,
                                   CoreFrameInterpolator.ComponentSample sample, double[] matrix, Vec3 camera,
                                   Matrix4f view) {
        return submit(renderer, shape, sample, matrix, camera, view, false);
    }

    private static Recorded submit(BasicGeometryRenderer renderer, Model.RingShellGeometry shape,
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
        @Override public VertexConsumer setUv2(int u, int v) { uv2Count++; return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
    }
}
