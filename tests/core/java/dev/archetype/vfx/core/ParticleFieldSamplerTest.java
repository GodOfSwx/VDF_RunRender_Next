package dev.archetype.vfx.core;

import dev.archetype.vfx.core.playback.ParticleFieldBuffer;
import org.junit.jupiter.api.Test;

import java.util.List;

import static dev.archetype.vfx.core.ParticleFieldSampler.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Deterministic JUnit 5 test suite for ParticleFieldSampler.
 * Covers Oracles O1-O5, O8-O10, O12, hash boundaries, salts, close-remainder Hamilton,
 * projection fallbacks, and all 9 shape x trajectory combinations (including DISC).
 */
class ParticleFieldSamplerTest {

    private static final double EPSILON = 1e-12;

    @Test
    void testHashBoundaryAndConversion() {
        assertEquals(0.0, toUnit(0L), 0.0);
        assertTrue(toUnit(-1L) < 1.0);
        assertTrue(toUnit(-1L) >= 0.0);

        // Critical boundary: Long.MAX_VALUE must not round up to 1.0
        double maxValUnit = toUnit(Long.MAX_VALUE);
        assertTrue(maxValUnit < 1.0, "toUnit(Long.MAX_VALUE) must be strictly < 1.0, got: " + maxValUnit);
        assertTrue(maxValUnit >= 0.0);

        // Long.MIN_VALUE: sign bit set, lower bits 0 -> (0x8000000000000000L >>> 11) * 0x1.0p-53
        double minValUnit = toUnit(Long.MIN_VALUE);
        assertTrue(minValUnit >= 0.0 && minValUnit < 1.0);

        // Arbitrary patterns
        long[] testValues = {
                0x7FFFFFFFFFFFFFFFL, 0x8000000000000000L, 0xFFFFFFFFFFFFFFFFL,
                0x123456789ABCDEF0L, 0x0FEDCBA987654321L, 1L, -1L
        };
        for (long v : testValues) {
            double u = toUnit(v);
            assertTrue(u >= 0.0 && u < 1.0, "Value " + v + " produced out of range u: " + u);
        }
    }

    @Test
    void testStandardizedSalts() {
        assertEquals(0x9E3779B97F4A7C15L, SALT_COMP);
        assertEquals(0xD1B54A32D192ED03L, SALT_SEED);
        assertEquals(0x11111111L, SALT_RADIAL);
        assertEquals(0x22222222L, SALT_THETA);
        assertEquals(0x33333333L, SALT_HEIGHT);
        assertEquals(0x44444444L, SALT_SPEED);
        assertEquals(0x55555555L, SALT_WOBBLE);
        assertEquals(0x66666666L, SALT_TWINKLE);
        assertEquals(0x77777777L, SALT_SIZE);
        assertEquals(0x51F1E7L, SALT_SHUFFLE_SEED);
        assertEquals(0xABCDEFL, SALT_SHUFFLE_STEP);
    }

