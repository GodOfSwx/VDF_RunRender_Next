package dev.archetype.vfx.core.v2.collision;

/**
 * Status returned by continuous collision detection queries.
 */
public enum QueryStatus {
    /**
     * Primitive pairs are strictly separated by more than the collision radius
     * across the entire time interval [0, 1].
     */
    SEPARATED,

    /**
     * Contact occurs within the time interval [0, 1] at or before the returned TOI.
     */
    CONTACT,

    /**
     * The query could not certify separation or contact within the iteration budget / precision limits.
     * Must be treated conservatively by the physics solver and NEVER defaulted to SEPARATED.
     */
    UNRESOLVED
}
