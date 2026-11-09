package dev.vdfrunrender.gameplay;

/** Fixed gameplay numbers for the single prototype skill. */
public record StrikeSpec(double range, double damage, int cooldownTicks) {
    public static final StrikeSpec DEFAULT = new StrikeSpec(12.0, 6.0, 40);

    public StrikeSpec {
        if (!Double.isFinite(range) || range <= 0.0) throw new IllegalArgumentException("range must be finite and positive");
        if (!Double.isFinite(damage) || damage <= 0.0) throw new IllegalArgumentException("damage must be finite and positive");
        if (cooldownTicks < 0) throw new IllegalArgumentException("cooldownTicks must be non-negative");
    }
}
