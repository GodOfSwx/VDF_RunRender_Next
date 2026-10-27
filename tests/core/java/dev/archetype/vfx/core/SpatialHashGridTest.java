package dev.archetype.vfx.core;

import org.junit.jupiter.api.Test;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Step 2A Regression Suite: Spatial Hash Grid Verification & Oracle Parity.
 */
class SpatialHashGridTest {

    @Test
    void testParityWithAllPairsOracleRandomSeeds() {
        long[] seeds = {53017L, 1337L, 9999L, 42L};
        float[] radii = {0.2f, 0.45f, 1.0f};
        int count = 256;

        for (long seed : seeds) {
            Random rng = new Random(seed);
            float[] px = new float[count];
            float[] py = new float[count];
            float[] pz = new float[count];

            // Scatter in a 4x4x4 cube
            for (int i = 0; i < count; i++) {
                px[i] = (rng.nextFloat() - 0.5f) * 4.0f;
                py[i] = (rng.nextFloat() - 0.5f) * 4.0f;
                pz[i] = (rng.nextFloat() - 0.5f) * 4.0f;
            }

            for (float h : radii) {
                float h2 = h * h;
                // 1. All-Pairs Oracle
                Set<Long> oraclePairs = new HashSet<>();
                for (int i = 0; i < count; i++) {
                    for (int j = i + 1; j < count; j++) {
                        float dx = px[i] - px[j];
                        float dy = py[i] - py[j];
                        float dz = pz[i] - pz[j];
                        if (dx * dx + dy * dy + dz * dz < h2) {
                            oraclePairs.add(((long) i << 32) | (j & 0xFFFFFFFFL));
                        }
                    }
                }

                // 2. Spatial Hash Grid
                SpatialHashGrid grid = new SpatialHashGrid(count);
                grid.rebuild(count, px, py, pz, h);

                Set<Long> gridPairs = new HashSet<>();
                for (int i = 0; i < count; i++) {
                    int cx0 = grid.x(i), cy0 = grid.y(i), cz0 = grid.z(i);
                    for (int dx = -1; dx <= 1; dx++) {
                        for (int dy = -1; dy <= 1; dy++) {
                            for (int dz = -1; dz <= 1; dz++) {
                                int cx = cx0 + dx, cy = cy0 + dy, cz = cz0 + dz;
                                for (int j = grid.head(cx, cy, cz); j >= 0; j = grid.next(j)) {
                                    if (j <= i || !grid.matches(j, cx, cy, cz)) continue;
                                    float rx = px[i] - px[j];
                                    float ry = py[i] - py[j];
                                    float rz = pz[i] - pz[j];
                                    if (rx * rx + ry * ry + rz * rz < h2) {
                                        gridPairs.add(((long) i << 32) | (j & 0xFFFFFFFFL));
                                    }
                                }
                            }
                        }
                    }
                }

                assertEquals(oraclePairs.size(), gridPairs.size(),
                        "Seed " + seed + " with radius " + h + " must find identical pair count");
                assertEquals(oraclePairs, gridPairs,
                        "Seed " + seed + " with radius " + h + " must match oracle pairs exactly");
            }
        }
    }

    @Test
    void testBoundaryAndDegenerateCases() {
        float h = 0.5f;
        float h2 = h * h;

        // Points right on integer cell boundaries, coincident points, and near-boundary points
        float[] px = {0.0f, 0.0f, 0.49999f, 0.50001f, 1.0f, -0.5f, 1000.0f};
        float[] py = {0.0f, 0.0f, 0.0f,     0.0f,     0.0f,  0.0f, 1000.0f};
        float[] pz = {0.0f, 0.0f, 0.0f,     0.0f,     0.0f,  0.0f, 1000.0f};
        int count = px.length;

        Set<Long> oraclePairs = new HashSet<>();
        for (int i = 0; i < count; i++) {
            for (int j = i + 1; j < count; j++) {
                float dx = px[i] - px[j];
                float dy = py[i] - py[j];
                float dz = pz[i] - pz[j];
                if (dx * dx + dy * dy + dz * dz < h2) {
                    oraclePairs.add(((long) i << 32) | (j & 0xFFFFFFFFL));
                }
            }
        }

        SpatialHashGrid grid = new SpatialHashGrid(count);
        grid.rebuild(count, px, py, pz, h);

        Set<Long> gridPairs = new HashSet<>();
        for (int i = 0; i < count; i++) {
            int cx0 = grid.x(i), cy0 = grid.y(i), cz0 = grid.z(i);
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        int cx = cx0 + dx, cy = cy0 + dy, cz = cz0 + dz;
                        for (int j = grid.head(cx, cy, cz); j >= 0; j = grid.next(j)) {
                            if (j <= i || !grid.matches(j, cx, cy, cz)) continue;
                            float rx = px[i] - px[j];
                            float ry = py[i] - py[j];
                            float rz = pz[i] - pz[j];
                            if (rx * rx + ry * ry + rz * rz < h2) {
                                gridPairs.add(((long) i << 32) | (j & 0xFFFFFFFFL));
                            }
                        }
                    }
                }
            }
        }

        assertEquals(oraclePairs, gridPairs, "Degenerate and boundary points must match oracle");
    }

    @Test
    void testNegativeCoordinatesAndHighDynamicRange() {
        float h = 1.0f;
        float h2 = h * h;
        float[] px = {-100.2f, -100.8f, -101.3f, 5000.0f, 5000.5f};
        float[] py = {-200.5f, -200.5f, -200.5f, 0.0f, 0.0f};
        float[] pz = {-300.0f, -300.0f, -300.0f, 0.0f, 0.0f};
        int count = px.length;

        SpatialHashGrid grid = new SpatialHashGrid(count);
        grid.rebuild(count, px, py, pz, h);

        Set<Long> gridPairs = new HashSet<>();
        for (int i = 0; i < count; i++) {
            int cx0 = grid.x(i), cy0 = grid.y(i), cz0 = grid.z(i);
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        int cx = cx0 + dx, cy = cy0 + dy, cz = cz0 + dz;
                        for (int j = grid.head(cx, cy, cz); j >= 0; j = grid.next(j)) {
                            if (j <= i || !grid.matches(j, cx, cy, cz)) continue;
                            float rx = px[i] - px[j];
                            float ry = py[i] - py[j];
                            float rz = pz[i] - pz[j];
                            if (rx * rx + ry * ry + rz * rz < h2) {
                                gridPairs.add(((long) i << 32) | (j & 0xFFFFFFFFL));
                            }
                        }
                    }
                }
            }
        }

        // Check specific known neighbors:
        // 0 and 1: dx = 0.6 < 1.0 => neighbor
        // 1 and 2: dx = 0.5 < 1.0 => neighbor
        // 0 and 2: dx = 1.1 >= 1.0 => NOT neighbor
        // 3 and 4: dx = 0.5 < 1.0 => neighbor
        assertTrue(gridPairs.contains(((long) 0 << 32) | 1L));
        assertTrue(gridPairs.contains(((long) 1 << 32) | 2L));
        assertFalse(gridPairs.contains(((long) 0 << 32) | 2L));
        assertTrue(gridPairs.contains(((long) 3 << 32) | 4L));
        assertEquals(3, gridPairs.size());
    }
}
