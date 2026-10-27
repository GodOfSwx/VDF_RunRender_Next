package dev.archetype.vfx.core;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class VolumeOpticsTest {

    private static final double CANARY = -999.0;

    @Test
    @DisplayName("O1: Optical integration for homogeneous slab L=2 and L=1 matches exact analytical values")
    void testO1HomogeneousSlabIntegration() {
        double rho = 1.0;
        double absorption = 0.5;
        double emission = 0.2;
        double rgb = 1.0;

        double sigma = absorption * rho;
        double j = emission * rho * rgb;

        double[] out = new double[2];

        // L = 2: tau = 1.0, T = exp(-1) = 0.36787944117144233, E = 0.25284822353142306
        VolumeOptics.integrate(sigma, j, 2.0, out, 0);
        assertEquals(0.36787944117144233, out[0], 1e-15, "Transmittance for L=2 must match O1");
        assertEquals(0.25284822353142306, out[1], 1e-15, "Emission for L=2 must match O1");

        // L = 1: tau = 0.5, T = exp(-0.5) = 0.6065306597126334, E = 0.15738773611494666 (within 1e-15)
        VolumeOptics.integrate(sigma, j, 1.0, out, 0);
        assertEquals(0.6065306597126334, out[0], 1e-15, "Transmittance for L=1 must match O1");
        assertEquals(0.15738773611494664, out[1], 1e-15, "Emission for L=1 must match O1");
    }

    @Test
    @DisplayName("O2: Composition of two L=1 slabs matches single L=2 slab to 1e-14 and preserves near/far order")
    void testO2CompositionMatchesAndPreservesOrder() {
        double sigma = 0.5;
        double j = 0.2;

        double[] outL1 = new double[2];
        VolumeOptics.integrate(sigma, j, 1.0, outL1, 0);

        double[] outComposed = new double[2];
        VolumeOptics.compose(outL1[0], outL1[1], outL1[0], outL1[1], outComposed, 0);

        double[] outL2 = new double[2];
        VolumeOptics.integrate(sigma, j, 2.0, outL2, 0);

        assertEquals(outL2[0], outComposed[0], 1e-14, "Composed transmittance must match L=2 to 1e-14");
        assertEquals(outL2[1], outComposed[1], 1e-14, "Composed emission must match L=2 to 1e-14");

        // Asymmetric sources: near has j=0.4, far has j=0.1
        double[] outNear = new double[2];
        double[] outFar = new double[2];
        VolumeOptics.integrate(sigma, 0.4, 1.0, outNear, 0);
        VolumeOptics.integrate(sigma, 0.1, 1.0, outFar, 0);

        double[] compNearFar = new double[2];
        VolumeOptics.compose(outNear[0], outNear[1], outFar[0], outFar[1], compNearFar, 0);

        double expectedT = outNear[0] * outFar[0];
        double expectedE = outNear[1] + outNear[0] * outFar[1];
        assertEquals(expectedT, compNearFar[0], 1e-15);
        assertEquals(expectedE, compNearFar[1], 1e-15);

        // Reverse order must be distinct when sources differ
        double[] compFarNear = new double[2];
        VolumeOptics.compose(outFar[0], outFar[1], outNear[0], outNear[1], compFarNear, 0);
        org.junit.jupiter.api.Assertions.assertNotEquals(compNearFar[1], compFarNear[1], "Composition must preserve near/far order");
    }

    @Test
    @DisplayName("O3: Limits and edge cases for sigma=0, rho=0, L=0, tiny sigma, and tau overflow")
    void testO3LimitsAndEdgeCases() {
        double[] out = new double[2];

        // sigma=0, j=0.2, L=2 => T=1, E=0.4
        VolumeOptics.integrate(0.0, 0.2, 2.0, out, 0);
        assertEquals(1.0, out[0], 1e-15);
        assertEquals(0.4, out[1], 1e-15);

        // rho=0 (sigma=0, j=0), L=2 => T=1, E=0
        VolumeOptics.integrate(0.0, 0.0, 2.0, out, 0);
        assertEquals(1.0, out[0], 1e-15);
        assertEquals(0.0, out[1], 1e-15);

        // L=0 => T=1, E=0
        VolumeOptics.integrate(0.5, 0.2, 0.0, out, 0);
        assertEquals(1.0, out[0], 1e-15);
        assertEquals(0.0, out[1], 1e-15);

        // Very small sigma (1e-20) does not destroy emission (should be ~ j * L)
        VolumeOptics.integrate(1e-20, 0.2, 2.0, out, 0);
        assertEquals(1.0, out[0], 1e-15);
        assertEquals(0.4, out[1], 1e-14);

        // Huge L=1e308, sigma=0.1, j=8 => T=0, E≈80
        VolumeOptics.integrate(0.1, 8.0, 1e308, out, 0);
        assertEquals(0.0, out[0], 1e-15);
        assertEquals(80.0, out[1], 1e-12);

        // Overflowing tau: sigma=2.0, j=8.0, L=1e308 => tau overflows to +Infinity, T=0, E=j/sigma=4.0
        VolumeOptics.integrate(2.0, 8.0, 1e308, out, 0);
        assertEquals(0.0, out[0], 1e-15);
        assertEquals(4.0, out[1], 1e-12);
    }

    @Test
    @DisplayName("O4: Input validation and failure-before-write preservation of canary buffers")
    void testO4InputValidationAndCanaryPreservation() {
        double[] canary = new double[]{CANARY, CANARY, CANARY, CANARY};

        // Negative sigma
        assertThrows(IllegalArgumentException.class, () -> VolumeOptics.integrate(-0.1, 1.0, 1.0, canary, 1));
        assertEquals(CANARY, canary[1]);

        // NaN sigma
        assertThrows(IllegalArgumentException.class, () -> VolumeOptics.integrate(Double.NaN, 1.0, 1.0, canary, 1));
        assertEquals(CANARY, canary[1]);

        // Infinite sigma
        assertThrows(IllegalArgumentException.class, () -> VolumeOptics.integrate(Double.POSITIVE_INFINITY, 1.0, 1.0, canary, 1));
        assertEquals(CANARY, canary[1]);

        // Negative j
        assertThrows(IllegalArgumentException.class, () -> VolumeOptics.integrate(0.5, -0.2, 1.0, canary, 1));
        assertEquals(CANARY, canary[1]);

        // Negative L
        assertThrows(IllegalArgumentException.class, () -> VolumeOptics.integrate(0.5, 0.2, -1.0, canary, 1));
        assertEquals(CANARY, canary[1]);

        // Invalid output bounds
        assertThrows(IllegalArgumentException.class, () -> VolumeOptics.integrate(0.5, 0.2, 1.0, canary, 3));
        assertThrows(IllegalArgumentException.class, () -> VolumeOptics.integrate(0.5, 0.2, 1.0, null, 0));

        // Transmittance must be in [0, 1]
        assertThrows(IllegalArgumentException.class, () -> VolumeOptics.compose(1.5, 0.2, 0.5, 0.2, canary, 1));
        assertEquals(CANARY, canary[1]);
        assertThrows(IllegalArgumentException.class, () -> VolumeOptics.compose(0.5, 0.2, 2.0, 0.2, canary, 1));
        assertEquals(CANARY, canary[1]);

        // Composition emission overflow with valid T=1.0: E = MAX_VALUE + 1.0 * MAX_VALUE => overflows to +Infinity
        assertThrows(ArithmeticException.class, () -> VolumeOptics.compose(1.0, Double.MAX_VALUE, 1.0, Double.MAX_VALUE, canary, 1));
        assertEquals(CANARY, canary[1]);
        assertEquals(CANARY, canary[2]);
    }

    @Test
    @DisplayName("O9: Homogeneous multi-step composition matches analytic value across 8, 16, 32, 64 steps to 1e-12; linear density matches exp(-0.5)")
    void testO9MultiStepConvergenceAndLinearDensityOracle() {
        double sigma = 0.5;
        double j = 0.2;
        double totalL = 2.0;

        double[] analytic = new double[2];
        VolumeOptics.integrate(sigma, j, totalL, analytic, 0);

        int[] stepCounts = {8, 16, 32, 64};
        for (int steps : stepCounts) {
            double stepL = totalL / steps;
            double[] stepOut = new double[2];
            VolumeOptics.integrate(sigma, j, stepL, stepOut, 0);

            double tAcc = 1.0;
            double eAcc = 0.0;
            double[] comp = new double[2];

            for (int s = 0; s < steps; s++) {
                // Compose from front to back: acc is near, step is far
                VolumeOptics.compose(tAcc, eAcc, stepOut[0], stepOut[1], comp, 0);
                tAcc = comp[0];
                eAcc = comp[1];
            }

            assertEquals(analytic[0], tAcc, 1e-12, "Transmittance for steps=" + steps + " must match analytic to 1e-12");
            assertEquals(analytic[1], eAcc, 1e-12, "Emission for steps=" + steps + " must match analytic to 1e-12");
        }

        // Linear density oracle: rho(z) = z, L=1, sigma(z) = rho(z), j=0
        // Exact integral tau = \int_0^1 z dz = 0.5 => T = exp(-0.5)
        double expectedT = StrictMath.exp(-0.5);
        for (int steps : stepCounts) {
            double dz = 1.0 / steps;
            double tAcc = 1.0;
            double[] stepOut = new double[2];
            double[] comp = new double[2];

            for (int s = 0; s < steps; s++) {
                double zMid = (s + 0.5) * dz;
                double sigmaMid = zMid;
                VolumeOptics.integrate(sigmaMid, 0.0, dz, stepOut, 0);
                VolumeOptics.compose(tAcc, 0.0, stepOut[0], 0.0, comp, 0);
                tAcc = comp[0];
            }
            assertEquals(expectedT, tAcc, 1e-12, "Linear density midpoint integration must match exp(-0.5) for steps=" + steps);
        }
    }

    @Test
    @DisplayName("RGB optical integration and composition matches scalar per-channel results")
    void testRgbIntegrationAndComposition() {
        double sigma = 0.5;
        double jR = 0.2;
        double jG = 0.4;
        double jB = 0.6;
        double L = 2.0;

        double[] outRgb = new double[4];
        VolumeOptics.integrateRgb(sigma, jR, jG, jB, L, outRgb, 0);

        double[] outR = new double[2];
        double[] outG = new double[2];
        double[] outB = new double[2];
        VolumeOptics.integrate(sigma, jR, L, outR, 0);
        VolumeOptics.integrate(sigma, jG, L, outG, 0);
        VolumeOptics.integrate(sigma, jB, L, outB, 0);

        assertEquals(outR[0], outRgb[0], 1e-15);
        assertEquals(outR[1], outRgb[1], 1e-15);
        assertEquals(outG[1], outRgb[2], 1e-15);
        assertEquals(outB[1], outRgb[3], 1e-15);

        // RGB composition
        double[] compRgb = new double[4];
        VolumeOptics.composeRgb(
                outRgb[0], outRgb[1], outRgb[2], outRgb[3],
                outRgb[0], outRgb[1], outRgb[2], outRgb[3],
                compRgb, 0
        );

        double[] compScalarR = new double[2];
        double[] compScalarG = new double[2];
        double[] compScalarB = new double[2];
        VolumeOptics.compose(outR[0], outR[1], outR[0], outR[1], compScalarR, 0);
        VolumeOptics.compose(outG[0], outG[1], outG[0], outG[1], compScalarG, 0);
        VolumeOptics.compose(outB[0], outB[1], outB[0], outB[1], compScalarB, 0);

        assertEquals(compScalarR[0], compRgb[0], 1e-15);
        assertEquals(compScalarR[1], compRgb[1], 1e-15);
        assertEquals(compScalarG[1], compRgb[2], 1e-15);
        assertEquals(compScalarB[1], compRgb[3], 1e-15);
    }
}
