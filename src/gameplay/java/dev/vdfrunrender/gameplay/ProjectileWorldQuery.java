package dev.vdfrunrender.gameplay;

/**
 * One query answered per tick for a non-terminal projectile. The adapter fills in the nearest
 * blocking contact, the nearest entity contact and the loaded/unloaded boundary that fall inside
 * the requested continuous segment; distances are measured from the queried {@code from} point and
 * must not exceed the segment length.
 *
 * <p>The same instance is reused for every query, so an adapter must clear nothing: the engine
 * calls {@link #clear()} before each query and reads the holder immediately after. Implementations
 * must not retain the holder.
 */
public interface ProjectileWorldQuery {
    /**
     * Answers one swept segment. {@code from} is the current flight position and {@code to} is the
     * end of the clipped segment (the position after travel, or the remaining-range endpoint).
     */
    void query(double fromX, double fromY, double fromZ, double toX, double toY, double toZ,
               ProjectileCandidates out);
}
