package dev.vdfrunrender.gameplay;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Charge, release, pulse schedule, duplicate suppression, cooldown and cancellation for the H
 * sustained laser. The engine is Minecraft-free and call-driven, so every tick is explicit.
 */
class LaserEngineTest {
    private static final LaserSpec SPEC = LaserSpec.PROTOTYPE;
    private static final UUID ALICE = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID BOB = UUID.fromString("00000000-0000-0000-0000-000000000002");

    @Test
    void releasePulsesAtReleaseAndEveryTwelveTicksUntilTheExclusiveEnd() {
        LaserEngine engine = new LaserEngine(SPEC);
        assertTrue(engine.press(ALICE, 100L).accepted());
        LaserEngine.Result release = engine.release(ALICE, 104L, 1, 64, 2, 0, 0, 1);
        assertTrue(release.accepted());
        assertEquals(LaserEngine.Outcome.FIRED, release.outcome());
        assertEquals(140L, release.cast().endTickExclusive(), "a 36 tick beam ends at release + 36");

        List<LaserPulse> atRelease = engine.tick(104L);
        assertEquals(1, atRelease.size(), "the beam pulses on its release tick");
        assertEquals(104L, atRelease.get(0).pulseTick());

        assertTrue(engine.tick(105L).isEmpty());
        assertTrue(engine.tick(115L).isEmpty(), "the interval is 12 ticks from the actual pulse");
        assertEquals(116L, engine.tick(116L).get(0).pulseTick());
        assertTrue(engine.tick(117L).isEmpty());
        assertEquals(128L, engine.tick(128L).get(0).pulseTick());

        assertTrue(engine.tick(139L).isEmpty(), "the next pulse would be at the exclusive end");
        assertTrue(engine.tick(140L).isEmpty(), "the exclusive end never pulses");
        assertEquals(0, engine.activeCount(), "the beam is retained until its end, then retired");
        assertNull(engine.activeCast(ALICE));
    }

    @Test
    void aRepeatedTickReleaseOrPulseCannotDoublePulse() {
        LaserEngine engine = new LaserEngine(SPEC);
        engine.press(ALICE, 0L);
        assertTrue(engine.release(ALICE, 4L, 0, 64, 0, 0, 0, 1).accepted());
        assertEquals(1, engine.tick(4L).size());
        assertTrue(engine.tick(4L).isEmpty(), "a repeated tick at the same pulse tick emits nothing");
        assertTrue(engine.tick(3L).isEmpty(), "a stale tick below the last pulse emits nothing");

        LaserEngine.Result duplicate = engine.release(ALICE, 5L, 0, 64, 0, 0, 0, 1);
        assertFalse(duplicate.accepted());
        assertEquals(LaserEngine.Outcome.DUPLICATE, duplicate.outcome());
        assertEquals(1, engine.activeCount());
    }

    @Test
    void skippedTicksNeverCatchUpAndTheNextPulseWaitsAFullInterval() {
        LaserEngine engine = new LaserEngine(SPEC);
        engine.press(ALICE, 0L);
        engine.release(ALICE, 4L, 0, 64, 0, 0, 0, 1);
        assertTrue(engine.tick(4L).size() == 1);

        List<LaserPulse> late = engine.tick(30L);
        assertEquals(1, late.size(), "many missed ticks collapse into one pulse");
        assertEquals(30L, late.get(0).pulseTick());
        assertTrue(engine.tick(31L).isEmpty());
    }

    @Test
    void skippedFinalTicksNeverEmitACatchUpPulseAtTheExclusiveEnd() {
        LaserEngine engine = new LaserEngine(SPEC);
        engine.press(ALICE, 0L);
        engine.release(ALICE, 4L, 0, 64, 0, 0, 0, 1);
        assertEquals(1, engine.tick(4L).size());
        assertEquals(1, engine.tick(30L).size(), "the missed pulse emits once at the actual tick");
        assertTrue(engine.tick(40L).isEmpty(), "the exclusive end never pulses, even after a full interval");
        assertEquals(0, engine.activeCount());
    }

    @Test
    void earlyTapDoesNotStartACooldownOrABeam() {
        LaserEngine engine = new LaserEngine(SPEC);
        engine.press(ALICE, 10L);
        LaserEngine.Result tap = engine.release(ALICE, 13L, 0, 64, 0, 0, 0, 1);

        assertFalse(tap.accepted());
        assertEquals(LaserEngine.Outcome.EARLY_TAP, tap.outcome());
        assertEquals(0, engine.trackedCooldowns());
        assertEquals(0, engine.activeCount());

        engine.press(ALICE, 13L);
        assertTrue(engine.release(ALICE, 17L, 0, 64, 0, 0, 0, 1).accepted());
    }

    @Test
    void heldChargeCapsAtTwentyTicksAndDamageScalesLinearly() {
        LaserEngine engine = new LaserEngine(SPEC);
        engine.press(ALICE, 0L);
        assertTrue(engine.tick(19L).isEmpty(), "holding never auto-fires");
        LaserEngine.Result release = engine.release(ALICE, 40L, 0, 64, 0, 0, 0, 1);
        assertTrue(release.accepted());
        assertEquals(20, release.cast().heldTicks());
        assertEquals(5.0, release.cast().damage(), 1e-9);

        LaserEngine fresh = new LaserEngine(SPEC);
        fresh.press(BOB, 0L);
        assertEquals(3.0, fresh.release(BOB, 4L, 0, 64, 0, 0, 0, 1).cast().damage(), 1e-9);
        assertEquals(4.0, damageForHeld(12), 1e-9);
    }