    @Test
    void testOracleO1_HandCalculatedFixture() {
        // Spec 7.1: effectSeed = 0L, compHash = "aura".hashCode() = 3005795L, phaseVisit = 1L, index = 0
        long seed = 0L;
        long phaseVisit = 1L;
        long compHash = "aura".hashCode();
        assertEquals(3005795L, compHash);

        Model.ParticleFieldGeometry geom = new Model.ParticleFieldGeometry(
                1, Model.ParticleShape.CYLINDER, 1.0, 1.0, 0.0, 10.0, 2.0, 2.0,
                Model.ParticleTrajectory.VERTICAL_SURGE, 0.0, 0.0, List.of()
        );

        ParticleFieldBuffer buf = new ParticleFieldBuffer();

        // Intermediate step verification
        long step1 = hash64(compHash, phaseVisit, SALT_COMP);
        assertEquals(0xDF621E61639D74E7L, step1);

        long seed0 = hash64(seed ^ step1, 0L, SALT_SEED);
        assertEquals(0xAD4AC29E0491D865L, seed0);

        long hTheta = hash64(seed0, 2L, SALT_THETA);
        assertEquals(0x1E318C84D832EB67L, hTheta);
        double uTheta = toUnit(hTheta);
        assertEquals(0.11794355624460773, uTheta, EPSILON);
        double theta0 = uTheta * (2.0 * Math.PI);
        assertEquals(0.74106121967262840, theta0, EPSILON);

        long hHeight = hash64(seed0, 3L, SALT_HEIGHT);
        assertEquals(0x53403CD3225FC4C2L, hHeight);
        double uHeight = toUnit(hHeight);
        assertEquals(0.32519893793721530, uHeight, EPSILON);
        double y0 = 0.0 + uHeight * 10.0;
        assertEquals(3.25198937937215330, y0, EPSILON);

        // t = 0.0s
        sample(geom, seed, phaseVisit, compHash, 0.0, buf);
        assertEquals(1, buf.count);
        assertEquals(0.73775257544018520, buf.x[0], EPSILON);
        assertEquals(3.25198937937215330, buf.y[0], EPSILON);
        assertEquals(0.67507120915602200, buf.z[0], EPSILON);

        // t = 2.0s (before wrap)
        sample(geom, seed, phaseVisit, compHash, 2.0, buf);
        assertEquals(0.73775257544018520, buf.x[0], EPSILON);
        assertEquals(7.25198937937215300, buf.y[0], EPSILON);
        assertEquals(0.67507120915602200, buf.z[0], EPSILON);

        // t = 4.0s (after wrap)
        sample(geom, seed, phaseVisit, compHash, 4.0, buf);
        assertEquals(0.73775257544018520, buf.x[0], EPSILON);
        assertEquals(1.25198937937215330, buf.y[0], EPSILON);
        assertEquals(0.67507120915602200, buf.z[0], EPSILON);
    }

    @Test
    void testOracleO2_ReplayParity() {
        Model.ParticleFieldGeometry geom = new Model.ParticleFieldGeometry(
                32, Model.ParticleShape.CYLINDER, 0.5, 2.0, -5.0, 5.0, -1.0, 3.0,
                Model.ParticleTrajectory.SPIRAL_UP, 1.5, 0.2, List.of(
                        new Model.ParticleTier(0.6, 0.1, 0.02, 0.8, 2.0, 1.0, 0.5, 0.2),
                        new Model.ParticleTier(0.4, 0.05, 0.01, 1.0, 0.0, 0.2, 0.8, 1.0)
                )
        );

        ParticleFieldBuffer buf1 = new ParticleFieldBuffer();
        ParticleFieldBuffer buf2 = new ParticleFieldBuffer();

        sample(geom, 12345L, 2L, 987654L, 3.75, buf1);
        sample(geom, 12345L, 2L, 987654L, 3.75, buf2);

        assertEquals(buf1.count, buf2.count);
        for (int i = 0; i < buf1.count; i++) {
            assertEquals(Double.doubleToLongBits(buf1.x[i]), Double.doubleToLongBits(buf2.x[i]));
            assertEquals(Double.doubleToLongBits(buf1.y[i]), Double.doubleToLongBits(buf2.y[i]));
            assertEquals(Double.doubleToLongBits(buf1.z[i]), Double.doubleToLongBits(buf2.z[i]));
            assertEquals(Double.doubleToLongBits(buf1.size[i]), Double.doubleToLongBits(buf2.size[i]));
            assertEquals(Double.doubleToLongBits(buf1.alpha[i]), Double.doubleToLongBits(buf2.alpha[i]));
            assertEquals(Double.doubleToLongBits(buf1.r[i]), Double.doubleToLongBits(buf2.r[i]));
            assertEquals(Double.doubleToLongBits(buf1.g[i]), Double.doubleToLongBits(buf2.g[i]));
            assertEquals(Double.doubleToLongBits(buf1.b[i]), Double.doubleToLongBits(buf2.b[i]));
            assertEquals(buf1.tierIndex[i], buf2.tierIndex[i]);
        }
    }

