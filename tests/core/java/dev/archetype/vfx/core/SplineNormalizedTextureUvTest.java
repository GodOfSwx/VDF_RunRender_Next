package dev.archetype.vfx.core;

import java.lang.management.ManagementFactory;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Normalized PNG texture UVs for SPLINE_MESH: wrapped side U, prepared
 * longitudinal V, and endpoint cap mapping. Two control points (0,0,0) and
 * (0,2,0) with subdivisions 2 give 3 rings: 8 body quads (32 vertices) plus
 * 8 cap quads (32 vertices) = 64.
 */
class SplineNormalizedTextureUvTest {
    private static final int SIDES = 4;

    @Test void bodyQuadsUseNormalizedSideUAndPreparedLongitudinalV() {
        var t = template(3);
        float[] out = deformed(t);
        t.writeNormalizedTextureUvsInto(out, prepared());
        // q0: v0..v3, ring 0/1 side 0/1
        assertUv(out, 0, 0, 0);
        assertUv(out, 1, .25, 0);
        assertUv(out, 2, .25, .5);
        assertUv(out, 3, 0, .5);
        // q3 seam: ring 0/1 side 3/0; the wrap side keeps U=1, not 0.
        assertUv(out, 12, .75, 0);
        assertUv(out, 13, 1, 0);
        assertUv(out, 14, 1, .5);
        assertUv(out, 15, .75, .5);
        // v13 (q3 corner 1) and v0 (q0 corner 0) are the same ring-0 side-0
        // node: coincident position, distinct seam U.
        for (int a = 0; a < 3; a++)
            assertEquals(out[a], out[13 * 8 + a], 0, "seam position must coincide");
        assertEquals(0, uvU(out, 0), 1e-6);
        assertEquals(1, uvU(out, 13), 1e-6);
    }

    @Test void capsUsePlanarHalfAndNormalizedSectionExtents() {
        var t = template(3);
        float[] out = deformed(t);
        t.writeNormalizedTextureUvsInto(out, prepared());
        // Start cap q8: center, next side, current side, repeated current side.
        assertUv(out, 32, .5, .5);
        assertUv(out, 33, 1, .5);
        assertUv(out, 34, .5, 1);
        assertUv(out, 35, .5, 1);
        // End cap q12 (reversed): center, current side, next side, repeat.
        assertUv(out, 48, .5, .5);
        assertUv(out, 49, .5, 1);
        assertUv(out, 50, 1, .5);
        assertUv(out, 51, 1, .5);
    }

    @Test void newApiLeavesLegacyUvWaveAndDeformOutputBitsAlone() {
        var t = template(3);
        double[] positions = new double[t.nodeCount() * 3];
        double[] normals = new double[positions.length];
        float[] out = new float[t.vertexCount() * 8];
        t.deformInto(1, 1, 0, positions, normals, out, null);
        float[] before = out.clone();
        int[] bits = new int[t.vertexCount() * 6];
        for (int v = 0; v < t.vertexCount(); v++)
            for (int a = 0; a < 6; a++) bits[v * 6 + a] = Float.floatToRawIntBits(out[v * 8 + a]);
        float[] wave = new float[t.vertexCount()];
        t.copyWaveCoordinatesInto(wave, null);
        for (float v : wave) assertEquals(.375f, v, 0);
        float[] waveCopy = wave.clone();

        t.writeNormalizedTextureUvsInto(out, t.createFrameBuffer());
        for (int v = 0; v < t.vertexCount(); v++)
            for (int a = 0; a < 6; a++)
                assertEquals(bits[v * 6 + a], Float.floatToRawIntBits(out[v * 8 + a]),
                        "xyz/normal slot must stay bit-identical");
        t.copyWaveCoordinatesInto(wave, null);
        assertArrayEquals(waveCopy, wave, 0, "legacy wave export must be unchanged");

        // Later legacy deform still emits the authored uv[] values.
        float[] legacy = new float[out.length];
        t.deformInto(1, 1, 0, positions, normals, legacy, null);
        for (int v = 0; v < t.vertexCount(); v++) {
            assertEquals(.125f, uvU(legacy, v), 0);
            assertEquals(.375f, uvV(legacy, v), 0);
        }
        // Null frames respect manually authored legacy V, not a new sampler.
        float[] authored = new float[out.length];
        t.deformInto(1, 1, 0, positions, normals, authored, null);
        t.writeNormalizedTextureUvsInto(authored, null);
        for (int v = 0; v < t.vertexCount(); v++) {
            if (v < 32) assertEquals(.375f, uvV(authored, v), 0);
        }
        assertArrayEquals(before, before.clone(), 0);
    }

