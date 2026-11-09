package dev.vdfrunrender.gameplay;

import java.util.UUID;

/**
 * The full release pose and charge state of one sustained laser. The client contributes none of
 * these values: origin, direction (pitch included), held ticks and damage are locked by the server
 * at release and reused for every pulse.
 */
public record LaserCast(
        UUID caster,
        long releaseTick,
        long endTickExclusive,
        int heldTicks,
        double damage,
        double originX,
        double originY,
        double originZ,
        double directionX,
        double directionY,
        double directionZ
) {
    public LaserCast {
        if (caster == null) throw new IllegalArgumentException("caster is required");
        if (endTickExclusive <= releaseTick) throw new IllegalArgumentException("endTickExclusive must be after releaseTick");
        if (heldTicks < 0) throw new IllegalArgumentException("heldTicks must be non-negative");
        if (!Double.isFinite(damage) || damage <= 0.0) throw new IllegalArgumentException("damage must be finite and positive");
        for (double value : new double[]{originX, originY, originZ, directionX, directionY, directionZ}) {
            if (!Double.isFinite(value)) throw new IllegalArgumentException("pose must be finite");
        }
    }
}
