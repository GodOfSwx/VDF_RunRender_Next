package dev.vdfrunrender.gameplay;

import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Area selection is a stateless closed-sphere query. The fake candidates carry only an id and a
 * center; every binding-specific rule in these tests is expressed through the eligibility callback.
 */
class AreaTargetsTest {
    private static final AreaEligibility ALL = (id, x, y, z) -> true;

    @Test
    void includesCandidatesOnTheInclusiveRadiusAndExcludesJustOutside() {
        AreaCandidate[] candidates = {
                new AreaCandidate(1, 5.0, 0.0, 0.0),
                new AreaCandidate(2, 0.0, 5.0, 0.0),
                new AreaCandidate(3, 3.0, 4.0, 0.0),
                new AreaCandidate(4, 5.000001, 0.0, 0.0),
                new AreaCandidate(5, 0.0, 0.0, 0.0),
        };
        int[] out = new int[candidates.length];

        int count = AreaTargets.selectInto(0.0, 0.0, 0.0, 5.0, candidates, ALL, out);

        assertEquals(4, count);
        assertArrayEquals(new int[]{1, 2, 3, 5}, Arrays.copyOf(out, count));
    }

    @Test
    void usesTheProvidedImpactCenterAndAllThreeAxes() {
        double centerX = 1.0;
        double centerY = -2.0;
        double centerZ = 3.0;
        AreaCandidate[] candidates = {
                new AreaCandidate(1, 4.0, 2.0, 3.0),   // dx=3, dy=4, dz=0: exactly five
                new AreaCandidate(2, centerX, centerY, centerZ),
                new AreaCandidate(3, 1.0, 2.0, 7.0),   // dy=4, dz=4: sqrt(32) > five
                new AreaCandidate(4, 1.0, -2.0, centerZ + 5.000001),
        };
        int[] out = new int[candidates.length];

        int count = AreaTargets.selectInto(centerX, centerY, centerZ, 5.0, candidates, ALL, out);

        assertEquals(2, count);
        assertArrayEquals(new int[]{1, 2}, Arrays.copyOf(out, count));
    }

    @Test
    void threeDimensionalInclusiveBoundaryDoesNotLoseExactIntegerDistances() {
        AreaCandidate[] candidates = {
                new AreaCandidate(1, 1.0, 2.0, 2.0), // 1 + 4 + 4 == 9 == 3^2
                new AreaCandidate(2, 0.0, 0.0, 3.0),
        };
        int[] out = new int[candidates.length];

        int count = AreaTargets.selectInto(0.0, 0.0, 0.0, 3.0, candidates, ALL, out);

        assertEquals(2, count);
        assertArrayEquals(new int[]{1, 2}, Arrays.copyOf(out, count));
    }

    @Test
    void sortsByIdAndKeepsOnlyTheScratchPrefix() {
        AreaCandidate[] candidates = {
                new AreaCandidate(42, 1.0, 0.0, 0.0),
                new AreaCandidate(7, 2.0, 0.0, 0.0),
                new AreaCandidate(19, 0.0, 0.0, 0.0),
                new AreaCandidate(7, 3.0, 0.0, 0.0),
                new AreaCandidate(42, -1.0, 0.0, 0.0),
        };
        int[] out = {99, 99, 99, 99, 99};

        int count = AreaTargets.selectInto(0.0, 0.0, 0.0, 10.0, candidates, ALL, out);

        assertEquals(3, count);
        assertArrayEquals(new int[]{7, 19, 42, 99, 99}, out, "only the returned prefix belongs to the event");
    }

    @Test
    void anIneligibleDuplicateCannotHideALaterEligibleEntry() {
        AreaCandidate[] candidates = {
                new AreaCandidate(5, 0.9, 0.0, 0.0),
                new AreaCandidate(5, 0.1, 0.0, 0.0),
        };
        // Fake wall/immunity rule: only candidates close to the impact are eligible.
        AreaEligibility nearCenter = (id, x, y, z) -> x < 0.5;
        int[] out = new int[candidates.length];

        int count = AreaTargets.selectInto(0.0, 0.0, 0.0, 1.0, candidates, nearCenter, out);

        assertEquals(1, count);
        assertArrayEquals(new int[]{5}, Arrays.copyOf(out, count));
    }