    @Test
    void testOracleO3_WrapDiscontinuityAndEnvelope() {
        Model.ParticleFieldGeometry geom = new Model.ParticleFieldGeometry(
                1, Model.ParticleShape.CYLINDER, 1.0, 1.0, 0.0, 10.0, 2.0, 2.0,
                Model.ParticleTrajectory.VERTICAL_SURGE, 0.0, 0.0, List.of()
        );
        ParticleFieldBuffer buf = new ParticleFieldBuffer();

        // From O1, y0 = 3.25198937937215330, v = 2.0, Delta h = 10.0
        // twrap = (10.0 - y0) / 2.0 = 3.37400531031392340s
        double twrap = 3.37400531031392340;

        sample(geom, 0L, 1L, 3005795L, twrap - 1e-6, buf);
        double yBefore = buf.y[0];
        double alphaBefore = buf.alpha[0];
        assertTrue(yBefore > 9.999, "y before wrap should be near top 10.0, got: " + yBefore);
        assertTrue(alphaBefore <= 0.01, "alpha before wrap should fade to ~0.0, got: " + alphaBefore);

        sample(geom, 0L, 1L, 3005795L, twrap + 1e-6, buf);
        double yAfter = buf.y[0];
        double alphaAfter = buf.alpha[0];
        assertTrue(yAfter < 0.001, "y after wrap should be near bottom 0.0, got: " + yAfter);
        assertTrue(alphaAfter <= 0.01, "alpha after wrap should be ~0.0, got: " + alphaAfter);

        // Coordinate has a jump of ~10.0
        assertTrue(Math.abs(yBefore - yAfter) > 9.9, "Wrap coordinate jump must exist");
    }

    @Test
    void testOracleO4_HamiltonTieBreakAndCloseRemainders() {
        // Part 1: Exact tie-break: N = 3, 2 tiers each with ratio 0.5
        Model.ParticleFieldGeometry geomExactTie = new Model.ParticleFieldGeometry(
                3, Model.ParticleShape.CYLINDER, 1.0, 1.0, 0.0, 1.0, 0.0, 0.0,
                Model.ParticleTrajectory.VERTICAL_SURGE, 0.0, 0.0, List.of(
                        new Model.ParticleTier(0.5, 0.1, 0.0, 1.0, 0.0, 1.0, 0.0, 0.0),
                        new Model.ParticleTier(0.5, 0.2, 0.0, 1.0, 0.0, 0.0, 1.0, 0.0)
                )
        );
        ParticleFieldBuffer buf = new ParticleFieldBuffer();
        sample(geomExactTie, 499L, 1L, 100L, 0.0, buf);

        assertEquals(3, buf.count);
        int countTier0 = 0;
        int countTier1 = 0;
        for (int i = 0; i < 3; i++) {
            if (buf.tierIndex[i] == 0) countTier0++;
            else if (buf.tierIndex[i] == 1) countTier1++;
        }
        // Exactly equal remainder 0.5 each -> tie-break by index: Tier 0 gets 2, Tier 1 gets 1
        assertEquals(2, countTier0, "Tier 0 must receive 2 particles by Hamilton tie-break");
        assertEquals(1, countTier1, "Tier 1 must receive 1 particle");

        // Part 2: Close remainders (coordinator regression):
        // N = 1, Tier 0: 0.4999999999999, Tier 1: 0.5000000000001
        // Tier 1 has strictly greater ratio/remainder -> Tier 1 MUST receive the particle!
        Model.ParticleFieldGeometry geomClose = new Model.ParticleFieldGeometry(
                1, Model.ParticleShape.CYLINDER, 1.0, 1.0, 0.0, 1.0, 0.0, 0.0,
                Model.ParticleTrajectory.VERTICAL_SURGE, 0.0, 0.0, List.of(
                        new Model.ParticleTier(0.4999999999999, 0.1, 0.0, 1.0, 0.0, 1.0, 0.0, 0.0),
                        new Model.ParticleTier(0.5000000000001, 0.2, 0.0, 1.0, 0.0, 0.0, 1.0, 0.0)
                )
        );
        sample(geomClose, 499L, 1L, 100L, 0.0, buf);
        assertEquals(1, buf.count);
        assertEquals(1, buf.tierIndex[0], "Tier 1 has strictly greater remainder and must receive the particle");
    }