    @Test void preparedFramesDriveVAndCapsStayFiniteForCustomCollapsedSections() {
        // Prepared Core frames from a 3-unit two-point centerline; fixed
        // literals (.5, 1), not values derived from this API.
        var t = template(3);
        float[] out = deformed(t);
        t.writeNormalizedTextureUvsInto(out, prepared());
        assertEquals(.5f, uvV(out, 16), 1e-6, "ring 1 V follows prepared frames");
        assertEquals(.5f, uvV(out, 17), 1e-6, "ring 1 V repeats for all sides");
        assertEquals(1f, uvV(out, 18), 1e-6, "last ring V is normalized to 1");

        // Custom asymmetric start section; collapsed end section (zero extent).
        double[] custom = new double[3 * SIDES * 2];
        double[] ring0 = {0, -.4, .6, 0, 0, .4, -.6, 0};
        System.arraycopy(ring0, 0, custom, 0, ring0.length);
        System.arraycopy(ring0, 0, custom, 8, ring0.length);
        // ring 2 remains all zero
        var collapsed = template(3, framesAt(new double[]{0, 1, 2}), custom, legacyUv(64));
        float[] out2 = deformed(collapsed);
        collapsed.writeNormalizedTextureUvsInto(out2, collapsed.createFrameBuffer());
        assertUv(out2, 33, 1, .5);   // side 1 x=.6 -> max extent
        assertUv(out2, 34, .5, 1);   // side 0 y=-.4 -> max extent
        for (int v = 48; v < 52; v++) assertUv(out2, v, .5, .5); // zero extent
        for (int v = 0; v < collapsed.vertexCount(); v++) {
            assertTrue(uvU(out2, v) >= 0 && uvU(out2, v) <= 1, "U in [0,1] @" + v);
            assertTrue(uvV(out2, v) >= 0 && uvV(out2, v) <= 1, "V in [0,1] @" + v);
        }
    }

    @Test void capNormalizationDividesBeforeScalingTinyEndpointExtents() {
        // Sections are scaled, but valid; body frames/topology stay ordinary.
        // UV normalization must follow the nonzero section even when .5*x
        // underflows for a subnormal extent. No geometry re-evaluation needed.
        for (double scale : new double[]{Double.MIN_VALUE, 1e-310, 1.0}) {
            var t = capTemplate(scale);
            float[] fresh = new float[t.vertexCount() * 8];
            t.writeNormalizedTextureUvsInto(fresh, null);
            String tag = "scale=" + scale;
            assertUv(fresh, 32, .5, .5);           // start cap center
            assertUv(fresh, 48, .5, .5);           // end cap center
            assertUv(fresh, 33, 1, .5);            // +maxX rim U -> 1, other axis .5
            assertUv(fresh, 49, .5, 1);            // end cap -maxY rim V -> 1, other axis .5
            assertUv(fresh, 50, 1, .5);            // end cap +maxX rim U -> 1, other axis .5
            assertUv(fresh, 34, .5, 1);            // start cap -maxY rim V -> 1, other axis .5
            assertEquals(1, uvU(fresh, 33), 1e-6, "positive maxX rim U @" + tag);
            assertEquals(1, uvV(fresh, 34), 1e-6, "negative maxY rim V @" + tag);
            // Body remains normalized and untouched by the cap extents.
            assertEquals(0f, uvU(fresh, 0), 0, "body U @" + tag);
            assertEquals(.375f, uvV(fresh, 0), 0, "authored legacy body V @" + tag);
        }
    }

    @Test void malformedBuffersAndFramesFailBeforeAnyWrite() {
        var t = template(3);
        var frames = t.createFrameBuffer();
        float[] out = deformed(t);
        float[] before = out.clone();
        assertThrows(IllegalArgumentException.class,
                () -> t.writeNormalizedTextureUvsInto(new float[t.vertexCount() * 8 - 1], frames));
        assertThrows(IllegalArgumentException.class,
                () -> t.writeNormalizedTextureUvsInto(new float[t.vertexCount() * 6], frames));
        assertThrows(IllegalArgumentException.class,
                () -> t.writeNormalizedTextureUvsInto(null, frames));
        var mismatched = template(4).createFrameBuffer();
        assertThrows(IllegalArgumentException.class,
                () -> t.writeNormalizedTextureUvsInto(out, mismatched));
        assertArrayEquals(before, out, 0, "failed calls must not write");
        // No internal array is exposed or aliased: clearing and recomputing is stable.
        java.util.Arrays.fill(out, 0);
        t.writeNormalizedTextureUvsInto(out, frames);
        assertEquals(.25f, uvU(out, 1), 0);
        assertEquals(0f, uvV(out, 1), 0);
    }

    @Test void warmedWritesAllocateNothing() {
        var t = template(3);
        var frames = t.createFrameBuffer();
        float[] out = new float[t.vertexCount() * 8];
        for (int i = 0; i < 20000; i++) t.writeNormalizedTextureUvsInto(out, frames);
        var bean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        bean.setThreadAllocatedMemoryEnabled(true);
        long id = Thread.currentThread().threadId();
        long before = bean.getThreadAllocatedBytes(id);
        for (int i = 0; i < 1000; i++) t.writeNormalizedTextureUvsInto(out, frames);
        assertEquals(0, bean.getThreadAllocatedBytes(id) - before);
        assertEquals(0f, uvU(out, 0), 0);
        assertEquals(1f, uvU(out, 13), 0);
        assertEquals(1f, uvU(out, 33), 0);
    }

