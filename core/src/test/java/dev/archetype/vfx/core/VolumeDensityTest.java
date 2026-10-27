package dev.archetype.vfx.core;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class VolumeDensityTest {

    @Test
    @DisplayName("O6: Density evaluation with v=0.125, falloffs=0.25, noise=0, opacity=1 yields rho=0.375")
    void testO6DensityEvaluationAndFalloffs() {
        // v = (y + H/2) / H. For H=2, v=0.125 corresponds to y = 0.125 * 2 - 1 = -0.75.
        // baseFalloff = 0.25, topFalloff = 0.25
        // v / baseFalloff = 0.125 / 0.25 = 0.5. smoothstep(0.5) = 0.25 * (3 - 1) = 0.5.
        // (1 - v) / topFalloff = 0.875 / 0.25 = 3.5 -> clamped to 1.0. smoothstep(1.0) = 1.0.
        // noise = 0.0 -> factor = 0.75 + 0.25 * 0 = 0.75.
        // sampleOpacity = 1.0.
        // rho = 1.0 * 0.5 * 1.0 * 0.75 = 0.375.
        double rho = VolumeDensity.combineDensity(1.0, 0.5, 1.0, 0.0f);
        assertEquals(0.375, rho, 1e-15, "combineDensity must yield exactly 0.375 for O6 inputs");

        // Test sampleDensity with SPHERE R=1, H=2, at local (0, -0.75, 0)
        // With noiseScale=2.0, offsets chosen so noise eval is near 0 or we test falloffs with zero falloff
        double sample = VolumeDensity.sampleDensity(
                Model.VolumeFieldShape.SPHERE,
                0.0, -0.75, 0.0,
                1.0, 2.0, 0.0,
                1.0,
                0.25, 0.25,
                2.0,
                0.0, 0.0, 0.0
        );
        // At (0, -0.75, 0): q = (0, -0.75, 0). |q| = 0.75 < 1.0 (inside sphere).
        // bottom = 0.5, top = 1.0. Noise sample is in [-1, 1], factor in [0.5, 1.0].
        // So sample must be in [1.0 * 0.5 * 1.0 * 0.5, 1.0 * 0.5 * 1.0 * 1.0] = [0.25, 0.5].
        org.junit.jupiter.api.Assertions.assertTrue(sample >= 0.25 && sample <= 0.5, "Density must be within noise-bounded range: " + sample);
    }

    @Test
    @DisplayName("O7: Seed derivation and PRNG offsets match independent oracle values")
    void testO7SeedAndOffsetsDerivation() {
        long particleRandomSeed = 499L;
        String componentId = "c";
        int componentHash = componentId.hashCode(); // 99
        assertEquals(99, componentHash);

        long phaseVisit = 7L;

        long seedV = VolumeDensity.deriveSeed(componentHash, phaseVisit, particleRandomSeed);
        assertEquals(0xA9F17971280FD077L, seedV, "seedV must match O7 oracle 0xA9F17971280FD077L");

        double[] offsets = new double[3];
        VolumeDensity.computeOffsets(seedV, offsets, 0);

        assertEquals(60.76909028173438, offsets[0], 1e-12, "offsetX must match O7 oracle");
        assertEquals(82.35320024749387, offsets[1], 1e-12, "offsetY must match O7 oracle");
        assertEquals(171.9700535242977, offsets[2], 1e-12, "offsetZ must match O7 oracle");
    }

    @Test
    @DisplayName("O8: Stateless seed derivation is deterministic and strictly varies with inputs")
    void testO8SeedDeterminismAndVariation() {
        long seed1 = VolumeDensity.deriveSeed(99, 7L, 499L);
        long seed2 = VolumeDensity.deriveSeed(99, 7L, 499L);
        assertEquals(seed1, seed2, "Replay must be bit-identical");

        // Varying phaseVisit
        long seedVisit8 = VolumeDensity.deriveSeed(99, 8L, 499L);
        assertNotEquals(seed1, seedVisit8, "Changing phaseVisit must change seed");

        // Varying componentHash
        long seedCompOther = VolumeDensity.deriveSeed(100, 7L, 499L);
        assertNotEquals(seed1, seedCompOther, "Changing componentId must change seed");

        // Varying particleRandomSeed
        long seedPrsOther = VolumeDensity.deriveSeed(99, 7L, 500L);
        assertNotEquals(seed1, seedPrsOther, "Changing particleRandomSeed must change seed");

        // Offsets reproducibility
        double[] off1 = new double[3];
        double[] off2 = new double[3];
        VolumeDensity.computeOffsets(seed1, off1, 0);
        VolumeDensity.computeOffsets(seed1, off2, 0);
        assertArrayEquals(off1, off2, "Offsets must be bit-identical across runs");
    }

    @Test
    @DisplayName("Outside support or inside hollow cavity evaluates strictly to zero density")
    void testBoundsAndHollowZeroing() {
        // SPHERE R=1, H=2, hollow=0.5
        // Outside sphere: (1.1, 0, 0)
        double outsideSphere = VolumeDensity.sampleDensity(
                Model.VolumeFieldShape.SPHERE,
                1.1, 0.0, 0.0,
                1.0, 2.0, 0.5,
                1.0, 0.15, 0.15, 2.0,
                0.0, 0.0, 0.0
        );
        assertEquals(0.0, outsideSphere, "Outside sphere must evaluate to zero density");

        // Inside hollow: (0.2, 0, 0) -> |q| = 0.2 < 0.5
        double insideSphereHollow = VolumeDensity.sampleDensity(
                Model.VolumeFieldShape.SPHERE,
                0.2, 0.0, 0.0,
                1.0, 2.0, 0.5,
                1.0, 0.15, 0.15, 2.0,
                0.0, 0.0, 0.0
        );
        assertEquals(0.0, insideSphereHollow, "Inside sphere hollow must evaluate to zero density");

        // Inside solid shell: (0.7, 0, 0) -> |q| = 0.7 in [0.5, 1.0]
        double insideSphereShell = VolumeDensity.sampleDensity(
                Model.VolumeFieldShape.SPHERE,
                0.7, 0.0, 0.0,
                1.0, 2.0, 0.5,
                1.0, 0.15, 0.15, 2.0,
                0.0, 0.0, 0.0
        );
        org.junit.jupiter.api.Assertions.assertTrue(insideSphereShell > 0.0, "Inside solid shell must have non-zero density");

        // CYLINDER R=1, H=2, hollow=0.5
        // Outside cylinder radially: (1.2, 0, 0)
        double outsideCylRadial = VolumeDensity.sampleDensity(
                Model.VolumeFieldShape.CYLINDER,
                1.2, 0.0, 0.0,
                1.0, 2.0, 0.5,
                1.0, 0.15, 0.15, 2.0,
                0.0, 0.0, 0.0
        );
        assertEquals(0.0, outsideCylRadial, "Outside cylinder radius must evaluate to zero density");

        // Outside cylinder vertically: (0.0, 1.1, 0.0) -> |y| = 1.1 > H/2=1.0
        double outsideCylVertical = VolumeDensity.sampleDensity(
                Model.VolumeFieldShape.CYLINDER,
                0.0, 1.1, 0.0,
                1.0, 2.0, 0.5,
                1.0, 0.15, 0.15, 2.0,
                0.0, 0.0, 0.0
        );
        assertEquals(0.0, outsideCylVertical, "Outside cylinder height must evaluate to zero density");

        // Inside cylinder hollow: (0.2, 0.5, 0.0) -> radial = 0.2 < 0.5
        double insideCylHollow = VolumeDensity.sampleDensity(
                Model.VolumeFieldShape.CYLINDER,
                0.2, 0.5, 0.0,
                1.0, 2.0, 0.5,
                1.0, 0.15, 0.15, 2.0,
                0.0, 0.0, 0.0
        );
        assertEquals(0.0, insideCylHollow, "Inside cylinder hollow must evaluate to zero density");
    }

    @Test
    @DisplayName("Input validation rejects invalid shapes, opacity outside [0, 1], and non-finite dimensions")
    void testInputValidation() {
        // Unsupported shapes
        assertThrows(IllegalArgumentException.class, () -> VolumeDensity.sampleDensity(
                Model.VolumeFieldShape.CAPSULE, 0, 0, 0, 1, 2, 0, 1, 0.15, 0.15, 2, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> VolumeDensity.sampleDensity(
                Model.VolumeFieldShape.CONE, 0, 0, 0, 1, 2, 0, 1, 0.15, 0.15, 2, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> VolumeDensity.sampleDensity(
                Model.VolumeFieldShape.AURA_SHELL, 0, 0, 0, 1, 2, 0, 1, 0.15, 0.15, 2, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> VolumeDensity.sampleDensity(
                null, 0, 0, 0, 1, 2, 0, 1, 0.15, 0.15, 2, 0, 0, 0));

        // Invalid opacity (< 0 or > 1 or NaN)
        assertThrows(IllegalArgumentException.class, () -> VolumeDensity.sampleDensity(
                Model.VolumeFieldShape.SPHERE, 0, 0, 0, 1, 2, 0, -0.1, 0.15, 0.15, 2, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> VolumeDensity.sampleDensity(
                Model.VolumeFieldShape.SPHERE, 0, 0, 0, 1, 2, 0, 1.1, 0.15, 0.15, 2, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> VolumeDensity.sampleDensity(
                Model.VolumeFieldShape.SPHERE, 0, 0, 0, 1, 2, 0, Double.NaN, 0.15, 0.15, 2, 0, 0, 0));

        // Negative dimensions
        assertThrows(IllegalArgumentException.class, () -> VolumeDensity.sampleDensity(
                Model.VolumeFieldShape.SPHERE, 0, 0, 0, -1, 2, 0, 1, 0.15, 0.15, 2, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> VolumeDensity.sampleDensity(
                Model.VolumeFieldShape.SPHERE, 0, 0, 0, 1, -2, 0, 1, 0.15, 0.15, 2, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> VolumeDensity.sampleDensity(
                Model.VolumeFieldShape.SPHERE, 0, 0, 0, 1, 2, -0.1, 1, 0.15, 0.15, 2, 0, 0, 0));
    }

    @Test
    @DisplayName("Mutation check: combineDensity requires all multiplicative terms")
    void testCombineDensityMutation() {
        // If sampleOpacity is 0.5, bottom is 0.5, top is 0.5, noise is 1.0 (factor 1.0):
        // rho = 0.5 * 0.5 * 0.5 * 1.0 = 0.125
        assertEquals(0.125, VolumeDensity.combineDensity(0.5, 0.5, 0.5, 1.0f), 1e-15);

        // If noise is -1.0 (factor 0.5):
        // rho = 0.5 * 0.5 * 0.5 * 0.5 = 0.0625
        assertEquals(0.0625, VolumeDensity.combineDensity(0.5, 0.5, 0.5, -1.0f), 1e-15);

        // Falloff zero behavior: baseFalloff=0 implies bottom=1.0, topFalloff=0 implies top=1.0
        double atBottomWithZeroFalloff = VolumeDensity.sampleDensity(
                Model.VolumeFieldShape.CYLINDER,
                0.0, -1.0, 0.0,
                1.0, 2.0, 0.0,
                1.0, 0.0, 0.0, 2.0,
                0.0, 0.0, 0.0
        );
        org.junit.jupiter.api.Assertions.assertTrue(atBottomWithZeroFalloff > 0.0, "baseFalloff=0 must not zero density at base");
    }
}
