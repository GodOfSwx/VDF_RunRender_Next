package dev.vdfrunrender.gameplay;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class GameplayEngineTest {
    private static final StrikeSpec SPEC = new StrikeSpec(12.0, 6.0, 40);
    private static final UUID ALICE = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID BOB = UUID.fromString("00000000-0000-0000-0000-000000000002");

    @Test
    void consumesCooldownBeforeCallbackSoReentryIsBlocked() {
        GameplayEngine engine = new GameplayEngine(SPEC);
        GameplayEngine.Result[] reentry = new GameplayEngine.Result[1];
        int[] callbacks = {0};

        GameplayEngine.Result outer = engine.cast(ALICE, 100L, () -> {
            callbacks[0]++;
            reentry[0] = engine.cast(ALICE, 100L, () -> {
                callbacks[0]++;
                return GameplayEngine.Outcome.MISS;
            });
            return GameplayEngine.Outcome.MISS;
        });

        assertTrue(outer.accepted());
        assertEquals(GameplayEngine.Outcome.MISS, outer.outcome());
        assertEquals(1, callbacks[0], "the nested cast must not reach the callback");
        assertFalse(reentry[0].accepted());
        assertEquals(GameplayEngine.Outcome.COOLDOWN, reentry[0].outcome());
        assertEquals(40L, reentry[0].remainingCooldownTicks());
    }

    @Test
    void exactCooldownBoundaryAcceptsAtReadyTick() {
        GameplayEngine engine = new GameplayEngine(SPEC);
        int[] callbacks = {0};
        assertTrue(engine.cast(ALICE, 100L, () -> {
            callbacks[0]++;
            return GameplayEngine.Outcome.DAMAGE_APPLIED;
        }).accepted());

        GameplayEngine.Result justBefore = engine.cast(ALICE, 139L, () -> {
            fail("a cooling-down cast must not invoke the callback");
            return GameplayEngine.Outcome.MISS;
        });
        assertFalse(justBefore.accepted());
        assertEquals(GameplayEngine.Outcome.COOLDOWN, justBefore.outcome());
        assertEquals(1L, justBefore.remainingCooldownTicks());
        assertEquals(1, callbacks[0]);

        GameplayEngine.Result boundary = engine.cast(ALICE, 140L, () -> {
            callbacks[0]++;
            return GameplayEngine.Outcome.DAMAGE_APPLIED;
        });
        assertTrue(boundary.accepted());
        assertEquals(GameplayEngine.Outcome.DAMAGE_APPLIED, boundary.outcome());
        assertEquals(0L, boundary.remainingCooldownTicks());
        assertEquals(2, callbacks[0]);
    }

    @Test
    void rejectedDamageStillConsumesCooldown() {
        GameplayEngine engine = new GameplayEngine(SPEC);
        int[] callbacks = {0};
        GameplayEngine.Result first = engine.cast(ALICE, 20L, () -> {
            callbacks[0]++;
            return GameplayEngine.Outcome.DAMAGE_REJECTED;
        });

        assertTrue(first.accepted());
        assertEquals(GameplayEngine.Outcome.DAMAGE_REJECTED, first.outcome());
        assertFalse(engine.cast(ALICE, 20L, () -> {
            callbacks[0]++;
            return GameplayEngine.Outcome.DAMAGE_APPLIED;
        }).accepted());
        assertEquals(1, callbacks[0]);
        assertTrue(engine.cast(ALICE, 60L, () -> {
            callbacks[0]++;
            return GameplayEngine.Outcome.DAMAGE_APPLIED;
        }).accepted());
        assertEquals(2, callbacks[0]);
    }

    @Test
    void eachPlayerHasAnIndependentCooldown() {
        GameplayEngine engine = new GameplayEngine(SPEC);

        assertTrue(engine.cast(ALICE, 10L, () -> GameplayEngine.Outcome.MISS).accepted());
        assertTrue(engine.cast(BOB, 10L, () -> GameplayEngine.Outcome.MISS).accepted());

        GameplayEngine.Result aliceCooling = engine.cast(ALICE, 11L, () -> GameplayEngine.Outcome.MISS);
        assertFalse(aliceCooling.accepted());
        assertEquals(39L, aliceCooling.remainingCooldownTicks());

        assertTrue(engine.cast(BOB, 50L, () -> GameplayEngine.Outcome.MISS).accepted());
        assertTrue(engine.cast(ALICE, 50L, () -> GameplayEngine.Outcome.MISS).accepted());
    }

    @Test
    void missConsumesCooldown() {
        GameplayEngine engine = new GameplayEngine(SPEC);
        assertTrue(engine.cast(ALICE, 5L, () -> GameplayEngine.Outcome.MISS).accepted());
        assertEquals(40L, engine.cast(ALICE, 5L, () -> GameplayEngine.Outcome.MISS).remainingCooldownTicks());
        assertTrue(engine.cast(ALICE, 45L, () -> GameplayEngine.Outcome.MISS).accepted());
    }

    @Test
    void expiredEntriesArePrunedOnCast() {
        GameplayEngine engine = new GameplayEngine(SPEC);
        assertTrue(engine.cast(ALICE, 0L, () -> GameplayEngine.Outcome.MISS).accepted());
        assertTrue(engine.cast(BOB, 0L, () -> GameplayEngine.Outcome.MISS).accepted());
        assertEquals(2, engine.trackedCooldowns());

        assertTrue(engine.cast(ALICE, 40L, () -> GameplayEngine.Outcome.MISS).accepted());
        assertEquals(1, engine.trackedCooldowns(), "BOB's expired entry is removed while ALICE is reinserted");

        assertTrue(engine.cast(BOB, 40L, () -> GameplayEngine.Outcome.MISS).accepted());
        assertEquals(2, engine.trackedCooldowns());
    }

    @Test
    void separateEnginesDoNotShareCooldowns() {
        GameplayEngine one = new GameplayEngine(SPEC);
        GameplayEngine two = new GameplayEngine(SPEC);

        assertTrue(one.cast(ALICE, 0L, () -> GameplayEngine.Outcome.MISS).accepted());
        assertTrue(two.cast(ALICE, 0L, () -> GameplayEngine.Outcome.MISS).accepted());
        assertFalse(one.cast(ALICE, 1L, () -> GameplayEngine.Outcome.MISS).accepted());
        assertFalse(two.cast(ALICE, 1L, () -> GameplayEngine.Outcome.MISS).accepted());
        assertTrue(one.cast(BOB, 1L, () -> GameplayEngine.Outcome.MISS).accepted());
    }

    @Test
    void specRejectsInvalidValues() {
        assertThrows(IllegalArgumentException.class, () -> new StrikeSpec(0.0, 6.0, 40));
        assertThrows(IllegalArgumentException.class, () -> new StrikeSpec(12.0, -1.0, 40));
        assertThrows(IllegalArgumentException.class, () -> new StrikeSpec(12.0, 6.0, -1));
    }
}
