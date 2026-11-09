package dev.vdfrunrender.gameplay;

/**
 * Pure geometry and charge arithmetic for the H sustained laser. Minecraft-free: the caller
 * supplies the already-resolved wall and loaded-chunk limits and the live entity boxes.
 */
public final class LaserBeam {
    private LaserBeam() {}

    /** Held ticks counted between press and release, floored at the minimum and capped at the maximum. */
    public static int heldTicks(LaserSpec spec, long pressTick, long releaseTick) {
        long elapsed = releaseTick - pressTick;
        long clamped = Math.max(spec.minChargeTicks(), Math.min(spec.maxChargeTicks(), elapsed));
        return (int) clamped;
    }

    /** Linear damage ramp between the minimum and full charge; never below the minimum. */
    public static double damage(LaserSpec spec, int heldTicks) {
        int span = spec.maxChargeTicks() - spec.minChargeTicks();
        if (span <= 0) return spec.maxDamage();
        int clamped = Math.max(spec.minChargeTicks(), Math.min(spec.maxChargeTicks(), heldTicks));
        double progress = (clamped - spec.minChargeTicks()) / (double) span;
        return spec.minDamage() + (spec.maxDamage() - spec.minDamage()) * progress;
    }

    /**
     * Effective reach of one pulse: the authored range, the first wall hit and the first unloaded
     * chunk face, whichever is nearest. Non-finite wall/loaded values mean "no such limit".
     */
    public static double reach(LaserSpec spec, double wallDistance, double loadedDistance) {
        double reach = spec.rangeBlocks();
        if (Double.isFinite(wallDistance)) reach = Math.min(reach, wallDistance);
        if (Double.isFinite(loadedDistance)) reach = Math.min(reach, loadedDistance);
        return Math.max(0.0, reach);
    }

    /**
     * True when the capsule of {@code radius} around the inclusive segment {@code [origin,
     * origin + direction * length]} overlaps the supplied axis-aligned box. The segment endpoints
     * count, and a box already containing the origin is a hit at zero distance. Axis-parallel
     * directions are handled without division.
     */
    public static boolean intersects(double originX, double originY, double originZ,
                                     double directionX, double directionY, double directionZ,
                                     double length, double radius,
                                     double minX, double minY, double minZ,
                                     double maxX, double maxY, double maxZ) {
        if (!(length > 0.0) || !(radius >= 0.0)) return false;
        // The radius must widen the beam laterally, not extend its reach. Without this guard the
        // inflated box of a target wholly past the wall/loaded cutoff overlaps the segment end and
        // the target is damaged behind cover. The box itself, not its inflation, decides "beyond".
        if (whollyBeyondEnd(originX, originY, originZ, directionX, directionY, directionZ, length,
                minX, minY, minZ, maxX, maxY, maxZ)) return false;
        return SegmentBoxContact.distance(originX, originY, originZ,
                directionX, directionY, directionZ, length,
                minX - radius, minY - radius, minZ - radius,
                maxX + radius, maxY + radius, maxZ + radius) != SegmentBoxContact.NO_CONTACT;
    }

    /** True when every point of the uninflated box lies strictly past the segment end plane. */
    private static boolean whollyBeyondEnd(double originX, double originY, double originZ,
                                           double directionX, double directionY, double directionZ,
                                           double length,
                                           double minX, double minY, double minZ,
                                           double maxX, double maxY, double maxZ) {
        if (!(directionX * directionX + directionY * directionY + directionZ * directionZ > 0.0)) {
            return false;
        }
        double endX = originX + directionX * length;
        double endY = originY + directionY * length;
        double endZ = originZ + directionZ * length;
        // Nearest point of the box along the travel direction; the other axes contribute zero.
        double nearestX = directionX > 0.0 ? minX : directionX < 0.0 ? maxX : minX;
        double nearestY = directionY > 0.0 ? minY : directionY < 0.0 ? maxY : minY;
        double nearestZ = directionZ > 0.0 ? minZ : directionZ < 0.0 ? maxZ : minZ;
        return (nearestX - endX) * directionX
                + (nearestY - endY) * directionY
                + (nearestZ - endZ) * directionZ > 0.0;
    }
}
