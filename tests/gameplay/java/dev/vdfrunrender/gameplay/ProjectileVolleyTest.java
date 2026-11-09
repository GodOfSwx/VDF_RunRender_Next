package dev.vdfrunrender.gameplay;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The active set is the gameplay seam: each flight advances once per tick, is removed before its
 * terminal callback runs, and retires exactly once. Those three facts are what let the runtime
 * start effects and damage without a second explosion for the same projectile.
 */
class ProjectileVolleyTest {
    private static final UUID OWNER = UUID.fromString("00000000-0000-0000-0000-0000000000aa");

    @Test
    void eachFlightStepsOncePerTickAndRetiresOnceAfterLeavingTheActiveSet() {
        var volley = new ProjectileVolley<String>(0, 4);
        var world = new LineWorld(1.0, 0.0);
        var flight = ProjectileFlight.launch(0, 0, 0, 1, 0, 0, new ProjectileSpec(1.0, 1.0));
        assertTrue(volley.launch(OWNER, 0, flight, world, () -> "projectile"));

        List<String> events = new ArrayList<>();
        assertEquals(1, volley.tick((event, attachment) -> {
            assertEquals(0, volley.activeCount(), "the flight left the active set before the callback");
            assertTrue(flight.isTerminal(), "the terminal event is already fixed before the callback");
            events.add(event.kind() + ":" + attachment);
        }));
        assertEquals(1, world.calls);

        assertEquals(0, volley.tick((event, attachment) -> events.add("unexpected")));
        assertEquals(1, world.calls, "no further world query once the flight retired");
        assertEquals(List.of("BLOCK:projectile"), events);
        assertEquals(0, volley.activeCount());
        assertThrows(NullPointerException.class, () -> volley.tick(null));
    }

    @Test
    void aStillFlyingProjectileIsAdvancedEveryTickAndNeverRetiredEarly() {
        var volley = new ProjectileVolley<String>(0, 1);
        var world = new LineWorld(Double.POSITIVE_INFINITY, 0.0);
        var flight = ProjectileFlight.launch(0, 0, 0, 1, 0, 0, new ProjectileSpec(1.0, 3.0));
        assertTrue(volley.launch(OWNER, 0, flight, world, () -> "p"));
        AtomicInteger retires = new AtomicInteger();

        assertEquals(0, volley.tick((event, attachment) -> retires.incrementAndGet()));
        assertEquals(0, volley.tick((event, attachment) -> retires.incrementAndGet()));
        assertEquals(1, volley.activeCount());
        assertEquals(0, retires.get());
        assertEquals(1, volley.tick((event, attachment) -> retires.incrementAndGet()));
        assertEquals(ProjectileFlight.Terminal.EXPIRED, flight.terminal());
        assertEquals(1, retires.get());
        assertEquals(3, world.calls);
    }

    @Test
    void cooldownAndActiveCapAreEnforcedAtTheVolleyBoundary() {
        var volley = new ProjectileVolley<String>(40, 1);
        var world = new LineWorld(Double.POSITIVE_INFINITY, 0.0);
        var a = ProjectileFlight.launch(0, 0, 0, 1, 0, 0, new ProjectileSpec(1.0, 100.0));
        var b = ProjectileFlight.launch(0, 0, 0, 1, 0, 0, new ProjectileSpec(1.0, 100.0));

        assertTrue(volley.launch(OWNER, 5, a, world, () -> "a"));
        assertFalse(volley.launch(OWNER, 6, b, world, () -> "b"), "cooldown rejects the same owner");
        assertFalse(volley.launch(UUID.randomUUID(), 6, b, world, () -> "b"), "the active cap rejects another owner");
        assertEquals(1, volley.activeCount());
    }

    @Test
    void aFailingAttachmentFactoryReleasesTheReservedSlotAndCooldownIsStillCommitted() {
        var volley = new ProjectileVolley<String>(0, 1);
        var world = new LineWorld(Double.POSITIVE_INFINITY, 0.0);
        var flight = ProjectileFlight.launch(0, 0, 0, 1, 0, 0, new ProjectileSpec(1.0, 100.0));

        assertThrows(IllegalStateException.class,
                () -> volley.launch(OWNER, 0, flight, world, () -> { throw new IllegalStateException("no presentation"); }));
        assertEquals(0, volley.activeCount(), "the slot must not leak when presentation setup fails");
        assertTrue(volley.launch(UUID.randomUUID(), 0, flight, world, () -> "second"),
                "a failed launch must not permanently consume the only slot");
    }

    @Test
    void severalProjectilesRetireInLaunchOrderAndEachExactlyOnce() {
        var volley = new ProjectileVolley<String>(0, 4);
        for (int index = 0; index < 3; index++) {
            var flight = ProjectileFlight.launch(0, 0, 0, 1, 0, 0, new ProjectileSpec(1.0, 1.0));
            String attachment = "p" + index;
            assertTrue(volley.launch(UUID.randomUUID(), 0, flight, new LineWorld(1.0, 0.0), () -> attachment));
        }
        List<String> retired = new ArrayList<>();
        assertEquals(3, volley.tick((event, attachment) -> retired.add(attachment)));
        assertEquals(List.of("p0", "p1", "p2"), retired);
        assertEquals(0, volley.activeCount());
    }

    @Test
    void theTimedTickOverloadPrunesExpiredCooldownsEvenWithNoActiveFlight() {
        var volley = new ProjectileVolley<String>(40, 4);
        var world = new LineWorld(1.0, 0.0);
        assertTrue(volley.launch(OWNER, 0, ProjectileFlight.launch(0, 0, 0, 1, 0, 0,
                new ProjectileSpec(1.0, 1.0)), world, () -> "p"));
        while (volley.activeCount() > 0) volley.tick(0, (event, attachment) -> { });
        assertEquals(1, volley.trackedCooldowns());
        volley.tick(40, (event, attachment) -> { });
        assertEquals(0, volley.trackedCooldowns(), "an expired cooldown is dropped on a later server tick");
    }

    /** Fake adapter: a block at a fixed distance, or none. */
    private static final class LineWorld implements ProjectileWorldQuery {
        private final double blockAt;
        private final double unloadedAt;
        int calls;

        LineWorld(double blockAt, double unloadedAt) {
            this.blockAt = blockAt;
            this.unloadedAt = unloadedAt;
        }

        @Override
        public void query(double fromX, double fromY, double fromZ, double toX, double toY, double toZ,
                          ProjectileCandidates out) {
            calls++;
            if (Double.isFinite(blockAt)) out.block(blockAt - fromX);
            if (unloadedAt > 0) out.unloaded(unloadedAt - fromX);
        }
    }
}
