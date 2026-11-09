package dev.vdfrunrender.client;

import dev.vdfrunrender.network.ChargedOrbPayloads;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * HUD mirror contract: only a server-accepted STARTED matching the live pending press shows the bar,
 * progress clamps to 100% at the server-sent cap, and a STOPPED retires the matching press. Stale
 * status from an older press or a previous world must never resurrect the bar.
 */
class ChargedOrbHudStateTest {
    @AfterEach
    void reset() {
        ChargedOrbHudState.resetWorld();
    }

    @Test
    void onlyAnAcceptedStartShowsTheBar() {
        assertFalse(ChargedOrbHudState.visible(), "nothing is shown before the server accepts a charge");
        ChargedOrbHudState.expectStart(4);
        assertTrue(ChargedOrbHudState.apply(ChargedOrbPayloads.Status.started(4, 6, 30)));
        assertTrue(ChargedOrbHudState.visible());
        assertEquals(4, ChargedOrbHudState.correlationId());
        assertEquals(6, ChargedOrbHudState.minChargeTicks());
        assertEquals(30, ChargedOrbHudState.maxChargeTicks());
    }

    @Test
    void aStatusForAPressThisClientDidNotJustSendIsIgnored() {
        ChargedOrbHudState.expectStart(4);
        assertFalse(ChargedOrbHudState.apply(ChargedOrbPayloads.Status.started(3, 6, 30)),
                "a delayed STARTED for an older press must not show the bar");
        assertFalse(ChargedOrbHudState.visible());
    }

    @Test
    void anOlderStartWhileANewerPressIsPendingIsIgnored() {
        ChargedOrbHudState.expectStart(3);
        ChargedOrbHudState.expectStart(4);
        assertFalse(ChargedOrbHudState.apply(ChargedOrbPayloads.Status.started(3, 6, 30)),
                "the older press is no longer pending");
        assertFalse(ChargedOrbHudState.visible());
        assertTrue(ChargedOrbHudState.apply(ChargedOrbPayloads.Status.started(4, 6, 30)));
        assertEquals(4, ChargedOrbHudState.correlationId());
    }

    @Test
    void theMatchingStopHidesPromptlyAndANonMatchingStopIsIgnored() {
        ChargedOrbHudState.expectStart(5);
        ChargedOrbHudState.apply(ChargedOrbPayloads.Status.started(5, 6, 30));
        assertFalse(ChargedOrbHudState.apply(ChargedOrbPayloads.Status.stopped(4)),
                "a stop for an older press must not hide or change the live charge");
        assertTrue(ChargedOrbHudState.visible());
        assertTrue(ChargedOrbHudState.apply(ChargedOrbPayloads.Status.stopped(5)));
        assertFalse(ChargedOrbHudState.visible());
        assertFalse(ChargedOrbHudState.apply(ChargedOrbPayloads.Status.started(5, 6, 30)),
                "an actual STARTED for the retired press must not restore the bar");
        assertFalse(ChargedOrbHudState.visible());
    }

    @Test
    void aStopForAPendingPressRetiresItSoALateStartedCannotShowTheBar() {
        ChargedOrbHudState.expectStart(6);
        assertFalse(ChargedOrbHudState.apply(ChargedOrbPayloads.Status.stopped(6)),
                "a rejection for an unseen pending press changes nothing visible");
        assertFalse(ChargedOrbHudState.visible());
        assertFalse(ChargedOrbHudState.apply(ChargedOrbPayloads.Status.started(6, 6, 30)),
                "the rejected press is retired");
        assertFalse(ChargedOrbHudState.visible());
    }

    @Test
    void aStartedAfterLocalReleaseIsRejected() {
        ChargedOrbHudState.expectStart(7);
        assertTrue(ChargedOrbHudState.apply(ChargedOrbPayloads.Status.started(7, 6, 30)));
        // The client releases: it hides immediately and invalidates the press before any status.
        ChargedOrbHudState.hide();
        assertFalse(ChargedOrbHudState.apply(ChargedOrbPayloads.Status.started(7, 6, 30)),
                "a STARTED delayed past the release must not re-show the bar");
        assertFalse(ChargedOrbHudState.visible());
    }

    @Test
    void aStartedAfterAnInterruptionIsRejected() {
        ChargedOrbHudState.expectStart(8);
        assertTrue(ChargedOrbHudState.apply(ChargedOrbPayloads.Status.started(8, 6, 30)));
        // Interruption status for the live id hides and retires it.
        assertTrue(ChargedOrbHudState.apply(ChargedOrbPayloads.Status.stopped(8)));
        assertFalse(ChargedOrbHudState.apply(ChargedOrbPayloads.Status.started(8, 6, 30)),
                "an interrupted charge cannot be revived by a late STARTED");
        assertFalse(ChargedOrbHudState.visible());
    }

