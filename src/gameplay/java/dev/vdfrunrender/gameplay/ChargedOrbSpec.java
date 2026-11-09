package dev.vdfrunrender.gameplay;

/**
 * Prototype numbers for the K-key charged explosive orb. Explicit rather than a generic skill
 * schema: a 6..30 tick hold window, a 40 tick cooldown committed only by an admitted launch, the
 * shared straight flight (0.8 blocks/tick, 24 blocks) and a linear damage/radius ramp.
 *
 * <p>Releasing before the minimum fires nothing and commits no cooldown. Holding past the maximum
 * stays at full charge; the charge clock does not overflow the ramp.
 */
public record ChargedOrbSpec(
        int minChargeTicks,
        int maxChargeTicks,
        int cooldownTicks,
        ProjectileSpec flight,
        double minDamage,
        double maxDamage,
        double minRadiusBlocks,
        double maxRadiusBlocks,
        int maxActive
) {
    /** 6..30 tick hold, 40-tick cooldown, 0.8 blocks/tick for 24 blocks, 4..10 damage, 2..4 radius. */
    public static final ChargedOrbSpec PROTOTYPE = new ChargedOrbSpec(
            6, 30, 40, new ProjectileSpec(0.8, 24.0), 4.0, 10.0, 2.0, 4.0, 32);

    public ChargedOrbSpec {
        if (minChargeTicks < 1) throw new IllegalArgumentException("minChargeTicks must be positive");
        if (maxChargeTicks < minChargeTicks) throw new IllegalArgumentException("maxChargeTicks must be >= minChargeTicks");
        if (cooldownTicks < 0) throw new IllegalArgumentException("cooldownTicks must be non-negative");
        if (flight == null) throw new IllegalArgumentException("flight is required");
        if (!Double.isFinite(minDamage) || minDamage <= 0.0)
            throw new IllegalArgumentException("minDamage must be finite and positive");
        if (!Double.isFinite(maxDamage) || maxDamage < minDamage)
            throw new IllegalArgumentException("maxDamage must be >= minDamage");
        if (!Double.isFinite(minRadiusBlocks) || minRadiusBlocks <= 0.0)
            throw new IllegalArgumentException("minRadiusBlocks must be finite and positive");
        if (!Double.isFinite(maxRadiusBlocks) || maxRadiusBlocks < minRadiusBlocks)
            throw new IllegalArgumentException("maxRadiusBlocks must be >= minRadiusBlocks");
        if (maxActive < 1) throw new IllegalArgumentException("maxActive must be positive");
    }

    /**
     * Per-flight tuning stored on the projectile attachment. The cooldown field is unused after
     * admission (the engine owns the K cooldown), so it is zero here rather than a second gate.
     */
    public ProjectileTuning tuningFor(int heldTicks) {
        return new ProjectileTuning(flight, 0, ChargedOrbCharge.damage(this, heldTicks),
                ChargedOrbCharge.radius(this, heldTicks), maxActive);
    }
}
