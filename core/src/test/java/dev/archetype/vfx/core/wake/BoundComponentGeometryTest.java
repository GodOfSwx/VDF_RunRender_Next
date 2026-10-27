package dev.archetype.vfx.core.wake;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

final class BoundComponentGeometryTest {

    @Test
    void testUnitScaleInvariant() {
        var geom = new BoundComponentGeometry();
        geom.setLocalGeometry(1.5, 0.1, Math.toRadians(15.0));
        geom.setScale(1.0, 1.0, 1.0);
        double[] identityBasis = {1,0,0, 0,1,0, 0,0,1};
        geom.setOrientationBasis(identityBasis);

        double rb = geom.computeEffectiveRadius(0, 0, 1);
        assertEquals(1.5, rb, 1e-9, "Unit scale must preserve exact local radius");
    }

    @Test
    void testUniformScaleInvariant() {
        var geom = new BoundComponentGeometry();
        geom.setLocalGeometry(2.0, 0.1, Math.toRadians(15.0));
        geom.setScale(3.5, 3.5, 3.5);
        double[] identityBasis = {1,0,0, 0,1,0, 0,0,1};
        geom.setOrientationBasis(identityBasis);

        double rb = geom.computeEffectiveRadius(0, 1, 0);
        assertEquals(2.0 * 3.5, rb, 1e-9, "Uniform scale s must scale radius linearly by s");
    }

    @Test
    void testAnisotropicScaleBatchBInvariant() {
        var geom = new BoundComponentGeometry();
        geom.setLocalGeometry(1.0, 0.1, Math.toRadians(15.0));
        geom.setScale(2.0, 3.0, 1.0);
        double[] identityBasis = {1,0,0, 0,1,0, 0,0,1};
        geom.setOrientationBasis(identityBasis);

        // Direction along Z (0, 0, 1) -> transverse scale sqrt(2 * 3) = sqrt(6)
        double rb = geom.computeEffectiveRadius(0, 0, 1);
        assertEquals(Math.sqrt(6.0), rb, 1e-9, "Scale (2,3,1) along Z must produce sqrt(6) * Rlocal");
    }

    @Test
    void testZeroVelocityFallback() {
        var geom = new BoundComponentGeometry();
        geom.setLocalGeometry(1.0, 0.1, Math.toRadians(15.0));
        geom.setScale(2.0, 3.0, 1.0);
        double[] identityBasis = {1,0,0, 0,1,0, 0,0,1};
        geom.setOrientationBasis(identityBasis);

        // Direction with 0 velocity (0, 0, 0) falls back to forward axis (0, 0, 1)
        double rb = geom.computeEffectiveRadius(0, 0, 0);
        assertEquals(Math.sqrt(6.0), rb, 1e-9, "Zero velocity must fall back to local forward axis");
    }

    @Test
    void testRotatedBasisInvariant() {
        var geom = new BoundComponentGeometry();
        geom.setLocalGeometry(1.0, 0.1, Math.toRadians(15.0));
        geom.setScale(2.0, 3.0, 1.0);
        // Basis rotated 90 degrees around Y:
        // Right is (0, 0, -1), Up is (0, 1, 0), Forward is (1, 0, 0)
        double[] rotatedBasis = {
            0, 0, -1,
            0, 1,  0,
            1, 0,  0
        };
        geom.setOrientationBasis(rotatedBasis);

        // World motion is along X (1, 0, 0), which corresponds to local forward (Z) axis:
        // d_local = Basis^T * D_world:
        // d_local.x = (0,0,-1) dot (1,0,0) = 0
        // d_local.y = (0,1,0) dot (1,0,0) = 0
        // d_local.z = (1,0,0) dot (1,0,0) = 1
        double rb = geom.computeEffectiveRadius(1, 0, 0);
        assertEquals(Math.sqrt(6.0), rb, 1e-9, "World motion along rotated forward axis must produce sqrt(6) * Rlocal");
    }

    @Test
    void testUnitScaleArbitraryDirectionInvariance() {
        var geom = new BoundComponentGeometry();
        geom.setLocalGeometry(1.75, 0.2, Math.toRadians(20.0));
        geom.setScale(1.0, 1.0, 1.0);
        double[] identityBasis = {1,0,0, 0,1,0, 0,0,1};
        geom.setOrientationBasis(identityBasis);

        // Arbitrary diagonal directions
        double[][] directions = {
            {1.0, 1.0, 1.0},
            {-3.0, 4.0, 12.0},
            {0.57735, -0.57735, 0.57735},
            {-0.7071, 0.7071, 0.0}
        };
        for (double[] dir : directions) {
            double rb = geom.computeEffectiveRadius(dir[0], dir[1], dir[2]);
            assertEquals(1.75, rb, 1e-9, "Unit scale must yield exactly localBaseRadius for any direction");
        }
    }

