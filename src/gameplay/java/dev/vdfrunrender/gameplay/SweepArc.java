package dev.vdfrunrender.gameplay;

/** Pure geometry and charge arithmetic for the prototype sweep. Minecraft-free. */
public final class SweepArc {
    private static final double DEGENERATE = 1e-9;

    private SweepArc() {}

    public static boolean insideRange(SweepSpec spec, double horizontalDistance) {
        return horizontalDistance <= spec.rangeBlocks();
    }

    /**
     * True when the target direction lies inside the release-yaw sector. Minecraft yaw 0 looks
     * toward +Z, +90 toward -X; the sector is symmetric around that forward vector and both edges
     * are inclusive.
     */
    public static boolean insideHorizontalArc(SweepSpec spec, double yawDegrees, double dx, double dz) {
        double length = Math.hypot(dx, dz);
        if (length <= DEGENERATE) return true;
        double yaw = Math.toRadians(yawDegrees);
        double forwardX = -Math.sin(yaw);
        double forwardZ = Math.cos(yaw);
        double cosine = (dx * forwardX + dz * forwardZ) / length;
        double angle = Math.toDegrees(Math.acos(Math.clamp(cosine, -1.0, 1.0)));
        return angle <= spec.horizontalArcDegrees() * 0.5 + 1e-9;
    }

    public static boolean insideVerticalBounds(SweepSpec spec, double casterCenterY, double targetCenterY) {
        return Math.abs(targetCenterY - casterCenterY) <= spec.verticalRangeBlocks();
    }

    /** All bounds are measured from the live caster position to the live target center. */
    public static boolean eligible(SweepSpec spec, double casterCenterY, double casterX, double casterZ,
                                   double yawDegrees, double targetX, double targetCenterY, double targetZ) {
        double dx = targetX - casterX;
        double dz = targetZ - casterZ;
        return insideRange(spec, Math.hypot(dx, dz))
                && insideVerticalBounds(spec, casterCenterY, targetCenterY)
                && insideHorizontalArc(spec, yawDegrees, dx, dz);
    }

    /** Held ticks counted between press and release, floored at the minimum and capped at the maximum. */
    public static int heldTicks(SweepSpec spec, long pressTick, long releaseTick) {
        long elapsed = releaseTick - pressTick;
        long clamped = Math.max(spec.minChargeTicks(), Math.min(spec.maxChargeTicks(), elapsed));
        return (int) clamped;
    }

    /** The caller supplies the wall line-of-sight result; a blocked wall excludes the target. */
    public static boolean lineOfSightClear(boolean wallBlocked) {
        return !wallBlocked;
    }

    public static double damage(SweepSpec spec, int heldTicks) {
        int span = spec.maxChargeTicks() - spec.minChargeTicks();
        if (span <= 0) return spec.maxDamage();
        int clamped = Math.max(spec.minChargeTicks(), Math.min(spec.maxChargeTicks(), heldTicks));
        double progress = (clamped - spec.minChargeTicks()) / (double) span;
        return spec.minDamage() + (spec.maxDamage() - spec.minDamage()) * progress;
    }
}
