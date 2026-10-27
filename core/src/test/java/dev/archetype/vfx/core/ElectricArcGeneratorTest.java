package dev.archetype.vfx.core;

import dev.archetype.vfx.core.Model.ElectricArcDistribution;
import dev.archetype.vfx.core.Model.ElectricArcFieldGeometry;
import dev.archetype.vfx.core.playback.ElectricArcBuffer;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

public class ElectricArcGeneratorTest {

    private static final double EPSILON = 1e-12;

    @Test
    void testOracleO1_HandCalculatedExactCoordinates() {
        ElectricArcFieldGeometry spec = new ElectricArcFieldGeometry(
                ElectricArcDistribution.SPHERE,
                1,      // arcCount
                2,      // segments
                1.0,    // minRadius
                2.0,    // maxRadius
                0.02,   // width
                2.0,    // glowWidth
                0.5,    // coreRatio
                0.2,    // jitter
                0.0,    // forkChance
                0.0,    // pulseFrequency
                499L,   // seed
                false,  // surfaceFollow
                1.35    // surfaceSpan
        );

        ElectricArcBuffer buffer = new ElectricArcBuffer();
        String compId = "nexus";
        long compHash = compId.hashCode();
        long phaseVisit = 1L;
        long effectSeed = 0L;
        double age = 0.0;

        ElectricArcGenerator.generate(buffer, spec, age, effectSeed, phaseVisit, compHash);

        assertEquals(3, buffer.totalNodes, "S=2 should produce 3 nodes");
        assertEquals(1, buffer.totalStrips, "forkChance=0 should produce 1 strip");
        assertEquals(3, buffer.stripNodeCount[0]);

        // Hand-calculated expected values from Section 5.2 Oracle O1
        double expP0x = -0.26589516318148150;
        double expP0y = -0.96379918922543960;
        double expP0z = -0.01977081295947644;

        double expP1x = -0.49790271505828280;
        double expP1y = -1.41678034139051580;
        double expP1z = -0.10714440487078059;

        double expP2x = -0.53179032636296300;
        double expP2y = -1.92759837845087920;
        double expP2z = -0.03954162591895287;

        assertEquals(expP0x, buffer.x[0], EPSILON, "P0.x mismatch");
        assertEquals(expP0y, buffer.y[0], EPSILON, "P0.y mismatch");
        assertEquals(expP0z, buffer.z[0], EPSILON, "P0.z mismatch");

        assertEquals(expP1x, buffer.x[1], EPSILON, "P1.x mismatch");
        assertEquals(expP1y, buffer.y[1], EPSILON, "P1.y mismatch");
        assertEquals(expP1z, buffer.z[1], EPSILON, "P1.z mismatch");

        assertEquals(expP2x, buffer.x[2], EPSILON, "P2.x mismatch");
        assertEquals(expP2y, buffer.y[2], EPSILON, "P2.y mismatch");
        assertEquals(expP2z, buffer.z[2], EPSILON, "P2.z mismatch");

        // Radius checks
        double r0 = Math.sqrt(buffer.x[0] * buffer.x[0] + buffer.y[0] * buffer.y[0] + buffer.z[0] * buffer.z[0]);
        double r2 = Math.sqrt(buffer.x[2] * buffer.x[2] + buffer.y[2] * buffer.y[2] + buffer.z[2] * buffer.z[2]);
        assertEquals(1.0, r0, EPSILON, "P0 must be on sphere of radius 1.0");
        assertEquals(2.0, r2, EPSILON, "P2 must be on sphere of radius 2.0");
    }

