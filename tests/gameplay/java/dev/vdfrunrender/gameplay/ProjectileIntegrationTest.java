package dev.vdfrunrender.gameplay;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * End-to-end gameplay seam with the real prototype numbers: a 0.8 blocks/tick, 24-block flight is
 * admitted by the 40-tick gate, advanced once per tick, and dispatched through
 * {@link ProjectileRetirement}. This is the contract the server runtime binds to: exactly one
 * explosion per contact, none on expiry, and a separate cooldown that a second press cannot bypass.
 */
class ProjectileIntegrationTest {
    private static final UUID OWNER = UUID.fromString("00000000-0000-0000-0000-0000000000cc");
    private static final ProjectileTuning TUNING = ProjectileTuning.PROTOTYPE;

    @Test
    void aContactFlightStopsThenDetonatesOnceAndNeverAgain() {
        var volley = new ProjectileVolley<String>(TUNING.cooldownTicks(), TUNING.maxActive());
        var world = new SegmentWorld(4.0, null, null);
        var flight = launch();
        assertTrue(volley.launch(OWNER, 0, flight, world, () -> "flight-vfx"));

        List<String> trace = new ArrayList<>();
        for (int tick = 0; tick < 30 && volley.activeCount() > 0; tick++) {
            volley.tick((event, attachment) -> ProjectileRetirement.retire(event,
                    () -> trace.add("stop:" + attachment),
                    () -> trace.add("explode:" + attachment)));
        }

        assertEquals(List.of("stop:flight-vfx", "explode:flight-vfx"), trace);
        assertEquals(ProjectileFlight.Terminal.BLOCK, flight.terminal());
        assertEquals(0, volley.activeCount());
        assertEquals(5, world.calls, "0.8 blocks/tick reaches 4.0 blocks on the fifth advance");
        assertEquals(0, volley.tick((event, attachment) -> trace.add("late")), "a retired flight never fires again");
        assertEquals(2, trace.size());
    }

    @Test
    void expiryAndUnloadedStopsDisappearWithoutAnExplosion() {
        for (SegmentWorld world : new SegmentWorld[]{
                new SegmentWorld(null, null, null),
                new SegmentWorld(null, null, 2.0)}) {
            var volley = new ProjectileVolley<String>(TUNING.cooldownTicks(), TUNING.maxActive());
            var flight = launch();
            assertTrue(volley.launch(OWNER, 0, flight, world, () -> "flight-vfx"));
            List<String> trace = new ArrayList<>();
            for (int tick = 0; tick < 40 && volley.activeCount() > 0; tick++) {
                volley.tick((event, attachment) -> ProjectileRetirement.retire(event,
                        () -> trace.add("stop"), () -> trace.add("explode")));
            }
            assertEquals(List.of("stop"), trace);
            assertFalse(trace.contains("explode"), "expiry/unloaded must never play a fake impact");
            assertEquals(0, volley.activeCount());
        }
    }

    @Test
    void aWallAtTheUnloadedBoundaryIsNotAFalseContact() {
        var volley = new ProjectileVolley<String>(TUNING.cooldownTicks(), TUNING.maxActive());
        // The adapter can see a wall at 2.5 blocks but the loaded boundary is 2.0: boundary wins
        // because a contact at or beyond the boundary is not observable.
        var world = new SegmentWorld(2.5, null, 2.0);
        var flight = launch();
        assertTrue(volley.launch(OWNER, 0, flight, world, () -> "flight"));
        List<String> trace = new ArrayList<>();
        for (int tick = 0; tick < 10 && volley.activeCount() > 0; tick++) {
            volley.tick((event, attachment) -> ProjectileRetirement.retire(event,
                    () -> trace.add("stop"), () -> trace.add("explode")));
        }
        assertEquals(ProjectileFlight.Terminal.UNLOADED, flight.terminal());
        assertEquals(List.of("stop"), trace);
    }

    @Test
    void theSeparateCooldownBlocksASecondPressEvenWhenNoFlightIsActive() {
        var volley = new ProjectileVolley<String>(TUNING.cooldownTicks(), TUNING.maxActive());
        assertTrue(volley.launch(OWNER, 100, launch(), new SegmentWorld(null, null, null), () -> "first"));
        // Retire the first flight immediately: the cooldown still belongs to the launch, not to the
        // projectile's lifetime.
        while (volley.activeCount() > 0) volley.tick((event, attachment) -> { });
        assertFalse(volley.launch(OWNER, 139, launch(), new SegmentWorld(null, null, null), () -> "second"));
        assertTrue(volley.launch(OWNER, 140, launch(), new SegmentWorld(null, null, null), () -> "second"));
    }

    private static ProjectileFlight launch() {
        return ProjectileFlight.launch(0, 64, 0, 1, 0, 0, TUNING.flight());
    }

    /** Fake adapter: optional wall/entity at fixed distances and an optional unloaded boundary. */
    private static final class SegmentWorld implements ProjectileWorldQuery {
        private final Double blockAt;
        private final Double entityAt;
        private final Double unloadedAt;
        int calls;

        SegmentWorld(Double blockAt, Double entityAt, Double unloadedAt) {
            this.blockAt = blockAt;
            this.entityAt = entityAt;
            this.unloadedAt = unloadedAt;
        }

        @Override
        public void query(double fromX, double fromY, double fromZ, double toX, double toY, double toZ,
                          ProjectileCandidates out) {
            calls++;
            double from = Math.abs(fromX);
            double to = Math.abs(toX);
            if (blockAt != null && blockAt >= from && blockAt <= to) out.block(blockAt - from);
            if (entityAt != null && entityAt >= from && entityAt <= to) out.entity(7, entityAt - from);
            if (unloadedAt != null && unloadedAt >= from && unloadedAt <= to) out.unloaded(unloadedAt - from);
        }
    }
}
