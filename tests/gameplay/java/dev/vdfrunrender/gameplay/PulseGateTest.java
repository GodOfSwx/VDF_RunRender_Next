package dev.vdfrunrender.gameplay;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The gate is call-driven: every call supplies the authoritative tick. These tests pin the
 * interval from the actual emission, the exclusive end tick, terminal states and overflow safety.
 */
class PulseGateTest {
    @Test
    void firstPulseTickIsTheEarliestOpenTick() {
        PulseGate gate = new PulseGate(5, 10L, 100L);

        assertFalse(gate.tryPulse(0L));
        assertFalse(gate.tryPulse(9L));
        assertEquals(PulseGate.State.ACTIVE, gate.state());

        assertTrue(gate.tryPulse(10L));
        assertFalse(gate.tryPulse(10L), "a repeated call at the same tick cannot emit a second pulse");
        assertFalse(gate.tryPulse(11L));
        assertFalse(gate.tryPulse(14L));
        assertTrue(gate.tryPulse(15L));
        assertFalse(gate.tryPulse(15L));
    }

    @Test
    void repeatedCallsAtOneTickEmitAtMostOnePulse() {
        PulseGate gate = new PulseGate(10, 4L, 1_000L);

        assertFalse(gate.tryPulse(3L));
        assertTrue(gate.tryPulse(20L));
        for (int attempt = 0; attempt < 100; attempt++) {
            assertFalse(gate.tryPulse(20L));
        }
        assertTrue(gate.tryPulse(30L));
        assertFalse(gate.tryPulse(29L), "a stale tick below the last emission cannot re-trigger");
    }

    @Test
    void aLateCallEmitsOnePulseAndSpacesTheNextIntervalFromTheActualEmission() {
        PulseGate gate = new PulseGate(5, 10L, 100L);

        assertTrue(gate.tryPulse(17L), "the first pulse may fire after its earliest tick");
        assertFalse(gate.tryPulse(17L));
        assertFalse(gate.tryPulse(21L));
        assertTrue(gate.tryPulse(22L), "the next pulse waits a full interval from the late emission");
        assertFalse(gate.tryPulse(22L));
        assertFalse(gate.tryPulse(26L));
        assertTrue(gate.tryPulse(27L));
    }

    @Test
    void missedTicksDoNotProduceABurst() {
        PulseGate gate = new PulseGate(5, 10L, 100L);

        assertTrue(gate.tryPulse(10L));
        assertTrue(gate.tryPulse(63L), "many missed pulse ticks collapse into one emission");
        assertFalse(gate.tryPulse(63L));
        assertFalse(gate.tryPulse(67L), "missed ticks are not paid back in later calls");
        assertTrue(gate.tryPulse(68L));
    }

    @Test
    void oneCallPerTickYieldsExactlyOnePulsePerInterval() {
        PulseGate gate = new PulseGate(5, 10L, 100L);
        int pulses = 0;

        for (long tick = 0L; tick <= 100L; tick++) {
            if (gate.tryPulse(tick)) pulses++;
        }

        assertEquals(18, pulses, "ticks 10, 15, ..., 95 fire; 100 is the exclusive end");
        assertEquals(PulseGate.State.EXPIRED, gate.state());
    }

    @Test
    void endTickIsExclusive() {
        PulseGate gate = new PulseGate(5, 10L, 20L);

        assertTrue(gate.tryPulse(10L));
        assertTrue(gate.tryPulse(15L));
        assertEquals(PulseGate.State.EXPIRED, gate.state(), "the next pulse would be at the exclusive end");
        assertFalse(gate.tryPulse(19L));
        assertFalse(gate.tryPulse(20L));
    }