    @Test
    void testOracleO2_PulseLifecycleBoundary() {
        ElectricArcFieldGeometry spec = new ElectricArcFieldGeometry(
                ElectricArcDistribution.SPHERE, 1, 4, 1.0, 2.0, 0.02, 2.0, 0.5,
                0.2, 0.0, 10.0, 499L, false, 1.35
        );
        ElectricArcBuffer bufA = new ElectricArcBuffer();
        ElectricArcBuffer bufB = new ElectricArcBuffer();
        ElectricArcBuffer bufC = new ElectricArcBuffer();

        // t = 0.05s -> tau = 0.5 -> sin(pi * 0.5) = 1.0
        ElectricArcGenerator.generate(bufA, spec, 0.05, 0L, 1L, 12345L);
        assertEquals(1.0, bufA.alpha[0], 1e-6, "Pulse peak should have alpha 1.0");

        // t = 0.099999s -> tau ~ 1.0 -> sin(pi * 0.99999) ~ 3.14e-5
        ElectricArcGenerator.generate(bufB, spec, 0.099999, 0L, 1L, 12345L);
        assertTrue(bufB.alpha[0] < 0.001, "Pulse near end of cycle should be near zero");

        // t = 0.100001s -> k_pulse = 1 (new strike!)
        ElectricArcGenerator.generate(bufC, spec, 0.100001, 0L, 1L, 12345L);
        // Position of node 1 in cycle 0 vs cycle 1 must be distinct (new strike shape)
        assertNotEquals(Double.doubleToLongBits(bufA.x[1]), Double.doubleToLongBits(bufC.x[1]),
                "New pulse cycle must produce a new strike shape");
    }

    @Test
    void testOracleO3_ForkChance0vs1_And_Segments123() {
        ElectricArcBuffer buffer = new ElectricArcBuffer();

        // 1. S = 1: S_fork = floor(1/2) = 0 -> no fork even if forkChance = 1.0
        ElectricArcFieldGeometry specS1 = new ElectricArcFieldGeometry(
                ElectricArcDistribution.SPHERE, 1, 1, 1.0, 2.0, 0.02, 2.0, 0.5,
                0.2, 1.0, 0.0, 499L, false, 1.35
        );
        ElectricArcGenerator.generate(buffer, specS1, 0.0, 0L, 1L, 100L);
        assertEquals(2, buffer.totalNodes, "S=1 must produce 2 nodes");
        assertEquals(1, buffer.totalStrips, "S=1 must have 0 forks");

        // 2. S = 2, forkChance = 0.0 -> S_fork = 1, but inactive
        ElectricArcFieldGeometry specS2_noFork = new ElectricArcFieldGeometry(
                ElectricArcDistribution.SPHERE, 1, 2, 1.0, 2.0, 0.02, 2.0, 0.5,
                0.2, 0.0, 0.0, 499L, false, 1.35
        );
        ElectricArcGenerator.generate(buffer, specS2_noFork, 0.0, 0L, 1L, 100L);
        assertEquals(3, buffer.totalNodes);
        assertEquals(1, buffer.totalStrips);

        // 3. S = 2, forkChance = 1.0 -> S_fork = 1, active fork branching from node 1
        ElectricArcFieldGeometry specS2_fork = new ElectricArcFieldGeometry(
                ElectricArcDistribution.SPHERE, 1, 2, 1.0, 2.0, 0.02, 2.0, 0.5,
                0.2, 1.0, 0.0, 499L, false, 1.35
        );
        ElectricArcGenerator.generate(buffer, specS2_fork, 0.0, 0L, 1L, 100L);
        assertEquals(3 + 2, buffer.totalNodes, "S=2 with fork has 3 main nodes + 2 fork nodes (root + tip)");
        assertEquals(2, buffer.totalStrips, "Must have 2 strips (1 main, 1 fork)");
        assertTrue(buffer.isFork[1], "Second strip must be fork");
        assertEquals(1, buffer.parentNodeIndex[1], "Fork junction must be node 1");

        // 4. S = 3, forkChance = 1.0 -> S_fork = 1, fork from node 1 or 2
        ElectricArcFieldGeometry specS3_fork = new ElectricArcFieldGeometry(
                ElectricArcDistribution.SPHERE, 1, 3, 1.0, 2.0, 0.02, 2.0, 0.5,
                0.2, 1.0, 0.0, 499L, false, 1.35
        );
        ElectricArcGenerator.generate(buffer, specS3_fork, 0.0, 0L, 1L, 100L);
        assertEquals(4 + 2, buffer.totalNodes, "S=3 with fork has 4 main nodes + 2 fork nodes (root + tip)");
        assertEquals(2, buffer.totalStrips);
        int parentIdx = buffer.parentNodeIndex[1];
        assertTrue(parentIdx == 1 || parentIdx == 2, "Fork parent for S=3 must be 1 or 2: " + parentIdx);
    }

