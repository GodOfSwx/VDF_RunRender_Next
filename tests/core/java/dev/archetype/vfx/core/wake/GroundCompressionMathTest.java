package dev.archetype.vfx.core.wake;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class GroundCompressionMathTest {
    @Test
    void compressionBuildsQuicklyThenPersistsAndFades() {
        assertEquals(0.0, GroundCompressionMath.envelope(-0.01), 0.0);
        assertTrue(GroundCompressionMath.envelope(0.04) > 0.0);
        assertEquals(1.0, GroundCompressionMath.envelope(0.10), 1e-12);
        assertTrue(GroundCompressionMath.envelope(1.0) > 0.99);
        assertTrue(GroundCompressionMath.envelope(2.35) < GroundCompressionMath.envelope(2.0));
        assertEquals(0.0, GroundCompressionMath.envelope(2.50), 0.0);
        assertEquals(0.0, GroundCompressionMath.envelope(Double.NaN), 0.0);
    }

    @Test
    void crossSectionHasARecessAndRaisedShoulders() {
        double trough = GroundCompressionMath.surfaceOffset(0.0, 1.0, 0.10);
        double shoulder = GroundCompressionMath.surfaceOffset(0.82, 1.0, 0.10);
        double outside = GroundCompressionMath.surfaceOffset(1.5, 1.0, 0.10);
        assertTrue(trough < 0.0, "center should sink below the sampled ground surface");
        assertTrue(shoulder > 0.0, "the shoulder should rise beside the trough");
        double maximumAuthoredRadiusRim = GroundCompressionMath.surfaceOffset(0.82, 2.0, 0.10);
        assertTrue(maximumAuthoredRadiusRim > 0.75 && maximumAuthoredRadiusRim < 0.8,
                "the raised rim should scale predictably up to the playback radius limit");
        assertEquals(0.0, outside, 2e-5, "the deformation should return to the terrain outside its rim");
        assertEquals(0.0, GroundCompressionMath.surfaceOffset(0.0, 1.0, 2.50), 0.0);
    }

    @Test
    void debrisIsSeededAndDustAndClodsHaveSeparateLifetimes() {
        double clod = GroundCompressionMath.debrisOpacity(0.6, 77L, 13, 1);
        assertTrue(clod > 0.0);
        assertEquals(clod, GroundCompressionMath.debrisOpacity(0.6, 77L, 13, 1), 0.0);
        assertNotEquals(GroundCompressionMath.debrisLift(0.1, 77L, 13, 1),
                GroundCompressionMath.debrisLift(0.1, 78L, 13, 1));
        assertTrue(GroundCompressionMath.dustOpacity(0.3) > 0.0);
        assertEquals(0.0, GroundCompressionMath.dustOpacity(1.45), 0.0);
        assertEquals(0.0, GroundCompressionMath.debrisOpacity(2.20, 77L, 13, 1), 0.0);
        assertTrue(GroundCompressionMath.debrisLift(0.1, 77L, 13, 1) > 0.0);
        assertEquals(0.0, GroundCompressionMath.debrisLift(2.0, 77L, 13, 1), 0.0);
        for (int station = 0; station < 64; station++) {
            double value = GroundCompressionMath.unit(42L, station, station % 3, 2);
            assertTrue(value >= 0.0 && value < 1.0);
        }
    }

    @Test
    void normalizeAgeScalesRelativeToDefaultTailSeconds() {
        assertEquals(1.23, GroundCompressionMath.normalizeAge(1.23, 2.50), 1e-12);
        // age 0.50 with T=1.0 gives normalized 1.25
        assertEquals(1.25, GroundCompressionMath.normalizeAge(0.50, 1.0), 1e-12);
        // age 2.0 with T=4.0 gives normalized 1.25
        assertEquals(1.25, GroundCompressionMath.normalizeAge(2.0, 4.0), 1e-12);

        assertEquals(0.0, GroundCompressionMath.normalizeAge(-0.1, 4.0), 0.0);
        assertEquals(0.0, GroundCompressionMath.normalizeAge(Double.NaN, 4.0), 0.0);
    }

    @Test
    void surfaceOffsetScalesWithSurfaceReliefScale() {
        double base = GroundCompressionMath.surfaceOffset(0.0, 1.0, 0.10);
        assertEquals(base, GroundCompressionMath.surfaceOffset(0.0, 1.0, 0.10, 1.0), 1e-12);
        assertEquals(0.0, GroundCompressionMath.surfaceOffset(0.0, 1.0, 0.10, 0.0), 1e-12);
        assertEquals(base * 1.5, GroundCompressionMath.surfaceOffset(0.0, 1.0, 0.10, 1.5), 1e-12);
    }

    @Test
    void normalizeAgeRejectsNonPositiveOrNonFiniteRecovery() {
        assertEquals(0.0, GroundCompressionMath.normalizeAge(1.0, 0.0), 0.0);
        assertEquals(0.0, GroundCompressionMath.normalizeAge(0.0, 0.0), 0.0);
        assertEquals(0.0, GroundCompressionMath.normalizeAge(1.0, -1.0), 0.0);
        assertEquals(0.0, GroundCompressionMath.normalizeAge(1.0, Double.NaN), 0.0);
        assertEquals(0.0, GroundCompressionMath.normalizeAge(1.0, Double.POSITIVE_INFINITY), 0.0);
        assertEquals(0.0, GroundCompressionMath.normalizeAge(1.0, Double.NEGATIVE_INFINITY), 0.0);
    }

    @Test
    void normalizeAgeFallsBackToZeroOnOverflow() {
        // Positive subnormal recovery causes division overflow (TAIL_SECONDS / Double.MIN_VALUE -> +Inf)
        // Sanitizer policy must return 0.0 rather than NaN (0 * Inf) or Infinity
        assertEquals(0.0, GroundCompressionMath.normalizeAge(0.0, Double.MIN_VALUE), 0.0);
        assertEquals(0.0, GroundCompressionMath.normalizeAge(1.0, Double.MIN_VALUE), 0.0);

        // Extreme age causing multiplication overflow must fall back to 0.0 rather than Infinity
        assertEquals(0.0, GroundCompressionMath.normalizeAge(Double.MAX_VALUE, 0.1), 0.0);
    }
}
