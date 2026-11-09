package dev.vdfrunrender.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.archetype.vfx.core.CoreFrameInterpolator;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class TexturedConeMeshTest {
    private static final double[] IDENTITY = {1,0,0, 0,1,0, 0,0,1};

    @Test void submitsHandDerivedMantleAndBaseUvsWithHalfTexelInset() {
        var recorded = new Recorded();
        TexturedConeMesh.submit(recorded, 4, sample(2, 3), IDENTITY, Vec3.ZERO,
                new Matrix4f(), 8, 4, false);

        assertEquals(32, recorded.positions.size());
        assertEquals(32, recorded.uvs.size());
        assertEquals(32, recorded.lights.size());
        // Slice zero mantle runs angle pi/2 to 0; normalized radius is geomParam0=2.
        assertPosition(recorded, 0, 0, -1.5f, 2);
        assertPosition(recorded, 1, 2, -1.5f, 0);
        assertPosition(recorded, 2, 0, 1.5f, 0);
        assertPosition(recorded, 3, 0, 1.5f, 0);
        assertUv(recorded, 0, .5f, .125f);
        assertUv(recorded, 1, .9375f, .5f);
        assertUv(recorded, 2, .5f, .5f);
        assertUv(recorded, 3, .5f, .5f);

        // Base fan slice zero: centre, angle 0, angle pi/2, repeated angle pi/2.
        assertPosition(recorded, 4, 0, -1.5f, 0);
        assertPosition(recorded, 5, 2, -1.5f, 0);
        assertPosition(recorded, 6, 0, -1.5f, 2);
        assertPosition(recorded, 7, 0, -1.5f, 2);
        assertUv(recorded, 4, .5f, .5f);
        assertUv(recorded, 5, .9375f, .5f);
        assertUv(recorded, 6, .5f, .125f);
        assertUv(recorded, 7, .5f, .125f);
        for (int[] light : recorded.lights) assertArrayEquals(new int[]{240,240}, light);
    }

    @Test void mantleWrapUsesTheSameUvsForCoincidentBasePositions() {
        var recorded = render(4, sample(1, 1), IDENTITY, Vec3.ZERO, new Matrix4f(), false);
        // Last mantle quad's corner 0 closes at angle 2pi; first corner 1 is angle 0.
        assertPosition(recorded, 1, 1, -.5f, 0);
        assertPosition(recorded, 24, 1, -.5f, 0);
        assertEquals(.9375f, recorded.uvs.get(1)[0], 1e-6f);
        assertEquals(.9375f, recorded.uvs.get(24)[0], 1e-6f);
        assertArrayEquals(recorded.uvs.get(1), recorded.uvs.get(24), 0);
    }

    @Test void adjacentMantlesInterpolateTheSameUvAlongSharedGeneratorsAndBaseRims() {
        var recorded = render(4, sample(1, 1), IDENTITY, Vec3.ZERO, new Matrix4f(), false);
        for (float t : new float[]{.25f, .5f, .75f}) {
            // The +Z generator is shared by slice 0 corner 0 and slice 1 corner 1.
            float uA = (1-t)*recorded.uvs.get(0)[0] + t*recorded.uvs.get(2)[0];
            float vA = (1-t)*recorded.uvs.get(0)[1] + t*recorded.uvs.get(2)[1];
            float uB = (1-t)*recorded.uvs.get(9)[0] + t*recorded.uvs.get(10)[0];
            float vB = (1-t)*recorded.uvs.get(9)[1] + t*recorded.uvs.get(10)[1];
            assertEquals(.5f, uA, 1e-6f);
            assertEquals(.125f + .375f*t, vA, 1e-6f);
            assertEquals(uA, uB, 1e-6f, "shared generator U must be continuous between mantle faces");
            assertEquals(vA, vB, 1e-6f, "shared generator V must be continuous between mantle faces");
            // The +X generator straddles the former angular U=0/1 wrap.
            float wrapA = (1-t)*recorded.uvs.get(1)[0] + t*recorded.uvs.get(2)[0];
            float wrapB = (1-t)*recorded.uvs.get(24)[0] + t*recorded.uvs.get(26)[0];
            assertEquals(.9375f - .4375f*t, wrapA, 1e-6f);
            assertEquals(wrapA, wrapB, 1e-6f);
        }
        for (int slice = 0; slice < 4; slice++) {
            int mantle = slice*8, base = mantle+4;
            assertArrayEquals(recorded.uvs.get(mantle), recorded.uvs.get(base+2), 0);
            assertArrayEquals(recorded.uvs.get(mantle+1), recorded.uvs.get(base+1), 0);
        }
        var eight = render(8, sample(1, 1), IDENTITY, Vec3.ZERO, new Matrix4f(), false);
        // Independent pi/4 generator oracle, with an 8x4 image's half-texel inset.
        for (float[] oracle : new float[][]{{.25f,.7320194f,.3011262f}, {.5f,.6546796f,.3674175f}, {.75f,.5773398f,.4337087f}}) {
            float t = oracle[0];
            assertEquals(oracle[1], (1-t)*eight.uvs.get(0)[0] + t*eight.uvs.get(2)[0], 1e-6f);
            assertEquals(oracle[2], (1-t)*eight.uvs.get(0)[1] + t*eight.uvs.get(2)[1], 1e-6f);
            assertEquals(oracle[1], (1-t)*eight.uvs.get(9)[0] + t*eight.uvs.get(10)[0], 1e-6f);
            assertEquals(oracle[2], (1-t)*eight.uvs.get(9)[1] + t*eight.uvs.get(10)[1], 1e-6f);
        }
    }

    @Test void coincidentVerticesHaveIdenticalUvsAcrossDetailAndReflections() {
        for (int facets : new int[]{3, 8, 128}) for (double sign : new double[]{-1, 1}) {
            var scaled = sample(1.3, 2.7);
            scaled.scaleX = sign * 2;
            scaled.scaleY = 3;
            scaled.scaleZ = .5;
            var recorded = render(facets, scaled, IDENTITY, Vec3.ZERO, new Matrix4f(), false);
            var byPosition = new java.util.HashMap<List<Float>, float[]>();
            int duplicates = 0;
            for (int vertex = 0; vertex < recorded.positions.size(); vertex++) {
                var p = recorded.positions.get(vertex);
                var previous = byPosition.putIfAbsent(List.of(p[0], p[1], p[2]), recorded.uvs.get(vertex));
                if (previous != null) {
                    duplicates++;
                    assertArrayEquals(previous, recorded.uvs.get(vertex), 0, "shared positions must have identical UVs");
                }
            }
            assertTrue(duplicates > facets, "fixture must exercise apex, neighboring faces and base-rim sharing");
        }
    }

    @Test void topologyTracksFacetCountForFillAndWire() {
        for (int facets : new int[]{3,8,128}) {
            var fill = render(facets, sample(1, 1), IDENTITY, Vec3.ZERO, new Matrix4f(), false);
            var wire = render(facets, sample(1, 1), IDENTITY, Vec3.ZERO, new Matrix4f(), true);
            assertEquals(facets * 8, fill.positions.size());
            assertEquals(facets * 16, wire.positions.size());
            assertEquals(fill.positions.size(), fill.uvs.size());
            assertEquals(0, wire.uvCalls);
            assertEquals(0, wire.uv2Calls);
            assertEquals(0, wire.normalCalls);
        }
    }

    @Test void wireFollowsTheSameQuadEdgesIncludingRepeatedFanCorners() {
        var fill = render(4, sample(1, 1), IDENTITY, Vec3.ZERO, new Matrix4f(), false);
        var wire = render(4, sample(1, 1), IDENTITY, Vec3.ZERO, new Matrix4f(), true);
        for (int quad = 0; quad < 8; quad++) for (int edge = 0; edge < 4; edge++) {
            assertArrayEquals(fill.positions.get(quad * 4 + edge), wire.positions.get(quad * 8 + edge * 2), 0);
            assertArrayEquals(fill.positions.get(quad * 4 + ((edge + 1) & 3)), wire.positions.get(quad * 8 + edge * 2 + 1), 0);
        }
    }

    @Test void evaluatedDimensionsAndSignedScalesDriveCoordinatesAndKeepWindingOutward() {
        var sample = sample(3, 2);
        sample.scaleX = -2;
        sample.scaleY = 3;
        sample.scaleZ = 4;
        var recorded = render(4, sample, IDENTITY, Vec3.ZERO, new Matrix4f(), false);
        // X/Z use radius=3; Y uses height=2, each multiplied by its signed component scale.
        assertPosition(recorded, 0, 0, -3, 12);
        assertPosition(recorded, 1, 0, 3, 0);
        assertOutwardMantle(recorded, 0);
        assertOutwardBase(recorded, 1);

        // A reflected basis flips the handedness a second time; the mantle remains outward.
        double[] mirrorZ = {1,0,0, 0,1,0, 0,0,-1};
        var reflected = render(4, sample(2, 1), mirrorZ, Vec3.ZERO, new Matrix4f(), false);
        assertOutwardMantle(reflected, 0);
        assertOutwardBase(reflected, 1);
    }

    @Test void cameraRelativeCoordinatesUseDoubleBeforeFloatWithRotatedBasisAndView() {
        var sample = sample(2, 1);
        sample.x = 30_000_004;
        sample.y = 70;
        sample.z = -30_000_006;
        // A 90 degree Y rotation: local +X -> world +Z; local +Z -> world -X.
        double[] rotated = {0,0,1, 0,1,0, -1,0,0};
        var recorded = render(4, sample, rotated, new Vec3(30_000_000, 64, -30_000_000),
                new Matrix4f().translation(3, 4, 5), false);
        // First vertex local (0,-.5,2): relative origin (4,6,-6), transformed offset (-2,0,0), view adds (3,4,5).
        assertPosition(recorded, 0, 5, 9.5f, -1);
    }

    @Test void tintOpacityAndDegenerateDimensionsFollowCullingContract() {
        var tinted = sample(1, 1);
        tinted.colorR = .2;
        tinted.colorG = .6;
        tinted.colorB = .8;
        tinted.opacity = .35;
        var colored = render(3, tinted, IDENTITY, Vec3.ZERO, new Matrix4f(), false);
        for (float[] color : colored.colors) assertArrayEquals(new float[]{.2f,.6f,.8f,.35f}, color, 1e-6f);

        tinted.opacity = 4;
        for (float[] color : render(3, tinted, IDENTITY, Vec3.ZERO, new Matrix4f(), false).colors)
            assertEquals(1, color[3], 0);
        assertTrue(render(3, sample(1, 1, 0), IDENTITY, Vec3.ZERO, new Matrix4f(), false).positions.isEmpty());
        for (int axis = 0; axis < 3; axis++) {
            var zeroScale = sample(1, 1);
            if (axis == 0) zeroScale.scaleX = 0;
            if (axis == 1) zeroScale.scaleY = 0;
            if (axis == 2) zeroScale.scaleZ = 0;
            assertTrue(render(3, zeroScale, IDENTITY, Vec3.ZERO, new Matrix4f(), false).positions.isEmpty());
        }

        var zeroDimensions = render(4, sample(0, 0), IDENTITY, Vec3.ZERO, new Matrix4f(), false);
        assertEquals(32, zeroDimensions.positions.size());
        for (float[] position : zeroDimensions.positions) assertArrayEquals(new float[]{0,0,0}, position, 0f);
    }

    private static Recorded render(int facets, CoreFrameInterpolator.ComponentSample sample, double[] matrix,
                                   Vec3 camera, Matrix4f view, boolean wire) {
        var recorded = new Recorded();
        TexturedConeMesh.submit(recorded, facets, sample, matrix, camera, view, 8, 4, wire);
        return recorded;
    }

    private static CoreFrameInterpolator.ComponentSample sample(double radius, double height) {
        return sample(radius, height, .75);
    }

    private static CoreFrameInterpolator.ComponentSample sample(double radius, double height, double opacity) {
        var sample = new CoreFrameInterpolator.ComponentSample();
        sample.geomParam0 = radius;
        sample.geomParam1 = height;
        sample.scaleX = sample.scaleY = sample.scaleZ = 1;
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

    private static void assertOutwardMantle(Recorded recorded, int quad) {
        int at = quad * 4;
        float[] a = recorded.positions.get(at), b = recorded.positions.get(at + 1), c = recorded.positions.get(at + 2);
        float[] d = recorded.positions.get(at + 3);
        float nx = (b[1]-a[1])*(c[2]-a[2]) - (b[2]-a[2])*(c[1]-a[1]);
        float nz = (b[0]-a[0])*(c[1]-a[1]) - (b[1]-a[1])*(c[0]-a[0]);
        if (nx == 0 && nz == 0) {
            // The reversed quad starts with the duplicated apex; use its nondegenerate second triangle.
            nx = (c[1]-a[1])*(d[2]-a[2]) - (c[2]-a[2])*(d[1]-a[1]);
            nz = (c[0]-a[0])*(d[1]-a[1]) - (c[1]-a[1])*(d[0]-a[0]);
        }
        float rx = (a[0]+b[0]+c[0]+recorded.positions.get(at+3)[0])*.25f;
        float rz = (a[2]+b[2]+c[2]+recorded.positions.get(at+3)[2])*.25f;
        assertTrue(nx*rx+nz*rz > 0, "mantle winding must point away from the cone axis");
    }

    private static void assertOutwardBase(Recorded recorded, int quad) {
        int at = quad * 4;
        float[] a = recorded.positions.get(at), b = recorded.positions.get(at + 1), c = recorded.positions.get(at + 2);
        float ny = (b[2]-a[2])*(c[0]-a[0]) - (b[0]-a[0])*(c[2]-a[2]);
        if (ny == 0) {
            float[] d = recorded.positions.get(at + 3);
            ny = (c[2]-a[2])*(d[0]-a[0]) - (c[0]-a[0])*(d[2]-a[2]);
        }
        assertTrue(ny < 0, "base winding must point down after reflections");
    }

    private static final class Recorded implements VertexConsumer {
        final List<float[]> positions = new ArrayList<>(), colors = new ArrayList<>(), uvs = new ArrayList<>();
        final List<int[]> lights = new ArrayList<>();
        int uvCalls, uv2Calls, normalCalls;
        @Override public VertexConsumer addVertex(float x, float y, float z) { positions.add(new float[]{x,y,z}); return this; }
        @Override public VertexConsumer addVertex(Matrix4f matrix, float x, float y, float z) {
            var transformed = matrix.transformPosition(x, y, z, new org.joml.Vector3f());
            return addVertex(transformed.x, transformed.y, transformed.z);
        }
        @Override public VertexConsumer setColor(float r, float g, float b, float a) { colors.add(new float[]{r,g,b,a}); return this; }
        @Override public VertexConsumer setColor(int r, int g, int b, int a) { return setColor(r/255f,g/255f,b/255f,a/255f); }
        @Override public VertexConsumer setUv(float u, float v) { uvCalls++; uvs.add(new float[]{u,v}); return this; }
        @Override public VertexConsumer setUv1(int u, int v) { return this; }
        @Override public VertexConsumer setUv2(int u, int v) { uv2Calls++; lights.add(new int[]{u,v}); return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { normalCalls++; return this; }
    }
}
