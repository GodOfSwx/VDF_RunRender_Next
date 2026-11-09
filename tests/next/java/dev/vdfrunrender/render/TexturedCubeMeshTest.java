package dev.vdfrunrender.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.archetype.vfx.core.CoreFrameInterpolator;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class TexturedCubeMeshTest {
    private static final double[] IDENTITY = {1,0,0, 0,1,0, 0,0,1};
    private static final float[][] UV_CORNERS = {{0,1},{1,1},{1,0},{0,0}};
    // Independent unit-cube coordinate oracle in the documented outside-facing face order.
    private static final float[][][] FACE_CORNERS = {
            {{ .5f,-.5f, .5f},{ .5f,-.5f,-.5f},{ .5f, .5f,-.5f},{ .5f, .5f, .5f}},
            {{-.5f,-.5f,-.5f},{-.5f,-.5f, .5f},{-.5f, .5f, .5f},{-.5f, .5f,-.5f}},
            {{-.5f, .5f, .5f},{ .5f, .5f, .5f},{ .5f, .5f,-.5f},{-.5f, .5f,-.5f}},
            {{-.5f,-.5f,-.5f},{ .5f,-.5f,-.5f},{ .5f,-.5f, .5f},{-.5f,-.5f, .5f}},
            {{-.5f,-.5f, .5f},{ .5f,-.5f, .5f},{ .5f, .5f, .5f},{-.5f, .5f, .5f}},
            {{ .5f,-.5f,-.5f},{-.5f,-.5f,-.5f},{-.5f, .5f,-.5f},{ .5f, .5f,-.5f}}
    };

    @Test void submitsSixOutwardFacesAtKnownCoordinatesWithInsetFullImageUvs() {
        var sample = sample(2, 1, 1, 1);
        var recorded = new Recorded();
        TexturedCubeMesh.submit(recorded, sample, IDENTITY, Vec3.ZERO, new Matrix4f(), 8, 4, false);

        assertEquals(24, recorded.positions.size());
        assertEquals(24, recorded.uvs.size());
        assertEquals(24, recorded.lights.size());
        float[][] normals = {{1,0,0},{-1,0,0},{0,1,0},{0,-1,0},{0,0,1},{0,0,-1}};
        for (int face = 0; face < 6; face++) {
            for (int corner = 0; corner < 4; corner++) {
                int vertex = face * 4 + corner;
                float[] expected = FACE_CORNERS[face][corner];
                assertArrayEquals(new float[]{expected[0] * 2, expected[1] * 2, expected[2] * 2},
                        recorded.positions.get(vertex), 1e-6f);
                float[] uv = UV_CORNERS[corner];
                assertArrayEquals(new float[]{.0625f + uv[0] * .875f, .125f + uv[1] * .75f},
                        recorded.uvs.get(vertex), 1e-6f);
                assertTrue(recorded.uvs.get(vertex)[0] >= .0625f && recorded.uvs.get(vertex)[0] <= .9375f);
                assertTrue(recorded.uvs.get(vertex)[1] >= .125f && recorded.uvs.get(vertex)[1] <= .875f);
                assertArrayEquals(new int[]{240,240}, recorded.lights.get(vertex));
            }
            float[] a = recorded.positions.get(face * 4), b = recorded.positions.get(face * 4 + 1), c = recorded.positions.get(face * 4 + 2);
            float[] cross = cross(a, b, c);
            assertTrue(dot(cross, normals[face]) > 0, "face " + face + " must wind outward");
        }
    }

    @Test void signedNonuniformScaleAndRotatedBasisKeepWindingAndUvAttachedToCorners() {
        // Maps local (x,y,z) to world (z,y,-x), a +90-degree Y rotation.
        double[] rotateY = {0,0,-1, 0,1,0, 1,0,0};
        var recorded = new Recorded();
        TexturedCubeMesh.submit(recorded, sample(2, -2, 3, 4), rotateY, Vec3.ZERO,
                new Matrix4f(), 8, 4, false);

        assertEquals(24, recorded.positions.size());
        for (int face = 0; face < 6; face++) {
            for (int corner = 0; corner < 4; corner++) {
                int sourceCorner = (4 - corner) & 3; // negative determinant reverses order, not corner UV ownership
                float[] p = FACE_CORNERS[face][sourceCorner];
                assertArrayEquals(new float[]{8 * p[2], 6 * p[1], 4 * p[0]},
                        recorded.positions.get(face * 4 + corner), 1e-6f);
                float[] uv = UV_CORNERS[sourceCorner];
                assertArrayEquals(new float[]{.0625f + uv[0] * .875f, .125f + uv[1] * .75f},
                        recorded.uvs.get(face * 4 + corner), 1e-6f);
            }
            float[] a = recorded.positions.get(face * 4), b = recorded.positions.get(face * 4 + 1), c = recorded.positions.get(face * 4 + 2);
            float[] center = {
                    (a[0] + b[0] + c[0] + recorded.positions.get(face * 4 + 3)[0]) * .25f,
                    (a[1] + b[1] + c[1] + recorded.positions.get(face * 4 + 3)[1]) * .25f,
                    (a[2] + b[2] + c[2] + recorded.positions.get(face * 4 + 3)[2]) * .25f
            };
            assertTrue(dot(cross(a, b, c), center) > 0, "reflected face " + face + " must wind outward");
        }
    }

    @Test void subtractsLargeCameraCoordinatesBeforeApplyingNonidentityView() {
        var sample = sample(2, 1, 1, 1);
        sample.x = 1_000_000_004d;
        sample.y = 80;
        sample.z = -999_999_994d;
        var recorded = new Recorded();
        TexturedCubeMesh.submit(recorded, sample, IDENTITY, new Vec3(1_000_000_000d, 80, -1_000_000_000d),
                new Matrix4f().translation(3, 4, 5), 16, 16, false);
        assertEquals(24, recorded.positions.size());
        // The first +X corner is (1,-1,1); after camera-relative placement and view translation it is (8,3,12).
        assertArrayEquals(new float[]{8,3,12}, recorded.positions.get(0), 1e-6f);
    }

    @Test void appliesSampleTintAndClampsOpacityIntoVertexAlpha() {
        var sample = sample(1.5, 1, 1, 1);
        sample.colorR = .2;
        sample.colorG = .6;
        sample.colorB = .8;
        sample.opacity = .35;
        var recorded = new Recorded();
        TexturedCubeMesh.submit(recorded, sample, IDENTITY, Vec3.ZERO, new Matrix4f(), 16, 16, false);
        assertEquals(24, recorded.colors.size());
        for (float[] color : recorded.colors) assertArrayEquals(new float[]{.2f,.6f,.8f,.35f}, color, 1e-6f);

        sample.opacity = 4;
        recorded = new Recorded();
        TexturedCubeMesh.submit(recorded, sample, IDENTITY, Vec3.ZERO, new Matrix4f(), 16, 16, false);
        for (float[] color : recorded.colors) assertEquals(1, color[3], 0);
    }

    @Test void zeroAxisScaleAndInvisibleSamplesSubmitNothing() {
        for (int axis = 0; axis < 3; axis++) {
            var sample = sample(2, 1, 1, 1);
            if (axis == 0) sample.scaleX = 0;
            if (axis == 1) sample.scaleY = 0;
            if (axis == 2) sample.scaleZ = 0;
            var recorded = new Recorded();
            TexturedCubeMesh.submit(recorded, sample, IDENTITY, Vec3.ZERO, new Matrix4f(), 8, 8, false);
            assertTrue(recorded.positions.isEmpty());
        }
        var invisible = new Recorded();
        TexturedCubeMesh.submit(invisible, sample(2, 1, 1, 1, 0), IDENTITY, Vec3.ZERO,
                new Matrix4f(), 8, 8, false);
        assertTrue(invisible.positions.isEmpty());
    }

    @Test void wireModeEmitsOnlyTheFourRealEdgesOfEachFace() {
        var recorded = new Recorded();
        TexturedCubeMesh.submit(recorded, sample(2, 1, 1, 1), IDENTITY, Vec3.ZERO, new Matrix4f(), 8, 8, true);
        assertEquals(48, recorded.positions.size());
        assertEquals(48, recorded.colors.size());
        assertEquals(0, recorded.uvCalls);
        assertEquals(0, recorded.uv1Calls);
        assertEquals(0, recorded.uv2Calls);
        assertEquals(0, recorded.normalCalls);
        for (int i = 0; i < recorded.positions.size(); i += 2) {
            float[] a = recorded.positions.get(i), b = recorded.positions.get(i + 1);
            int changedAxes = 0;
            float lengthSquared = 0;
            for (int axis = 0; axis < 3; axis++) {
                float difference = Math.abs(a[axis] - b[axis]);
                if (difference > 1e-6f) changedAxes++;
                lengthSquared += difference * difference;
            }
            assertEquals(1, changedAxes, "wire segment must be axis-aligned, not a diagonal");
            assertEquals(4, lengthSquared, 1e-6f, "side-2 cube edge must have length 2");
        }
    }

    private static CoreFrameInterpolator.ComponentSample sample(double side, double sx, double sy, double sz) {
        return sample(side, sx, sy, sz, .75);
    }

    private static CoreFrameInterpolator.ComponentSample sample(double side, double sx, double sy, double sz, double opacity) {
        var sample = new CoreFrameInterpolator.ComponentSample();
        sample.geomParam0 = side;
        sample.scaleX = sx;
        sample.scaleY = sy;
        sample.scaleZ = sz;
        sample.colorR = .4;
        sample.colorG = .5;
        sample.colorB = .6;
        sample.opacity = opacity;
        return sample;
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
