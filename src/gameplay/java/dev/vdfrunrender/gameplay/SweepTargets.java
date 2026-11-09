package dev.vdfrunrender.gameplay;

import java.util.Arrays;

/**
 * Contact-time target selection: one pass over the supplied live candidates, filtered by range,
 * explicit vertical band, horizontal sector and wall line of sight. Results are de-duplicated and
 * sorted by entity id so damage order is stable regardless of world iteration order.
 */
public final class SweepTargets {
    private SweepTargets() {}

    /** Writes the eligible ids into {@code out} and returns how many were written. */
    public static int selectInto(SweepSpec spec, double casterCenterY, double casterX, double casterZ,
                                 float yawDegrees, SweepCandidate[] candidates, int[] out) {
        int count = 0;
        for (SweepCandidate candidate : candidates) {
            if (candidate == null) continue;
            if (!SweepArc.lineOfSightClear(candidate.wallBlocked())) continue;
            if (!SweepArc.eligible(spec, casterCenterY, casterX, casterZ, yawDegrees,
                    candidate.centerX(), candidate.centerY(), candidate.centerZ())) continue;
            if (contains(out, count, candidate.id())) continue;
            out[count++] = candidate.id();
        }
        Arrays.sort(out, 0, count);
        return count;
    }

    /** Convenience wrapper used by callers that do not own scratch storage. */
    public static int[] select(SweepSpec spec, double casterCenterY, double casterX, double casterZ,
                               float yawDegrees, SweepCandidate[] candidates) {
        int[] out = new int[candidates.length];
        int count = selectInto(spec, casterCenterY, casterX, casterZ, yawDegrees, candidates, out);
        return Arrays.copyOf(out, count);
    }

    private static boolean contains(int[] values, int count, int value) {
        for (int index = 0; index < count; index++) if (values[index] == value) return true;
        return false;
    }
}