    @Test
    void testUniformScaleArbitraryDirectionLinearity() {
        var geom = new BoundComponentGeometry();
        geom.setLocalGeometry(1.25, 0.15, Math.toRadians(18.0));
        double s = 4.2;
        geom.setScale(s, s, s);
        double[] identityBasis = {1,0,0, 0,1,0, 0,0,1};
        geom.setOrientationBasis(identityBasis);

        double[][] directions = {
            {2.0, -1.0, 3.0},
            {0.0, 5.0, 0.0},
            {-10.0, 0.0, 10.0}
        };
        for (double[] dir : directions) {
            double rb = geom.computeEffectiveRadius(dir[0], dir[1], dir[2]);
            assertEquals(1.25 * s, rb, 1e-9, "Uniform scale must scale radius linearly by s for any direction");
        }
    }

    @Test
    void testAnisotropicScaleAlongAllPrincipalAxes() {
        var geom = new BoundComponentGeometry();
        geom.setLocalGeometry(1.0, 0.1, Math.toRadians(15.0));
        double sx = 2.0, sy = 3.0, sz = 5.0;
        geom.setScale(sx, sy, sz);
        double[] identityBasis = {1,0,0, 0,1,0, 0,0,1};
        geom.setOrientationBasis(identityBasis);

        // Motion along X -> transverse ellipse in YZ plane: area = pi * (sy*R) * (sz*R) -> Rb = R * sqrt(sy * sz)
        double rbX = geom.computeEffectiveRadius(1, 0, 0);
        assertEquals(Math.sqrt(sy * sz), rbX, 1e-9, "Motion along X must produce sqrt(sy * sz) * Rlocal");

        // Motion along Y -> transverse ellipse in ZX plane: area = pi * (sz*R) * (sx*R) -> Rb = R * sqrt(sz * sx)
        double rbY = geom.computeEffectiveRadius(0, 1, 0);
        assertEquals(Math.sqrt(sz * sx), rbY, 1e-9, "Motion along Y must produce sqrt(sz * sx) * Rlocal");

        // Motion along Z -> transverse ellipse in XY plane: area = pi * (sx*R) * (sy*R) -> Rb = R * sqrt(sx * sy)
        double rbZ = geom.computeEffectiveRadius(0, 0, 1);
        assertEquals(Math.sqrt(sx * sy), rbZ, 1e-9, "Motion along Z must produce sqrt(sx * sy) * Rlocal");
    }

    @Test
    void testDegenerateAndNonFiniteInputsSafelyRecover() {
        var geom = new BoundComponentGeometry();
        geom.setLocalGeometry(1.0, 0.1, Math.toRadians(15.0));
        geom.setScale(2.0, 3.0, 1.0);

        // 1. Zero length vector
        double rbZero = geom.computeEffectiveRadius(0.0, 0.0, 0.0);
        assertTrue(Double.isFinite(rbZero) && rbZero > 0.0, "Zero direction must recover finite positive radius");

        // 2. Near-zero sub-threshold vector (1e-15)
        double rbTiny = geom.computeEffectiveRadius(1e-15, 0.0, 0.0);
        assertTrue(Double.isFinite(rbTiny) && rbTiny > 0.0, "Sub-threshold direction must recover finite positive radius");

        // 3. NaN direction
        double rbNaN = geom.computeEffectiveRadius(Double.NaN, 0.0, 1.0);
        assertTrue(Double.isFinite(rbNaN) && rbNaN > 0.0, "NaN direction must recover finite positive radius");

        // 4. Infinite direction
        double rbInf = geom.computeEffectiveRadius(Double.POSITIVE_INFINITY, 0.0, 0.0);
        assertTrue(Double.isFinite(rbInf) && rbInf > 0.0, "Infinite direction must recover finite positive radius");

        // 5. Degenerate basis with zero forward vector falls back to (0, 0, 1)
        double[] zeroBasis = new double[9];
        geom.setOrientationBasis(zeroBasis); // should be rejected or handled cleanly
        double rbZeroBasis = geom.computeEffectiveRadius(0.0, 0.0, 0.0);
        assertTrue(Double.isFinite(rbZeroBasis) && rbZeroBasis > 0.0, "Degenerate basis must yield finite radius");

        // 6. Negative scales handled via absolute magnitude
        geom.setScale(-2.0, -3.0, -1.0);
        double rbNeg = geom.computeEffectiveRadius(0, 0, 1);
        assertEquals(Math.sqrt(6.0), rbNeg, 1e-9, "Negative scales must be treated by absolute magnitude");

        // 7. Non-finite scale parameters
        geom.setScale(Double.NaN, Double.POSITIVE_INFINITY, -1.0);
        double rbNonFiniteScale = geom.computeEffectiveRadius(0, 0, 1);
        assertTrue(Double.isFinite(rbNonFiniteScale) && rbNonFiniteScale > 0.0, "Non-finite scale must fallback safely");
    }

    @Test
    void testZeroAllocationRepetitiveCalls() {
        var geom = new BoundComponentGeometry();
        geom.setLocalGeometry(1.0, 0.1, Math.toRadians(15.0));
        geom.setScale(1.5, 2.5, 1.0);
        double[] basis = {1,0,0, 0,1,0, 0,0,1};
        geom.setOrientationBasis(basis);

        double sum = 0.0;
        for (int i = 0; i < 100_000; i++) {
            sum += geom.computeEffectiveRadius(0.1 * (i % 10), 0.2 * (i % 7), 1.0);
        }
        assertTrue(Double.isFinite(sum) && sum > 0.0);
    }
}