    @Test
    void testOracleO4_VectorZeroFallback() {
        // 1. Direct package-private computeBasis test with zero vector
        double[] basis = new double[9];
        ElectricArcGenerator.computeBasis(0.0, 0.0, 0.0, basis);
        assertEquals(0.0, basis[0], EPSILON);
        assertEquals(1.0, basis[1], EPSILON); // T = (0, 1, 0)
        assertEquals(0.0, basis[2], EPSILON);
        assertFalse(Double.isNaN(basis[0]) || Double.isNaN(basis[1]) || Double.isNaN(basis[2]));

        // 2. Valid geometry with maxRadius = Math.nextUp(minRadius)
        double minR = 1.0;
        double maxR = Math.nextUp(minR);
        ElectricArcFieldGeometry specTiny = new ElectricArcFieldGeometry(
                ElectricArcDistribution.SPHERE, 1, 2, minR, maxR, 0.02, 2.0, 0.5,
                0.0, 0.0, 0.0, 499L, false, 1.35
        );
        ElectricArcBuffer buffer = new ElectricArcBuffer();
        assertDoesNotThrow(() -> ElectricArcGenerator.generate(buffer, specTiny, 0.0, 0L, 1L, 1L));
        for (int i = 0; i < buffer.totalNodes; i++) {
            assertFalse(Double.isNaN(buffer.x[i]));
            assertFalse(Double.isNaN(buffer.y[i]));
            assertFalse(Double.isNaN(buffer.z[i]));
        }
    }

    @Test
    void testOracleO5_SameVmReplayParity_ReusingBuffer() {
        ElectricArcFieldGeometry spec = new ElectricArcFieldGeometry(
                ElectricArcDistribution.SPHERE, 4, 8, 0.5, 2.5, 0.01, 3.0, 0.4,
                0.3, 0.5, 8.0, 9999L, false, 1.35
        );
        ElectricArcBuffer buffer = new ElectricArcBuffer();

        ElectricArcGenerator.generate(buffer, spec, 1.25, 1234567L, 2L, 987654L);
        int n1 = buffer.totalNodes;
        int s1 = buffer.totalStrips;
        long[] xBits = new long[n1];
        long[] yBits = new long[n1];
        long[] zBits = new long[n1];
        long[] aBits = new long[n1];
        for (int i = 0; i < n1; i++) {
            xBits[i] = Double.doubleToLongBits(buffer.x[i]);
            yBits[i] = Double.doubleToLongBits(buffer.y[i]);
            zBits[i] = Double.doubleToLongBits(buffer.z[i]);
            aBits[i] = Double.doubleToLongBits(buffer.alpha[i]);
        }

        // Generate again into the same buffer instance
        ElectricArcGenerator.generate(buffer, spec, 1.25, 1234567L, 2L, 987654L);
        assertEquals(n1, buffer.totalNodes);
        assertEquals(s1, buffer.totalStrips);
        for (int i = 0; i < n1; i++) {
            assertEquals(xBits[i], Double.doubleToLongBits(buffer.x[i]), "x bit mismatch at " + i);
            assertEquals(yBits[i], Double.doubleToLongBits(buffer.y[i]), "y bit mismatch at " + i);
            assertEquals(zBits[i], Double.doubleToLongBits(buffer.z[i]), "z bit mismatch at " + i);
            assertEquals(aBits[i], Double.doubleToLongBits(buffer.alpha[i]), "alpha bit mismatch at " + i);
        }
    }

