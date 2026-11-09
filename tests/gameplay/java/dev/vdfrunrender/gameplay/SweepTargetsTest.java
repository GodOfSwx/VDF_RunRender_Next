package dev.vdfrunrender.gameplay;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

class SweepTargetsTest {
    private static final SweepSpec SPEC = new SweepSpec(4, 20, 4, 40, 4.0, 90.0, 2.0, 6.0, 9.0);

    @Test
    void eligibleTargetsAreReturnedInStableEntityIdOrder() {
        SweepCandidate[] candidates = {
                new SweepCandidate(42, 0.0, 64.0, 2.0, false),
                new SweepCandidate(7, 0.5, 64.0, 3.0, false),
                new SweepCandidate(19, -0.5, 64.0, 1.0, false),
        };

        assertArrayEquals(new int[]{7, 19, 42}, SweepTargets.select(SPEC, 64.0, 0.0, 0.0, 0.0f, candidates));
    }

    @Test
    void aTargetIsHitAtMostOncePerContactEvenWhenListedTwice() {
        SweepCandidate[] candidates = {
                new SweepCandidate(5, 0.0, 64.0, 2.0, false),
                new SweepCandidate(5, 0.0, 64.0, 2.0, false),
        };

        assertArrayEquals(new int[]{5}, SweepTargets.select(SPEC, 64.0, 0.0, 0.0, 0.0f, candidates));
    }

    @Test
    void targetsOutsideRangeArcOrVerticalBoundsAreExcluded() {
        SweepCandidate[] candidates = {
                new SweepCandidate(1, 0.0, 64.0, 4.5, false),
                new SweepCandidate(2, 3.0, 64.0, 0.0, false),
                new SweepCandidate(3, 0.0, 67.0, 2.0, false),
                new SweepCandidate(4, 0.0, 64.0, 2.0, false),
        };

        assertArrayEquals(new int[]{4}, SweepTargets.select(SPEC, 64.0, 0.0, 0.0, 0.0f, candidates));
    }

    @Test
    void aWallBlockedTargetIsExcludedEvenWhenInsideTheSector() {
        SweepCandidate[] candidates = {
                new SweepCandidate(8, 0.0, 64.0, 2.0, true),
                new SweepCandidate(9, 0.0, 64.0, 3.0, false),
        };

        assertArrayEquals(new int[]{9}, SweepTargets.select(SPEC, 64.0, 0.0, 0.0, 0.0f, candidates));
    }

    @Test
    void emptySelectionProducesNoTargets() {
        assertEquals(0, SweepTargets.select(SPEC, 64.0, 0.0, 0.0, 0.0f, new SweepCandidate[0]).length);
    }
}
