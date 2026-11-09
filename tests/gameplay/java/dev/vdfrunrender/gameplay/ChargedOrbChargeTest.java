package dev.vdfrunrender.gameplay;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Charge arithmetic: the minimum hold, the cap, the over-held clamp, the display progress and the
 * damage/radius ramps all come from the same clamped held-tick count.
 */
class ChargedOrbChargeTest {
    private static final ChargedOrbSpec SPEC = ChargedOrbSpec.PROTOTYPE;

    @Test
    void heldTicksFloorAtTheMinimumAndCapAtTheMaximum() {
        assertEquals(SPEC.minChargeTicks(), ChargedOrbCharge.heldTicks(SPEC, 100, 100),
                "an instant release is still reported at the minimum");
        assertEquals(SPEC.minChargeTicks(), ChargedOrbCharge.heldTicks(SPEC, 100, 105));
        assertEquals(6, ChargedOrbCharge.heldTicks(SPEC, 100, 106), "the first ready hold is exact");
        assertEquals(20, ChargedOrbCharge.heldTicks(SPEC, 100, 120));
        assertEquals(30, ChargedOrbCharge.heldTicks(SPEC, 100, 130));
        assertEquals(30, ChargedOrbCharge.heldTicks(SPEC, 100, 400), "held beyond max stays clamped");
        assertEquals(SPEC.maxChargeTicks(), ChargedOrbCharge.heldTicks(SPEC, 0, Long.MAX_VALUE),
                "a long hold cannot overflow the ramp");
    }

    @Test
    void theRampIsLinearAcrossTheChargeWindow() {
        assertEquals(4.0, ChargedOrbCharge.damage(SPEC, 6), 1e-9);
        assertEquals(10.0, ChargedOrbCharge.damage(SPEC, 30), 1e-9);
        assertEquals(7.0, ChargedOrbCharge.damage(SPEC, 18), 1e-9, "half the window is half the ramp");
        assertEquals(2.0, ChargedOrbCharge.radius(SPEC, 6), 1e-9);
        assertEquals(4.0, ChargedOrbCharge.radius(SPEC, 30), 1e-9);
        assertEquals(3.0, ChargedOrbCharge.radius(SPEC, 18), 1e-9);
        assertEquals(10.0, ChargedOrbCharge.damage(SPEC, 999), 1e-9, "an over-held charge never exceeds max");
        assertEquals(4.0, ChargedOrbCharge.damage(SPEC, -5), 1e-9, "a negative count never drops below min");
    }

    @Test
    void displayProgressStartsAtZeroAndClampsToOne() {
        assertEquals(0.0F, ChargedOrbCharge.progress(SPEC, 100, 100), 0.0F);
        assertEquals(0.0F, ChargedOrbCharge.progress(SPEC, 100, 90), 0.0F, "a backwards clock never goes negative");
        assertEquals(0.5F, ChargedOrbCharge.progress(SPEC, 100, 115), 1e-6F);
        assertEquals(1.0F, ChargedOrbCharge.progress(SPEC, 100, 130), 1e-6F);
        assertEquals(1.0F, ChargedOrbCharge.progress(SPEC, 100, 10_000), 1e-6F, "over-held stays a full bar");
        assertEquals(6 / 30.0F, ChargedOrbCharge.minimumProgress(SPEC), 1e-6F,
                "the marker sits where the first admissible release happens");
    }

    @Test
    void readinessBeginsExactlyAtTheMinimum() {
        assertFalse(ChargedOrbCharge.ready(SPEC, 100, 105));
        assertTrue(ChargedOrbCharge.ready(SPEC, 100, 106));
        assertTrue(ChargedOrbCharge.ready(SPEC, 100, 500));
    }

    @Test
    void prototypeNumbersMatchTheRequestedOrb() {
        assertEquals(6, SPEC.minChargeTicks());
        assertEquals(30, SPEC.maxChargeTicks());
        assertEquals(40, SPEC.cooldownTicks());
        assertEquals(0.8, SPEC.flight().speedBlocksPerTick(), 0.0, "J's flight is shared, not copied");
        assertEquals(24.0, SPEC.flight().rangeBlocks(), 0.0);
        assertEquals(4.0, SPEC.minDamage(), 0.0);
        assertEquals(10.0, SPEC.maxDamage(), 0.0);
        assertEquals(2.0, SPEC.minRadiusBlocks(), 0.0);
        assertEquals(4.0, SPEC.maxRadiusBlocks(), 0.0);
    }

    @Test
    void perFlightTuningCarriesTheChargedDamageAndRadiusWithNoSecondGate() {
        ProjectileTuning early = SPEC.tuningFor(6);
        ProjectileTuning full = SPEC.tuningFor(30);
        assertEquals(4.0, early.damage(), 1e-9);
        assertEquals(2.0, early.radiusBlocks(), 1e-9);
        assertEquals(10.0, full.damage(), 1e-9);
        assertEquals(4.0, full.radiusBlocks(), 1e-9);
        assertEquals(0, early.cooldownTicks(), "the attachment must not own a second K cooldown");
        assertEquals(SPEC.flight(), early.flight(), "the launch uses the shared J flight numbers");
    }
}
