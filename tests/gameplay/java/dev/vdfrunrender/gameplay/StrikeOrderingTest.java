package dev.vdfrunrender.gameplay;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class StrikeOrderingTest {
    private static final double RANGE = 12.0;

    @Test
    void entityStrictlyCloserThanBlockWins() {
        assertEquals(StrikeOrdering.Hit.ENTITY, StrikeOrdering.choose(RANGE, 7.0, true, 5.0));
    }

    @Test
    void blockerWinsAtTheEqualPoint() {
        assertEquals(StrikeOrdering.Hit.BLOCK, StrikeOrdering.choose(RANGE, 7.0, true, 7.0));
    }

    @Test
    void entityBeyondTheBlockerIsNeverHit() {
        assertEquals(StrikeOrdering.Hit.BLOCK, StrikeOrdering.choose(RANGE, 7.0, true, 9.0));
    }

    @Test
    void entityWinsWithoutABlock() {
        assertEquals(StrikeOrdering.Hit.ENTITY, StrikeOrdering.choose(RANGE, StrikeOrdering.NO_HIT, true, 5.0));
    }

    @Test
    void emptySpaceIsAMiss() {
        assertEquals(StrikeOrdering.Hit.NONE, StrikeOrdering.choose(RANGE, StrikeOrdering.NO_HIT, false, StrikeOrdering.NO_HIT));
    }

    @Test
    void blockHitAloneIsReported() {
        assertEquals(StrikeOrdering.Hit.BLOCK, StrikeOrdering.choose(RANGE, 7.0, false, StrikeOrdering.NO_HIT));
    }

    @Test
    void equalPointAtExactRangeIsAcceptedButBeyondRangeMisses() {
        assertEquals(StrikeOrdering.Hit.ENTITY, StrikeOrdering.choose(RANGE, StrikeOrdering.NO_HIT, true, 12.0));
        assertEquals(StrikeOrdering.Hit.NONE, StrikeOrdering.choose(RANGE, StrikeOrdering.NO_HIT, true, 12.0001));
        assertEquals(StrikeOrdering.Hit.NONE, StrikeOrdering.choose(RANGE, 12.0001, false, StrikeOrdering.NO_HIT));
    }
}
