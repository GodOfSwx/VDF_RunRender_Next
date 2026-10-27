package dev.vdfrunrender.render;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * P6 characterization for {@link DomeMeshCache} (review-hardened).
 *
 * The earlier hash-based observable could not distinguish "skipped regeneration"
 * from "regenerated identically" — the review flagged this. The decisive
 * observable is the buffer's index array, returned by reference (not a copy):
 * generateMesh rewrites indices[0] on every run. Plant a sentinel index value
 * that a real mesh never contains (negative); a skipped generation leaves the
 * sentinel intact, any regeneration overwrites it. This proves skip and
 * regeneration paths separately without mocking the final Core class.
 */
class DomeMeshCacheTest {

    /** A valid identity used to prime the cache. */
    private static final double RC = 1.2, EPS = 1.0, LEN = 2.0, RIM_W = 0.4;
    private static final int RINGS = 8, SECTORS = 16;
    private static final float R = 1f, G = 0.5f, B = 0.25f, BODY = 0.12f, RIM = 0.95f;

    private static void prime(DomeMeshCache cache) {
        cache.generateIfChanged(RC, EPS, LEN, RIM_W, RINGS, SECTORS, R, G, B, BODY, RIM);
        assertTrue(cache.buffer().getVertexCount() > 0, "priming generation must produce a mesh");
    }

    /** Plants a sentinel no real mesh index can contain, returns the live array. */
    private static int[] sentinel(DomeMeshCache cache) {
        int[] indices = cache.buffer().getIndexArray();
        indices[0] = Integer.MIN_VALUE;
        return indices;
    }

    @Test
    void unchangedIdentitySkipsRegeneration() {
        var cache = new DomeMeshCache(16, 32);
        prime(cache);
        int[] indices = sentinel(cache);
        // Same 11-field identity: generateMesh must NOT run — sentinel survives.
        cache.generateIfChanged(RC, EPS, LEN, RIM_W, RINGS, SECTORS, R, G, B, BODY, RIM);
        assertEquals(Integer.MIN_VALUE, indices[0],
                "unchanged identity must skip generateMesh entirely (sentinel untouched)");
    }

    @Test
    void changedIdentityRunsRegeneration() {
        var cache = new DomeMeshCache(16, 32);
        prime(cache);
        int[] indices = sentinel(cache);
        // Single color-field change: generateMesh runs — sentinel overwritten.
        cache.generateIfChanged(RC, EPS, LEN, RIM_W, RINGS, SECTORS, 0.9f, G, B, BODY, RIM);
        assertNotEquals(Integer.MIN_VALUE, indices[0], "red change must regenerate the mesh");
    }

    @Test
    void resetForcesRegenerationEvenWithIdenticalIdentity() {
        var cache = new DomeMeshCache(16, 32);
        prime(cache);
        int[] indices = sentinel(cache);
        cache.reset();
        cache.generateIfChanged(RC, EPS, LEN, RIM_W, RINGS, SECTORS, R, G, B, BODY, RIM);
        assertNotEquals(Integer.MIN_VALUE, indices[0],
                "reset must force a fresh generateMesh even for identical identity");
    }

    @Test
    void everySingleFieldChangeReachesGenerateMesh() {
        // For each of the 11 fields: change only that field and confirm the
        // sentinel was overwritten — generateMesh ran.
        Object[][] variants = {
                {1.3, EPS, LEN, RIM_W, RINGS, SECTORS, R, G, B, BODY, RIM, "rc"},
                {RC, 1.1, LEN, RIM_W, RINGS, SECTORS, R, G, B, BODY, RIM, "eps"},
                {RC, EPS, 2.5, RIM_W, RINGS, SECTORS, R, G, B, BODY, RIM, "len"},
                {RC, EPS, LEN, 0.5, RINGS, SECTORS, R, G, B, BODY, RIM, "rimW"},
                {RC, EPS, LEN, RIM_W, 9, SECTORS, R, G, B, BODY, RIM, "rings"},
                {RC, EPS, LEN, RIM_W, RINGS, 17, R, G, B, BODY, RIM, "sectors"},
                {RC, EPS, LEN, RIM_W, RINGS, SECTORS, 0.9f, G, B, BODY, RIM, "red"},
                {RC, EPS, LEN, RIM_W, RINGS, SECTORS, R, 0.6f, B, BODY, RIM, "green"},
                {RC, EPS, LEN, RIM_W, RINGS, SECTORS, R, G, 0.3f, BODY, RIM, "blue"},
                {RC, EPS, LEN, RIM_W, RINGS, SECTORS, R, G, B, 0.2f, RIM, "bodyAlpha"},
                {RC, EPS, LEN, RIM_W, RINGS, SECTORS, R, G, B, BODY, 0.9f, "rimAlpha"},
        };
        for (var variant : variants) {
            var cache = new DomeMeshCache(16, 32);
            prime(cache);
            int[] indices = sentinel(cache);
            cache.generateIfChanged((Double) variant[0], (Double) variant[1], (Double) variant[2],
                    (Double) variant[3], (Integer) variant[4], (Integer) variant[5],
                    (Float) variant[6], (Float) variant[7], (Float) variant[8],
                    (Float) variant[9], (Float) variant[10]);
            assertNotEquals(Integer.MIN_VALUE, indices[0],
                    "field '" + variant[11] + "' change must reach generateMesh");
        }
    }

    @Test
    void regeneratedMeshMatchesAuthoredTopology() {
        // Behavioral sanity preserved from the earlier characterization: a real
        // regeneration produces the expected topology (8 rings × 16 sectors + apex).
        var cache = new DomeMeshCache(16, 32);
        prime(cache);
        assertEquals(129, cache.buffer().getVertexCount(), "8 rings × 16 sectors + 1 apex (characterized from the Core buffer)");
    }
}
