package dev.vdfrunrender.gameplay;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Launch admission: one launch per owner per 40-tick window, a bounded number of active flights,
 * and slots that are only released when a flight actually retires.
 */
class ProjectileLaunchGateTest {
    private static final UUID OWNER = UUID.fromString("00000000-0000-0000-0000-000000000001");

    @Test
    void admitsOneLaunchThenRejectsEveryRepeatInsideTheCooldown() {
        var gate = new ProjectileLaunchGate(40, 4);

        assertTrue(gate.begin(OWNER, 100));
        assertEquals(1, gate.active());
        for (long tick = 100; tick < 140; tick++) {
            assertFalse(gate.begin(OWNER, tick), "a repeat at tick " + tick + " must not launch");
        }
        assertEquals(1, gate.active(), "rejected repeats never reserve a slot");
        assertTrue(gate.begin(OWNER, 140), "the 40-tick cooldown ends at its ready tick");
        assertEquals(2, gate.active());
    }

    @Test
    void cooldownsArePerOwnerAndIndependentOfStrikeOrSweepState() {
        var gate = new ProjectileLaunchGate(40, 4);
        UUID other = UUID.fromString("00000000-0000-0000-0000-000000000002");

        assertTrue(gate.begin(OWNER, 10));
        assertTrue(gate.begin(other, 10), "another owner has its own cooldown");
        assertFalse(gate.begin(OWNER, 11));
        assertEquals(2, gate.trackedCooldowns());
    }

    @Test
    void expiredCooldownsArePrunedSoPerServerStateCannotGrowForever() {
        var gate = new ProjectileLaunchGate(40, 8);
        for (int index = 0; index < 1_000; index++) {
            gate.begin(UUID.fromString(String.format("00000000-0000-0000-0000-%012d", index)), index);
        }
        assertTrue(gate.trackedCooldowns() <= 8, "only unexpired cooldowns remain: " + gate.trackedCooldowns());
        assertTrue(gate.active() <= 8);
        gate.pruneExpired(10_000);
        assertEquals(0, gate.trackedCooldowns(), "a later tick prunes every expired entry");
    }

    @Test
    void theActiveCapRejectsNewLaunchesWithoutConsumingAOwnersCooldown() {
        var gate = new ProjectileLaunchGate(0, 2);
        UUID third = UUID.fromString("00000000-0000-0000-0000-000000000003");

        assertTrue(gate.begin(OWNER, 0));
        assertTrue(gate.begin(UUID.randomUUID(), 0));
        assertFalse(gate.begin(third, 0), "the cap is enforced even with no cooldown");
        assertEquals(0, gate.trackedCooldowns(), "a rejected launch does not arm a cooldown");

        gate.finish();
        assertTrue(gate.begin(third, 0), "a retired flight frees its slot");
    }

    @Test
    void finishNeverDrivesTheActiveCountNegative() {
        var gate = new ProjectileLaunchGate(0, 1);
        gate.finish();
        gate.finish();
        assertEquals(0, gate.active());
    }

    @Test
    void invalidConfigurationIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> new ProjectileLaunchGate(-1, 1));
        assertThrows(IllegalArgumentException.class, () -> new ProjectileLaunchGate(40, 0));
    }
}
