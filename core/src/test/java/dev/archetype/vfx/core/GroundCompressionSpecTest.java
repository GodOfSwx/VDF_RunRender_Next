package dev.archetype.vfx.core;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("Ground compression specification contract")
class GroundCompressionSpecTest {

    @Test
    @DisplayName("DEFAULT has expected defaults")
    void defaultSpecValues() {
        GroundCompressionSpec spec = GroundCompressionSpec.DEFAULT;
        assertTrue(spec.enabled());
        assertEquals(1.0, spec.widthScale(), 1e-12);
        assertEquals(1.0, spec.surfaceReliefScale(), 1e-12);
        assertEquals(1.0, spec.opacityScale(), 1e-12);
        assertEquals(2.50, spec.recoverySeconds(), 1e-12);
    }

    @Test
    @DisplayName("Valid custom values and boundary values are accepted")
    void validCustomValues() {
        GroundCompressionSpec custom = new GroundCompressionSpec(false, 1.4, 1.5, 0.8, 4.0);
        assertFalse(custom.enabled());
        assertEquals(1.4, custom.widthScale(), 1e-12);
        assertEquals(1.5, custom.surfaceReliefScale(), 1e-12);
        assertEquals(0.8, custom.opacityScale(), 1e-12);
        assertEquals(4.0, custom.recoverySeconds(), 1e-12);

        // Min boundaries:
        GroundCompressionSpec min = new GroundCompressionSpec(true, 0.5, 0.0, 0.0, 0.10);
        assertEquals(0.5, min.widthScale(), 1e-12);
        assertEquals(0.0, min.surfaceReliefScale(), 1e-12);
        assertEquals(0.0, min.opacityScale(), 1e-12);
        assertEquals(0.10, min.recoverySeconds(), 1e-12);

        // Max boundaries:
        GroundCompressionSpec max = new GroundCompressionSpec(true, 2.0, 2.0, 2.0, 10.0);
        assertEquals(2.0, max.widthScale(), 1e-12);
        assertEquals(2.0, max.surfaceReliefScale(), 1e-12);
        assertEquals(2.0, max.opacityScale(), 1e-12);
        assertEquals(10.0, max.recoverySeconds(), 1e-12);
    }

    @Test
    @DisplayName("Rejects invalid bounds and non-finite values")
    void rejectsInvalidBounds() {
        // width_scale: [0.5, 2.0]
        assertThrows(CoreException.class, () -> new GroundCompressionSpec(true, 0.499, 1.0, 1.0, 2.50));
        assertThrows(CoreException.class, () -> new GroundCompressionSpec(true, 2.001, 1.0, 1.0, 2.50));
        assertThrows(CoreException.class, () -> new GroundCompressionSpec(true, Double.NaN, 1.0, 1.0, 2.50));
        assertThrows(CoreException.class, () -> new GroundCompressionSpec(true, Double.POSITIVE_INFINITY, 1.0, 1.0, 2.50));

        // surface_relief_scale: [0.0, 2.0]
        assertThrows(CoreException.class, () -> new GroundCompressionSpec(true, 1.0, -0.001, 1.0, 2.50));
        assertThrows(CoreException.class, () -> new GroundCompressionSpec(true, 1.0, 2.001, 1.0, 2.50));
        assertThrows(CoreException.class, () -> new GroundCompressionSpec(true, 1.0, Double.NaN, 1.0, 2.50));

        // opacity_scale: [0.0, 2.0]
        assertThrows(CoreException.class, () -> new GroundCompressionSpec(true, 1.0, 1.0, -0.001, 2.50));
        assertThrows(CoreException.class, () -> new GroundCompressionSpec(true, 1.0, 1.0, 2.001, 2.50));
        assertThrows(CoreException.class, () -> new GroundCompressionSpec(true, 1.0, 1.0, Double.NaN, 2.50));

        // recovery_seconds: [0.10, 10.0]
        assertThrows(CoreException.class, () -> new GroundCompressionSpec(true, 1.0, 1.0, 1.0, 0.099));
        assertThrows(CoreException.class, () -> new GroundCompressionSpec(true, 1.0, 1.0, 1.0, 10.001));
        assertThrows(CoreException.class, () -> new GroundCompressionSpec(true, 1.0, 1.0, 1.0, Double.NaN));
    }
}
