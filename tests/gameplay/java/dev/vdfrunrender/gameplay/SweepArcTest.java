package dev.vdfrunrender.gameplay;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SweepArcTest {
    private static final SweepSpec SPEC = new SweepSpec(4, 20, 4, 40, 4.0, 90.0, 2.0, 6.0, 9.0);
    private static final double EPS = 1e-9;
    private static final UUID ALICE = UUID.fromString("00000000-0000-0000-0000-000000000001");

    @Test
    void rangeBoundaryIsInclusiveAndBeyondItMisses() {
        assertTrue(SweepArc.insideRange(SPEC, 0.0));
        assertTrue(SweepArc.insideRange(SPEC, 4.0));
        assertTrue(SweepArc.insideRange(SPEC, 3.9999));
        assertFalse(SweepArc.insideRange(SPEC, 4.0001));
    }

    @Test
    void totalHorizontalArcIsNinetyDegreesAndEdgesAreInclusive() {
        // Yaw 0 looks toward +Z; the sector spans -45..+45 degrees around that yaw.
        assertTrue(SweepArc.insideHorizontalArc(SPEC, 0.0, 0.0, 3.0));
        assertTrue(SweepArc.insideHorizontalArc(SPEC, 0.0, 3.0 * Math.sin(Math.toRadians(45.0)), 3.0 * Math.cos(Math.toRadians(45.0))));
        assertTrue(SweepArc.insideHorizontalArc(SPEC, 0.0, -3.0 * Math.sin(Math.toRadians(45.0)), 3.0 * Math.cos(Math.toRadians(45.0))));
        assertFalse(SweepArc.insideHorizontalArc(SPEC, 0.0, 3.0 * Math.sin(Math.toRadians(45.001)), 3.0 * Math.cos(Math.toRadians(45.001))));
        assertFalse(SweepArc.insideHorizontalArc(SPEC, 0.0, -3.0 * Math.sin(Math.toRadians(45.001)), 3.0 * Math.cos(Math.toRadians(45.001))));
        assertFalse(SweepArc.insideHorizontalArc(SPEC, 0.0, 3.0, 0.0), "directly to the side is outside the 90-degree sector");
    }

    @Test
    void yawWrapsAcrossThePlusMinus180Seam() {
        // Yaw 181 is the same direction as yaw -179, two degrees from a release yaw of 179.
        double x = -Math.sin(Math.toRadians(181.0));
        double z = Math.cos(Math.toRadians(181.0));
        assertTrue(SweepArc.insideHorizontalArc(SPEC, 179.0, x, z));
        assertFalse(SweepArc.insideHorizontalArc(SPEC, 179.0, -1.0, 0.0));
    }

    @Test
    void verticalBoundsUseTargetCenterAndAreInclusive() {
        assertTrue(SweepArc.insideVerticalBounds(SPEC, 3.0, 1.0));
        assertTrue(SweepArc.insideVerticalBounds(SPEC, 3.0, 5.0));
        assertTrue(SweepArc.insideVerticalBounds(SPEC, 3.0, 1.0));
        assertFalse(SweepArc.insideVerticalBounds(SPEC, 3.0, 5.0 + 0.0001));
        assertFalse(SweepArc.insideVerticalBounds(SPEC, 3.0, 1.0 - 0.0001));
    }

    @Test
    void aTargetMustSatisfyRangeArcAndVerticalTogether() {
        // Directly ahead at 3 blocks, level with the caster at (0, 64, 0).
        assertTrue(SweepArc.eligible(SPEC, 64.0, 0.0, 0.0, 0.0, 0.0, 64.0, 3.0));
        // In arc and range but 3 blocks above: outside the explicit vertical range.
        assertFalse(SweepArc.eligible(SPEC, 64.0, 0.0, 0.0, 0.0, 0.0, 67.5, 3.0));
        // In arc and vertical but beyond four blocks.
        assertFalse(SweepArc.eligible(SPEC, 64.0, 0.0, 0.0, 0.0, 0.0, 64.0, 4.5));
        // In range and vertical but 60 degrees off the release yaw.
        double x = 3.0 * Math.sin(Math.toRadians(60.0));
        double z = 3.0 * Math.cos(Math.toRadians(60.0));
        assertFalse(SweepArc.eligible(SPEC, 64.0, 0.0, 0.0, 0.0, x, 64.0, z));
        // Behind the caster is outside.
        assertFalse(SweepArc.eligible(SPEC, 64.0, 0.0, 0.0, 0.0, 0.0, 64.0, -3.0));
    }

    @Test
    void heldTicksClampToMinimumAndCap() {
        assertEquals(4, SweepArc.heldTicks(SPEC, 0L, 4L));
        assertEquals(4, SweepArc.heldTicks(SPEC, 0L, 2L), "a valid release is never counted below the minimum");
        assertEquals(10, SweepArc.heldTicks(SPEC, 0L, 10L));
        assertEquals(20, SweepArc.heldTicks(SPEC, 0L, 20L));
        assertEquals(20, SweepArc.heldTicks(SPEC, 0L, 55L), "held charge is capped at twenty ticks");
        assertEquals(4, SweepArc.heldTicks(SPEC, 55L, 10L), "a non-monotonic clock cannot produce a negative charge");
    }

    @Test
    void damageScalesFromBaseToFullAcrossTheChargeWindow() {
        assertEquals(6.0, SweepArc.damage(SPEC, 4), EPS);
        assertEquals(6.75, SweepArc.damage(SPEC, 8), EPS);
        assertEquals(9.0, SweepArc.damage(SPEC, 20), EPS);
    }

    @Test
    void contactSelectionUsesTheLivePositionAtContactOnly() {
        SweepEngine engine = new SweepEngine(SPEC);
        engine.press(ALICE, 100L);
        assertTrue(engine.release(ALICE, 108L, 0.0f).accepted());

        // A target outside the sector at release is queried only at the contact tick.
        assertFalse(SweepArc.eligible(SPEC, 64.0, 0.0, 0.0, 0.0, 0.0, 64.0, 8.0),
                "the release-time position is outside the four-block range");

        SweepCast cast = engine.tick(112L).get(0);
        assertEquals(112L, cast.contactTick());
        assertTrue(SweepArc.eligible(SPEC, 64.0, 0.0, 0.0, cast.yawDegrees(), 0.0, 64.0, 3.0),
                "a target that entered before contact is hit");
        assertTrue(engine.tick(113L).isEmpty(), "there is no second target query at a later tick");
    }

    @Test
    void wallLineOfSightIsRequired() {
        assertTrue(SweepArc.lineOfSightClear(false));
        assertFalse(SweepArc.lineOfSightClear(true));
    }
}
