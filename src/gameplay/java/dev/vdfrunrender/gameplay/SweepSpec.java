package dev.vdfrunrender.gameplay;

/**
 * Prototype numbers for the single manual sweep skill. All values are sample settings and are not
 * a generic skill schema: charge window, contact delay, cooldown, a horizontal sector and a small
 * explicit vertical band, plus the linear damage ramp between the minimum and full charge.
 */
public record SweepSpec(
        int minChargeTicks,
        int maxChargeTicks,
        int contactDelayTicks,
        int cooldownTicks,
        double rangeBlocks,
        double horizontalArcDegrees,
        double verticalRangeBlocks,
        double minDamage,
        double maxDamage
) {
    public static final SweepSpec PROTOTYPE =
            new SweepSpec(4, 20, 4, 40, 4.0, 90.0, 2.0, 6.0, 9.0);

    public SweepSpec {
        if (minChargeTicks < 1) throw new IllegalArgumentException("minChargeTicks must be positive");
        if (maxChargeTicks < minChargeTicks) throw new IllegalArgumentException("maxChargeTicks must be >= minChargeTicks");
        if (contactDelayTicks < 1) throw new IllegalArgumentException("contactDelayTicks must be positive");
        if (cooldownTicks < 0) throw new IllegalArgumentException("cooldownTicks must be non-negative");
        if (!Double.isFinite(rangeBlocks) || rangeBlocks <= 0.0) throw new IllegalArgumentException("rangeBlocks must be finite and positive");
        if (!Double.isFinite(horizontalArcDegrees) || horizontalArcDegrees <= 0.0 || horizontalArcDegrees > 360.0)
            throw new IllegalArgumentException("horizontalArcDegrees must be within (0, 360]");
        if (!Double.isFinite(verticalRangeBlocks) || verticalRangeBlocks < 0.0)
            throw new IllegalArgumentException("verticalRangeBlocks must be finite and non-negative");
        if (!Double.isFinite(minDamage) || minDamage <= 0.0) throw new IllegalArgumentException("minDamage must be finite and positive");
        if (!Double.isFinite(maxDamage) || maxDamage < minDamage) throw new IllegalArgumentException("maxDamage must be >= minDamage");
    }
}