    @Test
    void testSurfaceFollow_SurfaceSpanBoundaryLimits_PiAnd2Pi() {
        ElectricArcBuffer buffer = new ElectricArcBuffer();

        // 1. span = PI
        ElectricArcFieldGeometry specPi = new ElectricArcFieldGeometry(
                ElectricArcDistribution.SPHERE, 2, 8, 0.5, 2.0, 0.01, 2.0, 0.5,
                0.2, 0.5, 0.0, 499L, true, Math.PI
        );
        assertDoesNotThrow(() -> ElectricArcGenerator.generate(buffer, specPi, 0.0, 0L, 1L, 1L));
        for (int i = 0; i < buffer.totalNodes; i++) {
            double r = Math.sqrt(buffer.x[i] * buffer.x[i] + buffer.y[i] * buffer.y[i] + buffer.z[i] * buffer.z[i]);
            assertEquals(2.0, r, EPSILON, "All surface-follow nodes must lie on sphere radius at span PI");
        }

        // 2. span = 2*PI
        ElectricArcFieldGeometry spec2Pi = new ElectricArcFieldGeometry(
                ElectricArcDistribution.SPHERE, 2, 8, 0.5, 2.0, 0.01, 2.0, 0.5,
                0.2, 0.5, 0.0, 499L, true, 2.0 * Math.PI
        );
        assertDoesNotThrow(() -> ElectricArcGenerator.generate(buffer, spec2Pi, 0.0, 0L, 1L, 1L));
        for (int i = 0; i < buffer.totalNodes; i++) {
            double r = Math.sqrt(buffer.x[i] * buffer.x[i] + buffer.y[i] * buffer.y[i] + buffer.z[i] * buffer.z[i]);
            assertEquals(2.0, r, EPSILON, "All surface-follow nodes must lie on sphere radius at span 2*PI");
        }
    }

