package dev.vdfrunrender.render;

import dev.archetype.vfx.core.wake.AerodynamicSnapshot;
import dev.archetype.vfx.core.wake.ShockRegime;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DisplayName("Aerodynamic Visual Styling & RenderBounds Enclosure Tests")
class AerodynamicStylingRenderTest {

    @Test
    @DisplayName("RenderBounds must enclose visual multipliers scale_radius and scale_length")
    void testRenderBoundsEnclosesVisualMultipliers() {
        var snapshot = new AerodynamicSnapshot(16, 32);
        snapshot.active = true;
        snapshot.projectileAlive = true;
        snapshot.mach = 2.5;
        snapshot.regime = ShockRegime.ATTACHED_CONICAL;
        snapshot.baseRadius = 1.0;
        // Visual multipliers: scale_radius = 2.0, scale_length = 3.0
        snapshot.visualScaleRadius = 2.0;
        snapshot.visualScaleLength = 3.0;
        snapshot.shockApexX = 0; snapshot.shockApexY = 0; snapshot.shockApexZ = 0;
        snapshot.shockDirX = 0; snapshot.shockDirY = 0; snapshot.shockDirZ = 1;

        var bounds = new RenderBounds();
        bounds.reset();
        bounds.accumulateAerodynamicSnapshot(snapshot, 1.0f);

        // Verify bounds cover physical baseRadius * visualScaleRadius = 2.0
        assertTrue(bounds.maxX >= 2.0, "Bounds must enclose visualScaleRadius * physicalRb");
        assertTrue(bounds.minX <= -2.0, "Bounds must enclose negative visualScaleRadius * physicalRb");
    }

    @Test
    @DisplayName("Snapshot copyFrom and clear preserves visual multipliers")
    void testSnapshotPreservesVisualMultipliers() {
        var src = new AerodynamicSnapshot(16, 32);
        src.visualScaleRadius = 1.8;
        src.visualScaleLength = 2.2;
        src.visualRimBrightness = 1.4f;
        src.visualEdgeSharpness = 1.6f;
        src.stylePresetOrdinal = 2;

        var dst = new AerodynamicSnapshot(16, 32);
        dst.copyFrom(src);
        assertEquals(1.8, dst.visualScaleRadius, 1e-9);
        assertEquals(2.2, dst.visualScaleLength, 1e-9);
        assertEquals(1.4f, dst.visualRimBrightness, 1e-6f);
        assertEquals(1.6f, dst.visualEdgeSharpness, 1e-6f);
        assertEquals(2, dst.stylePresetOrdinal);

        dst.clear();
        assertEquals(1.0, dst.visualScaleRadius, 1e-9);
        assertEquals(1.0, dst.visualScaleLength, 1e-9);
        assertEquals(1.0f, dst.visualRimBrightness, 1e-6f);
        assertEquals(1.0f, dst.visualEdgeSharpness, 1e-6f);
        assertEquals(0, dst.stylePresetOrdinal);
    }
}
