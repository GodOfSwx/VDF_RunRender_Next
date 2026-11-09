package dev.vdfrunrender.gameplay;

/**
 * Pure charge arithmetic for the K charged orb. Minecraft-free: held ticks are counted between the
 * server press tick and the server release tick; the client never supplies a charge value.
 *
 * <p>{@link #heldTicks} floors at the minimum and caps at the maximum, so an over-held charge stays
 * at full strength instead of wrapping. Damage and radius ramp linearly over the same clamped
 * window. The displayed {@link #progress} is clamped to {@code [0, 1]} separately so an over-held
 * charge never renders past a full bar.
 */
public final class ChargedOrbCharge {
    private ChargedOrbCharge() {}

    /** Held ticks between press and release, floored at the minimum and capped at the maximum. */
    public static int heldTicks(ChargedOrbSpec spec, long pressTick, long releaseTick) {
        long elapsed = releaseTick - pressTick;
        long clamped = Math.max(spec.minChargeTicks(), Math.min(spec.maxChargeTicks(), elapsed));
        return (int) clamped;
    }

    /**
     * Display progress in {@code [0, 1]} from zero to the cap. This is the local HUD's approximation
     * only; the server's {@link #heldTicks} is authoritative for the launched orb.
     */
    public static float progress(ChargedOrbSpec spec, long pressTick, long nowTick) {
        long elapsed = nowTick - pressTick;
        if (elapsed <= 0) return 0.0F;
        if (elapsed >= spec.maxChargeTicks()) return 1.0F;
        return (float) (elapsed / (double) spec.maxChargeTicks());
    }

    /** Ready-to-release progress in {@code [0, 1]} where the minimum marker sits. */
    public static float minimumProgress(ChargedOrbSpec spec) {
        return spec.minChargeTicks() / (float) spec.maxChargeTicks();
    }

    /** True once a release would be admitted rather than rejected as an early tap. */
    public static boolean ready(ChargedOrbSpec spec, long pressTick, long nowTick) {
        return nowTick - pressTick >= spec.minChargeTicks();
    }

    /** Linear damage ramp between the minimum and full charge; never below the minimum. */
    public static double damage(ChargedOrbSpec spec, int heldTicks) {
        return ramp(spec.minDamage(), spec.maxDamage(), spec, heldTicks);
    }

    /** Linear blast-radius ramp between the minimum and full charge. */
    public static double radius(ChargedOrbSpec spec, int heldTicks) {
        return ramp(spec.minRadiusBlocks(), spec.maxRadiusBlocks(), spec, heldTicks);
    }

    private static double ramp(double minimum, double maximum, ChargedOrbSpec spec, int heldTicks) {
        int span = spec.maxChargeTicks() - spec.minChargeTicks();
        if (span <= 0) return maximum;
        int clamped = Math.max(spec.minChargeTicks(), Math.min(spec.maxChargeTicks(), heldTicks));
        double fraction = (clamped - spec.minChargeTicks()) / (double) span;
        return minimum + (maximum - minimum) * fraction;
    }
}
