package dev.vdfrunrender.gameplay;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pull arithmetic for the gravity orb: which entities are eligible, how strongly each is pulled, and
 * how the strength falls off with distance. Minecraft-free: the caller supplies positions and the
 * result is a unit direction plus a scalar, never a velocity write.
 *
 * <p>The rule is deliberately <em>not</em> the same as the charged orb's blast. A blast applies full
 * damage anywhere inside the radius; a pull must be strongest at the centre and zero at the rim,
 * otherwise a target would be dragged in from outside the sphere.
 */
class GravityOrbPullTest {

    private static final GravityOrbSpec SPEC = GravityOrbSpec.PROTOTYPE;

    @Test
    void anEntityAtTheCentreIsNotPulled() {
        // Below the dead zone the direction is undefined, so no pull is emitted rather than a
        // jittering random direction.
        assertFalse(GravityOrbPull.eligible(SPEC, 0.0), "the centre itself must not be pulled");
        assertFalse(GravityOrbPull.eligible(SPEC, 0.1));
        assertFalse(GravityOrbPull.eligible(SPEC, GravityOrbPull.DEAD_ZONE_BLOCKS - 1.0e-9),
                "just inside the dead zone is still skipped");
    }

    @Test
    void anEntityOutsideTheRadiusIsNotPulled() {
        // The two-argument eligible() uses the radius at full charge, so it is the spec maximum.
        double radius = SPEC.maxRadiusBlocks();
        assertTrue(GravityOrbPull.eligible(SPEC, radius - 0.1), "inside the radius is eligible");
        assertFalse(GravityOrbPull.eligible(SPEC, radius), "the rim itself is already outside");
        assertFalse(GravityOrbPull.eligible(SPEC, radius + 10.0));

        // The explicit-radius variant must agree with the spec-derived one at full charge.
        assertTrue(GravityOrbPull.eligible(radius, radius - 0.1));
        assertFalse(GravityOrbPull.eligible(radius, radius));
    }

    @Test
    void strengthFallsOffToZeroAtTheRim() {
        double radius = 4.0;
        double pull = 0.3;

        double atRim = GravityOrbPull.strength(pull, radius, radius - 1.0e-9);
        assertTrue(atRim < 1.0e-6, "the rim must approach zero pull, got " + atRim);

        // Just outside the dead zone the falloff is (radius - distance) / (radius - deadZone),
        // which is exactly 1.0 at the dead-zone edge, so the pull equals the base strength.
        double nearCentre = GravityOrbPull.strength(pull, radius, GravityOrbPull.DEAD_ZONE_BLOCKS + 1.0e-9);
        assertEquals(pull, nearCentre, 1.0e-6,
                "just outside the dead zone the pull is the full base strength");
    }

    @Test
    void strengthDecreasesMonotonicallyWithDistance() {
        double radius = 5.0;
        double pull = 0.25;
        double previous = Double.POSITIVE_INFINITY;
        for (double d = GravityOrbPull.DEAD_ZONE_BLOCKS; d < radius; d += 0.25) {
            double current = GravityOrbPull.strength(pull, radius, d);
            assertTrue(current < previous,
                    "pull must strictly decrease with distance; d=" + d
                            + " gave " + current + " after " + previous);
            previous = current;
        }
    }

    @Test
    void directionPointsFromTheEntityTowardTheCentre() {
        // Orb at the origin, entity at +X. The pull must point in -X.
        double[] direction = GravityOrbPull.direction(0.0, 0.0, 0.0, 3.0, 0.0, 0.0);
        assertEquals(-1.0, direction[0], 1.0e-9);
        assertEquals(0.0, direction[1], 1.0e-9);
        assertEquals(0.0, direction[2], 1.0e-9);
    }

    @Test
    void directionIsUnitLengthForAnArbitraryOffset() {
        double[] direction = GravityOrbPull.direction(1.0, 2.0, 3.0, 4.0, 6.0, 3.0);
        double length = Math.sqrt(direction[0] * direction[0]
                + direction[1] * direction[1]
                + direction[2] * direction[2]);
        assertEquals(1.0, length, 1.0e-9, "an emitted direction must be normalised");
    }

    @Test
    void radiusAndPullRampWithChargeProgress() {
        assertEquals(SPEC.minRadiusBlocks(), GravityOrbPull.radius(SPEC, SPEC.minChargeTicks()), 1.0e-9,
                "a minimum charge pulls within the minimum radius");
        assertEquals(SPEC.maxRadiusBlocks(), GravityOrbPull.radius(SPEC, SPEC.maxChargeTicks()), 1.0e-9);

        double halfway = (SPEC.minChargeTicks() + SPEC.maxChargeTicks()) / 2.0;
        double expected = (SPEC.minRadiusBlocks() + SPEC.maxRadiusBlocks()) / 2.0;
        assertEquals(expected, GravityOrbPull.radius(SPEC, (int) halfway), 1.0e-9,
                "the radius ramp is linear across the charge window");

        assertEquals(SPEC.minPullStrength(), GravityOrbPull.pull(SPEC, SPEC.minChargeTicks()), 1.0e-9);
        assertEquals(SPEC.maxPullStrength(), GravityOrbPull.pull(SPEC, SPEC.maxChargeTicks()), 1.0e-9);
    }

    @Test
    void anOverHeldChargeDoesNotExceedTheMaximum() {
        assertEquals(SPEC.maxRadiusBlocks(), GravityOrbPull.radius(SPEC, SPEC.maxChargeTicks() * 100), 1.0e-9);
        assertEquals(SPEC.maxPullStrength(), GravityOrbPull.pull(SPEC, SPEC.maxChargeTicks() * 100), 1.0e-9);
    }

    @Test
    void aNonPositiveRadiusIsRejectedRatherThanSilentlyPullingEverything() {
        assertThrows(IllegalArgumentException.class,
                () -> GravityOrbPull.strength(0.2, 0.0, 1.0),
                "a zero radius would divide by zero and pull every entity at once");
        assertThrows(IllegalArgumentException.class,
                () -> GravityOrbPull.strength(0.2, -1.0, 1.0));
    }

    /**
     * {@code strength} itself must reject the dead zone. Testing only {@code eligible} would leave
     * this unprotected: {@code eligible} has its own guard, so a {@code strength} that pulled at
     * point-blank range would still pass every test that goes through {@code eligible} first.
     */
    @Test
    void strengthItselfIsZeroInsideTheDeadZone() {
        double radius = 4.0;
        double pull = 0.3;
        assertEquals(0.0, GravityOrbPull.strength(pull, radius, 0.0), 0.0,
                "a zero distance has no direction, so the pull must be exactly zero");
        assertEquals(0.0, GravityOrbPull.strength(pull, radius, 0.1), 0.0);
        assertEquals(0.0, GravityOrbPull.strength(pull, radius, GravityOrbPull.DEAD_ZONE_BLOCKS - 1.0e-9),
                0.0, "just inside the dead zone is still zero");
        assertTrue(GravityOrbPull.strength(pull, radius, GravityOrbPull.DEAD_ZONE_BLOCKS) > 0.0,
                "at the dead-zone edge the pull begins");
    }
}
