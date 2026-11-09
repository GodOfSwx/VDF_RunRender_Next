package dev.vdfrunrender.gameplay;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * State-machine contract for the K charge: admission, the minimum hold, the independent cooldown,
 * duplicate releases, and the exact release-vs-interrupt ordering. Interruption never recalls a
 * launched orb.
 */
class ChargedOrbEngineTest {
    private static final UUID OWNER = UUID.fromString("00000000-0000-0000-0000-0000000000ee");
    private static final ChargedOrbSpec SPEC = ChargedOrbSpec.PROTOTYPE;

    @Test
    void pressStartsChargingAndAnEarlyReleaseCommitsNothing() {
        var engine = new ChargedOrbEngine(SPEC);
        assertTrue(engine.press(OWNER, 100, 1).accepted());
        assertEquals(ChargedOrbEngine.Outcome.DUPLICATE, engine.press(OWNER, 101, 1).outcome(),
                "a repeated press never restarts the charge clock");
        assertEquals(ChargedOrbEngine.Outcome.DUPLICATE, engine.press(OWNER, 102, 2).outcome());

        var early = engine.release(OWNER, 105, 1);
        assertFalse(early.accepted());
        assertEquals(ChargedOrbEngine.Outcome.EARLY_TAP, early.outcome());
        assertEquals(0, engine.trackedCooldowns(), "an early tap commits no cooldown");
        assertFalse(engine.isCharging(OWNER));
        assertEquals(ChargedOrbEngine.Outcome.NO_CHARGE, engine.release(OWNER, 106, 1).outcome());
    }

    @Test
    void aMinimumHoldReleasesAtExactlySixTicks() {
        var engine = engineWithCharge(100, 7);
        var atFive = engine.release(OWNER, 105, 7);
        assertEquals(ChargedOrbEngine.Outcome.EARLY_TAP, atFive.outcome());

        engine.press(OWNER, 100, 8);
        var atSix = engine.release(OWNER, 106, 8);
        assertTrue(atSix.accepted());
        assertEquals(ChargedOrbEngine.Outcome.READY, atSix.outcome());
        assertEquals(6, atSix.heldTicks(), "the server counts the hold; the client supplies nothing");
    }

    @Test
    void aFullAndOverHeldChargeCapAtThirtyTicks() {
        var engine = engineWithCharge(100, 3);
        assertEquals(30, engine.release(OWNER, 130, 3).heldTicks());

        engine.press(OWNER, 200, 4);
        var over = engine.release(OWNER, 900, 4);
        assertTrue(over.accepted());
        assertEquals(30, over.heldTicks(), "held beyond max stays charged at max");
        assertEquals(10.0, ChargedOrbCharge.damage(SPEC, over.heldTicks()), 1e-9);
        assertEquals(4.0, ChargedOrbCharge.radius(SPEC, over.heldTicks()), 1e-9);
    }

    @Test
    void duplicateReleaseFiresNothingAndCannotCommitTwice() {
        var engine = engineWithCharge(100, 11);
        assertTrue(engine.release(OWNER, 110, 11).accepted());
        engine.commitLaunch(OWNER, 110);

        var duplicate = engine.release(OWNER, 111, 11);
        assertFalse(duplicate.accepted());
        assertEquals(ChargedOrbEngine.Outcome.COOLDOWN, duplicate.outcome(),
                "with no charge left the committed cooldown is what the duplicate sees");
        assertEquals(1, engine.trackedCooldowns());
    }

    @Test
    void theCooldownIsCommittedOnlyByAnAdmittedLaunchAndIsIndependent() {
        var engine = engineWithCharge(100, 21);
        assertEquals(ChargedOrbEngine.Outcome.READY, engine.release(OWNER, 110, 21).outcome());
        assertEquals(0, engine.trackedCooldowns(), "release alone does not commit: admission decides");

        engine.commitLaunch(OWNER, 110);
        var rejected = engine.press(OWNER, 111, 22);
        assertEquals(ChargedOrbEngine.Outcome.COOLDOWN, rejected.outcome());
        assertEquals(39, rejected.remainingTicks());

        assertEquals(ChargedOrbEngine.Outcome.CHARGING, engine.press(OWNER, 150, 23).outcome());
    }

