package dev.vdfrunrender.gameplay;

import java.util.Arrays;

/**
 * Pulse-time target selection along one narrow beam: live candidates whose hitbox overlaps the
 * capsule inside the already wall/loaded-clipped reach. Results are de-duplicated and sorted by
 * entity id so damage order is stable regardless of world iteration order.
 */
public final class LaserTargets {
    private static final LineOfSight ALWAYS_VISIBLE = (id, x, y, z) -> true;

    private LaserTargets() {}

    /** Per-selected-target visibility; the caller supplies the world query. */
    @FunctionalInterface
    public interface LineOfSight {
        boolean clear(int id, double centerX, double centerY, double centerZ);
    }

    /** Writes eligible ids into {@code out} and returns how many were written. */
    public static int selectInto(LaserSpec spec, double originX, double originY, double originZ,
                                 double directionX, double directionY, double directionZ,
                                 double reach, int excludedId, LaserCandidate[] candidates, int[] out) {
        return selectInto(spec, originX, originY, originZ, directionX, directionY, directionZ,
                reach, excludedId, candidates, ALWAYS_VISIBLE, out);
    }

    /**
     * Selects geometrically hit candidates and then rejects any whose box center is not visible.
     * Geometry alone cannot see cover between the beam and an off-axis target, so the caller's
     * loaded-safe world query makes the final damage decision.
     */
    public static int selectInto(LaserSpec spec, double originX, double originY, double originZ,
                                 double directionX, double directionY, double directionZ,
                                 double reach, int excludedId, LaserCandidate[] candidates,
                                 LineOfSight lineOfSight, int[] out) {
        if (!(reach > 0.0)) return 0;
        int count = 0;
        for (LaserCandidate candidate : candidates) {
            if (candidate == null || candidate.id() == excludedId) continue;
            if (!LaserBeam.intersects(originX, originY, originZ, directionX, directionY, directionZ,
                    reach, spec.beamRadiusBlocks(),
                    candidate.minX(), candidate.minY(), candidate.minZ(),
                    candidate.maxX(), candidate.maxY(), candidate.maxZ())) continue;
            if (contains(out, count, candidate.id())) continue;
            if (!lineOfSight.clear(candidate.id(),
                    (candidate.minX() + candidate.maxX()) * 0.5,
                    (candidate.minY() + candidate.maxY()) * 0.5,
                    (candidate.minZ() + candidate.maxZ()) * 0.5)) continue;
            out[count++] = candidate.id();
        }
        Arrays.sort(out, 0, count);
        return count;
    }

    /** Convenience wrapper for callers that do not own scratch storage. */
    public static int[] select(LaserSpec spec, double originX, double originY, double originZ,
                               double directionX, double directionY, double directionZ,
                               double reach, int excludedId, LaserCandidate[] candidates) {
        int[] out = new int[candidates.length];
        int count = selectInto(spec, originX, originY, originZ, directionX, directionY, directionZ,
                reach, excludedId, candidates, out);
        return Arrays.copyOf(out, count);
    }

    private static boolean contains(int[] values, int count, int value) {
        for (int index = 0; index < count; index++) if (values[index] == value) return true;
        return false;
    }
}