    @Test
    void eligibilityIsNotConsultedForCandidatesOutsideTheRadius() {
        AreaCandidate[] candidates = {
                new AreaCandidate(1, 2.0, 0.0, 0.0),
                new AreaCandidate(2, 0.0, 0.0, 0.0),
        };
        int[] eligibilityCalls = {0};
        AreaEligibility counting = (id, x, y, z) -> {
            eligibilityCalls[0]++;
            return true;
        };
        int[] out = new int[candidates.length];

        assertEquals(1, AreaTargets.selectInto(0.0, 0.0, 0.0, 1.0, candidates, counting, out));
        assertEquals(1, eligibilityCalls[0], "the cheap radius rejection runs before the caller's rule");
    }

    @Test
    void repeatedCandidatesCollapseToOneIdPerEvent() {
        AreaCandidate[] candidates = {
                new AreaCandidate(4, 0.0, 0.0, 0.0),
                new AreaCandidate(4, 0.5, 0.0, 0.0),
                new AreaCandidate(4, 2.0, 0.0, 0.0),
                new AreaCandidate(4, 9.0, 0.0, 0.0),
        };
        int[] out = new int[candidates.length];

        int count = AreaTargets.selectInto(0.0, 0.0, 0.0, 3.0, candidates, ALL, out);

        assertEquals(1, count);
        assertArrayEquals(new int[]{4}, Arrays.copyOf(out, count));
    }

    @Test
    void aTargetIsSelectedAtMostOncePerEventButAgainInALaterEvent() {
        AreaCandidate[] candidates = {new AreaCandidate(9, 0.1, 0.0, 0.0)};
        int[] firstEvent = new int[1];
        int[] secondEvent = new int[1];

        assertEquals(1, AreaTargets.selectInto(0.0, 0.0, 0.0, 1.0, candidates, ALL, firstEvent));
        assertEquals(1, AreaTargets.selectInto(0.0, 0.0, 0.0, 1.0, candidates, ALL, secondEvent));
        assertArrayEquals(new int[]{9}, firstEvent);
        assertArrayEquals(new int[]{9}, secondEvent, "a later legitimate event may hit the same target again");
    }

    @Test
    void eligibilityIsCallerOwnedAndCanExcludeInRangeTargets() {
        AreaCandidate[] candidates = {
                new AreaCandidate(1, 0.0, 0.0, 0.0),
                new AreaCandidate(2, 1.0, 0.0, 0.0),
                new AreaCandidate(3, 2.0, 0.0, 0.0),
                new AreaCandidate(4, 3.0, 0.0, 0.0),
        };
        // Fake stand-in for rules such as source immunity, team filtering or a wall check.
        AreaEligibility notTwoOrFour = (id, x, y, z) -> id != 2 && id != 4;
        int[] out = new int[candidates.length];

        int count = AreaTargets.selectInto(0.0, 0.0, 0.0, 10.0, candidates, notTwoOrFour, out);

        assertEquals(2, count);
        assertArrayEquals(new int[]{1, 3}, Arrays.copyOf(out, count));
    }

    @Test
    void missesNullEntriesAndEmptyInputsProduceNoTargets() {
        AreaCandidate[] mixed = {
                null,
                new AreaCandidate(2, 10.0, 0.0, 0.0),
                null,
                new AreaCandidate(3, 3.0, 4.0, 0.0),
        };
        int[] out = new int[mixed.length];

        int count = AreaTargets.selectInto(0.0, 0.0, 0.0, 5.0, mixed, ALL, out);

        assertEquals(1, count);
        assertArrayEquals(new int[]{3}, Arrays.copyOf(out, count));
        assertEquals(0, AreaTargets.selectInto(0.0, 0.0, 0.0, 5.0,
                new AreaCandidate[0], ALL, new int[0]));
        assertEquals(0, AreaTargets.selectInto(0.0, 0.0, 0.0, 1.0,
                new AreaCandidate[]{new AreaCandidate(4, 2.0, 0.0, 0.0)}, ALL, new int[1]));
    }

