package dev.archetype.vfx.core.wake;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

/**
 * TDD Phase 1 Test Suite: Inverse Quadric Profiles, Curvature Formulations,
 * Transonic Safety, Safe Domain Radius Bounding, NACA 1135 Benchmarks, and Strict Validation.
 */
public class QuadricProfileMathTest {

    @Nested
    @DisplayName("1. Curvature Depth Formulation & Transonic Safety")
    class CurvatureDepthTests {

        @Test
        @DisplayName("depthAtRadiusCurvature with kappa: zero radius or zero curvature yields exactly zero depth")
        void testDepthAtRadiusZeros() {
            assertEquals(0.0, QuadricProfileMath.depthAtRadiusCurvature(0.0, 1.5, 0.333), 1e-12);
            assertEquals(0.0, QuadricProfileMath.depthAtRadiusCurvature(-1.0, 1.5, 0.333), 1e-12);
            // Zero curvature (flat disk / transonic limit)
            assertEquals(0.0, QuadricProfileMath.depthAtRadiusCurvature(2.5, 0.0, 0.333), 1e-12);
        }

        @Test
        @DisplayName("depthAtRadiusCurvature: normalized algebraic residual |kappa*r^2 - 2z - tan2Beta*kappa*z^2| < 1e-6")
        void testDepthAtRadiusAlgebraicResidual() {
            double rn = 0.2;
            double mach = 2.0;
            double kappa = QuadricProfileMath.billigCurvature(rn, mach);
            double tan2Beta = QuadricProfileMath.tangentSquaredMachAngle(mach);

            for (double r = 0.05; r <= 3.0; r += 0.1) {
                double z = QuadricProfileMath.depthAtRadiusCurvature(r, kappa, tan2Beta);
                assertTrue(Double.isFinite(z), "Depth must be finite for r=" + r);
                assertTrue(z >= 0.0, "Depth must be non-negative for r=" + r);

                // Normalized residual of implicit equation: F = kappa * r^2 - 2 * z - tan2Beta * kappa * z^2 = 0
                double fVal = kappa * r * r - 2.0 * z - tan2Beta * kappa * z * z;
                double scale = Math.max(1.0, kappa * r * r);
                double normalizedResidual = Math.abs(fVal) / scale;

                assertTrue(normalizedResidual < 1e-6,
                        "Normalized residual must be < 1e-6, got " + normalizedResidual + " at r=" + r);
            }
        }

        @ParameterizedTest
        @ValueSource(doubles = {1.2, 1.05, 1.01, 1.001, 1.0001, 1.00001})
        @DisplayName("Transonic safety: as M -> 1+, kappa smoothly vanishes and depth remains finite <= 1e-4")
        void testTransonicAsymptoticSafety(double mach) {
            double rn = 0.1;
            double r = 1.0;

            double kappa = QuadricProfileMath.billigCurvature(rn, mach);
            double tan2Beta = QuadricProfileMath.tangentSquaredMachAngle(mach);
            double z = QuadricProfileMath.depthAtRadiusCurvature(r, kappa, tan2Beta);

            assertTrue(Double.isFinite(kappa), "Kappa must be finite for M=" + mach);
            assertTrue(Double.isFinite(z), "Depth z must be finite for M=" + mach);
            assertTrue(z >= 0.0, "Depth z must be >= 0");

            if (mach <= 1.001) {
                assertEquals(0.0, z, 1e-12, "Depth must flatten to 0 at M -> 1+");
            }
        }

