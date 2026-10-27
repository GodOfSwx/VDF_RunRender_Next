package dev.archetype.vfx.core;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("Air tunnel specification contract")
class AirTunnelSpecTest {

    @Test
    @DisplayName("DEFAULT has exact ratio expressions, unit scales and Phase 2 defaults")
    void defaultSpecValues() {
        AirTunnelSpec spec = AirTunnelSpec.DEFAULT;
        assertEquals(8, spec.wakeCount());
        assertEquals(0.49 / 0.42, spec.sheathFrontRatio(), 1e-12);
        assertEquals(0.74 / 0.42, spec.sheathRearRatio(), 1e-12);
        assertEquals(1.0, spec.sheathRadiusScale(), 1e-12);
        assertEquals(1.0, spec.sheathOpacityScale(), 1e-12);
        assertEquals(2.0, spec.wakeRadiusStartRatio(), 1e-12);
        assertEquals(2.6, spec.wakeRadiusEndRatio(), 1e-12);
        assertEquals(0.02, spec.wakeExpansionStartSeconds(), 1e-12);
        assertEquals(0.42, spec.wakeExpansionEndSeconds(), 1e-12);
        assertEquals(0.19, spec.wakeFadeStartAfterFlightSeconds(), 1e-12);
        assertEquals(0.53, spec.wakeFadeEndAfterFlightSeconds(), 1e-12);
        assertEquals(GroundCompressionSpec.DEFAULT, spec.ground());
    }

    @Test
    @DisplayName("5-arg constructor delegates to 11 fields and ground with defaults")
    void fiveArgConstructorDelegation() {
        AirTunnelSpec spec = new AirTunnelSpec(5, 1.3, 1.2, 1.1, 0.7);
        assertEquals(5, spec.wakeCount());
        assertEquals(1.3, spec.sheathFrontRatio(), 1e-12);
        assertEquals(1.2, spec.sheathRearRatio(), 1e-12);
        assertEquals(1.1, spec.sheathRadiusScale(), 1e-12);
        assertEquals(0.7, spec.sheathOpacityScale(), 1e-12);
        assertEquals(2.0, spec.wakeRadiusStartRatio(), 1e-12);
        assertEquals(2.6, spec.wakeRadiusEndRatio(), 1e-12);
        assertEquals(0.02, spec.wakeExpansionStartSeconds(), 1e-12);
        assertEquals(0.42, spec.wakeExpansionEndSeconds(), 1e-12);
        assertEquals(0.19, spec.wakeFadeStartAfterFlightSeconds(), 1e-12);
        assertEquals(0.53, spec.wakeFadeEndAfterFlightSeconds(), 1e-12);
        assertEquals(GroundCompressionSpec.DEFAULT, spec.ground());
    }

    @Test
    @DisplayName("11-arg constructor delegates to 12-arg with ground default")
    void elevenArgConstructorDelegation() {
        AirTunnelSpec spec = new AirTunnelSpec(6, 1.2, 1.1, 1.0, 0.9, 1.8, 2.5, 0.03, 0.40, 0.20, 0.50);
        assertEquals(6, spec.wakeCount());
        assertEquals(GroundCompressionSpec.DEFAULT, spec.ground());
    }

    @Test
    @DisplayName("12-arg constructor retains custom ground spec and rejects null ground")
    void twelveArgConstructorGroundSpec() {
        GroundCompressionSpec ground = new GroundCompressionSpec(false, 1.5, 1.2, 0.6, 3.5);
        AirTunnelSpec spec = new AirTunnelSpec(6, 1.2, 1.1, 1.0, 0.9, 1.8, 2.5, 0.03, 0.40, 0.20, 0.50, ground);
        assertEquals(ground, spec.ground());
        assertThrows(NullPointerException.class, () -> new AirTunnelSpec(6, 1.2, 1.1, 1.0, 0.9, 1.8, 2.5, 0.03, 0.40, 0.20, 0.50, null));
    }

