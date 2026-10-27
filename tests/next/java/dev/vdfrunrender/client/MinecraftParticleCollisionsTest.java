package dev.vdfrunrender.client;

import dev.vdfrunrender.runtime.ParticleCollisionQuery;
import net.minecraft.world.phys.AABB;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class MinecraftParticleCollisionsTest {
    @Test
    void sphereSweepFindsFloorBeforeCenterRayReachesSurface() {
        var hit = new ParticleCollisionQuery.MutableHit();

        assertTrue(MinecraftParticleCollisions.sweepSphereAabb(
                0, .14, 0, 0, .07, 0,
                -1, -1, -1, 1, 0, 1, .08, hit));

        assertEquals(6.0 / 7.0, hit.fraction, 1e-8);
        assertEquals(0, hit.x, 1e-8);
        assertEquals(0, hit.y, 1e-8, "The hit point is on the floor while the sphere center remains above it");
        assertEquals(0, hit.z, 1e-8);
        assertEquals(0, hit.normalX, 1e-8);
        assertEquals(1, hit.normalY, 1e-8);
        assertEquals(0, hit.normalZ, 1e-8);
        assertTrue(hit.surfacePoint);
    }

    @Test
    void sphereSweepRejectsExpandedBoxCornerFalsePositive() {
        var hit = new ParticleCollisionQuery.MutableHit();

        assertFalse(MinecraftParticleCollisions.sweepSphereAabb(
                -.07, -.2, -.07, -.07, 1.2, -.07,
                0, 0, 0, 1, 1, 1, .08, hit));
    }

    @Test
    void sphereSweepFindsRoundedCornerContactWithAUnitNormal() {
        var hit = new ParticleCollisionQuery.MutableHit();

        assertTrue(MinecraftParticleCollisions.sweepSphereAabb(
                -.05, -.2, -.05, -.05, 1.2, -.05,
                0, 0, 0, 1, 1, 1, .08, hit));

        assertEquals(0, hit.x, 1e-7);
        assertEquals(0, hit.y, 1e-7);
        assertEquals(0, hit.z, 1e-7);
        assertEquals(1, Math.sqrt(hit.normalX * hit.normalX + hit.normalY * hit.normalY + hit.normalZ * hit.normalZ), 1e-8);
        assertTrue(hit.normalX < 0 && hit.normalY < 0 && hit.normalZ < 0);
    }

    @Test
    void touchingSphereMovingAwayDoesNotRepeatContact() {
        var hit = new ParticleCollisionQuery.MutableHit();

        assertFalse(MinecraftParticleCollisions.sweepSphereAabb(
                0, .08, 0, 0, .12, 0,
                -1, -1, -1, 1, 0, 1, .08, hit));
    }

    @Test
    void sphereStartingInsideBoxReportsTheNearestActualSurfacePoint() {
        var hit = new ParticleCollisionQuery.MutableHit();

        assertTrue(MinecraftParticleCollisions.sweepSphereAabb(
                .4, .5, .5, .5, .5, .5,
                0, 0, 0, 1, 1, 1, .08, hit));

        assertEquals(0, hit.x, 1e-8);
        assertEquals(.5, hit.y, 1e-8);
        assertEquals(.5, hit.z, 1e-8);
        assertEquals(-1, hit.normalX, 1e-8);
        assertEquals(0, hit.normalY, 1e-8);
        assertEquals(0, hit.normalZ, 1e-8);
    }

    @Test
    void stationarySphereOnlyReportsDeepOverlapAndIgnoresExactTouch() {
        var hit = new ParticleCollisionQuery.MutableHit();

        assertFalse(MinecraftParticleCollisions.sweepSphereAabb(
                0, .08, 0, 0, .08, 0,
                -1, -1, -1, 1, 0, 1, .08, hit));

        assertTrue(MinecraftParticleCollisions.sweepSphereAabb(
                .4, .5, .5, .4, .5, .5,
                0, 0, 0, 1, 1, 1, .08, hit));
        assertEquals(0, hit.fraction);
        assertTrue(hit.normalX < 0 || hit.normalX > 0 || hit.normalY < 0 || hit.normalY > 0 || hit.normalZ < 0 || hit.normalZ > 0);
    }

    @Test
    void sphereEntityCandidateFilteringUsesCurrentBoundsAndPerQueryOwner() {
        UUID firstOwner = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID secondOwner = UUID.fromString("00000000-0000-0000-0000-000000000002");
        AABB overlapping = new AABB(.25, .25, .25, .75, .75, .75);
        AABB outside = new AABB(3, 3, 3, 4, 4, 4);

        assertFalse(MinecraftParticleCollisions.matchesSphereEntityQuery(
                overlapping, firstOwner, firstOwner, 0, 0, 0, 1, 1, 1),
                "The current query owner is excluded even if it was collected into the shared candidate view");
        assertTrue(MinecraftParticleCollisions.matchesSphereEntityQuery(
                overlapping, secondOwner, firstOwner, 0, 0, 0, 1, 1, 1),
                "A different effect owner can still collide with the same entity");
        assertFalse(MinecraftParticleCollisions.matchesSphereEntityQuery(
                outside, secondOwner, firstOwner, 0, 0, 0, 1, 1, 1),
                "Candidates from a wider reusable cell are filtered against their current bounding box");
    }
}