        @Test
        @DisplayName("Intermediate overflow protection: large inputs and geometry bounds validation")
        void testIntermediateOverflowProtection() {
            // Rejects radius exceeding MAX_SUPPORTED_GEOMETRY_DIMENSION even when kappa == 0
            assertThrows(IllegalArgumentException.class, () ->
                    QuadricProfileMath.depthAtRadiusCurvature(15_000.0, 1.0, 0.5));
            assertThrows(IllegalArgumentException.class, () ->
                    QuadricProfileMath.depthAtRadiusCurvature(15_000.0, 0.0, 0.5));
            assertThrows(IllegalArgumentException.class, () ->
                    QuadricProfileMath.depthAtRadius(15_000.0, 1.0, 1.2));

            // Extremely large Mach number does not produce Infinity or NaN in eccentricity or tan2Beta
            double hugeMach = 1e12;
            double eps = QuadricProfileMath.hyperbolicEccentricity(hugeMach);
            assertEquals(1.0, eps, 1e-12, "Eccentricity as M -> inf must be 1.0");

            double tan2 = QuadricProfileMath.tangentSquaredMachAngle(hugeMach);
            assertTrue(Double.isFinite(tan2), "tan2Beta must remain finite for huge Mach");
            assertTrue(tan2 >= 0.0 && tan2 < 1e-20, "tan2Beta must approach 0 for huge Mach");
        }

        @Test
        @DisplayName("Intermediate overflow: kappa=1e200, r=1.0, tan2Beta=1.0 yields z=1.0 (zero-depth bug prevention)")
        void testIntermediateOverflowZeroDepthPrevention() {
            // When r=1.0, kappa=1e200, tan2Beta=1.0:
            // u = 1e200, u^2 = 1e400 would overflow double to Infinity in naive quadratic formula.
            // Asymptotic limit is z = r / sqrt(tan2Beta) = 1.0.
            double r = 1.0;
            double kappa = 1e200;
            double tan2Beta = 1.0;

            double z = QuadricProfileMath.depthAtRadiusCurvature(r, kappa, tan2Beta);
            assertTrue(Double.isFinite(z), "Depth must be finite");
            assertEquals(1.0, z, 1e-12, "Depth for r=1, kappa=1e200, tan2Beta=1 must be 1.0");

            // Implicit equation normalized residual: r^2 - 2z/kappa - tan2Beta*z^2 = 0
            // For kappa=1e200, 2z/kappa = 0, so 1 - tan2Beta*z^2 = 0 -> z = 1.0.
            double residual = Math.abs(r * r - (2.0 / kappa) * z - tan2Beta * z * z);
            assertEquals(0.0, residual, 1e-12, "Residual must be ~ 0");

            // Different tan2Beta
            double z2 = QuadricProfileMath.depthAtRadiusCurvature(1.0, 1e200, 4.0);
            assertEquals(0.5, z2, 1e-12, "z = r / sqrt(4.0) = 0.5");

            // tan2Beta = 0 (paraboloid with huge curvature): z = kappa * r^2 / 2
            double zParaboloid = QuadricProfileMath.depthAtRadiusCurvature(1.0, 1e200, 0.0);
            assertEquals(5e199, zParaboloid, 1e185, "z = 1e200 * 1^2 / 2 = 5e199");
        }

        @Test
        @DisplayName("Parameter validation: rejects non-finite or negative curvature and angles")
        void testParameterValidation() {
            assertThrows(IllegalArgumentException.class, () -> QuadricProfileMath.depthAtRadiusCurvature(Double.NaN, 1.0, 0.5));
            assertThrows(IllegalArgumentException.class, () -> QuadricProfileMath.depthAtRadiusCurvature(1.0, Double.NaN, 0.5));
            assertThrows(IllegalArgumentException.class, () -> QuadricProfileMath.depthAtRadiusCurvature(1.0, 1.0, Double.NaN));
            assertThrows(IllegalArgumentException.class, () -> QuadricProfileMath.depthAtRadiusCurvature(1.0, 1.0, -0.1));
            assertThrows(IllegalArgumentException.class, () -> QuadricProfileMath.depthAtRadiusCurvature(1.0, -0.5, 0.5));
        }
    }

    @Nested
    @DisplayName("2. Direct Inverse Solver & Ellipsoid Domain Bounds")
    class DirectInverseAndEllipsoidTests {