    @Test
    @DisplayName("Valid custom values within authoring bounds are accepted")
    void validCustomValues() {
        AirTunnelSpec spec = new AirTunnelSpec(5, 1.3, 1.2, 1.1, 0.7, 1.6, 3.2, 0.0, 0.8, 0.1, 1.1);
        assertEquals(5, spec.wakeCount());
        assertEquals(1.3, spec.sheathFrontRatio(), 1e-12);
        assertEquals(1.2, spec.sheathRearRatio(), 1e-12);
        assertEquals(1.1, spec.sheathRadiusScale(), 1e-12);
        assertEquals(0.7, spec.sheathOpacityScale(), 1e-12);
        assertEquals(1.6, spec.wakeRadiusStartRatio(), 1e-12);
        assertEquals(3.2, spec.wakeRadiusEndRatio(), 1e-12);
        assertEquals(0.0, spec.wakeExpansionStartSeconds(), 1e-12);
        assertEquals(0.8, spec.wakeExpansionEndSeconds(), 1e-12);
        assertEquals(0.1, spec.wakeFadeStartAfterFlightSeconds(), 1e-12);
        assertEquals(1.1, spec.wakeFadeEndAfterFlightSeconds(), 1e-12);

        // Boundary values:
        AirTunnelSpec min = new AirTunnelSpec(2, 0.001, 0.001, 0.001, 0.0, 0.001, 0.001, 0.0, 0.001, 0.0, 0.001);
        assertEquals(2, min.wakeCount());
        assertEquals(0.0, min.sheathOpacityScale(), 1e-12);
        assertEquals(0.001, min.wakeRadiusStartRatio(), 1e-12);
        assertEquals(0.001, min.wakeRadiusEndRatio(), 1e-12);

        AirTunnelSpec max = new AirTunnelSpec(64, 16.0, 16.0, 8.0, 8.0, 8.0, 8.0, 9.999, 10.0, 9.999, 10.0);
        assertEquals(64, max.wakeCount());
        assertEquals(16.0, max.sheathFrontRatio(), 1e-12);
        assertEquals(16.0, max.sheathRearRatio(), 1e-12);
        assertEquals(8.0, max.sheathRadiusScale(), 1e-12);
        assertEquals(8.0, max.sheathOpacityScale(), 1e-12);
        assertEquals(8.0, max.wakeRadiusStartRatio(), 1e-12);
        assertEquals(8.0, max.wakeRadiusEndRatio(), 1e-12);
        assertEquals(9.999, max.wakeExpansionStartSeconds(), 1e-12);
        assertEquals(10.0, max.wakeExpansionEndSeconds(), 1e-12);
        assertEquals(9.999, max.wakeFadeStartAfterFlightSeconds(), 1e-12);
        assertEquals(10.0, max.wakeFadeEndAfterFlightSeconds(), 1e-12);
    }