    @Test
    void anInterruptedHeldChargeNeverLaunchesAndCommitsNoCooldown() {
        var engine = engineWithCharge(100, 31);
        var interrupted = engine.interrupt(OWNER);
        assertTrue(interrupted.accepted());
        assertEquals(ChargedOrbEngine.Outcome.INTERRUPTED, interrupted.outcome());
        assertFalse(engine.isCharging(OWNER));
        assertEquals(ChargedOrbEngine.Outcome.NO_CHARGE, engine.release(OWNER, 120, 31).outcome());
        assertEquals(0, engine.trackedCooldowns(), "an interrupted charge is not a launch");
    }

    @Test
    void interruptionFirstMeansNoLaunchAndAnAcceptedLaunchFirstPersists() {
        // Same tick: two separate engines represent the two server handling orders.
        var interruptedFirst = engineWithCharge(100, 41);
        interruptedFirst.interrupt(OWNER);
        assertFalse(interruptedFirst.release(OWNER, 120, 41).accepted(),
                "interruption before release cancels the shot");

        var launchedFirst = engineWithCharge(100, 42);
        var released = launchedFirst.release(OWNER, 120, 42);
        assertTrue(released.accepted());
        launchedFirst.commitLaunch(OWNER, 120);
        // The orb is now owned by the volley; a later interrupt cannot recall it.
        assertFalse(launchedFirst.interrupt(OWNER).accepted(),
                "an already launched orb is independent of later interruption");
        assertEquals(1, launchedFirst.trackedCooldowns());
    }

    @Test
    void repeatedInterruptDoesNotReportTheSameChargeTwice() {
        var engine = engineWithCharge(100, 51);
        assertTrue(engine.interrupt(OWNER).accepted());
        var repeated = engine.interrupt(OWNER);
        assertFalse(repeated.accepted(), "duplicate damage/knockback callbacks must not re-cancel the HUD");
        assertEquals(ChargedOrbEngine.Outcome.NO_CHARGE, repeated.outcome());
    }

    @Test
    void aStaleCorrelationIdCannotConsumeANewerCharge() {
        var engine = engineWithCharge(100, 61);
        engine.clearTransient(OWNER);
        assertTrue(engine.press(OWNER, 200, 62).accepted());

        assertEquals(ChargedOrbEngine.Outcome.DUPLICATE, engine.release(OWNER, 230, 61).outcome(),
                "a delayed release for an old press must not fire the new one");
        assertTrue(engine.isCharging(OWNER));
        assertEquals(ChargedOrbEngine.Outcome.DUPLICATE, engine.cancel(OWNER, 61).outcome());
        assertTrue(engine.isCharging(OWNER));

        var correct = engine.release(OWNER, 230, 62);
        assertTrue(correct.accepted(), "the matching release still works");
        assertEquals(30, correct.heldTicks());
    }

    @Test
    void deathOrWorldLossClearsHeldChargeWithoutRefundingCooldown() {
        var engine = engineWithCharge(100, 71);
        assertTrue(engine.clearTransient(OWNER).accepted());
        assertFalse(engine.isCharging(OWNER));

        engine.press(OWNER, 200, 72);
        engine.release(OWNER, 230, 72);
        engine.commitLaunch(OWNER, 230);
        engine.clearTransient();
        assertEquals(0, engine.chargingCount());
        assertEquals(1, engine.trackedCooldowns());
        assertEquals(ChargedOrbEngine.Outcome.COOLDOWN, engine.press(OWNER, 231, 73).outcome());
    }

    @Test
    void expiredCooldownsArePrunedOnTheServerTick() {
        var engine = engineWithCharge(100, 81);
        engine.release(OWNER, 130, 81);
        engine.commitLaunch(OWNER, 130);
        assertEquals(1, engine.trackedCooldowns());
        engine.tick(169);
        assertEquals(1, engine.trackedCooldowns());
        engine.tick(170);
        assertEquals(0, engine.trackedCooldowns(), "40 ticks after the launch the K cooldown is gone");
        assertEquals(ChargedOrbEngine.Outcome.CHARGING, engine.press(OWNER, 170, 82).outcome());
    }

    private static ChargedOrbEngine engineWithCharge(long pressTick, int correlationId) {
        var engine = new ChargedOrbEngine(SPEC);
        assertTrue(engine.press(OWNER, pressTick, correlationId).accepted());
        return engine;
    }
}
