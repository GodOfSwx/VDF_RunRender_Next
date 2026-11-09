package dev.vdfrunrender.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.archetype.vfx.core.CoreFrameInterpolator;
import dev.archetype.vfx.core.Model;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class TexturedDirectionalHullMeshTest {
    private static final double[] IDENTITY = {1,0,0, 0,1,0, 0,0,1};
    private static final double[] MIRROR_Z = {1,0,0, 0,1,0, 0,0,-1};

    // Four-sided cylinder: radius 1 at both normalized profile keys.
    private static Model.DirectionalHullGeometry cylinder(Model.GeometryPivot pivot) {
        return new Model.DirectionalHullGeometry(1, 1, 4,
                List.of(new Model.ScalarKey(0, 1), new Model.ScalarKey(1, 1)), pivot);
    }

    @Test void submitsHandDerivedCylinderSidesAndCapsWithInsetUvs() {
        var recorded = new Recorded();
        // Length 3 (geomParam0), radial 2 (geomParam1), 8x4 image => inset .0625/.125.
        TexturedDirectionalHullMesh.submit(recorded, cylinder(Model.GeometryPivot.START), 4,
                sample(3, 2), IDENTITY, Vec3.ZERO, new Matrix4f(), 8, 4, false);

        assertEquals(48, recorded.positions.size());
        assertEquals(48, recorded.uvs.size());
        assertEquals(48, recorded.lights.size());
        // Side quad slice 0, START pivot: (r,0,0),(0,r,0),(0,r,L),(r,0,L).
        assertPosition(recorded, 0, 2, 0, 0);
        assertPosition(recorded, 1, 0, 2, 0);
        assertPosition(recorded, 2, 0, 2, 3);
        assertPosition(recorded, 3, 2, 0, 3);
        assertUv(recorded, 0, .0625f, .875f);
        assertUv(recorded, 1, .28125f, .875f);
        assertUv(recorded, 2, .28125f, .125f);
        assertUv(recorded, 3, .0625f, .125f);

        // Start cap fan (quad 4): centre then clockwise perimeter, last corner repeated.
        assertPosition(recorded, 16, 0, 0, 0);
        assertPosition(recorded, 17, 0, 2, 0);
        assertPosition(recorded, 18, 2, 0, 0);
        assertPosition(recorded, 19, 2, 0, 0);
        assertUv(recorded, 16, .5f, .5f);
        assertUv(recorded, 17, .5f, .125f);
        assertUv(recorded, 18, .0625f, .5f);
        assertUv(recorded, 19, .0625f, .5f);

        // End cap fan (quad 8): capSign +1 mirrors the disk U axis.
        assertPosition(recorded, 32, 0, 0, 3);
        assertPosition(recorded, 33, 2, 0, 3);
        assertPosition(recorded, 34, 0, 2, 3);
        assertPosition(recorded, 35, 0, 2, 3);
        assertUv(recorded, 32, .5f, .5f);
        assertUv(recorded, 33, .9375f, .5f);
        assertUv(recorded, 34, .5f, .125f);
        assertUv(recorded, 35, .5f, .125f);
        for (float[] uv : recorded.uvs) for (float value : uv) assertTrue(Float.isFinite(value));
        for (int[] light : recorded.lights) assertArrayEquals(new int[]{240,240}, light);
    }

    @Test void seamCornersSharePositionsButKeepDistinctEdgeUvs() {
        var recorded = new Recorded();
        TexturedDirectionalHullMesh.submit(recorded, cylinder(Model.GeometryPivot.START), 4,
                sample(3, 2), IDENTITY, Vec3.ZERO, new Matrix4f(), 8, 4, false);

        // Quad 3 corner 1 closes the loop at angle 2*pi; quad 0 corner 0 starts at angle 0.
        assertPosition(recorded, 13, 2, 0, 0);
        assertPosition(recorded, 0, 2, 0, 0);
        assertEquals(recorded.uvs.get(0)[1], recorded.uvs.get(13)[1], 0f);
        assertEquals(.9375f, recorded.uvs.get(13)[0], 1e-6f);
        assertEquals(.0625f, recorded.uvs.get(0)[0], 1e-6f);
        assertTrue(Math.abs(recorded.uvs.get(13)[0] - recorded.uvs.get(0)[0]) > 1e-6f);
    }

    @Test void startAndCenterPivotsShiftOnlyAxialPositions() {
        var start = new Recorded();
        TexturedDirectionalHullMesh.submit(start, cylinder(Model.GeometryPivot.START), 4,
                sample(3, 1), IDENTITY, Vec3.ZERO, new Matrix4f(), 8, 4, false);
        var center = new Recorded();
        TexturedDirectionalHullMesh.submit(center, cylinder(Model.GeometryPivot.CENTER), 4,
                sample(3, 1), IDENTITY, Vec3.ZERO, new Matrix4f(), 8, 4, false);

        assertEquals(0, start.positions.get(0)[2], 1e-6f);
        assertEquals(3, start.positions.get(2)[2], 1e-6f);
        assertEquals(-1.5f, center.positions.get(0)[2], 1e-6f);
        assertEquals(1.5f, center.positions.get(2)[2], 1e-6f);
        for (int i = 0; i < 48; i++) {
            assertEquals(start.uvs.get(i)[0], center.uvs.get(i)[0], 0f);
            assertEquals(start.uvs.get(i)[1], center.uvs.get(i)[1], 0f);
        }
        // Start cap sits at the pivot, end cap one normalized length away.
        assertEquals(0, start.positions.get(16)[2], 1e-6f);
        assertEquals(3, start.positions.get(32)[2], 1e-6f);
        assertEquals(-1.5f, center.positions.get(16)[2], 1e-6f);
        assertEquals(1.5f, center.positions.get(32)[2], 1e-6f);
    }

    @Test void vComesFromNormalizedAuthoredProfileTimesNotPivot() {
        var profile = List.of(new Model.ScalarKey(0, .5), new Model.ScalarKey(.4, 1), new Model.ScalarKey(1, .5));
        var startGeometry = new Model.DirectionalHullGeometry(1, 1, 4, profile, Model.GeometryPivot.START);
        var centerGeometry = new Model.DirectionalHullGeometry(1, 1, 4, profile, Model.GeometryPivot.CENTER);
        var start = new Recorded();
        var center = new Recorded();
        TexturedDirectionalHullMesh.submit(start, startGeometry, 4, sample(3, 1), IDENTITY, Vec3.ZERO,
                new Matrix4f(), 4, 4, false);
        TexturedDirectionalHullMesh.submit(center, centerGeometry, 4, sample(3, 1), IDENTITY, Vec3.ZERO,
                new Matrix4f(), 4, 4, false);

        assertEquals(64, start.positions.size());
        // Ring 0 lower corners use time 0, ring 1 uses time .4, independent of pivot.
        assertEquals(.875f, start.uvs.get(0)[1], 1e-6f);
        assertEquals(.575f, start.uvs.get(16)[1], 1e-6f);
        assertEquals(start.uvs.get(16)[1], center.uvs.get(16)[1], 0f);
        assertEquals(.125f, start.uvs.get(0)[0], 1e-6f);
    }

    @Test void facetCountsFollowPlannedTopologyAtSeveralLodValues() {
        // Authored facets are 16; the planner-supplied LOD facets drive both mesh and submission.
        var geometry = new Model.DirectionalHullGeometry(1, 1, 16,
                List.of(new Model.ScalarKey(0, 1), new Model.ScalarKey(1, 1)), Model.GeometryPivot.START);
        for (int facets : new int[]{3, 5, 8}) {
            var recorded = new Recorded();
            TexturedDirectionalHullMesh.submit(recorded, geometry, facets, sample(2.5, 1.7), IDENTITY,
                    Vec3.ZERO, new Matrix4f(), 16, 16, false);
            int expected = (geometry.profile().size() + 1) * facets * 4;
            assertEquals(expected, recorded.positions.size());
            assertEquals(expected, BasicMeshes.directionalHull(geometry, facets).length / 12 * 4);
            assertEquals(expected, recorded.colors.size());
            assertEquals(expected, recorded.uvs.size());
            assertEquals(expected, recorded.lights.size());
        }
    }

    @Test void signedScalesAndReflectedBasisPreserveUvOwnershipAndOutwardWinding() {
        var sample = sample(1, 1);
        sample.scaleX = -2;
        sample.scaleY = 3;
        sample.scaleZ = 4;
        var recorded = new Recorded();
        TexturedDirectionalHullMesh.submit(recorded, cylinder(Model.GeometryPivot.START), 4, sample,
                IDENTITY, Vec3.ZERO, new Matrix4f(), 8, 4, false);

        // Reflection reverses traversal to mesh corners 0,3,2,1; UVs follow each original corner.
        assertPosition(recorded, 0, -2, 0, 0);
        assertUv(recorded, 0, .0625f, .875f);
        assertPosition(recorded, 1, -2, 0, 4);
        assertUv(recorded, 1, .0625f, .125f);
        assertPosition(recorded, 2, 0, 3, 4);
        assertUv(recorded, 2, .28125f, .125f);
        assertPosition(recorded, 3, 0, 3, 0);
        assertUv(recorded, 3, .28125f, .875f);
        assertOutwardWinding(recorded, 0, IDENTITY);

        // Reflected basis alone also reverses, so the same corner order is outward in the mirrored frame.
        var basis = new Recorded();
        TexturedDirectionalHullMesh.submit(basis, cylinder(Model.GeometryPivot.START), 4, sample(3, 2),
                MIRROR_Z, Vec3.ZERO, new Matrix4f(), 8, 4, false);
        assertPosition(basis, 0, 2, 0, 0);
        assertUv(basis, 0, .0625f, .875f);
        assertPosition(basis, 1, 2, 0, -3);
        assertUv(basis, 1, .0625f, .125f);
        assertOutwardWinding(basis, 0, MIRROR_Z);
    }

    @Test void cameraRelativeCoordinatesStayExactAtThirtyMillionBlockOffsets() {
        var sample = sample(3, 2);
        sample.x = 30_000_004;
        sample.y = 64;
        sample.z = -30_000_006;
        var recorded = new Recorded();
        TexturedDirectionalHullMesh.submit(recorded, cylinder(Model.GeometryPivot.START), 4, sample,
                IDENTITY, new Vec3(30_000_000, 64, -30_000_000), new Matrix4f().translation(3, 4, 5),
                8, 4, false);
        // Camera-relative local corner (2,0,0) then the view translation gives (9,4,-1).
        assertPosition(recorded, 0, 9, 4, -1);
    }

    @Test void tintClampsOpacityAndInvisibleOrZeroAxisScaleSubmitsNothing() {
        var sample = sample(1, 1);
        sample.colorR = .2;
        sample.colorG = .6;
        sample.colorB = .8;
        sample.opacity = .35;
        var recorded = new Recorded();
        TexturedDirectionalHullMesh.submit(recorded, cylinder(Model.GeometryPivot.START), 4, sample,
                IDENTITY, Vec3.ZERO, new Matrix4f(), 16, 16, false);
        assertEquals(48, recorded.colors.size());
        for (float[] color : recorded.colors) assertArrayEquals(new float[]{.2f,.6f,.8f,.35f}, color, 1e-6f);

        sample.opacity = 4;
        var clamped = new Recorded();
        TexturedDirectionalHullMesh.submit(clamped, cylinder(Model.GeometryPivot.START), 4, sample,
                IDENTITY, Vec3.ZERO, new Matrix4f(), 16, 16, false);
        for (float[] color : clamped.colors) assertEquals(1, color[3], 0);

        for (int axis = 0; axis < 3; axis++) {
            var zero = sample(1, 1);
            if (axis == 0) zero.scaleX = 0;
            if (axis == 1) zero.scaleY = 0;
            if (axis == 2) zero.scaleZ = 0;
            var hidden = new Recorded();
            TexturedDirectionalHullMesh.submit(hidden, cylinder(Model.GeometryPivot.START), 4, zero,
                    IDENTITY, Vec3.ZERO, new Matrix4f(), 8, 8, false);
            assertTrue(hidden.positions.isEmpty());
        }
        var invisible = new Recorded();
        TexturedDirectionalHullMesh.submit(invisible, cylinder(Model.GeometryPivot.START), 4, sample(1, 1, 0),
                IDENTITY, Vec3.ZERO, new Matrix4f(), 8, 8, false);
        assertTrue(invisible.positions.isEmpty());
    }

    @Test void zeroCapRadiusAndZeroEvaluatedDimensionsStayFiniteAndComplete() {
        var tapered = new Model.DirectionalHullGeometry(1, 1, 4,
                List.of(new Model.ScalarKey(0, 1), new Model.ScalarKey(1, 0)), Model.GeometryPivot.START);
        var recorded = new Recorded();
        TexturedDirectionalHullMesh.submit(recorded, tapered, 4, sample(3, 2), IDENTITY, Vec3.ZERO,
                new Matrix4f(), 8, 4, false);
        assertEquals(48, recorded.positions.size());
        for (float[] position : recorded.positions) for (float value : position) assertTrue(Float.isFinite(value));
        // Zero-radius end cap still submits its full fan with centre UVs.
        for (int vertex = 32; vertex < 48; vertex++) assertUv(recorded, vertex, .5f, .5f);
        // Start cap keeps its planar disk UVs, so the zero-radius rule is per cap.
        assertEquals(.0625f, recorded.uvs.get(18)[0], 1e-6f);

        // Evaluated length/radial scale of zero is legal: topology is reserved, not culled.
        var degenerate = sample(0, 0);
        var zeroDims = new Recorded();
        TexturedDirectionalHullMesh.submit(zeroDims, cylinder(Model.GeometryPivot.START), 4, degenerate,
                IDENTITY, Vec3.ZERO, new Matrix4f(), 8, 4, false);
        assertEquals(48, zeroDims.positions.size());
        for (float[] position : zeroDims.positions) {
            assertArrayEquals(new float[]{0,0,0}, position, 1e-6f);
            for (float value : position) assertTrue(Float.isFinite(value));
        }
    }

    @Test void wireMatchesLegacyQuadEdgesAttributesAndCounts() {
        var geometry = cylinder(Model.GeometryPivot.START);
        var fill = new Recorded();
        var wire = new Recorded();
        TexturedDirectionalHullMesh.submit(fill, geometry, 4, sample(3, 2), IDENTITY, Vec3.ZERO,
                new Matrix4f(), 8, 4, false);
        TexturedDirectionalHullMesh.submit(wire, geometry, 4, sample(3, 2), IDENTITY, Vec3.ZERO,
                new Matrix4f(), 8, 4, true);

        assertEquals(BasicMeshes.directionalHull(geometry, 4).length / 12 * 8, wire.positions.size());
        assertEquals(96, wire.positions.size());
        assertEquals(96, wire.colors.size());
        assertEquals(0, wire.uvCalls);
        assertEquals(0, wire.uv1Calls);
        assertEquals(0, wire.uv2Calls);
        assertEquals(0, wire.normalCalls);

        // Legacy wire convention: every quad is (0,1),(1,2),(2,3),(3,0); cap quads keep
        // the repeated-corner degenerate edge instead of dropping it.
        for (int quad = 0; quad < 12; quad++) {
            int wireAt = quad * 8, fillAt = quad * 4;
            assertArrayEquals(fill.positions.get(fillAt), wire.positions.get(wireAt), 0f);
            assertArrayEquals(fill.positions.get(fillAt + 1), wire.positions.get(wireAt + 1), 0f);
            assertArrayEquals(fill.positions.get(fillAt + 1), wire.positions.get(wireAt + 2), 0f);
            assertArrayEquals(fill.positions.get(fillAt + 2), wire.positions.get(wireAt + 3), 0f);
            assertArrayEquals(fill.positions.get(fillAt + 2), wire.positions.get(wireAt + 4), 0f);
            assertArrayEquals(fill.positions.get(fillAt + 3), wire.positions.get(wireAt + 5), 0f);
            assertArrayEquals(fill.positions.get(fillAt + 3), wire.positions.get(wireAt + 6), 0f);
            assertArrayEquals(fill.positions.get(fillAt), wire.positions.get(wireAt + 7), 0f);
        }
        for (int capQuad = 4; capQuad < 12; capQuad++) {
            int at = capQuad * 8;
            assertArrayEquals(wire.positions.get(at + 4), wire.positions.get(at + 5), 0f);
        }
    }

    private static CoreFrameInterpolator.ComponentSample sample(double length, double radial) {
        return sample(length, radial, .75);
    }

    private static CoreFrameInterpolator.ComponentSample sample(double length, double radial, double opacity) {
        var sample = new CoreFrameInterpolator.ComponentSample();
        sample.geomParam0 = length;
        sample.geomParam1 = radial;
        sample.scaleX = 1;
        sample.scaleY = 1;
        sample.scaleZ = 1;
        sample.colorR = .4;
        sample.colorG = .5;
        sample.colorB = .6;
        sample.opacity = opacity;
        return sample;
    }

    private static void assertPosition(Recorded recorded, int vertex, float x, float y, float z) {
        assertArrayEquals(new float[]{x,y,z}, recorded.positions.get(vertex), 1e-5f);
    }

    private static void assertUv(Recorded recorded, int vertex, float u, float v) {
        assertArrayEquals(new float[]{u,v}, recorded.uvs.get(vertex), 1e-6f);
    }

    private static void assertOutwardWinding(Recorded recorded, int quad, double[] matrix) {
        int at = quad * 4;
        float[] a = recorded.positions.get(at), b = recorded.positions.get(at + 1), c = recorded.positions.get(at + 2);
        float[] cross = cross(a, b, c);
        float[] center = {
                (a[0] + b[0] + c[0] + recorded.positions.get(at + 3)[0]) * .25f,
                (a[1] + b[1] + c[1] + recorded.positions.get(at + 3)[1]) * .25f,
                (a[2] + b[2] + c[2] + recorded.positions.get(at + 3)[2]) * .25f
        };
        // Hull axis is local +Z transformed by the basis; remove it to get the radial direction.
        float ax = (float) matrix[6], ay = (float) matrix[7], az = (float) matrix[8];
        float lengthSquared = ax * ax + ay * ay + az * az;
        float projection = (center[0] * ax + center[1] * ay + center[2] * az) / lengthSquared;
        float[] radial = {center[0] - projection * ax, center[1] - projection * ay, center[2] - projection * az};
        assertTrue(dot(cross, radial) > 0, "quad " + quad + " must wind outward after reversal");
    }

    private static float[] cross(float[] a, float[] b, float[] c) {
        float ux = b[0] - a[0], uy = b[1] - a[1], uz = b[2] - a[2];
        float vx = c[0] - a[0], vy = c[1] - a[1], vz = c[2] - a[2];
        return new float[]{uy * vz - uz * vy, uz * vx - ux * vz, ux * vy - uy * vx};
    }

    private static float dot(float[] a, float[] b) { return a[0] * b[0] + a[1] * b[1] + a[2] * b[2]; }

    private static final class Recorded implements VertexConsumer {
        final List<float[]> positions = new ArrayList<>(), colors = new ArrayList<>(), uvs = new ArrayList<>();
        final List<int[]> lights = new ArrayList<>();
        int uvCalls, uv1Calls, uv2Calls, normalCalls;

        @Override public VertexConsumer addVertex(float x, float y, float z) { positions.add(new float[]{x,y,z}); return this; }
        @Override public VertexConsumer setColor(float r, float g, float b, float a) { colors.add(new float[]{r,g,b,a}); return this; }
        @Override public VertexConsumer setColor(int r, int g, int b, int a) { return setColor(r / 255f, g / 255f, b / 255f, a / 255f); }
        @Override public VertexConsumer setUv(float u, float v) { uvCalls++; uvs.add(new float[]{u,v}); return this; }
        @Override public VertexConsumer setUv1(int u, int v) { uv1Calls++; return this; }
        @Override public VertexConsumer setUv2(int u, int v) { uv2Calls++; lights.add(new int[]{u,v}); return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { normalCalls++; return this; }
    }
}