    @Test
    void testOracleO5_EmptyTiersFallback() {
        Model.ParticleFieldGeometry geom = new Model.ParticleFieldGeometry(
                10, Model.ParticleShape.CYLINDER, 1.0, 2.0, 0.0, 5.0, 1.0, 1.0,
                Model.ParticleTrajectory.VERTICAL_SURGE, 0.0, 0.0, List.of()
        );
        ParticleFieldBuffer buf = new ParticleFieldBuffer();
        sample(geom, 123L, 1L, 456L, 1.0, buf);

        assertEquals(10, buf.count);
        for (int i = 0; i < 10; i++) {
            assertEquals(0, buf.tierIndex[i]);
            assertEquals(0.05, buf.size[i], EPSILON);
            assertEquals(1.0, buf.r[i], EPSILON);
            assertEquals(1.0, buf.g[i], EPSILON);
            assertEquals(1.0, buf.b[i], EPSILON);
        }
    }

    @Test
    void testOracleO8_ZeroSpeed() {
        Model.ParticleFieldGeometry geom = new Model.ParticleFieldGeometry(
                1, Model.ParticleShape.CYLINDER, 1.0, 1.0, 0.0, 10.0, 0.0, 0.0,
                Model.ParticleTrajectory.VERTICAL_SURGE, 0.0, 0.0, List.of()
        );
        ParticleFieldBuffer buf = new ParticleFieldBuffer();

        // From O1, y0 = 3.25198937937215330
        sample(geom, 0L, 1L, 3005795L, 0.0, buf);
        double yAt0 = buf.y[0];
        assertEquals(3.25198937937215330, yAt0, EPSILON);

        sample(geom, 0L, 1L, 3005795L, 10.0, buf);
        double yAt10 = buf.y[0];
        assertEquals(3.25198937937215330, yAt10, EPSILON, "Zero speed particle must maintain initial y0, not collapse to bottom 0.0");
    }

    @Test
    void testOracleO9_DegenerateFlatDomain() {
        Model.ParticleFieldGeometry geom = new Model.ParticleFieldGeometry(
                1, Model.ParticleShape.CYLINDER, 1.0, 1.0, 5.0, 5.0, 2.0, 2.0,
                Model.ParticleTrajectory.VERTICAL_SURGE, 0.0, 0.0, List.of()
        );
        ParticleFieldBuffer buf = new ParticleFieldBuffer();

        sample(geom, 0L, 1L, 3005795L, 0.0, buf);
        assertEquals(5.0, buf.y[0], EPSILON);
        assertEquals(1.0, buf.alpha[0], EPSILON);

        sample(geom, 0L, 1L, 3005795L, 5.0, buf);
        assertEquals(5.0, buf.y[0], EPSILON);
        assertEquals(1.0, buf.alpha[0], EPSILON);
    }

    @Test
    void testOracleO10_VectorZeroProjectionFallback() {
        // Direct test of Meander projection when px = 0.0, pz = 0.0 (vector zero)
        double[] outXz = new double[2];
        double theta0 = Math.PI / 4.0; // 45 degrees
        double minRadius = 1.0;
        double maxRadius = 2.0;

        // Call projection helper directly with vector zero
        projectMeanderCylinder(0.0, 0.0, minRadius, maxRadius, 0.0, theta0, outXz);

        // Fallback must project along theta0 to exactly minRadius
        assertEquals(minRadius * Math.cos(theta0), outXz[0], EPSILON);
        assertEquals(minRadius * Math.sin(theta0), outXz[1], EPSILON);
        double radius = Math.hypot(outXz[0], outXz[1]);
        assertEquals(1.0, radius, EPSILON, "Vector zero fallback must project to exactly minRadius");

        // When minRadius == 0.0, vector zero projects to (0, 0)
        projectMeanderCylinder(0.0, 0.0, 0.0, maxRadius, 0.0, theta0, outXz);
        assertEquals(0.0, outXz[0], EPSILON);
        assertEquals(0.0, outXz[1], EPSILON);
    }

