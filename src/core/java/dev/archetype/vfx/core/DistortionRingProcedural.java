package dev.archetype.vfx.core;

/**
 * Procedural mathematical evaluation for un-solvered DISTORTION_WAVE expanding ring ripples.
 * Pure simulation math: platform-independent with zero runtime or Minecraft dependencies.
 */
public final class DistortionRingProcedural {
    private DistortionRingProcedural() {}

    /** Threshold policy for culling degenerate radial spans (span <= 1e-6). */
    public static final double SPAN_CULL_THRESHOLD = 1e-6;

    /** Nominal ring thickness ratio relative to total radial span (15%). */
    public static final double THICKNESS_RATIO = 0.15;

    /**
     * Returns true if the radial span is degenerate and should be culled by policy.
     */
    public static boolean isDegenerateSpan(double minRadius, double maxRadius) {
        return (maxRadius - minRadius) <= SPAN_CULL_THRESHOLD;
    }

    /**
     * Calculates the phase tau in [0, 1) given component age and period.
     * At age = k * period (k integer), wraps exactly to 0.0.
     */
    public static double phase(double age, double period) {
        if (age < 0 || period <= 0) return 0.0;
        double normalized = age / period;
        double tau = normalized - Math.floor(normalized);
        return (tau >= 1.0) ? 0.0 : Math.max(0.0, tau);
    }

    /**
     * Calculates outer radius at phase tau in [0, 1).
     */
    public static double outerRadius(double minRadius, double maxRadius, double tau) {
        return minRadius + tau * (maxRadius - minRadius);
    }

    /**
     * Calculates nominal thickness (15% of radial span).
     */
    public static double nominalThickness(double minRadius, double maxRadius) {
        return THICKNESS_RATIO * Math.max(0.0, maxRadius - minRadius);
    }

    /**
     * Calculates inner radius at phase tau, clamped to minRadius.
     */
    public static double innerRadius(double minRadius, double maxRadius, double tau) {
        double outer = outerRadius(minRadius, maxRadius, tau);
        double nominal = nominalThickness(minRadius, maxRadius);
        return Math.max(minRadius, outer - nominal);
    }

    /**
     * Calculates effective ring thickness at phase tau:
     * - At tau = 0: exactly 0.
     * - For tau in [0, 0.15]: expands linearly as tau * span.
     * - For tau >= 0.15: constant at 15% of span.
     */
    public static double effectiveThickness(double minRadius, double maxRadius, double tau) {
        return outerRadius(minRadius, maxRadius, tau) - innerRadius(minRadius, maxRadius, tau);
    }

    /**
     * Calculates optical displacement attenuation / alpha:
     * - At wrap point tau = 0: maxAlpha * opacity.
     * - As tau -> 1-: approaches 0.
     */
    public static double opticalStrength(double maxAlpha, double opacity, double tau) {
        return maxAlpha * Math.max(0.0, 1.0 - tau) * Math.max(0.0, opacity);
    }

    /**
     * Calculates bounding radius given maxRadius and 3-axis scale.
     */
    public static double boundingRadius(double maxRadius, double scaleX, double scaleY, double scaleZ) {
        double maxScale = Math.max(Math.abs(scaleX), Math.max(Math.abs(scaleY), Math.abs(scaleZ)));
        return maxRadius * maxScale;
    }
}
