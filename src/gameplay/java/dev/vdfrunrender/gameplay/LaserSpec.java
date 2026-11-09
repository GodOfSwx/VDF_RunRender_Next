package dev.vdfrunrender.gameplay;

/**
 * Numbers for the H-key charged sustained beam. Values are deliberately explicit rather than a
 * generic skill schema: a 4..20 tick charge window, a 36 tick beam that pulses every 12 ticks, a
 * 40 tick cooldown on a valid release, 16 blocks of reach and a 3..5 linear damage ramp. The beam
 * radius is gameplay reach around the ray, not a rendering parameter.
 */
public record LaserSpec(
        int minChargeTicks,
        int maxChargeTicks,
        int durationTicks,
        int pulseIntervalTicks,
        int cooldownTicks,
        double rangeBlocks,
        double beamRadiusBlocks,
        double minDamage,
        double maxDamage
) {
    public static final LaserSpec PROTOTYPE =
            new LaserSpec(4, 20, 36, 12, 40, 16.0, 0.35, 3.0, 5.0);

    public LaserSpec {
        if (minChargeTicks < 1) throw new IllegalArgumentException("minChargeTicks must be positive");
        if (maxChargeTicks < minChargeTicks) throw new IllegalArgumentException("maxChargeTicks must be >= minChargeTicks");
        if (durationTicks < 1) throw new IllegalArgumentException("durationTicks must be positive");
        if (pulseIntervalTicks < 1) throw new IllegalArgumentException("pulseIntervalTicks must be positive");
        if (cooldownTicks < 0) throw new IllegalArgumentException("cooldownTicks must be non-negative");
        if (!Double.isFinite(rangeBlocks) || rangeBlocks <= 0.0)
            throw new IllegalArgumentException("rangeBlocks must be finite and positive");
        if (!Double.isFinite(beamRadiusBlocks) || beamRadiusBlocks <= 0.0)
            throw new IllegalArgumentException("beamRadiusBlocks must be finite and positive");
        if (!Double.isFinite(minDamage) || minDamage <= 0.0)
            throw new IllegalArgumentException("minDamage must be finite and positive");
        if (!Double.isFinite(maxDamage) || maxDamage < minDamage)
            throw new IllegalArgumentException("maxDamage must be >= minDamage");
    }

    /** Exclusive tick at which the beam (and its life after the last damage pulse) ends. */
    public long endTickExclusive(long releaseTick) {
        long end = releaseTick + durationTicks;
        return end < releaseTick ? Long.MAX_VALUE : end;
    }
}