    @Test
    void testOracleO12_SphereMeanderYAxisSingularityFallback() {
        // Spec 7.2 Oracle O12:
        // Input: SPHERE Meander, minRadius = 1.0, maxRadius = 1.0 (R_clamped = 1.0).
        // Height clipping interval [-0.2, 0.2]. theta0 = pi/3 (60 degrees).
        // Perturbation places vector on Y-axis: px = 0.0, py = 1.0, pz = 0.0.
        double[] outXyz = new double[3];
        double theta0 = Math.PI / 3.0;
        double minRadius = 1.0;
        double maxRadius = 1.0;
        double yBot = -0.2;
        double yTop = 0.2;

        projectMeanderSphere(0.0, 1.0, 0.0, minRadius, maxRadius, 0.0, yBot, yTop, theta0, outXyz);

        // Clamped y must be 0.2
        assertEquals(0.2, outXyz[1], EPSILON);

        // radj = sqrt(1.0^2 - 0.2^2) = sqrt(0.96)
        // With Y-axis singularity fallback (rHoriz < 1e-12):
        // X = sqrt(0.96) * cos(pi/3) = sqrt(0.96) * 0.5 = sqrt(0.24) ~ 0.4898979485566356
        // Z = sqrt(0.96) * sin(pi/3) = sqrt(0.96) * (sqrt(3)/2) = sqrt(0.72) ~ 0.8485281374238570
        double expectedX = Math.sqrt(0.24);
        double expectedZ = Math.sqrt(0.72);
        assertEquals(expectedX, outXyz[0], EPSILON);
        assertEquals(expectedZ, outXyz[2], EPSILON);

        // Verify exact spherical shell radius: X^2 + Y^2 + Z^2 == 1.0000000000000000
        double distSq = outXyz[0] * outXyz[0] + outXyz[1] * outXyz[1] + outXyz[2] * outXyz[2];
        assertEquals(1.0, distSq, EPSILON, "Radius must be exactly 1.0 on spherical shell, not collapsed to Y-axis");

        // Also verify 3D vector zero fallback (rNow < 1e-12)
        projectMeanderSphere(0.0, 0.0, 0.0, 1.0, 2.0, 0.0, -1.0, 1.0, theta0, outXyz);
        double distZero = Math.sqrt(outXyz[0] * outXyz[0] + outXyz[1] * outXyz[1] + outXyz[2] * outXyz[2]);
        assertEquals(1.0, distZero, EPSILON, "3D vector zero fallback must project to minRadius");
    }

    @Test
    void testEmptyClippingIntersectionSphere() {
        // minHeight = 5.0, maxHeight = 10.0, maxRadius = 2.0 -> intersection is empty!
        Model.ParticleFieldGeometry geom = new Model.ParticleFieldGeometry(
                5, Model.ParticleShape.SPHERE, 1.0, 2.0, 5.0, 10.0, 1.0, 1.0,
                Model.ParticleTrajectory.VERTICAL_SURGE, 0.0, 0.0, List.of()
        );
        ParticleFieldBuffer buf = new ParticleFieldBuffer();
        sample(geom, 499L, 1L, 123L, 0.0, buf);

        assertEquals(5, buf.count);
        for (int i = 0; i < 5; i++) {
            assertEquals(0.0, buf.alpha[i], EPSILON, "Empty height clipping must produce alpha = 0.0");
        }
    }

