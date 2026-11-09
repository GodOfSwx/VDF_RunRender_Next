package dev.vdfrunrender.gameplay;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Real launch seam for the charged orb: the charge engine decides the held ticks, the volley admits
 * the shared straight flight under an independent K cooldown, and the per-flight tuning stored on
 * the attachment drives the one blast. No second projectile runtime is involved.
 */
class ChargedOrbIntegrationTest {
    private static final UUID OWNER = UUID.fromString("00000000-0000-0000-0000-0000000000dd");
    private static final ChargedOrbSpec SPEC = ChargedOrbSpec.PROTOTYPE;

    @Test
    void aMinimumChargeLaunchesOnceWithTheMinimumTuning() {
        var engine = new ChargedOrbEngine(SPEC);
        var volley = new ProjectileVolley<Attachment>(SPEC.cooldownTicks(), SPEC.maxActive());
        engine.press(OWNER, 100, 1);
        var released = engine.release(OWNER, 106, 1);
        assertTrue(released.accepted());

        var world = new SegmentWorld(4.0);
        var flight = ProjectileFlight.launch(0, 64, 0, 1, 0, 0, SPEC.flight());
        var attachment = new Attachment(SPEC.tuningFor(released.heldTicks()), released.correlationId());
        assertTrue(volley.launch(OWNER, 106, flight, world, () -> attachment));
        engine.commitLaunch(OWNER, 106);

        List<String> trace = new ArrayList<>();
        for (int tick = 0; tick < 30 && volley.activeCount() > 0; tick++) {
            volley.tick((event, retired) -> ProjectileRetirement.retire(event,
                    () -> trace.add("stop"),
                    () -> {
                        trace.add("explode");
                        assertEquals(4.0, retired.tuning().damage(), 1e-9, "attachment owns the charged damage");
                        assertEquals(2.0, retired.tuning().radiusBlocks(), 1e-9);
                    }));
        }
        assertEquals(List.of("stop", "explode"), trace);
        assertEquals(ProjectileFlight.Terminal.BLOCK, flight.terminal());
    }

    @Test
    void aFullChargeReachesTheTopOfTheRampOnTheAttachment() {
        var engine = new ChargedOrbEngine(SPEC);
        var volley = new ProjectileVolley<Attachment>(SPEC.cooldownTicks(), SPEC.maxActive());
        engine.press(OWNER, 100, 2);
        var released = engine.release(OWNER, 1000, 2);
        assertEquals(30, released.heldTicks());

        var attachment = new Attachment(SPEC.tuningFor(released.heldTicks()), released.correlationId());
        assertTrue(volley.launch(OWNER, 1000, ProjectileFlight.launch(0, 64, 0, 1, 0, 0, SPEC.flight()),
                new SegmentWorld(4.0), () -> attachment));
        assertEquals(10.0, attachment.tuning().damage(), 1e-9);
        assertEquals(4.0, attachment.tuning().radiusBlocks(), 1e-9);
        assertEquals(0.8, attachment.tuning().flight().speedBlocksPerTick(), 0.0,
                "the launched orb shares J's flight numbers");
        assertEquals(24.0, attachment.tuning().flight().rangeBlocks(), 0.0);
    }

    @Test
    void rejectionAtTheVolleyLeavesNoKCooldown() {
        var engine = new ChargedOrbEngine(SPEC);
        // The active cap is full for another owner, so the K admission is rejected.
        var volley = new ProjectileVolley<String>(0, 1);
        assertTrue(volley.launch(UUID.randomUUID(), 0,
                ProjectileFlight.launch(0, 0, 0, 1, 0, 0, SPEC.flight()),
                new SegmentWorld(null), () -> "other"));

        engine.press(OWNER, 10, 3);
        var released = engine.release(OWNER, 40, 3);
        assertTrue(released.accepted());
        var rejectedFlight = ProjectileFlight.launch(0, 64, 0, 1, 0, 0, SPEC.flight());
        assertFalse(volley.launch(OWNER, 40, rejectedFlight, new SegmentWorld(null), () -> "mine"),
                "the shared active cap rejects this launch");
        // The runtime only commits after an accepted launch, so no cooldown is committed here.
        assertEquals(0, engine.trackedCooldowns());
        assertTrue(engine.press(OWNER, 41, 4).accepted(), "a rejected launch does not lock the K key");
    }

    @Test
    void expiryAndUnloadedStopsDisappearWithoutABlast() {
        for (SegmentWorld world : new SegmentWorld[]{
                new SegmentWorld(null),
                new SegmentWorld(null, 2.0)}) {
            var volley = new ProjectileVolley<String>(0, 4);
            var flight = ProjectileFlight.launch(0, 64, 0, 1, 0, 0, SPEC.flight());
            assertTrue(volley.launch(OWNER, 0, flight, world, () -> "orb"));
            List<String> trace = new ArrayList<>();
            for (int tick = 0; tick < 40 && volley.activeCount() > 0; tick++) {
                volley.tick((event, attachment) -> ProjectileRetirement.retire(event,
                        () -> trace.add("stop"), () -> trace.add("explode")));
            }
            assertEquals(List.of("stop"), trace, "range expiry and unloaded chunks never fake an impact");
        }
    }

    record Attachment(ProjectileTuning tuning, int correlationId) {}

    /** Fake adapter: an optional wall at a fixed distance and an optional unloaded boundary. */
    private static final class SegmentWorld implements ProjectileWorldQuery {
        private final Double blockAt;
        private final Double unloadedAt;

        SegmentWorld(Double blockAt) { this(blockAt, null); }

        SegmentWorld(Double blockAt, Double unloadedAt) {
            this.blockAt = blockAt;
            this.unloadedAt = unloadedAt;
        }

        @Override
        public void query(double fromX, double fromY, double fromZ, double toX, double toY, double toZ,
                          ProjectileCandidates out) {
            double from = Math.abs(fromX);
            double to = Math.abs(toX);
            if (blockAt != null && blockAt >= from && blockAt <= to) out.block(blockAt - from);
            if (unloadedAt != null && unloadedAt >= from && unloadedAt <= to) out.unloaded(unloadedAt - from);
        }
    }
}
