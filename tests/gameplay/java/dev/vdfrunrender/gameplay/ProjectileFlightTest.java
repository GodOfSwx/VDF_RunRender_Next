package dev.vdfrunrender.gameplay;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Straight-flight projectile: per-tick travel, range clipping, and the one terminal event
 * (contact, expiry, or unloaded boundary). No Minecraft: every world fact comes from
 * {@link ProjectileWorldQuery}, whose fake counts and records the segments it is given.
 */
class ProjectileFlightTest {
    private static final ProjectileSpec TWO_PER_TICK_FIVE_BLOCKS = new ProjectileSpec(2.0, 5.0);

    @Test
    void travelsAtSpeedEachTickAndExpiresExactlyAtRange() {
        var world = new RayWorld(0, 0, 0, 1, 0, 0);
        var flight = ProjectileFlight.launch(0, 0, 0, 1, 0, 0, TWO_PER_TICK_FIVE_BLOCKS);

        assertFalse(flight.isTerminal());
        assertEquals(0.0, flight.travelled(), 0.0);

        assertNull(flight.step(world), "an ordinary tick has no terminal event");
        assertEquals(2.0, flight.x(), 0.0);
        assertEquals(2.0, flight.travelled(), 0.0);

        assertNull(flight.step(world));
        assertEquals(4.0, flight.x(), 0.0);

        ProjectileFlight.Event expiry = flight.step(world);
        assertNotNull(expiry, "the tick that consumes the remaining 1.0 block expires");
        assertEquals(ProjectileFlight.Terminal.EXPIRED, expiry.kind());
        assertEquals(5.0, expiry.x(), "expiry lands on the authored range, not on a rounded step");
        assertEquals(5.0, flight.x(), "the position after expiry is the range endpoint");
        assertEquals(3, expiry.step(), "step numbers count advances, 1-based");
        assertEquals(ProjectileFlight.NO_TARGET, expiry.targetId());
        assertTrue(flight.isTerminal());
    }

    @Test
    void headingIsNormalizedOnceSoDiagonalFlightKeepsUnitSpeed() {
        var world = new RayWorld(1, 2, 3, 0, 0, 1);
        var flight = ProjectileFlight.launch(1, 2, 3, 0, 0, 10, new ProjectileSpec(1.5, 3.0));

        assertEquals(0.0, flight.directionX(), 0.0);
        assertEquals(0.0, flight.directionY(), 0.0);
        assertEquals(1.0, flight.directionZ(), 0.0);

        flight.step(world);
        assertEquals(1, world.calls);
        assertEquals(4.5, world.lastToZ, 1e-12, "the first tick advances exactly 1.5 blocks");
        assertEquals(4.5, flight.z(), 1e-12);

        ProjectileFlight.Event expiry = flight.step(world);
        assertNotNull(expiry, "the second step reaches the 3.0 block range");
        assertEquals(ProjectileFlight.Terminal.EXPIRED, expiry.kind());
        assertEquals(3.0, flight.travelled(), 1e-12, "the clipped second step is 1.5, not 3.0");
        assertEquals(6.0, flight.z(), 1e-12);
    }

