package dev.vdfrunrender.gameplay;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Loaded-chunk limit: the first unloaded chunk on the swept segment bounds the segment, the start
 * is checked before anything else, and loaded-only travel reports no boundary.
 */
class LoadedBoundaryTest {
    @Test
    void anUnloadedChunkStopsTheSegmentAtItsBoundary() {
        Set<Integer> loaded = new HashSet<>(Set.of(0));
        double limit = LoadedBoundary.limit(0, 64, 0, 40, 64, 0,
                (chunkX, chunkZ) -> loaded.contains(chunkX) && chunkZ == 0);

        assertEquals(16.0, limit, 1e-9);
    }

    @Test
    void onlyChunksTheSegmentActuallyCrossesAreProbed() {
        Set<Integer> probed = new HashSet<>();
        double limit = LoadedBoundary.limit(0, 64, 0, 8, 64, 0, (chunkX, chunkZ) -> {
            probed.add(chunkX);
            return true;
        });

        assertEquals(LoadedBoundary.NO_BOUNDARY, limit);
        assertEquals(Set.of(0), probed, "a short loaded segment probes only its own chunk");
    }

    @Test
    void aStartInsideAnUnloadedChunkIsAnImmediateBoundary() {
        assertEquals(0.0, LoadedBoundary.limit(20, 64, 0, 40, 64, 0, (x, z) -> false), 0.0);
    }

    @Test
    void negativeAndDiagonalTravelUseTheSameExclusiveBoundary() {
        assertEquals(4.0, LoadedBoundary.limit(20, 64, 0, 0, 64, 0,
                (chunkX, chunkZ) -> chunkX >= 1), 1e-9);

        double diagonal = LoadedBoundary.limit(15, 64, 0, 17, 64, 16,
                (chunkX, chunkZ) -> chunkX == 0 && chunkZ == 0);
        assertEquals(Math.hypot(1.0, 8.0), diagonal, 1e-6);
    }

    @Test
    void theFirstUnloadedChunkWinsEvenWhenLaterChunksAreLoadedAgain() {
        double limit = LoadedBoundary.limit(0, 64, 0, 64, 64, 0,
                (chunkX, chunkZ) -> chunkX != 1);
        assertEquals(16.0, limit, 1e-9);
    }

    @Test
    void aPositiveSegmentEndingExactlyOnAnUnloadedChunkFaceIsBoundedAtTheEndpoint() {
        double limit = LoadedBoundary.limit(15.2, 64, 8, 16.0, 64, 8,
                (chunkX, chunkZ) -> chunkX == 0 && chunkZ == 0);

        assertEquals(16.0 - 15.2, limit, 1e-9,
                "a segment ending on the face of an unloaded chunk must stop at that face");
    }

    @Test
    void aPositiveSegmentEndingExactlyOnALoadedChunkFaceIsFullyLoaded() {
        assertEquals(LoadedBoundary.NO_BOUNDARY,
                LoadedBoundary.limit(15.2, 64, 8, 16.0, 64, 8, (chunkX, chunkZ) -> true), 0.0);
    }

    @Test
    void aNegativeSegmentEndingExactlyOnAChunkFaceDoesNotReportAFalseUnload() {
        // Minecraft floor ownership: 16.0 belongs to chunk X=1, the chunk the segment leaves.
        assertEquals(LoadedBoundary.NO_BOUNDARY,
                LoadedBoundary.limit(16.2, 64, 8, 16.0, 64, 8, (chunkX, chunkZ) -> chunkX == 1), 0.0);
        // Crossing into an unloaded negative-direction chunk is still a real boundary at the face.
        assertEquals(0.2, LoadedBoundary.limit(16.2, 64, 8, 15.0, 64, 8,
                (chunkX, chunkZ) -> chunkX == 1), 1e-9);
    }

    @Test
    void aDiagonalSegmentEndingExactlyOnTwoUnloadedFacesReportsTheFullSegment() {
        double limit = LoadedBoundary.limit(15.5, 64, 15.5, 16.0, 64, 16.0,
                (chunkX, chunkZ) -> chunkX == 0 && chunkZ == 0);
        assertEquals(Math.hypot(0.5, 0.5), limit, 1e-9);
    }

    @Test
    void invalidCoordinatesAreRejectedAndNoBoundaryIsInfinite() {
        assertThrows(IllegalArgumentException.class,
                () -> LoadedBoundary.limit(Double.NaN, 0, 0, 1, 0, 0, (x, z) -> true));
        assertThrows(NullPointerException.class,
                () -> LoadedBoundary.limit(0, 0, 0, 1, 0, 0, null));
        assertTrue(Double.isInfinite(LoadedBoundary.NO_BOUNDARY));
        assertFalse(Double.isFinite(LoadedBoundary.NO_BOUNDARY));
    }
}