    @Test
    void releaseLocksTheFullPoseIncludingPitch() {
        LaserEngine engine = new LaserEngine(SPEC);
        engine.press(ALICE, 0L);
        LaserCast cast = engine.release(ALICE, 4L, 1.5, 65.2, -3.5, 0.0, 4.0, 3.0).cast();

        assertNotNull(cast);
        assertEquals(1.5, cast.originX(), 1e-12);
        assertEquals(65.2, cast.originY(), 1e-12);
        assertEquals(-3.5, cast.originZ(), 1e-12);
        assertEquals(0.0, cast.directionX(), 1e-12);
        assertEquals(0.8, cast.directionY(), 1e-12, "pitch is retained, not flattened");
        assertEquals(0.6, cast.directionZ(), 1e-12);
        assertEquals(cast, engine.tick(4L).get(0).cast());
        assertEquals(cast, engine.tick(16L).get(0).cast(), "later pulses reuse the release pose");
    }

    @Test
    void cooldownStartsAtAValidReleaseAndBlocksPressAndRelease() {
        LaserEngine engine = new LaserEngine(SPEC);
        engine.press(ALICE, 0L);
        engine.release(ALICE, 4L, 0, 64, 0, 0, 0, 1);

        LaserEngine.Result pressDuring = engine.press(ALICE, 10L);
        assertFalse(pressDuring.accepted());
        assertEquals(LaserEngine.Outcome.COOLDOWN, pressDuring.outcome());
        assertEquals(34L, pressDuring.remainingTicks());

        LaserEngine.Result releaseDuring = engine.release(ALICE, 30L, 0, 64, 0, 0, 0, 1);
        assertFalse(releaseDuring.accepted());
        assertEquals(LaserEngine.Outcome.DUPLICATE, releaseDuring.outcome(),
                "a release while the beam is still live cannot start a second beam");

        engine.tick(40L); // the beam retires at its exclusive end; the cooldown is still running
        assertEquals(0, engine.activeCount());
        LaserEngine.Result postBeam = engine.release(ALICE, 41L, 0, 64, 0, 0, 0, 1);
        assertFalse(postBeam.accepted());
        assertEquals(LaserEngine.Outcome.COOLDOWN, postBeam.outcome());
        assertEquals(3L, postBeam.remainingTicks());

        engine.press(ALICE, 44L);
        assertTrue(engine.release(ALICE, 48L, 0, 64, 0, 0, 0, 1).accepted(), "cooldown is ready at release + 40");
    }

    @Test
    void cancelStopsAHeldChargeOrALiveBeamButKeepsCommittedCooldown() {
        LaserEngine engine = new LaserEngine(SPEC);
        engine.press(ALICE, 0L);
        assertEquals(LaserEngine.Outcome.CANCELLED, engine.cancel(ALICE).outcome());
        assertEquals(0, engine.chargingCount());

        engine.press(ALICE, 10L);
        engine.release(ALICE, 14L, 0, 64, 0, 0, 0, 1);
        assertEquals(1, engine.activeCount());
        assertTrue(engine.cancel(ALICE).accepted(), "cancel drops a live beam");
        assertEquals(0, engine.activeCount());
        assertTrue(engine.tick(14L).isEmpty(), "a cancelled beam cannot damage");
        assertFalse(engine.press(ALICE, 18L).accepted(), "cancel must not refund the release cooldown");
    }

    @Test
    void clearTransientDropsEverythingWithoutRefundingCooldowns() {
        LaserEngine engine = new LaserEngine(SPEC);
        engine.press(ALICE, 0L);
        engine.release(ALICE, 4L, 0, 64, 0, 0, 0, 1);
        engine.press(BOB, 0L);

        engine.clearTransient();

        assertEquals(0, engine.activeCount());
        assertEquals(0, engine.chargingCount());
        assertTrue(engine.tick(4L).isEmpty());
        assertFalse(engine.press(ALICE, 10L).accepted(), "the release cooldown survives cleanup");
        assertEquals(LaserEngine.Outcome.NO_CHARGE, engine.release(BOB, 10L, 0, 64, 0, 0, 0, 1).outcome());
    }

    @Test
    void actorsKeepIndependentBeamsAndCooldowns() {
        LaserEngine engine = new LaserEngine(SPEC);
        engine.press(ALICE, 0L);
        engine.press(BOB, 0L);
        assertTrue(engine.release(ALICE, 4L, 0, 64, 0, 0, 0, 1).accepted());
        assertTrue(engine.release(BOB, 6L, 0, 64, 0, 0, 0, 1).accepted());

        List<LaserPulse> both = engine.tick(16L);
        assertEquals(2, both.size());
        assertEquals(ALICE, both.get(0).cast().caster(), "pulses are ordered by release tick");
        assertEquals(BOB, both.get(1).cast().caster());
        assertEquals(2, engine.activeCount());
    }

    @Test
    void releaseRejectsANonFiniteOrZeroDirectionWithoutFiring() {
        LaserEngine engine = new LaserEngine(SPEC);
        engine.press(ALICE, 0L);
        assertFalse(engine.release(ALICE, 4L, 0, 64, 0, 0, 0, 0).accepted());
        assertEquals(0, engine.activeCount());
        assertNull(engine.activeCast(ALICE));
    }

    private static double damageForHeld(int held) {
        LaserEngine engine = new LaserEngine(SPEC);
        engine.press(ALICE, 0L);
        return engine.release(ALICE, held, 0, 64, 0, 0, 0, 1).cast().damage();
    }
}
