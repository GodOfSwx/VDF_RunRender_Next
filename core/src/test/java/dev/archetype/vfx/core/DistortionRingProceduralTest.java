package dev.archetype.vfx.core;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Deterministic JUnit 5 test for procedural distortion ring ripple math (Phase 1).
 * Verifies phase wrapping, thickness expansion, cull threshold, and bounding enclosure.
 */
final class DistortionRingProceduralTest {

    @Test
    void testPhaseCalculationAndWrapAtPeriodBoundary() {
        double period = 2.0;

        // Exact start (age = 0)
        assertEquals(0.0, DistortionRingProcedural.phase(0.0, period), 1e-12);

        // Mid-phase
        assertEquals(0.25, DistortionRingProcedural.phase(0.5, period), 1e-12);
        assertEquals(0.5, DistortionRingProcedural.phase(1.0, period), 1e-12);

        // Limit tau -> 1-
        double nearEndAge = 1.999999;
        double tauNearEnd = DistortionRingProcedural.phase(nearEndAge, period);
        assertTrue(tauNearEnd > 0.99999 && tauNearEnd < 1.0, "tau must approach 1.0 from below");

        // Exact period wrap point (age = 2.0 -> wrap to 0.0)
        assertEquals(0.0, DistortionRingProcedural.phase(2.0, period), 1e-12);

        // Multiple period wraps (k = 3 -> age = 6.0)
        assertEquals(0.0, DistortionRingProcedural.phase(6.0, period), 1e-12);
        assertEquals(0.25, DistortionRingProcedural.phase(6.5, period), 1e-12);
    }

    @Test
    void testEffectiveThicknessGrowthAndClamping() {
        double minRadius = 2.0;
        double maxRadius = 12.0;
        double span = maxRadius - minRadius; // 10.0
        double nominalThickness = 0.15 * span; // 1.5

        assertEquals(nominalThickness, DistortionRingProcedural.nominalThickness(minRadius, maxRadius), 1e-12);

        // At tau = 0: outer = inner = minRadius -> effective thickness = 0
        assertEquals(minRadius, DistortionRingProcedural.outerRadius(minRadius, maxRadius, 0.0), 1e-12);
        assertEquals(minRadius, DistortionRingProcedural.innerRadius(minRadius, maxRadius, 0.0), 1e-12);
        assertEquals(0.0, DistortionRingProcedural.effectiveThickness(minRadius, maxRadius, 0.0), 1e-12);

        // At tau = 0.075 (halfway to nominal thickness): thickness = 0.075 * 10 = 0.75
        assertEquals(0.75, DistortionRingProcedural.effectiveThickness(minRadius, maxRadius, 0.075), 1e-12);

        // At tau = 0.15 (reaches nominal thickness): thickness = 1.5
        assertEquals(1.5, DistortionRingProcedural.effectiveThickness(minRadius, maxRadius, 0.15), 1e-12);

        // For tau >= 0.15 (e.g. tau = 0.5 and tau = 0.9): thickness remains constant at 1.5
        assertEquals(1.5, DistortionRingProcedural.effectiveThickness(minRadius, maxRadius, 0.5), 1e-12);
        assertEquals(1.5, DistortionRingProcedural.effectiveThickness(minRadius, maxRadius, 0.9), 1e-12);

        // Inner radius at tau = 0.5: outer = 2 + 0.5*10 = 7.0, inner = 7.0 - 1.5 = 5.5
        assertEquals(7.0, DistortionRingProcedural.outerRadius(minRadius, maxRadius, 0.5), 1e-12);
        assertEquals(5.5, DistortionRingProcedural.innerRadius(minRadius, maxRadius, 0.5), 1e-12);
    }

    @Test
    void testOpticalStrengthAtWrapAndLimit() {
        double maxAlpha = 0.8;
        double opacity = 0.5;
        double peakStrength = maxAlpha * opacity; // 0.4

        // At tau = 0 (wrap point): maximum optical strength
        assertEquals(peakStrength, DistortionRingProcedural.opticalStrength(maxAlpha, opacity, 0.0), 1e-12);

        // Mid-phase (tau = 0.5): linear attenuation
        assertEquals(0.2, DistortionRingProcedural.opticalStrength(maxAlpha, opacity, 0.5), 1e-12);

        // Limit as tau -> 1.0-: approaches 0
        assertEquals(peakStrength * 0.001, DistortionRingProcedural.opticalStrength(maxAlpha, opacity, 0.999), 1e-12);
        assertEquals(0.0, DistortionRingProcedural.opticalStrength(maxAlpha, opacity, 1.0), 1e-12);
    }

    @Test
    void testDegenerateSpanCullingPolicy() {
        // Equal radii (span = 0)
        assertTrue(DistortionRingProcedural.isDegenerateSpan(5.0, 5.0), "span = 0 must be degenerate");

        // Sub-threshold span (e.g. 1e-7 <= 1e-6)
        assertTrue(DistortionRingProcedural.isDegenerateSpan(5.0, 5.00000005), "span <= 1e-6 must be degenerate by cull policy");

        // Valid span
        assertFalse(DistortionRingProcedural.isDegenerateSpan(5.0, 5.01), "span > 1e-6 must not be degenerate");
        assertFalse(DistortionRingProcedural.isDegenerateSpan(1.0, 10.0), "normal span must not be degenerate");
    }

    @Test
    void testBoundingRadiusWithSignedScale() {
        double maxRadius = 8.0;

        // Uniform positive scale
        assertEquals(16.0, DistortionRingProcedural.boundingRadius(maxRadius, 2.0, 2.0, 2.0), 1e-12);

        // Non-uniform signed scale (scaleX = -3.0, scaleY = 1.0, scaleZ = 2.0)
        // Must use max(|scale|) = 3.0
        assertEquals(24.0, DistortionRingProcedural.boundingRadius(maxRadius, -3.0, 1.0, 2.0), 1e-12);

        // Negative scale on all axes
        assertEquals(32.0, DistortionRingProcedural.boundingRadius(maxRadius, -4.0, -1.0, -2.0), 1e-12);
    }
}