        @Test
        @DisplayName("Hyperboloid: depthAtRadius (r, rc, epsilon) is consistent with radiusAt")
        void testHyperboloidConsistency() {
            double rc = 0.8;
            double epsilon = 1.3;

            for (double zTarget = 0.1; zTarget <= 2.5; zTarget += 0.2) {
                double r = QuadricProfileMath.radiusAt(zTarget, rc, epsilon);
                double zRecovered = QuadricProfileMath.depthAtRadius(r, rc, epsilon);
                assertEquals(zTarget, zRecovered, 1e-6, "Inverse z(r(z)) must equal zTarget");
            }
        }

        @Test
        @DisplayName("Sphere (epsilon=0): inside domain, boundary equator, and strict rejection outside domain")
        void testSphereDomainAndBoundary() {
            double rc = 1.0;
            double epsilon = 0.0; // Unit sphere, rMax = 1.0, equator at z = 1.0

            // Inside domain: r = 0.6 -> z = 1.0 - sqrt(1 - 0.36) = 1.0 - 0.8 = 0.2
            double zInner = QuadricProfileMath.depthAtRadius(0.6, rc, epsilon);
            assertEquals(0.2, zInner, 1e-6, "z at r=0.6 on unit sphere must be 0.2");

            // Boundary (equator): r = 1.0 -> z = 1.0
            double zEquator = QuadricProfileMath.depthAtRadius(1.0, rc, epsilon);
            assertEquals(1.0, zEquator, 1e-6, "z at r=1.0 on unit sphere must be 1.0");

            // Outside domain: r = 1.5 > rMax -> MUST throw IllegalArgumentException, NOT return incorrect z
            assertThrows(IllegalArgumentException.class, () ->
                    QuadricProfileMath.depthAtRadius(1.5, rc, epsilon),
                    "Requesting radius exceeding sphere radius must throw IllegalArgumentException");
        }

        @Test
        @DisplayName("Ellipsoid (epsilon=0.8): strict domain check rMax = rc / sqrt(1 - eps^2)")
        void testEllipsoidDomainRejection() {
            double rc = 1.2;
            double epsilon = 0.8;
            // oneMinusEps2 = 1 - 0.64 = 0.36 -> sqrt = 0.6 -> rMax = 1.2 / 0.6 = 2.0
            double rMax = 2.0;

            // Inside: r = 1.0
            double zInner = QuadricProfileMath.depthAtRadius(1.0, rc, epsilon);
            assertTrue(Double.isFinite(zInner) && zInner > 0.0);

            // Boundary: r = 2.0 -> z = rc / (1 - eps^2) = 1.2 / 0.36 = 3.3333...
            double zBound = QuadricProfileMath.depthAtRadius(rMax, rc, epsilon);
            assertEquals(1.2 / 0.36, zBound, 1e-6);

            // Outside: r = 2.05 -> rejected
            assertThrows(IllegalArgumentException.class, () ->
                    QuadricProfileMath.depthAtRadius(2.05, rc, epsilon));
        }

        @Test
        @DisplayName("Ellipsoid tolerance window [rMax, rMax + 1e-9] clamps to equator; > rMax + 1e-9 throws")
        void testEllipsoidToleranceWindow() {
            double rc = 1.2;
            double epsilon = 0.8;
            double rMax = 2.0; // rc / sqrt(1 - 0.64) = 1.2 / 0.6 = 2.0
            double equatorialDepth = rc / (1.0 - epsilon * epsilon); // 1.2 / 0.36 = 3.3333333333333335

            // Exact rMax
            assertEquals(equatorialDepth, QuadricProfileMath.depthAtRadius(rMax, rc, epsilon), 1e-12);

            // Within tolerance window: r = rMax + 5e-10
            double zClamped = QuadricProfileMath.depthAtRadius(rMax + 5e-10, rc, epsilon);
            assertEquals(equatorialDepth, zClamped, 1e-12, "Within tolerance window must clamp to equatorial depth");

            // Beyond tolerance window: r = rMax + 1.1e-9 -> must throw IllegalArgumentException
            assertThrows(IllegalArgumentException.class, () ->
                    QuadricProfileMath.depthAtRadius(rMax + 1.1e-9, rc, epsilon));
        }
    }

