package dev.vdfrunrender.gameplay;

/**
 * Prototype numbers for the gravity orb: a charge that pulls nearby living entities toward the
 * centre, then releases as a blast.
 *
 * <p>Three ramps share one clamped held-tick count (see {@link GravityOrbPull}): the pull radius,
 * the pull strength, and the released blast damage. Holding past {@code maxChargeTicks} stays at
 * full charge instead of overflowing, so an over-held charge is never stronger than a full one.
 *
 * <p>The pull only reaches inside {@code maxRadiusBlocks}. An entity at the rim is pulled by zero;
 * an entity outside is not pulled at all. This differs from a plain blast radius on purpose: a pull
 * that reached its full strength at the rim would drag targets in from outside the sphere.
 */
public record GravityOrbSpec(
        int minChargeTicks,
        int maxChargeTicks,
        int cooldownTicks,
        ProjectileSpec flight,
        double minRadiusBlocks,
        double maxRadiusBlocks,
        double minPullStrength,
        double maxPullStrength,
        double minDamage,
        double maxDamage,
        int maxPulledPerTick,
        int maxActive
) {
    /**
     * 8..40 tick hold (0.4s..2s), 60-tick cooldown, 0.7 blocks/tick for 22 blocks, 2..6 block pull
     * radius, 0.05..0.35 blocks/tick pull strength, 4..12 blast damage, at most 32 pulled entities
     * per tick.
     */
    public static final GravityOrbSpec PROTOTYPE = new GravityOrbSpec(
            8, 40, 60,
            new ProjectileSpec(0.7, 22.0),
            2.0, 6.0,
            0.05, 0.35,
            4.0, 12.0,
            32, 32);

    public GravityOrbSpec {
        if (minChargeTicks < 1) throw new IllegalArgumentException("minChargeTicks must be positive");
        if (maxChargeTicks < minChargeTicks)
            throw new IllegalArgumentException("maxChargeTicks must be >= minChargeTicks");
        if (cooldownTicks < 0) throw new IllegalArgumentException("cooldownTicks must be non-negative");
        if (flight == null) throw new IllegalArgumentException("flight is required");
        positive(minRadiusBlocks, "minRadiusBlocks");
        if (maxRadiusBlocks < minRadiusBlocks)
            throw new IllegalArgumentException("maxRadiusBlocks must be >= minRadiusBlocks");
        finiteNonNegative(minPullStrength, "minPullStrength");
        if (maxPullStrength < minPullStrength)
            throw new IllegalArgumentException("maxPullStrength must be >= minPullStrength");
        positive(minDamage, "minDamage");
        if (maxDamage < minDamage) throw new IllegalArgumentException("maxDamage must be >= minDamage");
        if (maxPulledPerTick < 1) throw new IllegalArgumentException("maxPulledPerTick must be positive");
        if (maxActive < 1) throw new IllegalArgumentException("maxActive must be positive");
    }

    /** Fraction of the charge window that has elapsed, in {@code [0, 1]}. */
    public double progress(int heldTicks) {
        int span = maxChargeTicks - minChargeTicks;
        if (span <= 0) return 1.0;
        int clamped = Math.max(minChargeTicks, Math.min(maxChargeTicks, heldTicks));
        return (clamped - minChargeTicks) / (double) span;
    }

    private static void positive(double value, String field) {
        if (!Double.isFinite(value) || value <= 0.0)
            throw new IllegalArgumentException(field + " must be finite and positive");
    }

    private static void finiteNonNegative(double value, String field) {
        if (!Double.isFinite(value) || value < 0.0)
            throw new IllegalArgumentException(field + " must be finite and non-negative");
    }
}
