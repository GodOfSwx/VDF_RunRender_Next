package dev.vdfrunrender.gameplay;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SweepEngineTest {
    private static final SweepSpec SPEC = new SweepSpec(4, 20, 4, 40, 4.0, 90.0, 2.0, 6.0, 9.0);
    private static final UUID ALICE = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID BOB = UUID.fromString("00000000-0000-0000-0000-000000000002");

    @Test
    void contactFiresAtReleasePlusFourTicksOnlyOnce() {
        SweepEngine engine = new SweepEngine(SPEC);
        assertTrue(engine.press(ALICE, 90L).accepted());
        SweepEngine.Result release = engine.release(ALICE, 94L, 0.0f);
        assertTrue(release.accepted());
        assertEquals(SweepEngine.Outcome.SCHEDULED, release.outcome());
        assertEquals(1, engine.pendingCount());

        assertTrue(engine.tick(97L).isEmpty(), "contact must not resolve before release + 4");
        List<SweepCast> due = engine.tick(98L);
        assertEquals(1, due.size(), "contact resolves exactly at release + 4");
        SweepCast cast = due.get(0);
        assertEquals(ALICE, cast.caster());
        assertEquals(94L, cast.releaseTick());
        assertEquals(98L, cast.contactTick());
        assertEquals(4, cast.heldTicks());
        assertEquals(6.0, cast.damage(), 1e-9);
        assertEquals(0, engine.pendingCount(), "a due cast is removed from the schedule");
        assertTrue(engine.tick(99L).isEmpty(), "the same cast must never fire twice");
        assertTrue(engine.tick(200L).isEmpty());
    }

    @Test
    void releaseDirectionIsRetainedAndDuplicateReleaseCannotRescheduleIt() {
        SweepEngine engine = new SweepEngine(SPEC);
        engine.press(ALICE, 0L);
        assertTrue(engine.release(ALICE, 4L, 30.0f).accepted());

        SweepEngine.Result duplicate = engine.release(ALICE, 5L, 90.0f);
        assertFalse(duplicate.accepted());
        assertEquals(SweepEngine.Outcome.DUPLICATE, duplicate.outcome());
        assertEquals(1, engine.pendingCount());

        SweepCast cast = engine.tick(8L).get(0);
        assertEquals(30.0f, cast.yawDegrees(), "the contact keeps the release yaw, not a later aim");
    }

    @Test
    void shortTapCancelsWithoutStartingCooldown() {
        SweepEngine engine = new SweepEngine(SPEC);
        engine.press(ALICE, 10L);
        SweepEngine.Result tap = engine.release(ALICE, 13L, 0.0f);

        assertFalse(tap.accepted());
        assertEquals(SweepEngine.Outcome.EARLY_TAP, tap.outcome());
        assertEquals(0L, tap.remainingTicks());
        assertEquals(0, engine.pendingCount());
        assertEquals(0, engine.trackedCooldowns());

        engine.press(ALICE, 13L);
        SweepEngine.Result valid = engine.release(ALICE, 17L, 0.0f);
        assertTrue(valid.accepted(), "an early tap is not punished for this sample");
        assertEquals(SweepEngine.Outcome.SCHEDULED, valid.outcome());
    }

    @Test
    void heldChargeCapsAtTwentyTicksButWaitsForRelease() {
        SweepEngine engine = new SweepEngine(SPEC);
        engine.press(ALICE, 0L);
        assertTrue(engine.tick(19L).isEmpty(), "a held charge never auto-releases");
        assertTrue(engine.tick(20L).isEmpty());
        assertEquals(0, engine.pendingCount());

        SweepEngine.Result release = engine.release(ALICE, 40L, 0.0f);
        assertTrue(release.accepted());
        SweepCast cast = engine.tick(44L).get(0);
        assertEquals(20, cast.heldTicks());
        assertEquals(9.0, cast.damage(), 1e-9);
        assertEquals(44L, cast.contactTick());
    }

    @Test
    void damageScalesLinearlyByHeldTicksBetweenMinAndCap() {
        assertEquals(6.0, damageForHeld(4), 1e-9);
        assertEquals(6.75, damageForHeld(8), 1e-9);
        assertEquals(7.5, damageForHeld(12), 1e-9);
        assertEquals(8.25, damageForHeld(16), 1e-9);
        assertEquals(9.0, damageForHeld(20), 1e-9);
        assertEquals(9.0, damageForHeld(30), 1e-9);
    }

    @Test
    void cooldownStartsAtValidReleaseAndBlocksPressAndRelease() {
        SweepEngine engine = new SweepEngine(SPEC);
        engine.press(ALICE, 0L);
        assertTrue(engine.release(ALICE, 4L, 0.0f).accepted());
        engine.tick(8L);

        SweepEngine.Result pressDuring = engine.press(ALICE, 10L);
        assertFalse(pressDuring.accepted());
        assertEquals(SweepEngine.Outcome.COOLDOWN, pressDuring.outcome());
        assertEquals(34L, pressDuring.remainingTicks());

        engine.press(ALICE, 30L);
        SweepEngine.Result releaseDuring = engine.release(ALICE, 34L, 0.0f);
        assertFalse(releaseDuring.accepted());
        assertEquals(SweepEngine.Outcome.COOLDOWN, releaseDuring.outcome());
        assertEquals(10L, releaseDuring.remainingTicks());
        assertEquals(0, engine.pendingCount());

        engine.press(ALICE, 44L);
        assertTrue(engine.release(ALICE, 48L, 0.0f).accepted(), "cooldown is ready at release + 40");
    }

    @Test
    void cancelClearsChargeAndPendingButKeepsCommittedCooldown() {
        SweepEngine engine = new SweepEngine(SPEC);
        engine.press(ALICE, 0L);
        SweepEngine.Result chargeCancel = engine.cancel(ALICE);
        assertTrue(chargeCancel.accepted());
        assertEquals(SweepEngine.Outcome.CANCELLED, chargeCancel.outcome());
        assertEquals(0, engine.chargingCount());

        engine.press(ALICE, 10L);
        assertTrue(engine.release(ALICE, 14L, 0.0f).accepted());
        assertTrue(engine.cancel(ALICE).accepted(), "cancel clears a scheduled contact");
        assertEquals(0, engine.pendingCount());
        assertTrue(engine.tick(18L).isEmpty(), "a cancelled cast cannot hit");
        assertFalse(engine.press(ALICE, 18L).accepted(), "cancel must not refund the release cooldown");
    }

    @Test
    void actorsKeepIndependentChargesSchedulesAndCooldowns() {
        SweepEngine engine = new SweepEngine(SPEC);
        engine.press(ALICE, 0L);
        engine.press(BOB, 0L);
        assertTrue(engine.release(ALICE, 4L, 0.0f).accepted());
        assertTrue(engine.release(BOB, 6L, 90.0f).accepted());

        List<SweepCast> alice = engine.tick(8L);
        assertEquals(1, alice.size());
        assertEquals(ALICE, alice.get(0).caster());
        List<SweepCast> bob = engine.tick(10L);
        assertEquals(1, bob.size());
        assertEquals(BOB, bob.get(0).caster());

        assertFalse(engine.press(ALICE, 20L).accepted());
        assertFalse(engine.press(BOB, 20L).accepted());
        engine.press(ALICE, 44L);
        assertTrue(engine.release(ALICE, 48L, 0.0f).accepted());
        assertTrue(engine.press(BOB, 48L).accepted(), "Bob's cooldown is unaffected by Alice");
    }

    @Test
    void cleanupDropsTransientStateSoOldInputsCannotHit() {
        SweepEngine engine = new SweepEngine(SPEC);
        engine.press(ALICE, 0L);
        assertTrue(engine.release(ALICE, 4L, 0.0f).accepted());
        engine.press(BOB, 0L);

        engine.clearTransient();

        assertEquals(0, engine.pendingCount());
        assertEquals(0, engine.chargingCount());
        assertTrue(engine.tick(8L).isEmpty(), "a cleared pending cast cannot resolve");
        SweepEngine.Result staleRelease = engine.release(BOB, 8L, 0.0f);
        assertFalse(staleRelease.accepted());
        assertEquals(SweepEngine.Outcome.NO_CHARGE, staleRelease.outcome());
    }

    @Test
    void repeatedPressWhileChargingDoesNotRestartTheCharge() {
        SweepEngine engine = new SweepEngine(SPEC);
        assertTrue(engine.press(ALICE, 0L).accepted());
        SweepEngine.Result repeat = engine.press(ALICE, 10L);
        assertFalse(repeat.accepted());
        assertEquals(SweepEngine.Outcome.DUPLICATE, repeat.outcome());

        SweepCast cast = engine.tick(engine.release(ALICE, 14L, 0.0f).accepted() ? 18L : 0L).get(0);
        assertEquals(14, cast.heldTicks(), "a repeated press must not reset the held tick count");
    }

    private static double damageForHeld(int held) {
        SweepEngine engine = new SweepEngine(SPEC);
        engine.press(ALICE, 0L);
        assertTrue(engine.release(ALICE, held, 0.0f).accepted());
        return engine.tick(held + 4L).get(0).damage();
    }
}
