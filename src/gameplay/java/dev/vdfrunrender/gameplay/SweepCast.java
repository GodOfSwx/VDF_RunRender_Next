package dev.vdfrunrender.gameplay;

import java.util.Objects;
import java.util.UUID;

/**
 * One accepted sweep charge that is due to resolve at {@code contactTick}. The release yaw is
 * captured here; the caster's live position and the target centers are read only at contact.
 */
public record SweepCast(UUID caster, long releaseTick, long contactTick, int heldTicks,
                        double damage, float yawDegrees) {
    public SweepCast {
        Objects.requireNonNull(caster, "caster");
        if (releaseTick < 0) throw new IllegalArgumentException("releaseTick must be non-negative");
        if (contactTick <= releaseTick) throw new IllegalArgumentException("contactTick must be after releaseTick");
        if (heldTicks < 1) throw new IllegalArgumentException("heldTicks must be positive");
        if (!Double.isFinite(damage) || damage <= 0.0) throw new IllegalArgumentException("damage must be finite and positive");
        if (!Float.isFinite(yawDegrees)) throw new IllegalArgumentException("yawDegrees must be finite");
    }
}