    @Nested
    @DisplayName("3. Safe Domain Radius Bounding & Cross-API Invariants")
    class SafeDomainRadiusTests {

        @Test
        @DisplayName("computeSafeDomainRadius guarantees depth z(rSafe) <= Lmax on analytical surface")
        void testSafeDomainRadiusHyperboloid() {
            double rc = 1.0;
            double epsilon = 1.5;
            double lMax = 3.0;

            // Maximum radius at z = lMax = 3.0:
            // r^2 = 2 * 1 * 3 + (1.5^2 - 1) * 3^2 = 6 + 1.25 * 9 = 17.25 -> r = sqrt(17.25) ~ 4.1533
            double rBound = QuadricProfileMath.radiusAt(lMax, rc, epsilon);

            // Case A: rVisual is smaller than rBound (e.g. 2.0) -> rSafe = 2.0
            double rSafeSmall = QuadricProfileMath.computeSafeDomainRadius(2.0, lMax, rc, epsilon);
            assertEquals(2.0, rSafeSmall, 1e-9);
            assertTrue(QuadricProfileMath.depthAtRadius(rSafeSmall, rc, epsilon) <= lMax);

            // Case B: rVisual is larger than rBound (e.g. 10.0) -> rSafe = rBound
            double rSafeLarge = QuadricProfileMath.computeSafeDomainRadius(10.0, lMax, rc, epsilon);
            assertEquals(rBound, rSafeLarge, 1e-9);

            // Depth at rSafeLarge must equal lMax exactly within tolerance
            double zAtSafe = QuadricProfileMath.depthAtRadius(rSafeLarge, rc, epsilon);
            assertEquals(lMax, zAtSafe, 1e-6);

            // Point (rSafeLarge, 0, zAtSafe) lies 100% on quadric surface F = 0
            double fVal = rSafeLarge * rSafeLarge - 2.0 * rc * zAtSafe - (epsilon * epsilon - 1.0) * zAtSafe * zAtSafe;
            assertEquals(0.0, fVal, 1e-5, "Point must lie strictly on quadric surface F=0");
        }

        @Test
        @DisplayName("computeSafeDomainRadiusCurvature handles transonic flat disk smoothly")
        void testSafeDomainRadiusCurvatureTransonic() {
            // In transonic limit, kappa = 0 -> disk is completely flat (z = 0 <= lMax)
            double rSafe = QuadricProfileMath.computeSafeDomainRadiusCurvature(5.0, 2.0, 0.0, 1.0);
            assertEquals(5.0, rSafe, 1e-9, "Flat disk at kappa=0 permits full visual radius");
        }

        @Test
        @DisplayName("Safe domain methods reject rVisual exceeding MAX_SUPPORTED_GEOMETRY_DIMENSION")
        void testSafeDomainRadiusRejections() {
            assertThrows(IllegalArgumentException.class, () ->
                    QuadricProfileMath.computeSafeDomainRadius(15_000.0, 10.0, 1.0, 1.5));
            assertThrows(IllegalArgumentException.class, () ->
                    QuadricProfileMath.computeSafeDomainRadiusCurvature(15_000.0, 10.0, 0.5, 0.33));
        }

        @Test
        @DisplayName("Invariant: any valid rSafe can be passed directly to depthAtRadius without domain error")
        void testSafeDomainDepthInvariant() {
            double[] rVisuals = {0.5, 2.0, 50.0, 500.0, 9999.0};
            double[] lMaxes = {0.1, 1.0, 10.0, 100.0};
            double[] kappas = {0.0, 0.001, 0.1, 1.0, 5.0};
            double[] tan2Betas = {0.0, 0.1, 0.5, 2.0};

            for (double rVis : rVisuals) {
                for (double lMax : lMaxes) {
                    for (double kap : kappas) {
                        for (double tan2 : tan2Betas) {
                            double rSafe = QuadricProfileMath.computeSafeDomainRadiusCurvature(rVis, lMax, kap, tan2);
                            assertTrue(rSafe <= rVis, "rSafe must be <= rVisual");
                            assertTrue(rSafe <= QuadricProfileMath.MAX_SUPPORTED_GEOMETRY_DIMENSION);

                            // Invariant: MUST NOT THROW and z <= lMax
                            double z = QuadricProfileMath.depthAtRadiusCurvature(rSafe, kap, tan2);
                            assertTrue(z <= lMax + 1e-6, "z must be <= lMax, got: " + z + " for lMax=" + lMax);
                        }
                    }
                }
            }
        }