    @Test
    void zeroRadiusAcceptsOnlyTheExactCenter() {
        AreaCandidate[] candidates = {
                new AreaCandidate(1, 2.0, 3.0, 4.0),
                new AreaCandidate(2, 2.000001, 3.0, 4.0),
        };
        int[] out = new int[candidates.length];

        int count = AreaTargets.selectInto(2.0, 3.0, 4.0, 0.0, candidates, ALL, out);

        assertEquals(1, count);
        assertArrayEquals(new int[]{1}, Arrays.copyOf(out, count));
    }

    @Test
    void largeFiniteMagnitudesDoNotOverflowIntoAFalseHit() {
        AreaCandidate[] candidates = {
                new AreaCandidate(1, 2.0e200, 0.0, 0.0),
                new AreaCandidate(2, 5.0e199, 0.0, 0.0),
        };
        int[] out = new int[candidates.length];

        int count = AreaTargets.selectInto(0.0, 0.0, 0.0, 1.0e200, candidates, ALL, out);

        assertEquals(1, count);
        assertArrayEquals(new int[]{2}, Arrays.copyOf(out, count));
    }

    @Test
    void invalidNumericInputsAreRejected() {
        AreaCandidate[] one = {new AreaCandidate(1, 0.0, 0.0, 0.0)};
        int[] out = new int[1];

        assertThrows(IllegalArgumentException.class,
                () -> AreaTargets.selectInto(Double.NaN, 0.0, 0.0, 1.0, one, ALL, out));
        assertThrows(IllegalArgumentException.class,
                () -> AreaTargets.selectInto(0.0, Double.POSITIVE_INFINITY, 0.0, 1.0, one, ALL, out));
        assertThrows(IllegalArgumentException.class,
                () -> AreaTargets.selectInto(0.0, 0.0, Double.NEGATIVE_INFINITY, 1.0, one, ALL, out));
        assertThrows(IllegalArgumentException.class,
                () -> AreaTargets.selectInto(0.0, 0.0, 0.0, Double.NaN, one, ALL, out));
        assertThrows(IllegalArgumentException.class,
                () -> AreaTargets.selectInto(0.0, 0.0, 0.0, Double.POSITIVE_INFINITY, one, ALL, out));
        assertThrows(IllegalArgumentException.class,
                () -> AreaTargets.selectInto(0.0, 0.0, 0.0, -1.0, one, ALL, out));
        assertThrows(IllegalArgumentException.class, () -> new AreaCandidate(-1, 0.0, 0.0, 0.0));
        assertThrows(IllegalArgumentException.class, () -> new AreaCandidate(1, Double.NaN, 0.0, 0.0));
        assertThrows(IllegalArgumentException.class, () -> new AreaCandidate(1, 0.0, Double.POSITIVE_INFINITY, 0.0));
        assertThrows(IllegalArgumentException.class, () -> new AreaCandidate(1, 0.0, 0.0, Double.NEGATIVE_INFINITY));
    }

    @Test
    void outputScratchAndArgumentsAreValidated() {
        AreaCandidate[] candidates = {
                new AreaCandidate(1, 0.0, 0.0, 0.0),
                new AreaCandidate(2, 4.0, 0.0, 0.0),
        };

        assertThrows(IllegalArgumentException.class,
                () -> AreaTargets.selectInto(0.0, 0.0, 0.0, 10.0, candidates, ALL, new int[1]),
                "the caller must provide room for every possible selected id");
        assertThrows(NullPointerException.class,
                () -> AreaTargets.selectInto(0.0, 0.0, 0.0, 10.0, null, ALL, new int[2]));
        assertThrows(NullPointerException.class,
                () -> AreaTargets.selectInto(0.0, 0.0, 0.0, 10.0, candidates, null, new int[2]));
        assertThrows(NullPointerException.class,
                () -> AreaTargets.selectInto(0.0, 0.0, 0.0, 10.0, candidates, ALL, null));
    }
}