    @Test
    void anOldPressAndAnOldWorldCannotResurrectTheBar() {
        ChargedOrbHudState.expectStart(8);
        ChargedOrbHudState.apply(ChargedOrbPayloads.Status.started(8, 6, 30));
        ChargedOrbHudState.resetWorld();
        assertFalse(ChargedOrbHudState.visible());
        assertEquals(ChargedOrbPayloads.Status.CLEAR_ALL, ChargedOrbHudState.correlationId(),
                "the world reset drops the id so old status cannot match a new press");

        // A delayed STARTED for the previous world's press is rejected after the reset.
        assertFalse(ChargedOrbHudState.apply(ChargedOrbPayloads.Status.started(8, 6, 30)),
                "an old world's STARTED must not resurrect the bar");
        assertFalse(ChargedOrbHudState.apply(ChargedOrbPayloads.Status.stopped(8)));
        assertFalse(ChargedOrbHudState.visible());

        // A fresh press accepts only its own id; the stale stop for the old id is ignored.
        ChargedOrbHudState.expectStart(9);
        assertTrue(ChargedOrbHudState.apply(ChargedOrbPayloads.Status.started(9, 6, 30)));
        assertFalse(ChargedOrbHudState.apply(ChargedOrbPayloads.Status.stopped(8)));
        assertTrue(ChargedOrbHudState.visible());
    }

    @Test
    void clearAllHidesWhateverIsVisibleAndRetiresThePendingPress() {
        ChargedOrbHudState.expectStart(10);
        ChargedOrbHudState.apply(ChargedOrbPayloads.Status.started(10, 6, 30));
        assertTrue(ChargedOrbHudState.apply(ChargedOrbPayloads.Status.clearAll()));
        assertFalse(ChargedOrbHudState.visible());
        assertFalse(ChargedOrbHudState.apply(ChargedOrbPayloads.Status.started(10, 6, 30)),
                "a STARTED delayed past the world-loss clear must not restore the bar");
        assertFalse(ChargedOrbHudState.visible());
    }

    @Test
    void aDuplicateStartDoesNotResetProgress() {
        ChargedOrbHudState.expectStart(11);
        assertTrue(ChargedOrbHudState.apply(ChargedOrbPayloads.Status.started(11, 6, 30)));
        long started = ChargedOrbHudState.startedAtMillis();

        assertFalse(ChargedOrbHudState.apply(ChargedOrbPayloads.Status.started(11, 6, 30)),
                "a duplicate STARTED is not a new bar");
        assertEquals(started, ChargedOrbHudState.startedAtMillis(),
                "a duplicate STARTED must not restart local progress");
        assertEquals(0.5F, ChargedOrbHudState.progress(started + 750L), 0.02F);
    }

    @Test
    void progressStartsAtZeroClampsToOneAndShowsTheMinimumMarker() {
        ChargedOrbHudState.expectStart(12);
        ChargedOrbHudState.apply(ChargedOrbPayloads.Status.started(12, 6, 30));
        long started = ChargedOrbHudState.startedAtMillis();
        assertEquals(0.0F, ChargedOrbHudState.progress(started), 0.0F);
        assertEquals(0.0F, ChargedOrbHudState.progress(started - 1_000L), 0.0F,
                "a backwards display clock never goes negative");
        assertEquals(0.5F, ChargedOrbHudState.progress(started + 750L), 0.02F,
                "15 of 30 ticks is half a bar");
        assertEquals(0.9667F, ChargedOrbHudState.progress(started + 1_450L), 0.02F,
                "the tick just below the cap is not yet full");
        assertEquals(1.0F, ChargedOrbHudState.progress(started + 1_500L), 0.0F,
                "exactly 30 ticks at 50 ms each is the server cap");
        assertEquals(1.0F, ChargedOrbHudState.progress(started + 60_000L), 0.0F,
                "over-held stays a full bar");
        assertEquals(1.0F, ChargedOrbHudState.progress(Long.MAX_VALUE), 0.0F,
                "an extreme display clock saturates instead of overflowing");
        assertFalse(ChargedOrbHudState.ready(started + 250L));
        assertTrue(ChargedOrbHudState.ready(started + 300L), "6 ticks at 50 ms each is the minimum");
    }

    @Test
    void anInvalidChargeWindowIsRejectedAndHideClearsTheBar() {
        ChargedOrbHudState.expectStart(1);
        assertFalse(ChargedOrbHudState.apply(ChargedOrbPayloads.Status.started(1, 40, 30)));
        assertFalse(ChargedOrbHudState.visible());
        assertFalse(ChargedOrbHudState.apply(ChargedOrbPayloads.Status.started(1, 0, 0)));
        assertFalse(ChargedOrbHudState.apply(ChargedOrbPayloads.Status.started(0, 6, 30)),
                "a non-positive STARTED id is never a valid press");
        assertFalse(ChargedOrbHudState.apply(
                        ChargedOrbPayloads.Status.started(ChargedOrbPayloads.Status.CLEAR_ALL, 6, 30)),
                "the CLEAR_ALL sentinel is server status only, never a STARTED press");

        ChargedOrbHudState.expectStart(13);
        ChargedOrbHudState.apply(ChargedOrbPayloads.Status.started(13, 6, 30));
        ChargedOrbHudState.hide();
        assertFalse(ChargedOrbHudState.visible(), "menu, focus loss or F1 hides without needing a packet");
        assertFalse(ChargedOrbHudState.apply(ChargedOrbPayloads.Status.started(13, 6, 30)),
                "a STARTED delayed past a local hide must not re-show the bar");
    }
}