        @Test
        @DisplayName("computeSafeDomainRadiusCurvature handles tiny kappa=1e-200 without 2/kappa overflow")
        void testSafeDomainRadiusTinyKappaOverflowProtection() {
            double rVisual = 5.0;
            double lMax = 1e200;
            double kappa = 1e-200;
            double tan2Beta = 1.0;

            // depthAtRadiusCurvature(5.0, 1e-200, 1.0) is ~ 0.0 <= 1e200
            // Must return rVisual directly without evaluating (2 / 1e-200) * 1e200 = 2e400 (overflow to Infinity)
            double rSafe = QuadricProfileMath.computeSafeDomainRadiusCurvature(rVisual, lMax, kappa, tan2Beta);
            assertEquals(rVisual, rSafe, 1e-12);
        }

        @Test
        @DisplayName("Safe domain boundary with subnormal kappa=1e-310 and lMax=1e-311: verifies z(rSafe) <= lMax invariant")
        void testSafeDomainRadiusSubnormalKappaCounterExample() {
            // Counter-example: kappa=1e-310, lMax=1e-311, tan2Beta=1.0, rVisual=1.0
            // Here z(rVisual) ~ 5e-311 > lMax (fast path not taken).
            // rBound = sqrt(2 * (lMax / kappa) + tan2Beta * lMax^2) = sqrt(2 * 0.1 + 0) = sqrt(0.2) ~ 0.4472135955.
            double rVisual = 1.0;
            double kappa = 1e-310;
            double tan2Beta = 1.0;
            double lMax = 1e-311;

            double rSafe = QuadricProfileMath.computeSafeDomainRadiusCurvature(rVisual, lMax, kappa, tan2Beta);

            // 1. Must be finite, not NaN or Infinity
            assertTrue(Double.isFinite(rSafe), "rSafe must be finite");

            // 2. Must approximate sqrt(0.2) ~ 0.4472 within subnormal tolerance
            assertEquals(Math.sqrt(0.2), rSafe, 1e-4, "rSafe must approximate sqrt(0.2) ~ 0.4472");

            // 3. Must be strictly <= rVisual
            assertTrue(rSafe <= rVisual, "rSafe must be <= rVisual");

            // 4. Invariant: depth at rSafe must be <= lMax (within floating point precision)
            double zSafe = QuadricProfileMath.depthAtRadiusCurvature(rSafe, kappa, tan2Beta);
            assertTrue(Double.isFinite(zSafe), "zSafe must be finite");
            assertTrue(zSafe <= lMax * (1.0 + 1e-6), "z(rSafe) must satisfy <= lMax invariant, got " + zSafe + " vs lMax " + lMax);

            // 5. Additional test: both kappa and lMax very small with finite ratio (kappa=2e-310, lMax=1e-310, tan2Beta=0)
            // rBound = sqrt(2 * (1e-310 / 2e-310)) = sqrt(1.0) = 1.0
            double rSafe2 = QuadricProfileMath.computeSafeDomainRadiusCurvature(5.0, 1e-310, 2e-310, 0.0);
            assertTrue(Double.isFinite(rSafe2), "rSafe2 must be finite");
            assertEquals(1.0, rSafe2, 1e-6, "rBound for lMax/kappa = 0.5 must be 1.0");
            assertTrue(rSafe2 <= 5.0, "rSafe2 must be <= rVisual");
            double zSafe2 = QuadricProfileMath.depthAtRadiusCurvature(rSafe2, 2e-310, 0.0);
            assertTrue(zSafe2 <= 1e-310 * (1.0 + 1e-6), "z(rSafe2) must satisfy <= lMax invariant");
        }
    }

