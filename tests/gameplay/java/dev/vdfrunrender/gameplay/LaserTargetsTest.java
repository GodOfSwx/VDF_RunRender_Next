package dev.vdfrunrender.gameplay;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Narrow-beam selection: inclusive endpoints, origin-inside boxes, wall/unloaded reach cutoff and
 * stable ascending-id order. No Minecraft.
 */
class LaserTargetsTest {
    private static final LaserSpec SPEC = LaserSpec.PROTOTYPE;

    @Test
    void aTargetWhoseBoxStartsExactlyAtReachStillCounts() {
        LaserSpec thin = new LaserSpec(4, 20, 36, 12, 40, 16.0, 1.0e-9, 3.0, 5.0);
        LaserCandidate target = box(7, 16.0, 63.5, 7.5, 17.0, 64.5, 8.5);
        int[] ids = LaserTargets.select(thin, 0, 64, 8, 1, 0, 0, 16.0, -1, new LaserCandidate[]{target});
        assertEquals(1, ids.length, "a hitbox touching the inclusive segment end is in contact");
        assertEquals(7, ids[0]);
    }

    @Test
    void aTargetBeyondReachIsNotSelected() {
        LaserCandidate target = box(7, 16.4, 63.5, 7, 17.2, 64.5, 9);
        assertTrue(LaserTargets.select(SPEC, 0, 64, 8, 1, 0, 0, 16.0, -1, new LaserCandidate[]{target}).length == 0);
    }

    @Test
    void aTargetBehindTheOriginOrOutsideTheNarrowCapsuleIsExcluded() {
        LaserCandidate behind = box(1, -2, 63.5, 7, -1, 64.5, 9);
        LaserCandidate wide = box(2, 1, 70, 1, 2, 71, 2);
        int[] ids = LaserTargets.select(SPEC, 0, 64, 8, 0, 0, 1, 16.0, -1,
                new LaserCandidate[]{behind, wide});
        assertEquals(0, ids.length);
    }

    @Test
    void theCasterIsExcludedAndIdsAreSortedAndDeduplicated() {
        LaserCandidate near = box(9, 1, 63.5, 6, 2, 64.5, 10);
        LaserCandidate caster = box(3, 0.5, 63.5, 7.5, 1.5, 64.5, 8.5);
        LaserCandidate far = box(5, 12, 63.5, 7.5, 13, 64.5, 8.5);
        int[] ids = LaserTargets.select(SPEC, 0, 64, 8, 1, 0, 0, 16.0, 3,
                new LaserCandidate[]{near, caster, far, near});
        assertEquals(List.of(5, 9), java.util.Arrays.stream(ids).boxed().toList(),
                "ascending id order and one entry per target; the caster is excluded");
    }

    @Test
    void reachIsTheNearestOfRangeWallAndLoadedBoundary() {
        assertEquals(16.0, LaserBeam.reach(SPEC, LoadedBoundary.NO_BOUNDARY, LoadedBoundary.NO_BOUNDARY), 1e-9);
        assertEquals(3.0, LaserBeam.reach(SPEC, 3.0, LoadedBoundary.NO_BOUNDARY), 1e-9);
        assertEquals(5.0, LaserBeam.reach(SPEC, 8.0, 5.0), 1e-9);
        assertEquals(3.0, LaserBeam.reach(SPEC, 3.0, 5.0), 1e-9);
        assertEquals(0.0, LaserBeam.reach(SPEC, 0.0, LoadedBoundary.NO_BOUNDARY), 0.0);
    }

    @Test
    void aZeroReachSelectsNothing() {
        LaserCandidate target = box(1, 0, 63.5, 7, 1, 64.5, 9);
        assertFalse(LaserTargets.select(SPEC, 0, 64, 8, 0, 0, 1, 0.0, -1,
                new LaserCandidate[]{target}).length > 0);
    }

    @Test
    void damageRampAndHeldTicksMatchTheAuthoredWindow() {
        assertEquals(4, LaserBeam.heldTicks(SPEC, 10L, 13L));
        assertEquals(20, LaserBeam.heldTicks(SPEC, 10L, 90L));
        assertEquals(3.0, LaserBeam.damage(SPEC, 4), 1e-9);
        assertEquals(4.0, LaserBeam.damage(SPEC, 12), 1e-9);
        assertEquals(5.0, LaserBeam.damage(SPEC, 20), 1e-9);
        assertEquals(5.0, LaserBeam.damage(SPEC, 40), 1e-9);
    }

    @Test
    void aCapsuleIsDirectionAgnosticForNegativeDirecton() {
        // Negative Z travel from z=8 must still see a box at z=0.
        LaserCandidate target = box(4, -0.5, 63.5, -1, 0.5, 64.5, 0);
        int[] ids = LaserTargets.select(SPEC, 0, 64, 8, 0, 0, -1, 16.0, -1, new LaserCandidate[]{target});
        assertEquals(1, ids.length);
    }

    @Test
    void aBoxWhollyBeyondTheBeamEndIsNotInflatedIntoContact() {
        // Root repro: the wall/loaded cutoff is at z=4.0, but the 0.35 radius inflates the box
        // behind the cutoff back into the segment. The target is wholly past the beam end.
        assertFalse(LaserBeam.intersects(0, 0, 0, 0, 0, 1, 4.0, .35,
                -.2, -.2, 4.2, .2, .2, 4.6), "the box itself, not its radius, decides reach");
        LaserCandidate target = box(7, -.2, -.2, 4.2, .2, .2, 4.6);
        assertEquals(0, LaserTargets.select(SPEC, 0, 0, 0, 0, 0, 1, 4.0, -1,
                new LaserCandidate[]{target}).length);
    }

    @Test
    void lateralRadiusStillCountsAGrazeWhoseBoxEndsWithinReach() {
        // The uninflated box edge is 0.30 off the axis, inside the 0.35 radius, and its rear face
        // is inside reach; widening the box laterally must still accept it.
        assertTrue(LaserBeam.intersects(0, 0, 0, 0, 0, 1, 4.0, .35,
                .30, -.2, 2.0, .6, .2, 3.0));
        LaserCandidate graze = box(8, .30, -.2, 2.0, .6, .2, 3.0);
        assertEquals(1, LaserTargets.select(SPEC, 0, 0, 0, 0, 0, 1, 4.0, -1,
                new LaserCandidate[]{graze}).length);
    }

    @Test
    void aBoxStraddlingTheBeamEndIsStillAHit() {
        assertTrue(LaserBeam.intersects(0, 0, 0, 0, 0, 1, 4.0, .35,
                -.2, -.2, 3.8, .2, .2, 4.2));
    }

    private static LaserCandidate box(int id, double minX, double minY, double minZ,
                                      double maxX, double maxY, double maxZ) {
        return new LaserCandidate(id, minX, minY, minZ, maxX, maxY, maxZ);
    }
}
