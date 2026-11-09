package dev.vdfrunrender.gameplay;

import java.util.Arrays;
import java.util.Objects;

/**
 * Stateless closed-sphere target selection around one impact center. The caller supplies the
 * candidate list, its own eligibility rule and the output scratch; no world, skill or damage
 * framework is involved.
 *
 * <p>Geometry contract: the distance is the plain Euclidean distance between the provided impact
 * center and the candidate's center, using all three axes. The radius is inclusive, a zero radius
 * selects only a center at exactly the impact point, and no AABB extent is inferred. A binding
 * that uses hitboxes must choose the representative center itself and put extra shape or
 * line-of-sight rules in {@link AreaEligibility}; this first slice deliberately offers no
 * nearest-AABB primitive.
 */
public final class AreaTargets {
    private AreaTargets() {}

    /**
     * Writes selected ids into {@code out} and returns the count. {@code out} must be at least as
     * long as {@code candidates}; only the returned prefix is written, and it is sorted by
     * ascending id. The same id appears at most once per call, including repeated candidates;
     * a later independent call may select it again. Null candidates and out-of-radius candidates
     * are skipped. The cheap closed-sphere test runs before the caller's eligibility rule, so an
     * ineligible duplicate cannot hide a later eligible entry. Distance uses {@link Math#hypot}
     * and compares against the radius inclusively; exact binary boundary values are tested, while
     * a mathematically exact point may be subject to the documented one-ulp accuracy of hypot.
     */
    public static int selectInto(double centerX, double centerY, double centerZ, double radius,
                                 AreaCandidate[] candidates, AreaEligibility eligibility, int[] out) {
        requireFinite(centerX, "centerX");
        requireFinite(centerY, "centerY");
        requireFinite(centerZ, "centerZ");
        if (!Double.isFinite(radius) || radius < 0.0) {
            throw new IllegalArgumentException("radius must be finite and non-negative");
        }
        Objects.requireNonNull(candidates, "candidates");
        Objects.requireNonNull(eligibility, "eligibility");
        Objects.requireNonNull(out, "out");
        if (out.length < candidates.length) {
            throw new IllegalArgumentException("out must hold every candidate: out.length=" + out.length
                    + " candidates=" + candidates.length);
        }

        int count = 0;
        for (AreaCandidate candidate : candidates) {
            if (candidate == null) continue;
            if (!insideRadius(centerX, centerY, centerZ, radius, candidate)) continue;
            if (!eligibility.eligible(candidate.id(), candidate.centerX(), candidate.centerY(), candidate.centerZ())) {
                continue;
            }
            if (contains(out, count, candidate.id())) continue;
            out[count++] = candidate.id();
        }
        Arrays.sort(out, 0, count);
        return count;
    }

    /**
     * Closed-sphere test. {@link Math#hypot(double, double)} keeps huge finite coordinates from
     * overflowing into a false positive or underflowing into a false negative.
     */
    private static boolean insideRadius(double centerX, double centerY, double centerZ, double radius,
                                        AreaCandidate candidate) {
        double dx = candidate.centerX() - centerX;
        double dy = candidate.centerY() - centerY;
        double dz = candidate.centerZ() - centerZ;
        return Math.hypot(Math.hypot(dx, dy), dz) <= radius;
    }

    private static boolean contains(int[] values, int count, int value) {
        for (int index = 0; index < count; index++) if (values[index] == value) return true;
        return false;
    }

    private static void requireFinite(double value, String name) {
        if (!Double.isFinite(value)) throw new IllegalArgumentException(name + " must be finite");
    }
}