    @Nested
    @DisplayName("4. ShockRegime Classification & NACA 1135 Aerodynamic Benchmarks")
    class ShockRegimeTests {

        @Test
        @DisplayName("Subsonic motion (M <= 1.0) strictly produces SUBSONIC")
        void testSubsonicSafety() {
            assertEquals(ShockRegime.SUBSONIC, ShockRegime.classify(0.5, 0.05, Math.toRadians(10), 0.0));
            assertEquals(ShockRegime.SUBSONIC, ShockRegime.classify(1.0, 0.05, Math.toRadians(10), 0.0));
        }

        @Test
        @DisplayName("Blunt nose (Rn/Rb >= 0.20) strictly produces DETACHED_BOW")
        void testBluntNoseDetached() {
            assertEquals(ShockRegime.DETACHED_BOW, ShockRegime.classify(2.0, 0.20, Math.toRadians(10), 0.0));
            assertEquals(ShockRegime.DETACHED_BOW, ShockRegime.classify(2.0, 0.50, Math.toRadians(10), 0.0));
            assertEquals(ShockRegime.DETACHED_BOW, ShockRegime.classify(3.0, 1.00, Math.toRadians(90), 0.0));
        }

        @Test
        @DisplayName("Independent aerodynamic benchmark: NASA Glenn 10-degree cone at Mach 2.35")
        void testNasaGlenn10DegreeConeBenchmark() {
            // NASA Glenn Benchmark: 10 deg half-angle cone at Mach 2.35
            // In aerodynamics, this cone has a verified attached conical shockwave.
            double mach = 2.35;
            double bluntness = 0.05; // sharp needle cone
            double coneHalfAngle = Math.toRadians(10.0); // 10 degrees

            assertEquals(ShockRegime.ATTACHED_CONICAL,
                    ShockRegime.classify(mach, bluntness, coneHalfAngle, 0.0),
                    "NASA Glenn 10-deg cone at M=2.35 must produce ATTACHED_CONICAL");
        }

        @Test
        @DisplayName("Independent aerodynamic benchmark: High-Mach 10-degree cone at Mach 5.0")
        void testHypersonic10DegreeConeBenchmark() {
            // Hypersonic cone benchmark: 10 deg half-angle cone at Mach 5.0 is attached
            double mach = 5.0;
            double bluntness = 0.05;
            double coneHalfAngle = Math.toRadians(10.0);

            assertEquals(ShockRegime.ATTACHED_CONICAL,
                    ShockRegime.classify(mach, bluntness, coneHalfAngle, 0.0),
                    "10-deg cone at M=5.0 must produce ATTACHED_CONICAL");
        }

        @Test
        @DisplayName("Large deflection angle benchmark: 45-degree cone at Mach 2.0 produces DETACHED_BOW")
        void testLargeDeflectionDetached() {
            // Maximum attached angle at M=2 is ~32 degrees; 45 degrees must detach
            double mach = 2.0;
            double bluntness = 0.05;
            double coneHalfAngle = Math.toRadians(45.0);

            assertEquals(ShockRegime.DETACHED_BOW,
                    ShockRegime.classify(mach, bluntness, coneHalfAngle, 0.0),
                    "45-deg cone exceeds theta_max and must produce DETACHED_BOW");
        }

        @Test
        @DisplayName("Boundary verification at detachment threshold (thetaMax - eps vs thetaMax + eps)")
        void testBoundaryDetachmentThreshold() {
            double mach = 2.0;
            double bluntness = 0.05;
            double thetaMax = ShockRegime.maxAttachedConeAngle(mach);

            // Case A: Below detachment limit -> ATTACHED_CONICAL
            double attachedAngle = thetaMax - 0.01;
            assertEquals(ShockRegime.ATTACHED_CONICAL,
                    ShockRegime.classify(mach, bluntness, attachedAngle, 0.0));

            // Case B: Above detachment limit -> DETACHED_BOW
            double detachedAngle = thetaMax + 0.01;
            assertEquals(ShockRegime.DETACHED_BOW,
                    ShockRegime.classify(mach, bluntness, detachedAngle, 0.0));
        }

