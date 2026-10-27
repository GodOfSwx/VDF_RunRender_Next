package dev.archetype.vfx.core.v2.benchmark;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/**
 * Deterministic, fixed-seed CCD test corpus generator for moving capsule vs moving triangle.
 * Produces 600 standardized test cases across 6 distinct challenge groups.
 */
public final class CcdBenchmarkCorpus {

    public static final long CORPUS_SEED = 0x5EED_2026_1004L;

    public static final String GROUP_DIRECT_IMPACT = "Direct Impact";
    public static final String GROUP_GRAZING_SHALLOW = "Grazing / Shallow Angle";
    public static final String GROUP_HIGH_VELOCITY = "High Relative Velocity";
    public static final String GROUP_NEAR_MISS = "Near-Miss Separation";
    public static final String GROUP_MULTIPLE_WINDOWS = "Multiple Contact Windows";
    public static final String GROUP_FEATURE_TRANSITIONS = "Feature Transitions";

    public record CcdTestCase(
            String groupName,
            int caseId,
            double s0x, double s0y, double s0z,
            double e0x, double e0y, double e0z,
            double s1x, double s1y, double s1z,
            double e1x, double e1y, double e1z,
            double radius,
            double a0x, double a0y, double a0z,
            double b0x, double b0y, double b0z,
            double c0x, double c0y, double c0z,
            double a1x, double a1y, double a1z,
            double b1x, double b1y, double b1z,
            double c1x, double c1y, double c1z,
            String description
    ) {}

    private CcdBenchmarkCorpus() {}

    public static List<CcdTestCase> generateStandardCorpus() {
        Random rng = new Random(CORPUS_SEED);
        List<CcdTestCase> cases = new ArrayList<>(600);

        generateDirectImpactCases(rng, cases, 100);
        generateGrazingCases(rng, cases, 100);
        generateHighVelocityCases(rng, cases, 100);
        generateNearMissCases(rng, cases, 100);
        generateMultipleWindowsCases(rng, cases, 100);
        generateFeatureTransitionCases(rng, cases, 100);

        return Collections.unmodifiableList(cases);
    }

    private static void generateDirectImpactCases(Random rng, List<CcdTestCase> cases, int count) {
        for (int i = 0; i < count; i++) {
            double r = 0.05 + rng.nextDouble() * 0.45;
            // Static or slowly moving triangle in XY plane
            double ax = -1.0 + rng.nextDouble() * 0.5, ay = -1.0 + rng.nextDouble() * 0.5, az = (rng.nextDouble() - 0.5) * 0.1;
            double bx = 1.0 + rng.nextDouble() * 0.5, by = -1.0 + rng.nextDouble() * 0.5, bz = (rng.nextDouble() - 0.5) * 0.1;
            double cx = (rng.nextDouble() - 0.5) * 0.5, cy = 1.0 + rng.nextDouble() * 0.5, cz = (rng.nextDouble() - 0.5) * 0.1;

            double vTriX = (rng.nextDouble() - 0.5) * 0.2;
            double vTriY = (rng.nextDouble() - 0.5) * 0.2;
            double vTriZ = (rng.nextDouble() - 0.5) * 0.2;

            // Capsule moves along Z through triangle centroid
            double targetT = 0.1 + rng.nextDouble() * 0.8;
            double targetX = (ax + bx + cx) / 3.0 + (rng.nextDouble() - 0.5) * 0.3;
            double targetY = (ay + by + cy) / 3.0 + (rng.nextDouble() - 0.5) * 0.3;

            double zStart = 2.0 + rng.nextDouble() * 3.0;
            double zEnd = -2.0 - rng.nextDouble() * 3.0;

            double capLen = 0.5 + rng.nextDouble() * 1.5;
            double capAngle = rng.nextDouble() * Math.PI * 2.0;
            double dx = Math.cos(capAngle) * capLen * 0.5;
            double dy = Math.sin(capAngle) * capLen * 0.5;

            double s0x = targetX - dx, s0y = targetY - dy, s0z = zStart;
            double e0x = targetX + dx, e0y = targetY + dy, e0z = zStart;

            double s1x = targetX - dx + (rng.nextDouble() - 0.5) * 0.2, s1y = targetY - dy + (rng.nextDouble() - 0.5) * 0.2, s1z = zEnd;
            double e1x = targetX + dx + (rng.nextDouble() - 0.5) * 0.2, e1y = targetY + dy + (rng.nextDouble() - 0.5) * 0.2, e1z = zEnd;

            cases.add(new CcdTestCase(
                    GROUP_DIRECT_IMPACT, i + 1,
                    s0x, s0y, s0z, e0x, e0y, e0z,
                    s1x, s1y, s1z, e1x, e1y, e1z,
                    r,
                    ax, ay, az, bx, by, bz, cx, cy, cz,
                    ax + vTriX, ay + vTriY, az + vTriZ,
                    bx + vTriX, by + vTriY, bz + vTriZ,
                    cx + vTriX, cy + vTriY, cz + vTriZ,
                    "Direct piercing through triangle body, est t ~ " + String.format("%.2f", targetT)
            ));
        }
    }