    @Test
    void testSurfaceFollow_DirectAnglePiAnd2Pi_SafeNoDivisionByZero() {
        double maxR = 2.0;
        double dStartX = 1.0, dStartY = 0.0, dStartZ = 0.0;
        double tx = 0.0, ty = 1.0, tz = 0.0;
        double[] outX = new double[1];
        double[] outY = new double[1];
        double[] outZ = new double[1];

        // 1. Exact deltaTheta = PI (180 degrees)
        double deltaThetaPi = Math.PI;
        for (int k = 0; k <= 8; k++) {
            double u = (double) k / 8.0;
            // Test without jitter directly on SOA production helper
            ElectricArcGenerator.computeSphericalArcPoint(maxR, dStartX, dStartY, dStartZ, tx, ty, tz, deltaThetaPi, u, 0.0, 0.0, outX, outY, outZ, 0);
            assertFalse(Double.isNaN(outX[0]), "deltaTheta=PI node " + k + " produced NaN x");
            assertFalse(Double.isNaN(outY[0]), "deltaTheta=PI node " + k + " produced NaN y");
            assertFalse(Double.isNaN(outZ[0]), "deltaTheta=PI node " + k + " produced NaN z");
            double r = Math.sqrt(outX[0] * outX[0] + outY[0] * outY[0] + outZ[0] * outZ[0]);
            assertEquals(maxR, r, 1e-12, "Radius must be exactly maxR at deltaTheta=PI node " + k);

            // Test with non-zero jitter (0.5) and random j1 (0.8) directly on SOA production helper
            ElectricArcGenerator.computeSphericalArcPoint(maxR, dStartX, dStartY, dStartZ, tx, ty, tz, deltaThetaPi, u, 0.5, 0.8, outX, outY, outZ, 0);
            assertFalse(Double.isNaN(outX[0]), "deltaTheta=PI with jitter node " + k + " produced NaN x");
            assertFalse(Double.isNaN(outY[0]), "deltaTheta=PI with jitter node " + k + " produced NaN y");
            assertFalse(Double.isNaN(outZ[0]), "deltaTheta=PI with jitter node " + k + " produced NaN z");
            double rJitter = Math.sqrt(outX[0] * outX[0] + outY[0] * outY[0] + outZ[0] * outZ[0]);
            assertEquals(maxR, rJitter, 1e-12, "Radius with jitter must be reprojected strictly to maxR at deltaTheta=PI node " + k);
        }

        // Check exact endpoints for deltaTheta = PI:
        // u=0 -> start point (maxR, 0, 0)
        ElectricArcGenerator.computeSphericalArcPoint(maxR, dStartX, dStartY, dStartZ, tx, ty, tz, deltaThetaPi, 0.0, 0.0, 0.0, outX, outY, outZ, 0);
        assertEquals(maxR, outX[0], 1e-12);
        assertEquals(0.0, outY[0], 1e-12);
        assertEquals(0.0, outZ[0], 1e-12);

        // u=1 -> antipodal point (-maxR, 0, 0)
        ElectricArcGenerator.computeSphericalArcPoint(maxR, dStartX, dStartY, dStartZ, tx, ty, tz, deltaThetaPi, 1.0, 0.0, 0.0, outX, outY, outZ, 0);
        assertEquals(-maxR, outX[0], 1e-12, "Antipodal x at u=1");
        assertEquals(0.0, outY[0], 1e-12, "Antipodal y at u=1");
        assertEquals(0.0, outZ[0], 1e-12, "Antipodal z at u=1");

        // 2. Exact deltaTheta = 2*PI (360 degrees full circle)
        double deltaTheta2Pi = 2.0 * Math.PI;
        for (int k = 0; k <= 8; k++) {
            double u = (double) k / 8.0;
            // Test without jitter
            ElectricArcGenerator.computeSphericalArcPoint(maxR, dStartX, dStartY, dStartZ, tx, ty, tz, deltaTheta2Pi, u, 0.0, 0.0, outX, outY, outZ, 0);
            assertFalse(Double.isNaN(outX[0]), "deltaTheta=2*PI node " + k + " produced NaN x");
            assertFalse(Double.isNaN(outY[0]), "deltaTheta=2*PI node " + k + " produced NaN y");
            assertFalse(Double.isNaN(outZ[0]), "deltaTheta=2*PI node " + k + " produced NaN z");
            double r = Math.sqrt(outX[0] * outX[0] + outY[0] * outY[0] + outZ[0] * outZ[0]);
            assertEquals(maxR, r, 1e-12, "Radius must be exactly maxR at deltaTheta=2*PI node " + k);

            // Test with non-zero jitter (0.5) and random j1 (0.8)
            ElectricArcGenerator.computeSphericalArcPoint(maxR, dStartX, dStartY, dStartZ, tx, ty, tz, deltaTheta2Pi, u, 0.5, 0.8, outX, outY, outZ, 0);
            assertFalse(Double.isNaN(outX[0]), "deltaTheta=2*PI with jitter node " + k + " produced NaN x");
            assertFalse(Double.isNaN(outY[0]), "deltaTheta=2*PI with jitter node " + k + " produced NaN y");
            assertFalse(Double.isNaN(outZ[0]), "deltaTheta=2*PI with jitter node " + k + " produced NaN z");
            double rJitter = Math.sqrt(outX[0] * outX[0] + outY[0] * outY[0] + outZ[0] * outZ[0]);
            assertEquals(maxR, rJitter, 1e-12, "Radius with jitter must be reprojected strictly to maxR at deltaTheta=2*PI node " + k);
        }

        // u=1 for deltaTheta = 2*PI returns exactly to start point (maxR, 0, 0)
        ElectricArcGenerator.computeSphericalArcPoint(maxR, dStartX, dStartY, dStartZ, tx, ty, tz, deltaTheta2Pi, 1.0, 0.0, 0.0, outX, outY, outZ, 0);
        assertEquals(maxR, outX[0], 1e-12, "Full circle return x at u=1");
        assertEquals(0.0, outY[0], 1e-12, "Full circle return y at u=1");
        assertEquals(0.0, outZ[0], 1e-12, "Full circle return z at u=1");
    }

    @Test
    void testSphericalArcJitter_SmallGeometryScaleStability() {
        // Reproduces coordinator fixture: R=1e-13, jitter=1e-13, angle=PI, u=0.5
        double maxR = 1e-13;
        double jitter = 1e-13;
        double deltaTheta = Math.PI;
        double u = 0.5;
        double j1 = 1.0;
        double dStartX = 1.0, dStartY = 0.0, dStartZ = 0.0;
        double tx = 0.0, ty = 1.0, tz = 0.0;

        double[] outX = new double[1];
        double[] outY = new double[1];
        double[] outZ = new double[1];

        ElectricArcGenerator.computeSphericalArcPoint(
                maxR, dStartX, dStartY, dStartZ, tx, ty, tz, deltaTheta, u, jitter, j1,
                outX, outY, outZ, 0
        );

        double expZ = 7.071067811865475e-14;
        // Scale-relative tolerance: 1e-25 relative to 1e-13 scale
        assertEquals(expZ, Math.abs(outZ[0]), 1e-25, "Small geometry |Z| must preserve jitter and match 7.071067811865475e-14");
        double r = Math.sqrt(outX[0] * outX[0] + outY[0] * outY[0] + outZ[0] * outZ[0]);
        assertEquals(maxR, r, 1e-25, "Radius must remain exactly maxR (1e-13)");
    }

