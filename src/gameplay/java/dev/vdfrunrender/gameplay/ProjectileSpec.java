package dev.vdfrunrender.gameplay;

/**
 * Flight numbers for the prototype straight projectile. Deliberately only what the flight itself
 * owns: no damage, no radius, no pierce, no key or cooldown binding.
 *
 * @param speedBlocksPerTick distance travelled per tick, finite and positive
 * @param rangeBlocks        total straight-line travel before expiry, finite and positive
 */
public record ProjectileSpec(double speedBlocksPerTick, double rangeBlocks) {
    public ProjectileSpec {
        if (!Double.isFinite(speedBlocksPerTick) || speedBlocksPerTick <= 0.0) {
            throw new IllegalArgumentException("speedBlocksPerTick must be finite and positive");
        }
        if (!Double.isFinite(rangeBlocks) || rangeBlocks <= 0.0) {
            throw new IllegalArgumentException("rangeBlocks must be finite and positive");
        }
    }
}