    @Test
    @DisplayName("Invalid counts, ratios, scales or non-finite numbers are rejected")
    void rejectsInvalidBounds() {
        // wake_count: 2..64
        assertThrows(CoreException.class, () -> new AirTunnelSpec(1, 1.0, 1.0, 1.0, 1.0));
        assertThrows(CoreException.class, () -> new AirTunnelSpec(65, 1.0, 1.0, 1.0, 1.0));

        // sheath_front_ratio: 0 < x <= 16
        assertThrows(CoreException.class, () -> new AirTunnelSpec(8, 0.0, 1.0, 1.0, 1.0));
        assertThrows(CoreException.class, () -> new AirTunnelSpec(8, -1.0, 1.0, 1.0, 1.0));
        assertThrows(CoreException.class, () -> new AirTunnelSpec(8, 16.0001, 1.0, 1.0, 1.0));
        assertThrows(CoreException.class, () -> new AirTunnelSpec(8, Double.NaN, 1.0, 1.0, 1.0));

        // sheath_rear_ratio: 0 < x <= 16
        assertThrows(CoreException.class, () -> new AirTunnelSpec(8, 1.0, 0.0, 1.0, 1.0));
        assertThrows(CoreException.class, () -> new AirTunnelSpec(8, 1.0, -1.0, 1.0, 1.0));
        assertThrows(CoreException.class, () -> new AirTunnelSpec(8, 1.0, 16.0001, 1.0, 1.0));
        assertThrows(CoreException.class, () -> new AirTunnelSpec(8, 1.0, Double.POSITIVE_INFINITY, 1.0, 1.0));

        // sheath_radius_scale: 0 < x <= 8
        assertThrows(CoreException.class, () -> new AirTunnelSpec(8, 1.0, 1.0, 0.0, 1.0));
        assertThrows(CoreException.class, () -> new AirTunnelSpec(8, 1.0, 1.0, -0.5, 1.0));
        assertThrows(CoreException.class, () -> new AirTunnelSpec(8, 1.0, 1.0, 8.0001, 1.0));

        // sheath_opacity_scale: 0 <= x <= 8
        assertThrows(CoreException.class, () -> new AirTunnelSpec(8, 1.0, 1.0, 1.0, -0.0001));
        assertThrows(CoreException.class, () -> new AirTunnelSpec(8, 1.0, 1.0, 1.0, 8.0001));

        // wake_radius_start_ratio: 0 < x <= 8
        assertThrows(CoreException.class, () -> new AirTunnelSpec(8, 1.0, 1.0, 1.0, 1.0, 0.0, 2.6, 0.02, 0.42, 0.19, 0.53));
        assertThrows(CoreException.class, () -> new AirTunnelSpec(8, 1.0, 1.0, 1.0, 1.0, -1.0, 2.6, 0.02, 0.42, 0.19, 0.53));
        assertThrows(CoreException.class, () -> new AirTunnelSpec(8, 1.0, 1.0, 1.0, 1.0, 8.0001, 8.5, 0.02, 0.42, 0.19, 0.53));

        // wake_radius_end_ratio: start <= x <= 8
        assertThrows(CoreException.class, () -> new AirTunnelSpec(8, 1.0, 1.0, 1.0, 1.0, 2.5, 2.4, 0.02, 0.42, 0.19, 0.53));
        assertThrows(CoreException.class, () -> new AirTunnelSpec(8, 1.0, 1.0, 1.0, 1.0, 2.0, 8.0001, 0.02, 0.42, 0.19, 0.53));

        // wake_expansion_start_seconds: 0 <= x < end
        assertThrows(CoreException.class, () -> new AirTunnelSpec(8, 1.0, 1.0, 1.0, 1.0, 2.0, 2.6, -0.01, 0.42, 0.19, 0.53));
        assertThrows(CoreException.class, () -> new AirTunnelSpec(8, 1.0, 1.0, 1.0, 1.0, 2.0, 2.6, 0.42, 0.42, 0.19, 0.53));
        assertThrows(CoreException.class, () -> new AirTunnelSpec(8, 1.0, 1.0, 1.0, 1.0, 2.0, 2.6, 0.50, 0.42, 0.19, 0.53));

        // wake_expansion_end_seconds: start < x <= 10
        assertThrows(CoreException.class, () -> new AirTunnelSpec(8, 1.0, 1.0, 1.0, 1.0, 2.0, 2.6, 0.02, 10.0001, 0.19, 0.53));

        // wake_fade_start_after_flight_seconds: 0 <= x < end
        assertThrows(CoreException.class, () -> new AirTunnelSpec(8, 1.0, 1.0, 1.0, 1.0, 2.0, 2.6, 0.02, 0.42, -0.01, 0.53));
        assertThrows(CoreException.class, () -> new AirTunnelSpec(8, 1.0, 1.0, 1.0, 1.0, 2.0, 2.6, 0.02, 0.42, 0.53, 0.53));
        assertThrows(CoreException.class, () -> new AirTunnelSpec(8, 1.0, 1.0, 1.0, 1.0, 2.0, 2.6, 0.02, 0.42, 0.60, 0.53));

        // wake_fade_end_after_flight_seconds: start < x <= 10
        assertThrows(CoreException.class, () -> new AirTunnelSpec(8, 1.0, 1.0, 1.0, 1.0, 2.0, 2.6, 0.02, 0.42, 0.19, 10.0001));
    }

    @Test
    @DisplayName("Every Phase 2 scalar rejects NaN and both infinities through the typed API")
    void rejectsNonFinitePhaseTwoValues() {
        double[] invalidValues = {Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY};
        for (int field = 0; field < 6; field++) {
            for (double invalid : invalidValues) {
                final int fieldIndex = field;
                assertThrows(CoreException.class, () -> phaseTwoSpecWith(fieldIndex, invalid),
                        "field index " + field + " must reject " + invalid);
            }
        }
    }

    private static AirTunnelSpec phaseTwoSpecWith(int field, double value) {
        double radiusStart = 2.0;
        double radiusEnd = 2.6;
        double expansionStart = 0.02;
        double expansionEnd = 0.42;
        double fadeStart = 0.19;
        double fadeEnd = 0.53;
        switch (field) {
            case 0 -> radiusStart = value;
            case 1 -> radiusEnd = value;
            case 2 -> expansionStart = value;
            case 3 -> expansionEnd = value;
            case 4 -> fadeStart = value;
            case 5 -> fadeEnd = value;
            default -> throw new AssertionError("Unexpected Phase 2 field index: " + field);
        }
        return new AirTunnelSpec(8, 0.49 / 0.42, 0.74 / 0.42, 1.0, 1.0,
                radiusStart, radiusEnd, expansionStart, expansionEnd, fadeStart, fadeEnd);
    }
}