    private static void generateGrazingCases(Random rng, List<CcdTestCase> cases, int count) {
        for (int i = 0; i < count; i++) {
            double r = 0.1 + rng.nextDouble() * 0.4;
            // Flat triangle at z = 0
            double ax = -1.0, ay = -1.0, az = 0.0;
            double bx = 1.0, by = -1.0, bz = 0.0;
            double cx = 0.0, cy = 1.0, cz = 0.0;

            // Capsule moves almost parallel to XY plane, grazing at distance r - epsilon
            double eps = 1e-5 + rng.nextDouble() * 1e-3;
            double zClosest = r - eps;
            double tClosest = 0.2 + rng.nextDouble() * 0.6;

            double angle = rng.nextDouble() * Math.PI * 2.0;
            double speed = 2.0 + rng.nextDouble() * 4.0;
            double vx = Math.cos(angle) * speed;
            double vy = Math.sin(angle) * speed;

            double posX = -vx * tClosest + (rng.nextDouble() - 0.5) * 0.3;
            double posY = -vy * tClosest + (rng.nextDouble() - 0.5) * 0.3;

            // Parabolic or shallow linear Z slope
            double slopeZ = (rng.nextDouble() - 0.5) * 0.05;
            double z0 = zClosest + tClosest * Math.abs(slopeZ) + 0.1;
            double z1 = zClosest - (1.0 - tClosest) * Math.abs(slopeZ) - 0.05;

            double capDx = 0.4, capDy = 0.0;
            cases.add(new CcdTestCase(
                    GROUP_GRAZING_SHALLOW, i + 1,
                    posX - capDx, posY - capDy, z0,
                    posX + capDx, posY + capDy, z0,
                    posX + vx - capDx, posY + vy - capDy, z1,
                    posX + vx + capDx, posY + vy + capDy, z1,
                    r,
                    ax, ay, az, bx, by, bz, cx, cy, cz,
                    ax, ay, az, bx, by, bz, cx, cy, cz,
                    "Shallow grazing angle, min clearance below radius by " + String.format("%.1e", eps)
            ));
        }
    }

    private static void generateHighVelocityCases(Random rng, List<CcdTestCase> cases, int count) {
        for (int i = 0; i < count; i++) {
            double r = 0.2;
            double ax = -2.0, ay = -2.0, az = 0.0;
            double bx = 2.0, by = -2.0, bz = 0.0;
            double cx = 0.0, cy = 2.0, cz = 0.0;

            // Extreme velocity spanning 50 to 500 units
            double highSpeed = 50.0 + rng.nextDouble() * 450.0;
            double dirZ = rng.nextBoolean() ? -1.0 : 1.0;

            double z0 = -dirZ * (highSpeed * 0.5);
            double z1 = dirZ * (highSpeed * 0.5);

            double posX = (rng.nextDouble() - 0.5) * 1.5;
            double posY = (rng.nextDouble() - 0.5) * 1.5;

            cases.add(new CcdTestCase(
                    GROUP_HIGH_VELOCITY, i + 1,
                    posX - 0.5, posY, z0,
                    posX + 0.5, posY, z0,
                    posX - 0.5, posY, z1,
                    posX + 0.5, posY, z1,
                    r,
                    ax, ay, az, bx, by, bz, cx, cy, cz,
                    ax, ay, az, bx, by, bz, cx, cy, cz,
                    "High relative velocity speed=" + String.format("%.1f", highSpeed) + " spanning through triangle"
            ));
        }
    }

