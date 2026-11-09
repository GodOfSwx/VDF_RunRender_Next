package dev.vdfrunrender.gameplay;

/**
 * Prototype numbers for the single explosive projectile skill. Gameplay owns the flight numbers,
 * the separate cooldown, the blast damage/radius and the per-server active cap; the runtime binding
 * only turns them into Minecraft calls.
 */
public record ProjectileTuning(
        ProjectileSpec flight,
        int cooldownTicks,
        double damage,
        double radiusBlocks,
        int maxActive,
        boolean pierceEntities
) {
    /** 0.8 blocks/tick, 24 blocks of travel, 40-tick cooldown, 6 damage in a 3-block sphere. */
    public static final ProjectileTuning PROTOTYPE =
            new ProjectileTuning(new ProjectileSpec(0.8, 24.0), 40, 6.0, 3.0, 32, false);

    /**
     * Backwards-compatible constructor for a projectile that stops on the first entity it touches.
     * Every existing skill keeps that behaviour; only a skill that explicitly asks for piercing pays
     * the extra per-tick query.
     */
    public ProjectileTuning(ProjectileSpec flight, int cooldownTicks, double damage,
                            double radiusBlocks, int maxActive) {
        this(flight, cooldownTicks, damage, radiusBlocks, maxActive, false);
    }

    public ProjectileTuning {
        if (flight == null) throw new IllegalArgumentException("flight is required");
        if (cooldownTicks < 0) throw new IllegalArgumentException("cooldownTicks must be non-negative");
        if (!Double.isFinite(damage) || damage <= 0.0) throw new IllegalArgumentException("damage must be finite and positive");
        if (!Double.isFinite(radiusBlocks) || radiusBlocks < 0.0) throw new IllegalArgumentException("radiusBlocks must be finite and non-negative");
        if (maxActive < 1) throw new IllegalArgumentException("maxActive must be positive");
    }
}
