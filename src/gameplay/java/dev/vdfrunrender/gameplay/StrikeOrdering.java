package dev.vdfrunrender.gameplay;

/**
 * Pure ordering rule for an instantaneous strike. Distances are measured from the caster's eye
 * along the same ray; {@link #NO_HIT} marks a ray that produced no block or entity hit.
 */
public final class StrikeOrdering {
    public static final double NO_HIT = Double.POSITIVE_INFINITY;

    public enum Hit { NONE, BLOCK, ENTITY }

    private StrikeOrdering() {}

    public static Hit choose(double range, double blockDistance, boolean hasEntity, double entityDistance) {
        if (hasEntity && entityDistance <= range && entityDistance < blockDistance) return Hit.ENTITY;
        if (blockDistance <= range) return Hit.BLOCK;
        return Hit.NONE;
    }
}