    private static float[] deformed(SplineMeshTemplate t) {
        double[] positions = new double[t.nodeCount() * 3];
        double[] normals = new double[positions.length];
        float[] out = new float[t.vertexCount() * 8];
        t.deformInto(1, 1, 0, positions, normals, out, null);
        return out;
    }

    private static SplineMeshTemplate template(int rings) {
        return template(rings, framesAt(uniformYs(rings)), circleSections(rings),
                legacyUv((rings - 1) * SIDES * 4 + SIDES * 8));
    }

    private static SplineMeshTemplate template(int rings, double[] frames, double[] sections, float[] uv) {
        int[] nodes = new int[(rings - 1) * SIDES * 4 + SIDES * 8];
        int c = 0;
        for (int ring = 0; ring < rings - 1; ring++) for (int side = 0; side < SIDES; side++) {
            int next = (side + 1) % SIDES;
            nodes[c++] = ring * SIDES + side;
            nodes[c++] = ring * SIDES + next;
            nodes[c++] = (ring + 1) * SIDES + next;
            nodes[c++] = (ring + 1) * SIDES + side;
        }
        for (int end = 0; end < 2; end++) for (int side = 0; side < SIDES; side++) {
            int ring = end == 0 ? 0 : rings - 1, next = (side + 1) % SIDES;
            int a = end == 0 ? next : side, b = end == 0 ? side : next;
            nodes[c++] = rings * SIDES + end;
            nodes[c++] = ring * SIDES + a;
            nodes[c++] = ring * SIDES + b;
            nodes[c++] = ring * SIDES + b;
        }
        return new SplineMeshTemplate(rings, SIDES, frames, sections, nodes, uv);
    }

    private static double[] uniformYs(int rings) {
        double[] ys = new double[rings];
        for (int i = 0; i < rings; i++) ys[i] = i;
        return ys;
    }

    /** Frame layout: origin, X basis, Y basis, cap normal (positive end). */
    private static double[] framesAt(double[] ys) {
        double[] f = new double[ys.length * 12];
        for (int ring = 0; ring < ys.length; ring++) {
            int o = ring * 12;
            f[o + 1] = ys[ring];
            f[o + 3] = 1;
            f[o + 8] = 1;
            f[o + 10] = 1;
        }
        return f;
    }

    private static double[] circleSections(int rings) {
        double[] s = new double[rings * SIDES * 2];
        double[] circle = {0, -1, 1, 0, 0, 1, -1, 0};
        for (int ring = 0; ring < rings; ring++) System.arraycopy(circle, 0, s, ring * 8, 8);
        return s;
    }

    /** Valid template whose endpoint cap sections are uniformly scaled by {@code s}. */
    private static SplineMeshTemplate capTemplate(double s) {
        double[] sections = new double[3 * SIDES * 2];
        double[] tiny = {0, -s, s, 0, 0, s, -s, 0};
        double[] ring1 = {0, -1, 1, 0, 0, 1, -1, 0};
        System.arraycopy(tiny, 0, sections, 0, tiny.length);
        System.arraycopy(ring1, 0, sections, 8, ring1.length);
        System.arraycopy(tiny, 0, sections, 16, tiny.length);
        return template(3, framesAt(new double[]{0, 1, 2}), sections, legacyUv(64));
    }

    private static float[] legacyUv(int vertices) {
        float[] uv = new float[vertices * 2];
        for (int v = 0; v < vertices; v++) {
            uv[v * 2] = .125f;
            uv[v * 2 + 1] = .375f;
        }
        return uv;
    }

    /** Prepared 3-ring frame buffer on a straight 3-unit centerline: V = 0, .5, 1. */
    private static SplineFrameBuffer prepared() {
        return prepared(new double[]{0, 0, 0, 0, 3, 0});
    }

    private static SplineFrameBuffer prepared(double[] points) {
        var frames = template(3).createFrameBuffer();
        frames.update(points, points.length / 3);
        return frames;
    }

    private static float uvU(float[] out, int vertex) { return out[vertex * 8 + 6]; }
    private static float uvV(float[] out, int vertex) { return out[vertex * 8 + 7]; }

    private static void assertUv(float[] out, int vertex, double u, double v) {
        assertEquals(u, uvU(out, vertex), 1e-6, "U @" + vertex);
        assertEquals(v, uvV(out, vertex), 1e-6, "V @" + vertex);
    }

    /** Vertex slot offset of the first xyz/normal component for a vertex. */
    private static int v(int vertex) { return vertex * 8; }
}