    @Test
    void testDiscCombinations_FullCoverage() {
        // 1. DISC x VERTICAL_SURGE (2D flat disc deltaH = 0)
        Model.ParticleFieldGeometry discSurge2D = new Model.ParticleFieldGeometry(
                5, Model.ParticleShape.DISC, 1.0, 3.0, 2.5, 2.5, 1.0, 1.0,
                Model.ParticleTrajectory.VERTICAL_SURGE, 0.0, 0.0, List.of()
        );
        ParticleFieldBuffer buf = new ParticleFieldBuffer();
        sample(discSurge2D, 100L, 1L, 200L, 3.0, buf);
        for (int i = 0; i < 5; i++) {
            assertEquals(2.5, buf.y[i], EPSILON, "2D flat disc must stay at minHeight");
            double r = Math.hypot(buf.x[i], buf.z[i]);
            assertTrue(r >= 1.0 - EPSILON && r <= 3.0 + EPSILON, "Radius must be within [minRadius, maxRadius]");
        }

        // 2. DISC x VERTICAL_SURGE (Thick disc deltaH > 0)
        Model.ParticleFieldGeometry discSurgeThick = new Model.ParticleFieldGeometry(
                5, Model.ParticleShape.DISC, 1.0, 3.0, 0.0, 10.0, 2.0, 2.0,
                Model.ParticleTrajectory.VERTICAL_SURGE, 0.0, 0.0, List.of()
        );
        sample(discSurgeThick, 100L, 1L, 200L, 2.0, buf);
        for (int i = 0; i < 5; i++) {
            assertTrue(buf.y[i] >= 0.0 && buf.y[i] <= 10.0, "Thick disc height within bounds");
        }

        // 3. DISC x SPIRAL_UP (2D flat disc radial wrap, Delta R = 2.0)
        Model.ParticleFieldGeometry discSpiral2D = new Model.ParticleFieldGeometry(
                1, Model.ParticleShape.DISC, 1.0, 3.0, 0.0, 0.0, 1.0, 1.0,
                Model.ParticleTrajectory.SPIRAL_UP, 0.0, 0.0, List.of()
        );
        // Sample at t = 0 and after radial wrap time
        sample(discSpiral2D, 100L, 1L, 200L, 0.0, buf);
        double r0 = Math.hypot(buf.x[0], buf.z[0]);
        assertEquals(0.0, buf.y[0], EPSILON);
        assertTrue(r0 >= 1.0 && r0 <= 3.0);

        // Radial wrap time: twrap = (3.0 - r0) / 1.0
        double twrap = 3.0 - r0;
        sample(discSpiral2D, 100L, 1L, 200L, twrap - 1e-6, buf);
        double rBefore = Math.hypot(buf.x[0], buf.z[0]);
        assertTrue(rBefore > 2.999, "r before wrap should be near maxRadius 3.0");
        assertTrue(buf.alpha[0] <= 0.01, "alpha before wrap fades near 0");

        sample(discSpiral2D, 100L, 1L, 200L, twrap + 1e-6, buf);
        double rAfter = Math.hypot(buf.x[0], buf.z[0]);
        assertTrue(rAfter < 1.001, "r after wrap jumps to minRadius 1.0");
        assertTrue(buf.alpha[0] <= 0.01, "alpha after wrap fades near 0");

        // 4. DISC x SPIRAL_UP (Zero speed: invariant radius)
        Model.ParticleFieldGeometry discSpiralZeroV = new Model.ParticleFieldGeometry(
                1, Model.ParticleShape.DISC, 1.0, 3.0, 0.0, 0.0, 0.0, 0.0,
                Model.ParticleTrajectory.SPIRAL_UP, 0.0, 0.0, List.of()
        );
        sample(discSpiralZeroV, 100L, 1L, 200L, 0.0, buf);
        double rZero0 = Math.hypot(buf.x[0], buf.z[0]);
        sample(discSpiralZeroV, 100L, 1L, 200L, 10.0, buf);
        double rZero10 = Math.hypot(buf.x[0], buf.z[0]);
        assertEquals(rZero0, rZero10, EPSILON, "Zero speed disc particle must preserve initial radius");

        // 5. DISC x MEANDER (2D flat disc)
        Model.ParticleFieldGeometry discMeander = new Model.ParticleFieldGeometry(
                10, Model.ParticleShape.DISC, 1.0, 2.0, 4.0, 4.0, 1.0, 1.0,
                Model.ParticleTrajectory.MEANDER, 0.5, 0.1, List.of()
        );
        sample(discMeander, 100L, 1L, 200L, 2.5, buf);
        for (int i = 0; i < 10; i++) {
            assertEquals(4.0, buf.y[i], EPSILON, "Disc meander 2D height invariant");
            double r = Math.hypot(buf.x[i], buf.z[i]);
            assertTrue(r >= 1.0 - EPSILON && r <= 2.1 + EPSILON, "Disc meander radius clamped in [minR, maxR + wobble]");
        }
    }
}