    @Test
    void testSphericalArcJitter_ExtremeScaleRatio_HelperAndGenerate() {
        // Coordinator fixture: R=1e-200, jitter=1.0, where disp/maxR ~ 1e200 would square to 1e400 (overflowing double to Infinity)
        double maxR = 1e-200;
        double jitter = 1.0;
        double deltaTheta = Math.PI;
        double u = 0.5;
        double j1 = 1.0;
        double dStartX = 1.0, dStartY = 0.0, dStartZ = 0.0;
        double tx = 0.0, ty = 1.0, tz = 0.0;

        // 1. Direct call to production SOA helper
        double[] outX = new double[1];
        double[] outY = new double[1];
        double[] outZ = new double[1];
        ElectricArcGenerator.computeSphericalArcPoint(
                maxR, dStartX, dStartY, dStartZ, tx, ty, tz, deltaTheta, u, jitter, j1,
                outX, outY, outZ, 0
        );

        assertTrue(Double.isFinite(outX[0]), "Helper outX must be finite");
        assertTrue(Double.isFinite(outY[0]), "Helper outY must be finite");
        assertTrue(Double.isFinite(outZ[0]), "Helper outZ must be finite");
        assertTrue(Math.abs(outZ[0]) > 0.0, "Helper jitter must not be dropped when disp/maxR is extreme");

        // Scale-stable norm for 1e-200 scale (intermediate squaring avoids underflow)
        double maxComp = Math.max(Math.abs(outX[0]), Math.max(Math.abs(outY[0]), Math.abs(outZ[0])));
        double helperR = maxComp * Math.sqrt(
                (outX[0] / maxComp) * (outX[0] / maxComp) +
                (outY[0] / maxComp) * (outY[0] / maxComp) +
                (outZ[0] / maxComp) * (outZ[0] / maxComp)
        );
        assertEquals(maxR, helperR, 1e-215, "Helper radius must be exactly maxR (1e-200)");

        // 2. Real generate() call with the extreme fixture
        ElectricArcFieldGeometry specExtreme = new ElectricArcFieldGeometry(
                ElectricArcDistribution.SPHERE, 1, 2, 1e-201, 1e-200, 0.02, 2.0, 0.5,
                1.0, 0.0, 0.0, 499L, true, 1.35
        );
        ElectricArcBuffer buffer = new ElectricArcBuffer();
        ElectricArcGenerator.generate(buffer, specExtreme, 0.0, 0L, 1L, 100L);

        assertEquals(3, buffer.totalNodes, "S=2 must generate 3 nodes");
        for (int i = 0; i < buffer.totalNodes; i++) {
            assertTrue(Double.isFinite(buffer.x[i]), "Node " + i + " x must be finite");
            assertTrue(Double.isFinite(buffer.y[i]), "Node " + i + " y must be finite");
            assertTrue(Double.isFinite(buffer.z[i]), "Node " + i + " z must be finite");

            double comp = Math.max(Math.abs(buffer.x[i]), Math.max(Math.abs(buffer.y[i]), Math.abs(buffer.z[i])));
            assertTrue(comp > 0.0, "Node " + i + " must have non-zero coordinates");
            double nodeR = comp * Math.sqrt(
                    (buffer.x[i] / comp) * (buffer.x[i] / comp) +
                    (buffer.y[i] / comp) * (buffer.y[i] / comp) +
                    (buffer.z[i] / comp) * (buffer.z[i] / comp)
            );
            assertEquals(maxR, nodeR, 1e-215, "Node " + i + " radius must equal maxR=1e-200, not 0");
        }
        // Middle node (index 1) must preserve jitter displacement
        double node1Comp = Math.max(Math.abs(buffer.x[1]), Math.max(Math.abs(buffer.y[1]), Math.abs(buffer.z[1])));
        assertTrue(node1Comp > 0.0, "Middle node must not collapse to 0");
    }

