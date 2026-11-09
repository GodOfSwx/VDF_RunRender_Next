package dev.archetype.vfx.core.wake;

/** Pure, deterministic envelopes for the cosmetic ground response of the air-tunnel effect. */
public final class GroundCompressionMath {
    public static final double TAIL_SECONDS = 2.50;
    private static final double IMPULSE_RISE_SECONDS = 0.10;
    private static final double FADE_START_SECONDS = 2.12;

    private GroundCompressionMath() {}

    /**
     * Maps station age to normalized 2.50s reference time based on recoverySeconds.
     * <p>
     * Returns 0.0 if {@code ageSeconds} or {@code recoverySeconds} are non-finite or non-positive.
     * To guarantee that callers never receive {@code NaN} or {@code Infinity}, intermediate
     * overflow (e.g. from subnormal {@code recoverySeconds} or extreme age values) falls back to 0.0.
     * Note: Returning 0.0 upon overflow is an intentional fallback policy, not an exact mathematical
     * normalization for extreme out-of-range inputs.
     */
    public static double normalizeAge(double ageSeconds, double recoverySeconds) {
        if (!Double.isFinite(ageSeconds) || ageSeconds < 0.0) return 0.0;
        if (!Double.isFinite(recoverySeconds) || recoverySeconds <= 0.0) return 0.0;
        if (recoverySeconds == TAIL_SECONDS) return ageSeconds;
        double normalized = ageSeconds * (TAIL_SECONDS / recoverySeconds);
        return Double.isFinite(normalized) ? normalized : 0.0;
    }

    /** Returns the shared compression envelope for one point on the flight path. */
    public static double envelope(double ageSeconds) {
        if (!Double.isFinite(ageSeconds) || ageSeconds < 0.0 || ageSeconds >= TAIL_SECONDS) return 0.0;
        double rise = smoothstep(0.0, IMPULSE_RISE_SECONDS, ageSeconds);
        double fade = 1.0 - smoothstep(FADE_START_SECONDS, TAIL_SECONDS, ageSeconds);
        return rise * fade;
    }

    /** Negative values sink the cosmetic trough overlay below its sampled surface. */
    public static double surfaceOffset(double lateralFraction, double radius, double ageSeconds) {
        if (!Double.isFinite(lateralFraction) || !Double.isFinite(radius) || radius <= 0.0) return 0.0;
        double x = Math.abs(lateralFraction);
        double trough = Math.exp(-square(x / 0.48));
        double rim = Math.exp(-square((x - 0.82) / 0.16));
        return radius * envelope(ageSeconds) * (-0.18 * trough + 0.40 * rim);
    }

    /** Overload supporting surface relief scaling. */
    public static double surfaceOffset(double lateralFraction, double radius, double ageSeconds, double surfaceReliefScale) {
        return surfaceOffset(lateralFraction, radius, ageSeconds) * surfaceReliefScale;
    }

    /** Opacity envelope for the soft dust wisps. */
    public static double dustOpacity(double ageSeconds) {
        if (!Double.isFinite(ageSeconds) || ageSeconds < 0.0 || ageSeconds >= 1.45) return 0.0;
        return smoothstep(0.0, 0.09, ageSeconds) * (1.0 - smoothstep(0.48, 1.45, ageSeconds));
    }

    /** Deterministic per-clod visibility; clods settle and fade after the compression impulse. */
    public static double debrisOpacity(double ageSeconds, long seed, int station, int piece) {
        if (!Double.isFinite(ageSeconds) || ageSeconds < 0.0 || ageSeconds >= 2.20) return 0.0;
        double delay = 0.025 + 0.11 * unit(seed, station, piece, 0);
        double localAge = ageSeconds - delay;
        return smoothstep(0.0, 0.07, localAge) * (1.0 - smoothstep(1.35, 2.20, localAge));
    }

    /** Small ballistic hop in blocks, clamped when the clod returns to the sampled surface. */
    public static double debrisLift(double ageSeconds, long seed, int station, int piece) {
        if (!Double.isFinite(ageSeconds) || ageSeconds <= 0.0) return 0.0;
        double velocity = 0.65 + 0.75 * unit(seed, station, piece, 1);
        double gravity = 2.7 + 1.0 * unit(seed, station, piece, 2);
        return Math.max(0.0, velocity * ageSeconds - 0.5 * gravity * ageSeconds * ageSeconds);
    }

    /** Stable value in [0,1), independent of the JVM's random implementation. */
    public static double unit(long seed, int station, int piece, int channel) {
        long value = seed + 0x9E3779B97F4A7C15L * (station + 1L)
                + 0xD1B54A32D192ED03L * (piece + 1L)
                + 0x94D049BB133111EBL * (channel + 1L);
        value = (value ^ (value >>> 30)) * 0xBF58476D1CE4E5B9L;
        value = (value ^ (value >>> 27)) * 0x94D049BB133111EBL;
        value ^= value >>> 31;
        return (value >>> 11) * 0x1.0p-53;
    }

    private static double smoothstep(double lo, double hi, double value) {
        double t = Math.clamp((value - lo) / (hi - lo), 0.0, 1.0);
        return t * t * (3.0 - 2.0 * t);
    }

    private static double square(double value) { return value * value; }
}
