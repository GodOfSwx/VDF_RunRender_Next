package dev.vdfrunrender.gameplay;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Inclusive segment/box contact shared by the laser capsule and the projectile entity sweep. The
 * vanilla strict-exit behaviour (no contact when the segment ends exactly on the face, and no
 * contact when the start is inside) is the regression this pins.
 */
class SegmentBoxContactTest {
    @Test
    void aSegmentEndingExactlyOnTheBoxFaceCounts() {
        assertEquals(2.0, SegmentBoxContact.distance(0, 0, 0, 1, 0, 0, 2.0,
                2.0, -0.5, -0.5, 2.5, 0.5, 0.5), 1e-12);
    }

    @Test
    void aSegmentStartingInsideTheBoxCountsAtZero() {
        assertEquals(0.0, SegmentBoxContact.distance(0, 0, 0, 1, 0, 0, 2.0,
                -0.5, -0.5, -0.5, 0.5, 0.5, 0.5), 1e-12);
    }

    @Test
    void aZeroLengthSegmentInsideTheBoxCountsAtZeroAndOutsideDoesNot() {
        assertEquals(0.0, SegmentBoxContact.distance(0, 0, 0, 1, 0, 0, 0.0,
                -0.5, -0.5, -0.5, 0.5, 0.5, 0.5), 1e-12);
        assertEquals(SegmentBoxContact.NO_CONTACT, SegmentBoxContact.distance(5, 0, 0, 1, 0, 0, 0.0,
                -0.5, -0.5, -0.5, 0.5, 0.5, 0.5), 0.0);
    }

    @Test
    void aBoxBehindTheSegmentIsNotAContact() {
        assertEquals(SegmentBoxContact.NO_CONTACT, SegmentBoxContact.distance(0, 0, 0, 1, 0, 0, 2.0,
                -2.0, -0.5, -0.5, -1.0, 0.5, 0.5), 0.0);
    }

    @Test
    void aParallelSegmentOutsideTheBoxSlabIsNotAContact() {
        assertEquals(SegmentBoxContact.NO_CONTACT, SegmentBoxContact.distance(0, 3, 0, 1, 0, 0, 5.0,
                1.0, -0.5, -0.5, 2.0, 0.5, 0.5), 0.0);
    }

    @Test
    void theEntryDistanceIsTheNearFaceAlongTheRay() {
        assertEquals(1.5, SegmentBoxContact.distance(0, 0, 0, 1, 0, 0, 5.0,
                1.5, -0.5, -0.5, 3.0, 0.5, 0.5), 1e-12);
    }

    @Test
    void aNegativeDirectionUsesTheSameInclusiveRule() {
        // Travelling toward -X from x=5: the near face is box.maxX=4 at t=1, and the far face
        // x=3 lies exactly on the segment end.
        assertEquals(1.0, SegmentBoxContact.distance(5, 0, 0, -1, 0, 0, 2.0,
                3.0, -0.5, -0.5, 4.0, 0.5, 0.5), 1e-12);
    }
}