    @Test
    void testShortArcForkLength_NoArtificialFloor() {
        // Fixture: minRadius=1e-9, maxRadius=2e-9, jitter=0, forkChance=1.0, S=2
        // Main chord length = 2e-9 - 1e-9 = 1e-9
        // Contract fork length = 0.5 * mainChordLen = 5e-10 (must not be clamped by artificial 1e-6 floor to 5e-7)
        ElectricArcFieldGeometry specShort = new ElectricArcFieldGeometry(
                ElectricArcDistribution.SPHERE, 1, 2, 1e-9, 2e-9, 0.02, 2.0, 0.5,
                0.0, 1.0, 0.0, 499L, false, 1.35
        );
        ElectricArcBuffer buffer = new ElectricArcBuffer();
        ElectricArcGenerator.generate(buffer, specShort, 0.0, 0L, 1L, 100L);

        assertEquals(2, buffer.totalStrips, "Must have 2 strips (1 main, 1 fork)");
        assertTrue(buffer.isFork[1], "Second strip must be a fork");
        int forkStartNode = buffer.stripStartNode[1];
        int forkTipNode = forkStartNode + 1; // S_fork = 1

        double dx = buffer.x[forkTipNode] - buffer.x[forkStartNode];
        double dy = buffer.y[forkTipNode] - buffer.y[forkStartNode];
        double dz = buffer.z[forkTipNode] - buffer.z[forkStartNode];
        double actualForkLen = Math.sqrt(dx * dx + dy * dy + dz * dz);

        assertEquals(5e-10, actualForkLen, 1e-15, "Fork length for short arc must be exactly 0.5 * mainChordLen (5e-10), not 5e-7");
    }

    @Test
    void testAllThreeDistributions_SphereCylinderCone() {
        ElectricArcBuffer buffer = new ElectricArcBuffer();

        for (ElectricArcDistribution dist : ElectricArcDistribution.values()) {
            ElectricArcFieldGeometry spec = new ElectricArcFieldGeometry(
                    dist, 2, 4, 0.5, 2.0, 0.01, 2.0, 0.5,
                    0.2, 0.0, 0.0, 100L, false, 1.35
            );
            assertDoesNotThrow(() -> ElectricArcGenerator.generate(buffer, spec, 0.0, 0L, 1L, 1L),
                    "Distribution " + dist + " generation threw exception");
            assertTrue(buffer.totalNodes > 0);
            for (int i = 0; i < buffer.totalNodes; i++) {
                assertFalse(Double.isNaN(buffer.x[i]), dist + " produced NaN x at " + i);
                assertFalse(Double.isNaN(buffer.y[i]), dist + " produced NaN y at " + i);
                assertFalse(Double.isNaN(buffer.z[i]), dist + " produced NaN z at " + i);
            }
        }
    }

    @Test
    void testForkJunctionAttachment() {
        ElectricArcFieldGeometry spec = new ElectricArcFieldGeometry(
                ElectricArcDistribution.SPHERE, 1, 4, 1.0, 2.0, 0.02, 2.0, 0.5,
                0.3, 1.0, 0.0, 777L, false, 1.35
        );
        ElectricArcBuffer buffer = new ElectricArcBuffer();
        ElectricArcGenerator.generate(buffer, spec, 0.0, 0L, 1L, 1L);

        assertEquals(2, buffer.totalStrips, "Must have main strip and fork strip");
        int parentIdx = buffer.parentNodeIndex[1];
        assertTrue(parentIdx >= 1 && parentIdx <= 3, "Parent index must be internal node: " + parentIdx);

        int forkStartNode = buffer.stripStartNode[1];
        // Fork node 0 position must match main arc parent node position exactly
        assertEquals(buffer.x[parentIdx], buffer.x[forkStartNode], EPSILON, "Fork root x must match parent");
        assertEquals(buffer.y[parentIdx], buffer.y[forkStartNode], EPSILON, "Fork root y must match parent");
        assertEquals(buffer.z[parentIdx], buffer.z[forkStartNode], EPSILON, "Fork root z must match parent");
    }
}