    @Test
    void aCallAtTheExclusiveEndExpiresWithoutEmitting() {
        PulseGate gate = new PulseGate(5, 10L, 20L);

        assertFalse(gate.tryPulse(20L));
        assertEquals(PulseGate.State.EXPIRED, gate.state());
        assertFalse(gate.tryPulse(10L));
        assertFalse(gate.tryPulse(15L));
        assertFalse(gate.cancel(), "expiry is terminal, so cancel cannot claim a transition");
    }

    @Test
    void aLateCallInsideTheWindowEmitsOnceThenExpires() {
        PulseGate gate = new PulseGate(5, 10L, 20L);

        assertTrue(gate.tryPulse(19L));
        assertEquals(PulseGate.State.EXPIRED, gate.state());
        assertFalse(gate.tryPulse(19L));
        assertFalse(gate.tryPulse(20L));
    }

    @Test
    void cancelIsTerminalIdempotentAndStopsAllFuturePulses() {
        PulseGate gate = new PulseGate(5, 10L, 100L);

        assertTrue(gate.cancel());
        assertEquals(PulseGate.State.CANCELLED, gate.state());
        assertFalse(gate.cancel());
        assertFalse(gate.tryPulse(10L));
        assertFalse(gate.tryPulse(15L));
        assertFalse(gate.tryPulse(100L));
    }

    @Test
    void cancelAfterAPulsePreventsTheNextOne() {
        PulseGate gate = new PulseGate(5, 10L, 100L);

        assertTrue(gate.tryPulse(10L));
        assertTrue(gate.cancel());
        assertEquals(PulseGate.State.CANCELLED, gate.state());
        assertFalse(gate.tryPulse(15L));
    }

    @Test
    void staleAndPreWindowCallsCannotRetrigger() {
        PulseGate gate = new PulseGate(5, 10L, 100L);

        assertFalse(gate.tryPulse(9L));
        assertTrue(gate.tryPulse(10L));
        assertFalse(gate.tryPulse(9L));
        assertFalse(gate.tryPulse(10L));
        assertTrue(gate.tryPulse(15L));
        assertFalse(gate.tryPulse(14L));
        assertFalse(gate.tryPulse(10L));
    }

    @Test
    void anEmptyWindowIsTerminalAndNeverPulses() {
        PulseGate gate = new PulseGate(5, 20L, 20L);

        assertEquals(PulseGate.State.EXPIRED, gate.state());
        assertFalse(gate.tryPulse(19L));
        assertFalse(gate.tryPulse(20L));
        assertFalse(gate.cancel());
    }

    @Test
    void nextTickSaturatesAtLongMaxInsteadOfWrapping() {
        PulseGate gate = new PulseGate(2, 0L, Long.MAX_VALUE);

        assertTrue(gate.tryPulse(Long.MAX_VALUE - 1L));
        assertEquals(PulseGate.State.EXPIRED, gate.state());
        assertFalse(gate.tryPulse(Long.MAX_VALUE - 1L));
        assertFalse(gate.tryPulse(Long.MAX_VALUE));
    }

    @Test
    void firstTickNearLongMaxSaturatesSafely() {
        long first = Long.MAX_VALUE - 5L;
        PulseGate gate = new PulseGate(6, first, Long.MAX_VALUE);

        assertTrue(gate.tryPulse(first));
        assertEquals(PulseGate.State.EXPIRED, gate.state());
        assertFalse(gate.tryPulse(Long.MAX_VALUE));
    }

    @Test
    void constructorRejectsNonPositiveIntervals() {
        assertThrows(IllegalArgumentException.class, () -> new PulseGate(0, 10L, 100L));
        assertThrows(IllegalArgumentException.class, () -> new PulseGate(-3, 10L, 100L));
    }

    @Test
    void aOneTickWindowStillEmitsExactlyOnePulse() {
        PulseGate gate = new PulseGate(1, 5L, 6L);

        assertTrue(gate.tryPulse(5L));
        assertEquals(PulseGate.State.EXPIRED, gate.state());
        assertFalse(gate.tryPulse(5L));
    }
}