    @Test
    void rejectsNonFiniteOrNonPositiveSpeedAndRange() {
        assertThrows(IllegalArgumentException.class, () -> new ProjectileSpec(0.0, 5.0));
        assertThrows(IllegalArgumentException.class, () -> new ProjectileSpec(-1.0, 5.0));
        assertThrows(IllegalArgumentException.class, () -> new ProjectileSpec(Double.NaN, 5.0));
        assertThrows(IllegalArgumentException.class, () -> new ProjectileSpec(Double.POSITIVE_INFINITY, 5.0));
        assertThrows(IllegalArgumentException.class, () -> new ProjectileSpec(1.0, 0.0));
        assertThrows(IllegalArgumentException.class, () -> new ProjectileSpec(1.0, -5.0));
        assertThrows(IllegalArgumentException.class, () -> new ProjectileSpec(1.0, Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> new ProjectileSpec(1.0, Double.POSITIVE_INFINITY));
    }

    @Test
    void rejectsAZeroOrNonFiniteHeading() {
        var spec = TWO_PER_TICK_FIVE_BLOCKS;
        assertThrows(IllegalArgumentException.class,
                () -> ProjectileFlight.launch(0, 0, 0, 0, 0, 0, spec));
        assertThrows(IllegalArgumentException.class,
                () -> ProjectileFlight.launch(0, 0, 0, Double.NaN, 0, 1, spec));
        assertThrows(IllegalArgumentException.class,
                () -> ProjectileFlight.launch(Double.POSITIVE_INFINITY, 0, 0, 1, 0, 0, spec));
    }

    @Test
    void blockAtTheExactSegmentEndCounts() {
        var world = new RayWorld(0, 0, 0, 1, 0, 0);
        world.blockAt = 2.0;
        var flight = ProjectileFlight.launch(0, 0, 0, 1, 0, 0, new ProjectileSpec(2.0, 10.0));

        ProjectileFlight.Event hit = flight.step(world);
        assertNotNull(hit);
        assertEquals(ProjectileFlight.Terminal.BLOCK, hit.kind());
        assertEquals(2.0, hit.x(), 0.0);
        assertEquals(ProjectileFlight.NO_TARGET, hit.targetId(), "a block contact has no entity target");
    }

    @Test
    void collisionExactlyAtMaxRangeCountsInsteadOfExpiring() {
        var world = new RayWorld(0, 0, 0, 1, 0, 0);
        world.blockAt = 5.0;
        var flight = ProjectileFlight.launch(0, 0, 0, 1, 0, 0, new ProjectileSpec(5.0, 5.0));

        ProjectileFlight.Event hit = flight.step(world);
        assertNotNull(hit);
        assertEquals(ProjectileFlight.Terminal.BLOCK, hit.kind(),
                "the swept segment reaches max range, so the contact there wins over expiry");
        assertEquals(5.0, hit.x(), 0.0);
    }

    @Test
    void entityAtMaxRangeCountsAndCarriesItsTargetId() {
        var world = new RayWorld(0, 0, 0, 1, 0, 0);
        world.entityAt = 4.0;
        world.entityId = 77;
        var flight = ProjectileFlight.launch(0, 0, 0, 1, 0, 0, new ProjectileSpec(4.0, 4.0));

        ProjectileFlight.Event hit = flight.step(world);
        assertNotNull(hit);
        assertEquals(ProjectileFlight.Terminal.ENTITY, hit.kind());
        assertEquals(77, hit.targetId());
        assertEquals(4.0, hit.x(), 0.0);
    }

    @Test
    void blockWinsWhenBothCandidatesAreEquallyClose() {
        var world = new RayWorld(0, 0, 0, 1, 0, 0);
        world.blockAt = 3.0;
        world.entityAt = 3.0;
        world.entityId = 12;
        var flight = ProjectileFlight.launch(0, 0, 0, 1, 0, 0, new ProjectileSpec(2.0, 10.0));

        assertNull(flight.step(world), "both candidates are one block into the second tick");
        ProjectileFlight.Event hit = flight.step(world);
        assertNotNull(hit);
        assertEquals(ProjectileFlight.Terminal.BLOCK, hit.kind(), "a tie goes to the block");
        assertEquals(3.0, hit.x(), 0.0);
        assertEquals(ProjectileFlight.NO_TARGET, hit.targetId(),
                "the blocked entity must not be reported as the target");
    }

    @Test
    void entityWinsOnlyWhenStrictlyNearerThanTheBlock() {
        var world = new RayWorld(0, 0, 0, 1, 0, 0);
        world.blockAt = 4.0;
        world.entityAt = 3.0;
        world.entityId = 41;
        var flight = ProjectileFlight.launch(0, 0, 0, 1, 0, 0, new ProjectileSpec(2.0, 10.0));

        assertNull(flight.step(world));
        ProjectileFlight.Event hit = flight.step(world);
        assertNotNull(hit);
        assertEquals(ProjectileFlight.Terminal.ENTITY, hit.kind());
        assertEquals(41, hit.targetId());
        assertEquals(3.0, hit.x(), 0.0, "the event sits at the entity, not at the farther block");
    }

    @Test
    void aCollisionBeyondRemainingRangeIsNeverReached() {
        var world = new RayWorld(0, 0, 0, 1, 0, 0);
        world.blockAt = 5.5;
        var flight = ProjectileFlight.launch(0, 0, 0, 1, 0, 0, TWO_PER_TICK_FIVE_BLOCKS);

        flight.step(world);
        flight.step(world);
        ProjectileFlight.Event end = flight.step(world);
        assertNotNull(end);
        assertEquals(ProjectileFlight.Terminal.EXPIRED, end.kind());
        assertEquals(5.0, world.lastToX, 0.0, "the last swept segment ends at the range limit");
    }

    @Test
    void adapterHitsPastTheQueriedSegmentAreIgnored() {
        // A sloppy adapter that answers "0.5 blocks past the segment end" must not create a hit:
        // the engine clips every candidate to the clipped segment length.
        var world = new RayWorld(0, 0, 0, 1, 0, 0);
        world.overshootBlock = 0.5;
        var flight = ProjectileFlight.launch(0, 0, 0, 1, 0, 0, new ProjectileSpec(1.0, 2.0));

        assertNull(flight.step(world));
        ProjectileFlight.Event end = flight.step(world);
        assertNotNull(end);
        assertEquals(ProjectileFlight.Terminal.EXPIRED, end.kind());
        assertEquals(2.0, flight.travelled(), 0.0);
    }

    @Test
    void eachTickSweepsOneContinuousSegmentClippedToTheRemainingRange() {
        var world = new RayWorld(0, 0, 0, 1, 0, 0);
        var flight = ProjectileFlight.launch(0, 0, 0, 1, 0, 0, new ProjectileSpec(4.0, 5.0));

        flight.step(world);
        assertEquals(0.0, world.lastFromX, 0.0);
        assertEquals(4.0, world.lastToX, 0.0);

        ProjectileFlight.Event end = flight.step(world);
        assertNotNull(end, "the second sweep is clipped to the 1.0 block left and expires");
        assertEquals(ProjectileFlight.Terminal.EXPIRED, end.kind());
        assertEquals(2, end.step(), "expiry is produced by the clipping step itself");
        assertEquals(4.0, world.lastFromX, 0.0, "the second sweep starts where the first ended");
        assertEquals(5.0, world.lastToX, 0.0, "the second sweep is clipped to the 1.0 block left");
        assertEquals(5.0, end.x(), 0.0, "the expiry lands exactly on the range endpoint");
    }

    @Test
    void unloadedBoundaryStopsTheFlightWithoutAContact() {
        var world = new RayWorld(0, 0, 0, 1, 0, 0);
        world.unloadedAt = 3.0;
        var flight = ProjectileFlight.launch(0, 0, 0, 1, 0, 0, new ProjectileSpec(2.0, 10.0));

        assertNull(flight.step(world));
        ProjectileFlight.Event stop = flight.step(world);
        assertNotNull(stop);
        assertEquals(ProjectileFlight.Terminal.UNLOADED, stop.kind());
        assertEquals(3.0, stop.x(), 1e-12, "the flight stops on the loaded boundary, not past it");
        assertEquals(ProjectileFlight.NO_TARGET, stop.targetId());
        assertTrue(flight.isTerminal());

        assertEquals(2, world.calls, "a terminal flight is never queried again");
        assertEquals(4.0, world.lastToX, 0.0,
                "the last query ends where the loaded data ends, not past the boundary");
    }

    @Test
    void unloadedBoundaryWinsATieWithACollision() {
        var world = new RayWorld(0, 0, 0, 1, 0, 0);
        world.unloadedAt = 3.0;
        world.blockAt = 3.0;
        var flight = ProjectileFlight.launch(0, 0, 0, 1, 0, 0, new ProjectileSpec(2.0, 10.0));

        flight.step(world);
        ProjectileFlight.Event stop = flight.step(world);
        assertNotNull(stop);
        assertEquals(ProjectileFlight.Terminal.UNLOADED, stop.kind(),
                "a contact on the far side of an unloaded boundary must not be fabricated");
    }

    @Test
    void aNearerCollisionBeatsAFartherUnloadedBoundary() {
        var world = new RayWorld(0, 0, 0, 1, 0, 0);
        world.blockAt = 2.5;
        world.unloadedAt = 3.5;
        var flight = ProjectileFlight.launch(0, 0, 0, 1, 0, 0, new ProjectileSpec(2.0, 10.0));

        assertNull(flight.step(world));
        ProjectileFlight.Event hit = flight.step(world);
        assertNotNull(hit);
        assertEquals(ProjectileFlight.Terminal.BLOCK, hit.kind(),
                "a real contact inside loaded space is still a contact");
        assertEquals(2.5, hit.x(), 0.0);
    }

    @Test
    void theTerminalEventIsProducedOnceAndLaterTicksAreInert() {
        var world = new RayWorld(0, 0, 0, 1, 0, 0);
        world.blockAt = 1.0;
        var flight = ProjectileFlight.launch(0, 0, 0, 1, 0, 0, new ProjectileSpec(10.0, 10.0));

        ProjectileFlight.Event first = flight.step(world);
        assertNotNull(first);
        assertEquals(ProjectileFlight.Terminal.BLOCK, first.kind());
        assertEquals(1, world.calls);
        double stopX = flight.x();
        long step = first.step();

        assertNull(flight.step(world), "a terminal flight stays inert forever");
        assertNull(flight.step(world));
        assertEquals(stopX, flight.x(), 0.0);
        assertEquals(step, flight.steps());
        assertEquals(1, world.calls, "no further world query after the terminal event");
        assertSame(first, flight.terminalEvent());
    }

    @Test
    void twoIdenticalFlightsAgainstIdenticalQueriesProduceTheSameTrajectoryAndEvent() {
        var spec = new ProjectileSpec(1.25, 6.0);
        var first = ProjectileFlight.launch(4, 5, 6, 3, 4, 0, spec);
        var second = ProjectileFlight.launch(4, 5, 6, 3, 4, 0, spec);
        var firstWorld = new RayWorld(4, 5, 6, 3, 4, 0);
        var secondWorld = new RayWorld(4, 5, 6, 3, 4, 0);
        firstWorld.blockAt = 6.0;
        secondWorld.blockAt = 6.0;
        firstWorld.entityAt = 4.0;
        secondWorld.entityAt = 4.0;
        firstWorld.entityId = secondWorld.entityId = 9;

        List<String> firstTrace = new ArrayList<>();
        List<String> secondTrace = new ArrayList<>();
        for (int tick = 0; tick < 12; tick++) {
            var a = first.step(firstWorld);
            var b = second.step(secondWorld);
            firstTrace.add(trace(first.x(), first.y(), first.z(), a));
            secondTrace.add(trace(second.x(), second.y(), second.z(), b));
            assertEquals(a, b, "identical query answers must yield identical events");
            if (a != null) break;
        }
        assertEquals(firstTrace, secondTrace);
        assertEquals(ProjectileFlight.Terminal.ENTITY, first.terminal());
        assertEquals(ProjectileFlight.Terminal.ENTITY, second.terminal());
    }

    @Test
    void aSingleOrderedHitFromTheAdapterStillDrivesTheSameTerminalEvent() {
        // Ownership rule: when an adapter can only report one already-ordered nearest hit, the
        // adapter owns the block-wins-tie rule. The engine then sees exactly one candidate.
        var world = new RayWorld(0, 0, 0, 1, 0, 0);
        world.entityAt = 2.0;
        world.entityId = 5;
        var flight = ProjectileFlight.launch(0, 0, 0, 1, 0, 0, new ProjectileSpec(2.0, 4.0));

        ProjectileFlight.Event hit = flight.step(world);
        assertNotNull(hit);
        assertEquals(ProjectileFlight.Terminal.ENTITY, hit.kind());
        assertEquals(5, hit.targetId());
    }

    @Test
    void aFlightWithNoWorldFactsExpiresWithoutInventingAnEvent() {
        var world = new RayWorld(0, 0, 0, 1, 0, 0);
        var flight = ProjectileFlight.launch(0, 0, 0, 1, 0, 0, new ProjectileSpec(0.5, 1.0));

        assertNull(flight.step(world));
        ProjectileFlight.Event end = flight.step(world);
        assertNotNull(end);
        assertEquals(ProjectileFlight.Terminal.EXPIRED, end.kind());
        assertEquals(2, world.calls, "one query per non-terminal tick, none after the event");
    }

    private static String trace(double x, double y, double z, ProjectileFlight.Event event) {
        return x + "," + y + "," + z + "|" + (event == null ? "-" : event.kind() + "@" + event.step()
                + "/" + event.x() + "/" + event.targetId());
    }

    /**
     * Fake adapter: distances are authored along the launch ray, then projected into whatever
     * segment the engine asks about. A candidate outside the queried segment is not reported,
     * which mirrors a real adapter that only answers about the segment it was given.
     */
    private static final class RayWorld implements ProjectileWorldQuery {
        private final double originX, originY, originZ, dirX, dirY, dirZ;
        double blockAt = StrikeOrdering.NO_HIT;
        double entityAt = StrikeOrdering.NO_HIT;
        double unloadedAt = StrikeOrdering.NO_HIT;
        double overshootBlock = Double.NaN;
        int entityId = -1;
        int calls;
        double lastFromX, lastFromY, lastFromZ, lastToX, lastToY, lastToZ;

        RayWorld(double originX, double originY, double originZ, double hx, double hy, double hz) {
            this.originX = originX;
            this.originY = originY;
            this.originZ = originZ;
            double length = Math.sqrt(hx * hx + hy * hy + hz * hz);
            this.dirX = hx / length;
            this.dirY = hy / length;
            this.dirZ = hz / length;
        }

        @Override
        public void query(double fromX, double fromY, double fromZ, double toX, double toY, double toZ,
                          ProjectileCandidates out) {
            calls++;
            lastFromX = fromX; lastFromY = fromY; lastFromZ = fromZ;
            lastToX = toX; lastToY = toY; lastToZ = toZ;
            double from = along(fromX, fromY, fromZ);
            double to = along(toX, toY, toZ);
            // The engine clears the holder before every query; this fake only sets.
            if (!Double.isNaN(overshootBlock)) out.block(to - from + overshootBlock);
            if (blockAt >= from && blockAt <= to) out.block(blockAt - from);
            if (entityAt >= from && entityAt <= to) out.entity(entityId, entityAt - from);
            if (unloadedAt >= from && unloadedAt <= to) out.unloaded(unloadedAt - from);
        }

        private double along(double x, double y, double z) {
            return (x - originX) * dirX + (y - originY) * dirY + (z - originZ) * dirZ;
        }
    }
}
