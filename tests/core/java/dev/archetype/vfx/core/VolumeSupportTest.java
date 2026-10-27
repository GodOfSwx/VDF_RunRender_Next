package dev.archetype.vfx.core;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VolumeSupportTest {

    private static final double CANARY = -999.0;

    @Test
    @DisplayName("O5: Sphere central ray from outside has L=2, from center has L=1; Cylinder with hollow=0.5 horizontal central ray has total L=1 across 2 intervals")
    void testO5RaySupportIntersections() {
        double[] out = new double[4];

        // 1. SPHERE R=1, H=2: central ray from outside (0, 0, -3) along +Z (0, 0, 1)
        int countSphereOutside = VolumeSupport.intersectRayLocal(
                Model.VolumeFieldShape.SPHERE,
                1.0, 2.0, 0.0,
                0.0, 0.0, -3.0,
                0.0, 0.0, 1.0,
                0.0, 100.0,
                out, 0
        );
        assertEquals(1, countSphereOutside, "Sphere outside central ray must return 1 interval");
        assertEquals(2.0, out[0], 1e-14, "tEnter must be 2.0");
        assertEquals(4.0, out[1], 1e-14, "tExit must be 4.0");
        assertEquals(2.0, out[1] - out[0], 1e-14, "Sphere diameter length must be L=2");

        // 2. SPHERE R=1, H=2: central ray from center (0, 0, 0) along +Z (0, 0, 1), minT=0
        int countSphereCenter = VolumeSupport.intersectRayLocal(
                Model.VolumeFieldShape.SPHERE,
                1.0, 2.0, 0.0,
                0.0, 0.0, 0.0,
                0.0, 0.0, 1.0,
                0.0, 100.0,
                out, 0
        );
        assertEquals(1, countSphereCenter, "Sphere center ray must return 1 interval");
        assertEquals(0.0, out[0], 1e-14, "tEnter must be 0.0 (clipped to minT)");
        assertEquals(1.0, out[1], 1e-14, "tExit must be 1.0");
        assertEquals(1.0, out[1] - out[0], 1e-14, "Ray from center must have length L=1");

        // 3. CYLINDER R=1, H=2, axis Y, hollow=0.5: central horizontal ray (-3, 0, 0) along +X (1, 0, 0)
        int countCylHollow = VolumeSupport.intersectRayLocal(
                Model.VolumeFieldShape.CYLINDER,
                1.0, 2.0, 0.5,
                -3.0, 0.0, 0.0,
                1.0, 0.0, 0.0,
                0.0, 100.0,
                out, 0
        );
        assertEquals(2, countCylHollow, "Cylinder central ray with hollow=0.5 must return 2 intervals");
        assertEquals(2.0, out[0], 1e-14, "First interval tEnter");
        assertEquals(2.5, out[1], 1e-14, "First interval tExit (outer to inner)");
        assertEquals(3.5, out[2], 1e-14, "Second interval tEnter (inner to outer)");
        assertEquals(4.0, out[3], 1e-14, "Second interval tExit");

        double totalL = (out[1] - out[0]) + (out[3] - out[2]);
        assertEquals(1.0, totalL, 1e-14, "Total optical length across hollow cylinder must be L=1");
    }

    @Test
    @DisplayName("P1 Regression: Extreme scale (1e-200, 1, 1) does not falsely treat ray as parallel; Cylinder and Sphere return [0, 1.414213562373095e-200]")
    void testExtremeScaleNormalizationAndNonParallelClassification() {
        double invSqrt2 = 1.0 / Math.sqrt(2.0);
        double expectedExitT = Math.sqrt(2.0) * 1e-200; // 1.414213562373095e-200
        double[] out = new double[4];

        // 1. CYLINDER R=1, H=2, ray at center (0, 0, 0), world dir (1/sqrt(2), 1/sqrt(2), 0), scale (1e-200, 1, 1), clip [0, 1]
        int countCyl = VolumeSupport.intersectRay(
                Model.VolumeFieldShape.CYLINDER,
                1.0, 2.0, 0.0,
                0.0, 0.0, 0.0,
                invSqrt2, invSqrt2, 0.0,
                0.0, 1.0,
                0.0, 0.0, 0.0,
                null,
                1e-200, 1.0, 1.0,
                out, 0
        );
        assertEquals(1, countCyl, "Cylinder must return 1 interval for ray from center");
        assertEquals(0.0, out[0], 1e-214, "tEnter must be 0.0");
        assertEquals(expectedExitT, out[1], 1e-214, "tExit must be sqrt(2) * 1e-200, not 1.0 from false parallel");

        // 2. SPHERE R=1, H=2, same setup
        int countSphere = VolumeSupport.intersectRay(
                Model.VolumeFieldShape.SPHERE,
                1.0, 2.0, 0.0,
                0.0, 0.0, 0.0,
                invSqrt2, invSqrt2, 0.0,
                0.0, 1.0,
                0.0, 0.0, 0.0,
                null,
                1e-200, 1.0, 1.0,
                out, 0
        );
        assertEquals(1, countSphere, "Sphere must return 1 interval for ray from center");
        assertEquals(0.0, out[0], 1e-214, "tEnter must be 0.0");
        assertEquals(expectedExitT, out[1], 1e-214, "tExit must be sqrt(2) * 1e-200");

        // 3. CYLINDER with hollow=0.5 and scale (1e-200, 1, 1): ray from center starts in hollow, exits hollow then exits outer
        int countCylHollow = VolumeSupport.intersectRay(
                Model.VolumeFieldShape.CYLINDER,
                1.0, 2.0, 0.5,
                0.0, 0.0, 0.0,
                invSqrt2, invSqrt2, 0.0,
                0.0, 1.0,
                0.0, 0.0, 0.0,
                null,
                1e-200, 1.0, 1.0,
                out, 0
        );
        assertEquals(1, countCylHollow, "Cylinder hollow from center must return 1 interval");
        assertEquals(0.5 * expectedExitT, out[0], 1e-214, "Enters solid medium when exiting hollow cavity");
        assertEquals(expectedExitT, out[1], 1e-214, "Exits outer cylinder");

        // 4. SPHERE with hollow=0.5 and scale (1e-200, 1, 1)
        int countSphereHollow = VolumeSupport.intersectRay(
                Model.VolumeFieldShape.SPHERE,
                1.0, 2.0, 0.5,
                0.0, 0.0, 0.0,
                invSqrt2, invSqrt2, 0.0,
                0.0, 1.0,
                0.0, 0.0, 0.0,
                null,
                1e-200, 1.0, 1.0,
                out, 0
        );
        assertEquals(1, countSphereHollow, "Sphere hollow from center must return 1 interval");
        assertEquals(0.5 * expectedExitT, out[0], 1e-214);
        assertEquals(expectedExitT, out[1], 1e-214);
    }

    @Test
    @DisplayName("P1 Regression: Truly parallel ray along cylinder axis Y is distinguished from oblique ray")
    void testTrulyParallelCylinderRay() {
        double[] out = new double[4];

        // 1. Parallel ray inside cylinder radius: (0.5, -3.0, 0.0) along (0, 1, 0)
        int countInside = VolumeSupport.intersectRayLocal(
                Model.VolumeFieldShape.CYLINDER,
                1.0, 2.0, 0.0,
                0.5, -3.0, 0.0,
                0.0, 1.0, 0.0,
                0.0, 100.0,
                out, 0
        );
        assertEquals(1, countInside, "Parallel ray inside radius must intersect caps");
        assertEquals(2.0, out[0], 1e-14, "Enters bottom cap at y=-1 (t=2)");
        assertEquals(4.0, out[1], 1e-14, "Exits top cap at y=+1 (t=4)");

        // 2. Parallel ray outside cylinder radius: (1.5, -3.0, 0.0) along (0, 1, 0)
        int countOutside = VolumeSupport.intersectRayLocal(
                Model.VolumeFieldShape.CYLINDER,
                1.0, 2.0, 0.0,
                1.5, -3.0, 0.0,
                0.0, 1.0, 0.0,
                0.0, 100.0,
                out, 0
        );
        assertEquals(0, countOutside, "Parallel ray outside radius must return count=0");
    }

    @Test
    @DisplayName("P1 Regression: Column-major basis orientation matches TransformAssembler; cyclic basis with scale (2,3,4) yields [6,14] and exact AABB")
    void testCyclicBasisAndAsymmetricRotationRegression() {
        double[] cyclicBasis = {
                0.0, 1.0, 0.0,
                0.0, 0.0, 1.0,
                1.0, 0.0, 0.0
        };
        double[] out = new double[4];
        int count = VolumeSupport.intersectRay(
                Model.VolumeFieldShape.SPHERE,
                1.0, 2.0, 0.0,
                -10.0, 0.0, 0.0,
                1.0, 0.0, 0.0,
                0.0, 100.0,
                0.0, 0.0, 0.0,
                cyclicBasis,
                2.0, 3.0, 4.0,
                out, 0
        );
        assertEquals(1, count, "Must intersect scaled rotated sphere");
        assertEquals(6.0, out[0], 1e-14, "tEnter must be exactly 6.0 (not 7.0 from transpose)");
        assertEquals(14.0, out[1], 1e-14, "tExit must be exactly 14.0 (not 13.0 from transpose)");

        double[] aabb = new double[6];
        VolumeSupport.computeWorldAabb(
                0.0, 0.0, 0.0,
                cyclicBasis,
                2.0, 3.0, 4.0,
                1.0, 2.0,
                aabb, 0
        );
        assertEquals(-4.0, aabb[0], 1e-14, "minX must be -4");
        assertEquals(-2.0, aabb[1], 1e-14, "minY must be -2");
        assertEquals(-3.0, aabb[2], 1e-14, "minZ must be -3");
        assertEquals(4.0, aabb[3], 1e-14, "maxX must be 4");
        assertEquals(2.0, aabb[4], 1e-14, "maxY must be 2");
        assertEquals(3.0, aabb[5], 1e-14, "maxZ must be 3");
    }

    @Test
    @DisplayName("P1 Regression: Numerically stable ray intersection prevents catastrophic cancellation on small geometry (R=1e-6)")
    void testSmallGeometryNumericalStability() {
        double[] out = new double[4];
        int count = VolumeSupport.intersectRayLocal(
                Model.VolumeFieldShape.SPHERE,
                1e-6, 2e-6, 0.0,
                0.0, 0.0, -100.0,
                0.0, 0.0, 1.0,
                0.0, 200.0,
                out, 0
        );
        assertEquals(1, count, "Small sphere R=1e-6 must not report miss due to cancellation");
        assertEquals(99.999999, out[0], 1e-6, "tEnter must be ~99.999999");
        assertEquals(100.000001, out[1], 1e-6, "tExit must be ~100.000001");
        assertEquals(2e-6, out[1] - out[0], 1e-12, "Diameter length must be exactly 2e-6");
        assertFalse(Double.isNaN(out[0]) || Double.isNaN(out[1]), "Intervals must never be NaN");
    }

    @Test
    @DisplayName("P2 Regression: computeWorldAabb maintains strict fail-before-write on NaN inputs")
    void testAabbFailBeforeWriteAndValidation() {
        double[] aabbCanary = {CANARY, CANARY, CANARY, CANARY, CANARY, CANARY};

        // originX NaN
        assertThrows(IllegalArgumentException.class, () -> VolumeSupport.computeWorldAabb(
                Double.NaN, 0.0, 0.0, null, 1.0, 1.0, 1.0, 1.0, 2.0, aabbCanary, 0));
        for (double v : aabbCanary) {
            assertEquals(CANARY, v, "Canary buffer must remain untouched on origin NaN");
        }

        // scaleY NaN
        assertThrows(IllegalArgumentException.class, () -> VolumeSupport.computeWorldAabb(
                0.0, 0.0, 0.0, null, 1.0, Double.NaN, 1.0, 1.0, 2.0, aabbCanary, 0));
        for (double v : aabbCanary) {
            assertEquals(CANARY, v, "Canary buffer must remain untouched on scale NaN");
        }

        // basis3x3 contains NaN
        double[] badBasis = {1.0, 0.0, 0.0, 0.0, Double.NaN, 0.0, 0.0, 0.0, 1.0};
        assertThrows(IllegalArgumentException.class, () -> VolumeSupport.computeWorldAabb(
                0.0, 0.0, 0.0, badBasis, 1.0, 1.0, 1.0, 1.0, 2.0, aabbCanary, 0));
        for (double v : aabbCanary) {
            assertEquals(CANARY, v, "Canary buffer must remain untouched on basis NaN");
        }
    }

    @Test
    @DisplayName("O10: World distance conservation under scale, rotation, large coordinates, and signed scale")
    void testO10WorldDistanceConservationAndTransform() {
        double[] out = new double[4];

        // 1. Scale=2 on Sphere R=1: changes world optical length from 2 to 4
        int countScaled = VolumeSupport.intersectRay(
                Model.VolumeFieldShape.SPHERE,
                1.0, 2.0, 0.0,
                0.0, 0.0, -5.0,
                0.0, 0.0, 1.0,
                0.0, 100.0,
                0.0, 0.0, 0.0,
                null,
                2.0, 2.0, 2.0,
                out, 0
        );
        assertEquals(1, countScaled);
        assertEquals(3.0, out[0], 1e-14, "Ray starts at -5, sphere surface at -2 => tEnter=3");
        assertEquals(7.0, out[1], 1e-14, "Sphere back surface at +2 => tExit=7");
        assertEquals(4.0, out[1] - out[0], 1e-14, "Scaled sphere world distance must be 4.0");

        // 2. Large coordinates: camera at (30_000_000.25, 0, 0), origin at (30_000_000.0, 0, 0)
        double[] rot90YColumns = {
                0.0, 0.0, -1.0,
                0.0, 1.0, 0.0,
                1.0, 0.0, 0.0
        };
        int countLarge = VolumeSupport.intersectRay(
                Model.VolumeFieldShape.SPHERE,
                1.0, 2.0, 0.0,
                30_000_000.25, 0.0, 0.0,
                -1.0, 0.0, 0.0,
                0.0, 100.0,
                30_000_000.0, 0.0, 0.0,
                rot90YColumns,
                0.01, 2.0, 3.0,
                out, 0
        );
        assertEquals(1, countLarge);
        assertTrue(out[0] < out[1], "Interval must be well-ordered even at 30M world coordinates");
        assertTrue(Double.isFinite(out[0]) && Double.isFinite(out[1]));

        // 3. Signed scale: negative scale on one axis (e.g. -2 on Y) preserves geometric intersection
        int countSigned = VolumeSupport.intersectRay(
                Model.VolumeFieldShape.CYLINDER,
                1.0, 2.0, 0.0,
                0.0, -3.0, 0.0,
                0.0, 1.0, 0.0,
                0.0, 100.0,
                0.0, 0.0, 0.0,
                null,
                1.0, -2.0, 1.0,
                out, 0
        );
        assertEquals(1, countSigned);
        assertEquals(1.0, out[0], 1e-14, "Cylinder Y extends from -2 to +2 in world space; ray from -3 reaches at t=1");
        assertEquals(5.0, out[1], 1e-14, "Ray exits at t=5");
        assertEquals(4.0, out[1] - out[0], 1e-14, "World height scaled by 2 must be 4.0");
    }

    @Test
    @DisplayName("Cylinder top and bottom caps clip vertical rays correctly")
    void testCylinderCaps() {
        double[] out = new double[4];
        int count = VolumeSupport.intersectRayLocal(
                Model.VolumeFieldShape.CYLINDER,
                1.0, 2.0, 0.0,
                0.0, -3.0, 0.0,
                0.0, 1.0, 0.0,
                0.0, 100.0,
                out, 0
        );
        assertEquals(1, count);
        assertEquals(2.0, out[0], 1e-14, "Enters bottom cap at y=-1 (t=2)");
        assertEquals(4.0, out[1], 1e-14, "Exits top cap at y=+1 (t=4)");
    }

    @Test
    @DisplayName("Ray clipping with minT and maxT trims intervals")
    void testRayClipping() {
        double[] out = new double[4];
        int count = VolumeSupport.intersectRayLocal(
                Model.VolumeFieldShape.SPHERE,
                1.0, 2.0, 0.0,
                0.0, 0.0, -3.0,
                0.0, 0.0, 1.0,
                2.5, 3.5,
                out, 0
        );
        assertEquals(1, count);
        assertEquals(2.5, out[0], 1e-14);
        assertEquals(3.5, out[1], 1e-14);

        int countBefore = VolumeSupport.intersectRayLocal(
                Model.VolumeFieldShape.SPHERE,
                1.0, 2.0, 0.0,
                0.0, 0.0, -3.0,
                0.0, 0.0, 1.0,
                5.0, 10.0,
                out, 0
        );
        assertEquals(0, countBefore);
    }

    @Test
    @DisplayName("World AABB computation encompasses all 8 transformed corners")
    void testWorldAabb() {
        double[] aabb = new double[6];
        VolumeSupport.computeWorldAabb(
                10.0, 20.0, 30.0,
                null,
                2.0, 3.0, 4.0,
                1.0, 2.0,
                aabb, 0
        );
        assertEquals(8.0, aabb[0], 1e-14, "minX");
        assertEquals(17.0, aabb[1], 1e-14, "minY");
        assertEquals(26.0, aabb[2], 1e-14, "minZ");
        assertEquals(12.0, aabb[3], 1e-14, "maxX");
        assertEquals(23.0, aabb[4], 1e-14, "maxY");
        assertEquals(34.0, aabb[5], 1e-14, "maxZ");
    }

    @Test
    @DisplayName("P1 Regression: Scale 1e200 does not underflow direction squared; Sphere and Cylinder return [0, 1]")
    void testLargeScaleDirectionUnderflowPrevention() {
        double[] out = {CANARY, CANARY, CANARY, CANARY};

        // 1. SPHERE R=1, H=2 at origin, world ray (1, 0, 0), scale (1e200, 1, 1), clip [0, 1]
        int countSphere = VolumeSupport.intersectRay(
                Model.VolumeFieldShape.SPHERE,
                1.0, 2.0, 0.0,
                0.0, 0.0, 0.0,
                1.0, 0.0, 0.0,
                0.0, 1.0,
                0.0, 0.0, 0.0,
                null,
                1e200, 1.0, 1.0,
                out, 0
        );
        assertEquals(1, countSphere, "Sphere with scale 1e200 must return 1 interval");
        assertEquals(0.0, out[0], 1e-14, "tEnter must be 0.0");
        assertEquals(1.0, out[1], 1e-14, "tExit must be 1.0 (clipped to maxT)");

        // 2. CYLINDER R=1, H=2 at origin, world ray (1, 0, 0), scale (1e200, 1, 1), clip [0, 1]
        out[0] = CANARY;
        out[1] = CANARY;
        int countCyl = VolumeSupport.intersectRay(
                Model.VolumeFieldShape.CYLINDER,
                1.0, 2.0, 0.0,
                0.0, 0.0, 0.0,
                1.0, 0.0, 0.0,
                0.0, 1.0,
                0.0, 0.0, 0.0,
                null,
                1e200, 1.0, 1.0,
                out, 0
        );
        assertEquals(1, countCyl, "Cylinder with scale 1e200 must return 1 interval");
        assertEquals(0.0, out[0], 1e-14);
        assertEquals(1.0, out[1], 1e-14);

        // 3. Hollow=0.5 on Sphere and Cylinder with scale 1e200: ray from outside (-1.5e200, 0, 0)
        double[] hollowOut = {CANARY, CANARY, CANARY, CANARY};
        int countSphereHollow = VolumeSupport.intersectRay(
                Model.VolumeFieldShape.SPHERE,
                1.0, 2.0, 0.5,
                -1.5e200, 0.0, 0.0,
                1.0, 0.0, 0.0,
                0.0, 3e200,
                0.0, 0.0, 0.0,
                null,
                1e200, 1.0, 1.0,
                hollowOut, 0
        );
        assertEquals(2, countSphereHollow, "Sphere hollow traversed from outside must return 2 intervals");
        assertEquals(0.5e200, hollowOut[0], 1e186);
        assertEquals(1.0e200, hollowOut[1], 1e186);
        assertEquals(2.0e200, hollowOut[2], 1e186);
        assertEquals(2.5e200, hollowOut[3], 1e186);

        // Cylinder hollow traversed from outside
        int countCylHollow = VolumeSupport.intersectRay(
                Model.VolumeFieldShape.CYLINDER,
                1.0, 2.0, 0.5,
                -1.5e200, 0.0, 0.0,
                1.0, 0.0, 0.0,
                0.0, 3e200,
                0.0, 0.0, 0.0,
                null,
                1e200, 1.0, 1.0,
                hollowOut, 0
        );
        assertEquals(2, countCylHollow, "Cylinder hollow traversed from outside must return 2 intervals");
        assertEquals(0.5e200, hollowOut[0], 1e186);
        assertEquals(1.0e200, hollowOut[1], 1e186);
        assertEquals(2.0e200, hollowOut[2], 1e186);
        assertEquals(2.5e200, hollowOut[3], 1e186);
    }

    @Test
    @DisplayName("P1 Regression: Uniform scale 1e-200 with basis=null vs basis=identity yields bit-identical results without determinant underflow")
    void testSmallScaleBasisDecoupledInverseParity() {
        double[] identityBasis = {
                1.0, 0.0, 0.0,
                0.0, 1.0, 0.0,
                0.0, 0.0, 1.0
        };
        double[] outNull = {CANARY, CANARY, CANARY, CANARY};
        double[] outId = {CANARY, CANARY, CANARY, CANARY};

        // 1. SPHERE R=1, H=2, scale (1e-200, 1e-200, 1e-200), ray from center along +X
        int cSphereNull = VolumeSupport.intersectRay(
                Model.VolumeFieldShape.SPHERE, 1.0, 2.0, 0.0,
                0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0,
                0.0, 0.0, 0.0, null, 1e-200, 1e-200, 1e-200, outNull, 0);
        int cSphereId = VolumeSupport.intersectRay(
                Model.VolumeFieldShape.SPHERE, 1.0, 2.0, 0.0,
                0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0,
                0.0, 0.0, 0.0, identityBasis, 1e-200, 1e-200, 1e-200, outId, 0);

        assertEquals(1, cSphereNull);
        assertEquals(1, cSphereId, "basis=identity must not return count=0 due to determinant underflow");
        assertEquals(Double.doubleToRawLongBits(outNull[0]), Double.doubleToRawLongBits(outId[0]), "tEnter must be bit-identical");
        assertEquals(Double.doubleToRawLongBits(outNull[1]), Double.doubleToRawLongBits(outId[1]), "tExit must be bit-identical");
        assertEquals(0.0, outId[0]);
        assertEquals(1e-200, outId[1]);

        // 2. CYLINDER R=1, H=2, scale (1e-200, 1e-200, 1e-200), ray from center along +X
        int cCylNull = VolumeSupport.intersectRay(
                Model.VolumeFieldShape.CYLINDER, 1.0, 2.0, 0.0,
                0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0,
                0.0, 0.0, 0.0, null, 1e-200, 1e-200, 1e-200, outNull, 0);
        int cCylId = VolumeSupport.intersectRay(
                Model.VolumeFieldShape.CYLINDER, 1.0, 2.0, 0.0,
                0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0,
                0.0, 0.0, 0.0, identityBasis, 1e-200, 1e-200, 1e-200, outId, 0);

        assertEquals(1, cCylNull);
        assertEquals(1, cCylId);
        assertEquals(Double.doubleToRawLongBits(outNull[0]), Double.doubleToRawLongBits(outId[0]));
        assertEquals(Double.doubleToRawLongBits(outNull[1]), Double.doubleToRawLongBits(outId[1]));
        assertEquals(0.0, outId[0]);
        assertEquals(1e-200, outId[1]);

        // 3. Hollow=0.5 on Sphere and Cylinder with uniform scale 1e-200
        int cHollowSphereNull = VolumeSupport.intersectRay(
                Model.VolumeFieldShape.SPHERE, 1.0, 2.0, 0.5,
                0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0,
                0.0, 0.0, 0.0, null, 1e-200, 1e-200, 1e-200, outNull, 0);
        int cHollowSphereId = VolumeSupport.intersectRay(
                Model.VolumeFieldShape.SPHERE, 1.0, 2.0, 0.5,
                0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0,
                0.0, 0.0, 0.0, identityBasis, 1e-200, 1e-200, 1e-200, outId, 0);

        assertEquals(1, cHollowSphereNull);
        assertEquals(1, cHollowSphereId);
        assertEquals(Double.doubleToRawLongBits(outNull[0]), Double.doubleToRawLongBits(outId[0]));
        assertEquals(Double.doubleToRawLongBits(outNull[1]), Double.doubleToRawLongBits(outId[1]));
        assertEquals(0.5e-200, outId[0]);
        assertEquals(1.0e-200, outId[1]);

        // 4. Oblique ray (1/sqrt(2), 1/sqrt(2), 0)
        double invSqrt2 = 1.0 / Math.sqrt(2.0);
        int cObliqueNull = VolumeSupport.intersectRay(
                Model.VolumeFieldShape.SPHERE, 1.0, 2.0, 0.0,
                0.0, 0.0, 0.0, invSqrt2, invSqrt2, 0.0, 0.0, 1.0,
                0.0, 0.0, 0.0, null, 1e-200, 1e-200, 1e-200, outNull, 0);
        int cObliqueId = VolumeSupport.intersectRay(
                Model.VolumeFieldShape.SPHERE, 1.0, 2.0, 0.0,
                0.0, 0.0, 0.0, invSqrt2, invSqrt2, 0.0, 0.0, 1.0,
                0.0, 0.0, 0.0, identityBasis, 1e-200, 1e-200, 1e-200, outId, 0);

        assertEquals(1, cObliqueNull);
        assertEquals(1, cObliqueId);
        assertEquals(Double.doubleToRawLongBits(outNull[0]), Double.doubleToRawLongBits(outId[0]));
        assertEquals(Double.doubleToRawLongBits(outNull[1]), Double.doubleToRawLongBits(outId[1]));
    }

    @Test
    @DisplayName("P1/P2 Regression: Large coordinates (1e160) distinguish geometric miss from unrepresentable arithmetic, preserving canary")
    void testLargeCoordinatesDistinguishesGeometricMissFromArithmeticUnrepresentable() {
        double[] canary = {CANARY, CANARY, CANARY, CANARY};

        // 1. Geometric miss on Sphere: ray parallel to Z at x = 10.0 (> R=1.0)
        int countSphereMiss = VolumeSupport.intersectRayLocal(
                Model.VolumeFieldShape.SPHERE,
                1.0, 2.0, 0.0,
                10.0, 0.0, -1e160,
                0.0, 0.0, 1.0,
                0.0, 2e160,
                canary, 0
        );
        assertEquals(0, countSphereMiss, "Ray offset by x=10 misses sphere R=1; must return count=0");
        for (double v : canary) {
            assertEquals(CANARY, v, "Canary buffer must remain untouched on geometric miss");
        }

        // 2. Geometric miss on Cylinder: ray parallel to Y at x = 10.0 (> R=1.0)
        int countCylMiss = VolumeSupport.intersectRayLocal(
                Model.VolumeFieldShape.CYLINDER,
                1.0, 2.0, 0.0,
                10.0, -1e160, 0.0,
                0.0, 1.0, 0.0,
                0.0, 2e160,
                canary, 0
        );
        assertEquals(0, countCylMiss, "Ray offset by x=10 misses cylinder R=1; must return count=0");
        for (double v : canary) {
            assertEquals(CANARY, v, "Canary buffer must remain untouched on cylinder geometric miss");
        }

        // 3. P2 Repro: Sphere ahead of ray outside clip range [0, 1] (origin at z=-1e160, volume at z=0)
        // Ray travels [0, 1] and never reaches sphere; must return count=0 without throwing ArithmeticException
        int countSphereAhead = VolumeSupport.intersectRayLocal(
                Model.VolumeFieldShape.SPHERE,
                1.0, 2.0, 0.0,
                0.0, 0.0, -1e160,
                0.0, 0.0, 1.0,
                0.0, 1.0,
                canary, 0
        );
        assertEquals(0, countSphereAhead, "Sphere at z=0 is beyond maxT=1 for ray starting at -1e160; must return count=0");
        for (double v : canary) {
            assertEquals(CANARY, v, "Canary buffer must remain untouched when sphere is outside clip range");
        }

        // 4. P2 Repro: Sphere behind ray (origin at z=+1e160, direction along +Z, volume at z=0)
        int countSphereBehind = VolumeSupport.intersectRayLocal(
                Model.VolumeFieldShape.SPHERE,
                1.0, 2.0, 0.0,
                0.0, 0.0, 1e160,
                0.0, 0.0, 1.0,
                0.0, 1.0,
                canary, 0
        );
        assertEquals(0, countSphereBehind, "Sphere at z=0 is behind ray origin +1e160; must return count=0");
        for (double v : canary) {
            assertEquals(CANARY, v, "Canary buffer must remain untouched when sphere is behind ray");
        }

        // 5. P2 Repro: Cylinder ahead of ray outside clip range [0, 1] (origin at z=-1e160, volume at z=0)
        int countCylAhead = VolumeSupport.intersectRayLocal(
                Model.VolumeFieldShape.CYLINDER,
                1.0, 2.0, 0.0,
                0.0, 0.0, -1e160,
                0.0, 0.0, 1.0,
                0.0, 1.0,
                canary, 0
        );
        assertEquals(0, countCylAhead, "Cylinder at z=0 is beyond maxT=1 for ray starting at -1e160; must return count=0");
        for (double v : canary) {
            assertEquals(CANARY, v, "Canary buffer must remain untouched when cylinder is outside clip range");
        }

        // 6. P2 Repro: Cylinder behind ray (origin at z=+1e160, direction along +Z, volume at z=0)
        int countCylBehind = VolumeSupport.intersectRayLocal(
                Model.VolumeFieldShape.CYLINDER,
                1.0, 2.0, 0.0,
                0.0, 0.0, 1e160,
                0.0, 0.0, 1.0,
                0.0, 1.0,
                canary, 0
        );
        assertEquals(0, countCylBehind, "Cylinder at z=0 is behind ray origin +1e160; must return count=0");
        for (double v : canary) {
            assertEquals(CANARY, v, "Canary buffer must remain untouched when cylinder is behind ray");
        }

        // 7. P2 Repro: Cylinder vertical along Y ahead of ray (origin at y=-1e160, direction along +Y, clip [0, 1])
        int countCylYAhead = VolumeSupport.intersectRayLocal(
                Model.VolumeFieldShape.CYLINDER,
                1.0, 2.0, 0.0,
                0.0, -1e160, 0.0,
                0.0, 1.0, 0.0,
                0.0, 1.0,
                canary, 0
        );
        assertEquals(0, countCylYAhead, "Cylinder caps at y in [-1, 1] are beyond maxT=1 for ray starting at y=-1e160; must return count=0");
        for (double v : canary) {
            assertEquals(CANARY, v, "Canary buffer must remain untouched when cylinder caps are outside clip range");
        }

        // 8. P2 Repro: Cylinder vertical along Y behind ray (origin at y=+1e160, direction along +Y, clip [0, 1])
        int countCylYBehind = VolumeSupport.intersectRayLocal(
                Model.VolumeFieldShape.CYLINDER,
                1.0, 2.0, 0.0,
                0.0, 1e160, 0.0,
                0.0, 1.0, 0.0,
                0.0, 1.0,
                canary, 0
        );
        assertEquals(0, countCylYBehind, "Cylinder caps at y in [-1, 1] are behind ray origin y=+1e160; must return count=0");
        for (double v : canary) {
            assertEquals(CANARY, v, "Canary buffer must remain untouched when cylinder caps are behind ray");
        }

        // 9. P2 Repro: Horizontal ray at y=2 is outside cylinder height [-1, 1], despite mantle at z=1e160 falling inside clip [0, 2e160]
        int countCylAboveHeight = VolumeSupport.intersectRayLocal(
                Model.VolumeFieldShape.CYLINDER,
                1.0, 2.0, 0.0,
                0.0, 2.0, -1e160,
                0.0, 0.0, 1.0,
                0.0, 2e160,
                canary, 0
        );
        assertEquals(0, countCylAboveHeight, "Ray at y=2 is outside cylinder height [-1, 1]; must return count=0 without throwing ArithmeticException");
        for (double v : canary) {
            assertEquals(CANARY, v, "Canary buffer must remain untouched when ray is outside cylinder height");
        }

        // 10. P2 Repro: Horizontal ray at y=-2 is below cylinder bottom cap, clip [0, 2e160]
        int countCylBelowHeight = VolumeSupport.intersectRayLocal(
                Model.VolumeFieldShape.CYLINDER,
                1.0, 2.0, 0.0,
                0.0, -2.0, -1e160,
                0.0, 0.0, 1.0,
                0.0, 2e160,
                canary, 0
        );
        assertEquals(0, countCylBelowHeight, "Ray at y=-2 is below cylinder bottom cap; must return count=0");
        for (double v : canary) {
            assertEquals(CANARY, v, "Canary buffer must remain untouched when ray is below cylinder bottom cap");
        }

        // 11. Unrepresentable arithmetic on Sphere: ray aimed directly at center from z = -1e160,
        // and clip range [0, 2e160] ENCOMPASSES the intersection around t = 1e160.
        // Intersects mathematically at [1e160 - 1, 1e160 + 1], but deltaU=1 is lost in 53-bit mantissa.
        // Because the unrepresentable intersection falls WITHIN the queried segment [0, 2e160],
        // it must throw ArithmeticException and preserve canary, rather than falsely reporting count=0.
        assertThrows(ArithmeticException.class, () -> VolumeSupport.intersectRayLocal(
                Model.VolumeFieldShape.SPHERE,
                1.0, 2.0, 0.0,
                0.0, 0.0, -1e160,
                0.0, 0.0, 1.0,
                0.0, 2e160,
                canary, 0
        ));
        for (double v : canary) {
            assertEquals(CANARY, v, "Canary buffer must remain untouched on unrepresentable arithmetic");
        }

        // 12. Unrepresentable arithmetic on Cylinder: ray aimed directly at center from z = -1e160, clip [0, 2e160]
        assertThrows(ArithmeticException.class, () -> VolumeSupport.intersectRayLocal(
                Model.VolumeFieldShape.CYLINDER,
                1.0, 2.0, 0.0,
                0.0, 0.0, -1e160,
                0.0, 0.0, 1.0,
                0.0, 2e160,
                canary, 0
        ));
        for (double v : canary) {
            assertEquals(CANARY, v, "Canary buffer must remain untouched on cylinder unrepresentable arithmetic");
        }

        // 13. Unrepresentable arithmetic on Hollow Sphere: clip [0, 2e160]
        assertThrows(ArithmeticException.class, () -> VolumeSupport.intersectRayLocal(
                Model.VolumeFieldShape.SPHERE,
                1.0, 2.0, 0.5,
                0.0, 0.0, -1e160,
                0.0, 0.0, 1.0,
                0.0, 2e160,
                canary, 0
        ));
        for (double v : canary) {
            assertEquals(CANARY, v, "Canary buffer must remain untouched on hollow unrepresentable arithmetic");
        }
    }

    @Test
    @DisplayName("P2 Regression: Cylinder edge/rim tangent contact (tRad=[1,3], tY=[-1,1] => t=1) has measure zero and returns count=0 with canary intact")
    void testCylinderRimTangentContactReturnsZero() {
        double[] canary = {CANARY, CANARY, CANARY, CANARY};

        // 1. Repro: CYLINDER radius=1, height=2, hollow=0, origin=(2,0,0), direction=(-1,1,0), clip=[0,10]
        // Mantle gives [1, 3], Y caps gives [-1, 1] -> touches rim only at t=1, intersection length is 0
        int countTopRim = VolumeSupport.intersectRayLocal(
                Model.VolumeFieldShape.CYLINDER,
                1.0, 2.0, 0.0,
                2.0, 0.0, 0.0,
                -1.0, 1.0, 0.0,
                0.0, 10.0,
                canary, 0
        );
        assertEquals(0, countTopRim, "Tangent contact at top rim (t=1, length=0) must return count=0");
        for (double v : canary) {
            assertEquals(CANARY, v, "Canary buffer must remain untouched on top rim tangent contact");
        }

        // 2. Bottom rim contact: origin=(2,0,0), direction=(-1,-1,0), clip=[0,10]
        int countBottomRim = VolumeSupport.intersectRayLocal(
                Model.VolumeFieldShape.CYLINDER,
                1.0, 2.0, 0.0,
                2.0, 0.0, 0.0,
                -1.0, -1.0, 0.0,
                0.0, 10.0,
                canary, 0
        );
        assertEquals(0, countBottomRim, "Tangent contact at bottom rim (t=1, length=0) must return count=0");
        for (double v : canary) {
            assertEquals(CANARY, v, "Canary buffer must remain untouched on bottom rim tangent contact");
        }

        // 3. Hollow cylinder rim contact: hollow=0.5, same ray
        int countHollowRim = VolumeSupport.intersectRayLocal(
                Model.VolumeFieldShape.CYLINDER,
                1.0, 2.0, 0.5,
                2.0, 0.0, 0.0,
                -1.0, 1.0, 0.0,
                0.0, 10.0,
                canary, 0
        );
        assertEquals(0, countHollowRim, "Tangent contact on hollow cylinder rim must return count=0");
        for (double v : canary) {
            assertEquals(CANARY, v, "Canary buffer must remain untouched on hollow rim tangent contact");
        }
    }

    @Test
    @DisplayName("Input validation rejects invalid shapes, zero directions, and preserves canary buffers")
    void testInputValidationAndCanary() {
        double[] canary = new double[]{CANARY, CANARY, CANARY, CANARY};

        assertThrows(IllegalArgumentException.class, () -> VolumeSupport.intersectRayLocal(
                Model.VolumeFieldShape.SPHERE, 1, 2, 0, 0, 0, 0, 0, 0, 0, 0, 10, canary, 0));
        assertEquals(CANARY, canary[0]);

        assertThrows(IllegalArgumentException.class, () -> VolumeSupport.intersectRayLocal(
                Model.VolumeFieldShape.CAPSULE, 1, 2, 0, 0, 0, 0, 1, 0, 0, 0, 10, canary, 0));

        assertThrows(IllegalArgumentException.class, () -> VolumeSupport.intersectRayLocal(
                Model.VolumeFieldShape.SPHERE, -1, 2, 0, 0, 0, 0, 1, 0, 0, 0, 10, canary, 0));

        assertThrows(IllegalArgumentException.class, () -> VolumeSupport.intersectRayLocal(
                Model.VolumeFieldShape.SPHERE, 1, 2, 0, 0, 0, 0, 1, 0, 0, 5, 2, canary, 0));
    }
}
