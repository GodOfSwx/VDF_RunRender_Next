package dev.vdfrunrender.gameplay;

/**
 * Pure pull arithmetic for the gravity orb. Minecraft-free: the caller supplies positions and
 * receives a unit direction plus a scalar strength, never a velocity write.
 *
 * <p>The strength falls off <em>linearly</em> from full at the dead-zone edge to zero at the rim.
 * A linear falloff was chosen over an inverse-square one because it reaches exactly zero at a known
 * radius: an inverse-square pull would still act beyond the nominal radius unless additionally
 * clamped, and would be unbounded near the centre.
 *
 * <p>Inside {@link #DEAD_ZONE_BLOCKS} the pull is skipped rather than normalised. The direction is
 * undefined at zero distance, so emitting one would jitter the target in a random direction each
 * tick.
 */
public final class GravityOrbPull {
    /**
     * Entities closer than this to the centre are not pulled. Two reasons: the direction is
     * undefined at zero distance, and a target already at the centre would oscillate across it.
     */
    public static final double DEAD_ZONE_BLOCKS = 0.5;

    private GravityOrbPull() {}

    /** Pull radius at a given held-tick count, ramping between the spec's minimum and maximum. */
    public static double radius(GravityOrbSpec spec, int heldTicks) {
        return ramp(spec.minRadiusBlocks(), spec.maxRadiusBlocks(), spec.progress(heldTicks));
    }

    /** Base pull strength at a given held-tick count, in blocks per tick at the dead-zone edge. */
    public static double pull(GravityOrbSpec spec, int heldTicks) {
        return ramp(spec.minPullStrength(), spec.maxPullStrength(), spec.progress(heldTicks));
    }

    /** Blast damage released at a given held-tick count. */
    public static double damage(GravityOrbSpec spec, int heldTicks) {
        return ramp(spec.minDamage(), spec.maxDamage(), spec.progress(heldTicks));
    }

    /**
     * Whether an entity at {@code distance} is inside the pull sphere. The rim itself is excluded,
     * so an entity exactly on the boundary is unaffected rather than pulled by a zero vector.
     */
    public static boolean eligible(GravityOrbSpec spec, double distance) {
        if (!Double.isFinite(distance)) return false;
        if (distance <= DEAD_ZONE_BLOCKS) return false;
        return distance < radius(spec, spec.maxChargeTicks());
    }

    /**
     * Whether an entity at {@code distance} is eligible given an explicit radius. Used per tick with
     * the radius for the current charge rather than always the maximum.
     */
    public static boolean eligible(double radius, double distance) {
        if (!(radius > 0.0) || !Double.isFinite(radius)) return false;
        if (!Double.isFinite(distance)) return false;
        if (distance <= DEAD_ZONE_BLOCKS) return false;
        return distance < radius;
    }

    /**
     * Pull strength at {@code distance} within {@code radius}, falling linearly to zero at the rim.
     * Returns zero at or inside the dead zone, and zero outside the sphere.
     *
     * <p>The falloff is measured from {@link #DEAD_ZONE_BLOCKS} inward rather than from the centre,
     * so the strength reaches exactly its base value at the dead-zone edge and exactly zero at the
     * rim, with no discontinuity in between.
     *
     * @throws IllegalArgumentException when {@code radius} is not finite and positive, or
     *         {@code basePull} is negative or non-finite
     */
    public static double strength(double basePull, double radius, double distance) {
        if (!(radius > 0.0) || !Double.isFinite(radius))
            throw new IllegalArgumentException("radius must be finite and positive");
        if (!Double.isFinite(basePull) || basePull < 0.0)
            throw new IllegalArgumentException("basePull must be finite and non-negative");
        if (!Double.isFinite(distance)) return 0.0;
        // Strictly inside the dead zone: no direction exists, so no pull is emitted.
        if (distance < DEAD_ZONE_BLOCKS) return 0.0;
        if (distance >= radius) return 0.0;
        double usable = radius - DEAD_ZONE_BLOCKS;
        if (!(usable > 0.0)) return basePull;
        double falloff = (radius - distance) / usable;
        return basePull * falloff;
    }

    /**
     * Unit vector pointing from the entity toward the orb centre, written into a caller-supplied
     * three-element array. Returns the same array so the call site can chain.
     *
     * @throws IllegalArgumentException when the offset is zero or non-finite, because no direction
     *         exists and picking one arbitrarily would make the pull non-deterministic
     */
    public static double[] direction(double centreX, double centreY, double centreZ,
                                     double entityX, double entityY, double entityZ) {
        return directionInto(new double[3], centreX, centreY, centreZ, entityX, entityY, entityZ);
    }

    /** Allocation-free variant for the per-tick loop: writes into {@code out}. */
    public static double[] directionInto(double[] out,
                                         double centreX, double centreY, double centreZ,
                                         double entityX, double entityY, double entityZ) {
        if (out == null || out.length < 3) throw new IllegalArgumentException("out must hold 3 doubles");
        double dx = centreX - entityX;
        double dy = centreY - entityY;
        double dz = centreZ - entityZ;
        if (!Double.isFinite(dx) || !Double.isFinite(dy) || !Double.isFinite(dz))
            throw new IllegalArgumentException("offset must be finite");
        double lengthSquared = dx * dx + dy * dy + dz * dz;
        if (!(lengthSquared > 1.0e-18))
            throw new IllegalArgumentException("offset is too small to have a direction");
        double inverse = 1.0 / Math.sqrt(lengthSquared);
        out[0] = dx * inverse;
        out[1] = dy * inverse;
        out[2] = dz * inverse;
        return out;
    }

    private static double ramp(double minimum, double maximum, double progress) {
        return minimum + (maximum - minimum) * progress;
    }
}
