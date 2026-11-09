package dev.vdfrunrender.gameplay;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Gravity orb engine lifecycle, focused on the difference from the charged orb: the aim direction is
 * <em>live</em>. The charged orb captures the look vector at press time and keeps it; this engine
 * accepts an aim update every tick while the charge is held, so a player can track a moving target.
 *
 * <p>The server still owns the clock and the final direction: {@link GravityOrbEngine#release}
 * returns the most recently supplied aim, never a value the client supplies at release time.
 */
class GravityOrbEngineTest {

    private static final GravityOrbSpec SPEC = GravityOrbSpec.PROTOTYPE;

    private static GravityOrbEngine.Aim aim(double x, double y, double z) {
        return new GravityOrbEngine.Aim(x, y, z);
    }

    @Test
    void pressAdmitsACharge() {
        GravityOrbEngine engine = new GravityOrbEngine(SPEC);
        var result = engine.press(new java.util.UUID(0L, 1L), 100, 1, aim(0, 0, 1));
        assertTrue(result.accepted());
        assertEquals(GravityOrbEngine.Outcome.CHARGING, result.outcome());
    }

    @Test
    void theAimUpdatesWhileChargingAndReleaseUsesTheLatestOne() {
        var caster = new java.util.UUID(0L, 2L);
        GravityOrbEngine engine = new GravityOrbEngine(SPEC);

        engine.press(caster, 0, 7, aim(1, 0, 0));
        engine.updateAim(caster, 5, aim(0, 0, 1), 5);
        engine.updateAim(caster, 6, aim(0, 1, 0), 10);

        var released = engine.release(caster, 40, 7);
        assertTrue(released.accepted(), "a 40-tick hold reaches the cap and is admitted");
        assertEquals(GravityOrbEngine.Outcome.READY, released.outcome());

        GravityOrbEngine.Aim finalAim = engine.releasedAim(caster);
        assertEquals(0.0, finalAim.x(), 1.0e-9, "the last supplied aim wins, not the press-time aim");
        assertEquals(1.0, finalAim.y(), 1.0e-9);
        assertEquals(0.0, finalAim.z(), 1.0e-9);
    }

    @Test
    void anAimUpdateWithoutAChargeIsIgnored() {
        var caster = new java.util.UUID(0L, 3L);
        GravityOrbEngine engine = new GravityOrbEngine(SPEC);
        assertFalse(engine.updateAim(caster, 5, aim(0, 0, 1), 5),
                "there is no held charge to update");
    }

    @Test
    void anAimUpdateAfterReleaseDoesNotResurrectTheCharge() {
        var caster = new java.util.UUID(0L, 4L);
        GravityOrbEngine engine = new GravityOrbEngine(SPEC);
        engine.press(caster, 0, 3, aim(1, 0, 0));
        engine.release(caster, 40, 3);
        assertFalse(engine.updateAim(caster, 6, aim(0, 0, 1), 41),
                "a released charge must not accept further aim updates");
    }

    @Test
    void anEarlyTapIsRejectedAndCommitsNoCooldown() {
        var caster = new java.util.UUID(0L, 5L);
        GravityOrbEngine engine = new GravityOrbEngine(SPEC);
        engine.press(caster, 0, 2, aim(0, 0, 1));
        var released = engine.release(caster, SPEC.minChargeTicks() - 1, 2);
        assertFalse(released.accepted());
        assertEquals(GravityOrbEngine.Outcome.EARLY_TAP, released.outcome());

        // No cooldown was committed, so an immediate second press must be admitted.
        var second = engine.press(caster, SPEC.minChargeTicks(), 3, aim(0, 0, 1));
        assertTrue(second.accepted(), "an early tap must not leave a cooldown behind");
    }

    @Test
    void aCooldownBlocksTheNextPressOnlyAfterAnAdmittedLaunch() {
        var caster = new java.util.UUID(0L, 6L);
        GravityOrbEngine engine = new GravityOrbEngine(SPEC);
        engine.press(caster, 0, 4, aim(0, 0, 1));
        var released = engine.release(caster, SPEC.maxChargeTicks(), 4);
        assertTrue(released.accepted());
        engine.commitLaunch(caster, SPEC.maxChargeTicks());

        var blocked = engine.press(caster, SPEC.maxChargeTicks() + 1, 5, aim(0, 0, 1));
        assertFalse(blocked.accepted());
        assertEquals(GravityOrbEngine.Outcome.COOLDOWN, blocked.outcome());
        assertTrue(blocked.remainingTicks() > 0);
    }

    @Test
    void aReleaseWithAStaleCorrelationIdIsADuplicate() {
        var caster = new java.util.UUID(0L, 7L);
        GravityOrbEngine engine = new GravityOrbEngine(SPEC);
        engine.press(caster, 0, 10, aim(0, 0, 1));
        var stale = engine.release(caster, 40, 9);
        assertEquals(GravityOrbEngine.Outcome.DUPLICATE, stale.outcome(),
                "a delayed release from an older press must not consume the newer charge");
        assertTrue(engine.isCharging(caster), "the current charge is still held");
    }

    @Test
    void interruptDropsTheChargeAndIsReportedOnce() {
        var caster = new java.util.UUID(0L, 8L);
        GravityOrbEngine engine = new GravityOrbEngine(SPEC);
        engine.press(caster, 0, 11, aim(0, 0, 1));

        var first = engine.interrupt(caster);
        assertTrue(first.accepted());
        assertEquals(GravityOrbEngine.Outcome.INTERRUPTED, first.outcome());

        var second = engine.interrupt(caster);
        assertFalse(second.accepted(), "a repeated interrupt must not emit a second HUD cancel");
        assertEquals(GravityOrbEngine.Outcome.NO_CHARGE, second.outcome());
    }

    @Test
    void anOverHeldChargeStaysAtTheMaximum() {
        var caster = new java.util.UUID(0L, 9L);
        GravityOrbEngine engine = new GravityOrbEngine(SPEC);
        engine.press(caster, 0, 12, aim(0, 0, 1));
        var released = engine.release(caster, 10_000, 12);
        assertEquals(SPEC.maxChargeTicks(), released.heldTicks(),
                "held ticks are clamped, so an over-held charge is not stronger than a full one");
    }

    @Test
    void clearingTransientStateDropsAChargeWithoutRefunding() {
        var caster = new java.util.UUID(0L, 10L);
        GravityOrbEngine engine = new GravityOrbEngine(SPEC);
        engine.press(caster, 0, 13, aim(0, 0, 1));
        engine.clearTransient(caster);
        assertFalse(engine.isCharging(caster));
        assertEquals(0, engine.chargingCount());
    }

    @Test
    void anInvalidAimCannotBeConstructedAtAll() {
        // The Aim record validates in its canonical constructor, so a zero-length or non-finite
        // direction is unrepresentable rather than stored and discovered at launch time. The runtime
        // adapter is therefore forced to deal with a bad look vector where it occurs, instead of
        // handing the engine a direction that would make the launch undefined.
        assertThrows(IllegalArgumentException.class, () -> new GravityOrbEngine.Aim(0, 0, 0),
                "a zero-length aim has no direction");
        assertThrows(IllegalArgumentException.class, () -> new GravityOrbEngine.Aim(Double.NaN, 0, 1),
                "a non-finite aim would propagate NaN into the launch");
        assertThrows(IllegalArgumentException.class,
                () -> new GravityOrbEngine.Aim(Double.POSITIVE_INFINITY, 0, 1));
    }

    @Test
    void aStoredAimIsAlwaysNormalisedSoTheLaunchSpeedIsNotScaled() {
        var caster = new java.util.UUID(0L, 12L);
        GravityOrbEngine engine = new GravityOrbEngine(SPEC);
        engine.press(caster, 0, 15, new GravityOrbEngine.Aim(0, 0, 40));
        GravityOrbEngine.Aim stored = engine.releasedAim(caster);
        assertEquals(1.0, stored.z(), 1.0e-9,
                "a long raw vector must be normalised, or the throw distance would scale with it");
        assertEquals(0.0, stored.x(), 1.0e-9);
    }
}