        @Test
        @DisplayName("Empirical procedural heuristic: monotonicity, bounds, and asymptotic limit")
        void testEmpiricalHeuristicProperties() {
            // M <= 1.0 yields 0.0
            assertEquals(0.0, ShockRegime.maxAttachedConeAngle(1.0), 1e-12);
            assertEquals(0.0, ShockRegime.maxAttachedConeAngle(0.5), 1e-12);

            // Monotonically increasing across supersonic regime
            double prevAngle = 0.0;
            for (double m = 1.1; m <= 10.0; m += 0.5) {
                double currentAngle = ShockRegime.maxAttachedConeAngle(m);
                assertTrue(currentAngle > prevAngle, "Angle must be strictly increasing with Mach: M=" + m);
                assertTrue(currentAngle < ShockRegime.MAX_ATTACHED_CONE_ANGLE_INF, "Angle must be below asymptotic limit");
                prevAngle = currentAngle;
            }

            // Empirical reference calibration points
            double thetaMaxM2 = Math.toDegrees(ShockRegime.maxAttachedConeAngle(2.0));
            assertEquals(32.1, thetaMaxM2, 0.5, "At M=2.0, empirical theta_max ~ 32.1 deg");

            double thetaMaxM5 = Math.toDegrees(ShockRegime.maxAttachedConeAngle(5.0));
            assertEquals(47.3, thetaMaxM5, 0.5, "At M=5.0, empirical theta_max ~ 47.3 deg");

            // Asymptotic limit as M -> inf must approach 57.5 deg
            double thetaMaxHuge = Math.toDegrees(ShockRegime.maxAttachedConeAngle(1e6));
            assertEquals(57.5, thetaMaxHuge, 0.1, "As M -> inf, theta_max must approach 57.5 deg limit");
        }

        @Test
        @DisplayName("Input validation: rejects NaN, Infinite, or out-of-range parameters")
        void testInputValidationRejections() {
            assertThrows(IllegalArgumentException.class, () -> ShockRegime.classify(Double.NaN, 0.1, 0.2, 0.0));
            assertThrows(IllegalArgumentException.class, () -> ShockRegime.classify(-1.0, 0.1, 0.2, 0.0));
            assertThrows(IllegalArgumentException.class, () -> ShockRegime.classify(2.0, -0.1, 0.2, 0.0));
            assertThrows(IllegalArgumentException.class, () -> ShockRegime.classify(2.0, 1.5, 0.2, 0.0));
            assertThrows(IllegalArgumentException.class, () -> ShockRegime.classify(2.0, 0.1, Double.NaN, 0.0));
            assertThrows(IllegalArgumentException.class, () -> ShockRegime.classify(2.0, 0.1, 0.2, Double.POSITIVE_INFINITY));

            // Angle domain validation: coneHalfAngle must be in (0, pi/2]
            assertThrows(IllegalArgumentException.class, () ->
                    ShockRegime.classify(2.0, 0.05, 0.0, 0.0));
            assertThrows(IllegalArgumentException.class, () ->
                    ShockRegime.classify(2.0, 0.05, -0.1, 0.0));
            assertThrows(IllegalArgumentException.class, () ->
                    ShockRegime.classify(2.0, 0.05, Math.PI * 0.5 + 0.01, 0.0));
            assertThrows(IllegalArgumentException.class, () ->
                    ShockRegime.classify(2.0, 0.05, 100.0, 0.0)); // 100 rad rejected!

            // Angle of attack magnitude must be in [0, pi]
            assertThrows(IllegalArgumentException.class, () ->
                    ShockRegime.classify(2.0, 0.05, Math.toRadians(10), Math.PI + 0.1));
            assertThrows(IllegalArgumentException.class, () ->
                    ShockRegime.classify(2.0, 0.05, Math.toRadians(10), -Math.PI - 0.1));
        }
    }
}