    private static void generateNearMissCases(Random rng, List<CcdTestCase> cases, int count) {
        for (int i = 0; i < count; i++) {
            double r = 0.3;
            double ax = 0.0, ay = 0.0, az = 0.0;
            double bx = 2.0, by = 0.0, bz = 0.0;
            double cx = 0.0, cy = 2.0, cz = 0.0;

            // Pass just outside vertex A on a diagonal tangent. Swept AABBs overlap,
            // while the support plane x+y=0 proves positive clearance throughout.
            double delta = 1e-5 + rng.nextDouble() * 0.005;
            double zMin = r + delta;
            double tMin = 0.3 + rng.nextDouble() * 0.4;

            double h = Math.sqrt(0.5), speed = 3.0 + rng.nextDouble() * 3.0;
            double vx = speed * h, vy = -speed * h;
            double posX = -vx * tMin - zMin * h;
            double posY = -vy * tMin - zMin * h;

            cases.add(new CcdTestCase(
                    GROUP_NEAR_MISS, i + 1,
                    posX, posY, 0,
                    posX, posY, 0,
                    posX + vx, posY + vy, 0,
                    posX + vx, posY + vy, 0,
                    r,
                    ax, ay, az, bx, by, bz, cx, cy, cz,
                    ax, ay, az, bx, by, bz, cx, cy, cz,
                    "Near miss separation with margin delta=" + String.format("%.2e", delta)
            ));
        }
    }

    private static void generateMultipleWindowsCases(Random rng, List<CcdTestCase> cases, int count) {
        // Includes the proven ROUND11-16 hard cases with two contact windows
        double b = 0.6;
        double zAtA = 1.0 - 1e-10;

        for (int i = 0; i < count; i++) {
            double a = i < 10 ? (i < 5 ? 0.41 : 0.43) : 0.4005 + (i - 10) * 0.001;
            // Keep the middle interval separated: a steeper Z descent can merge
            // the two contact windows. Half-step phases avoid duplicating regressions.
            double slope = i < 10 ? 1e-5 : Math.pow(10.0, -5.0 - (i % 4));
            double scale = Math.pow(0.1, i % 5);

            double z0 = zAtA + slope * a;
            double z1 = zAtA - slope * (1.0 - a);

            // Capsule moves past origin (0, 0, 0)
            cases.add(new CcdTestCase(
                    GROUP_MULTIPLE_WINDOWS, i + 1,
                    -b * scale, 0.0, z0 * scale, 0.5 * scale, -a * scale, z0 * scale,
                    (1.0 - b) * scale, 0.0, z1 * scale, 1.5 * scale, (1.0 - a) * scale, z1 * scale,
                    scale,
                    0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0,
                    0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0,
                    "Dual contact windows with decreasing Z, a=" + a + ", slope=" + slope + ", scale=" + scale
            ));
        }
    }

    private static void generateFeatureTransitionCases(Random rng, List<CcdTestCase> cases, int count) {
        for (int i = 0; i < count; i++) {
            double r = 0.15;
            // Triangle in XY plane
            double ax = 0.0, ay = 0.0, az = 0.0;
            double bx = 2.0, by = 0.0, bz = 0.0;
            double cx = 1.0, cy = 1.732, cz = 0.0;

            // Capsule sweeps across: starts near vertex A, passes edge AB, into interior, exits near edge AC
            double t0X = -0.5, t0Y = -0.5, t0Z = 0.1 + rng.nextDouble() * 0.05;
            double t1X = 1.5, t1Y = 1.0, t1Z = 0.1 + rng.nextDouble() * 0.05;

            double capLen = 0.8;
            double angle0 = rng.nextDouble() * Math.PI;
            double angle1 = angle0 + (rng.nextDouble() - 0.5) * 1.0;

            double s0x = t0X, s0y = t0Y, s0z = t0Z;
            double e0x = t0X + Math.cos(angle0) * capLen, e0y = t0Y + Math.sin(angle0) * capLen, e0z = t0Z;

            double s1x = t1X, s1y = t1Y, s1z = t1Z;
            double e1x = t1X + Math.cos(angle1) * capLen, e1y = t1Y + Math.sin(angle1) * capLen, e1z = t1Z;

            cases.add(new CcdTestCase(
                    GROUP_FEATURE_TRANSITIONS, i + 1,
                    s0x, s0y, s0z, e0x, e0y, e0z,
                    s1x, s1y, s1z, e1x, e1y, e1z,
                    r,
                    ax, ay, az, bx, by, bz, cx, cy, cz,
                    ax, ay, az, bx, by, bz, cx, cy, cz,
                    "Sweeping motion across multiple Voronoi feature boundaries"
            ));
        }
    }
}
