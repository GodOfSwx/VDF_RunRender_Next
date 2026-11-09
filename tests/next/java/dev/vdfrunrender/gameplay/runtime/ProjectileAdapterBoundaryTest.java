package dev.vdfrunrender.gameplay.runtime;

import dev.vdfrunrender.gameplay.LoadedBoundary;
import dev.vdfrunrender.gameplay.SegmentBoxContact;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Collision-boundary seam: the runtime must clip its world query before calling {@code level.clip}
 * or the entity query, so a segment that reaches an unloaded chunk never samples it. These helpers
 * are the exact decision the adapter uses; the world calls come after them.
 */
class ProjectileAdapterBoundaryTest {
    @Test
    void aLoadedOnlySegmentIsQueriedInFull() {
        assertEquals(0.8, ProjectileAdapter.sweptLength(0.8, LoadedBoundary.NO_BOUNDARY), 0.0);
        assertFalse(ProjectileAdapter.reachesBoundary(0.8, LoadedBoundary.NO_BOUNDARY));
    }

    @Test
    void aBoundaryInsideTheSegmentClipsStrictlyBeforeIt() {
        double swept = ProjectileAdapter.sweptLength(0.8, 0.4);
        assertTrue(ProjectileAdapter.reachesBoundary(0.8, 0.4));
        assertTrue(swept < 0.4, "the endpoint on the boundary itself must not be sampled");
        assertTrue(swept > 0.399, "the projection still advances to the boundary");
        assertEquals(0.4 - 1.0e-6, swept, 0.0);
    }

    @Test
    void aBoundaryExactlyAtTheSegmentEndStillClips() {
        assertTrue(ProjectileAdapter.reachesBoundary(0.8, 0.8));
        assertTrue(ProjectileAdapter.sweptLength(0.8, 0.8) < 0.8);
    }

    @Test
    void aBoundaryBehindTheStartYieldsNoWorldQueryAtAll() {
        assertEquals(0.0, ProjectileAdapter.sweptLength(0.8, 0.0), 0.0);
        assertTrue(ProjectileAdapter.reachesBoundary(0.8, 0.0), "an unloaded start is still reported as unloaded");
    }

    @Test
    void aFartherBoundaryLeavesTheSegmentUnclipped() {
        assertEquals(0.8, ProjectileAdapter.sweptLength(0.8, 2.0), 0.0);
        assertFalse(ProjectileAdapter.reachesBoundary(0.8, 2.0));
    }

    @Test
    void anEntityBoxEndingExactlyAtTheSegmentEndIsAnInclusiveMaxRangeContact() {
        AABB box = new AABB(2.0, -0.5, -0.5, 2.5, 0.5, 0.5);
        double distance = ProjectileAdapter.sweptDistance(box,
                new Vec3(0, 0, 0), new Vec3(2.0, 0, 0), 2.0);
        assertEquals(2.0, distance, 1e-12, "a box face exactly on the endpoint is a contact");
    }

    @Test
    void aSegmentStartingInsideAnEntityBoxIsAZeroDistanceContact() {
        AABB box = new AABB(-0.5, -0.5, -0.5, 0.5, 0.5, 0.5);
        assertEquals(0.0, ProjectileAdapter.sweptDistance(box,
                new Vec3(0, 0, 0), new Vec3(2.0, 0, 0), 2.0), 1e-12);
    }

    @Test
    void aSegmentThatNeverTouchesTheBoxHasNoContact() {
        AABB box = new AABB(0.0, 3.0, -0.5, 1.0, 4.0, 0.5);
        assertEquals(SegmentBoxContact.NO_CONTACT, ProjectileAdapter.sweptDistance(box,
                new Vec3(0, 0, 0), new Vec3(2.0, 0, 0), 2.0), 0.0);
    }

    @Test
    void explosionLineOfSightIsRefusedBeforeClipWhenTheRayLeavesLoadedSpace() {
        assertTrue(ProjectileAdapter.lineOfSightAllowed(LoadedBoundary.NO_BOUNDARY));
        assertFalse(ProjectileAdapter.lineOfSightAllowed(3.0),
                "a finite loaded limit must short-circuit level.clip, never ask it about unloaded space");
    }
}
