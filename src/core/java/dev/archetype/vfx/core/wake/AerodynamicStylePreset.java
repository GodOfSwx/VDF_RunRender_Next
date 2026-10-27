package dev.archetype.vfx.core.wake;

import java.util.Locale;

/**
 * Reusable artistic style presets and spacing precedence resolver for aerodynamic wakes and shocks.
 * Pure Java 21 engine simulation component residing strictly in :core (Iron Rule 1).
 *
 * <p>Preserves physical vs visual separation: visual multipliers (scaleRadius, scaleLength)
 * only affect visual mesh emission and RenderBounds enclosing; they never alter physical pulse spacing,
 * Mach classification, or shock regime.</p>
 */
public record AerodynamicStylePreset(
        String id,
        int ordinal,
        double scaleRadius,
        double scaleLength,
        float rimBrightness,
        float edgeSharpness,
        double pulseSpacingBodyFactor,
        float decayPower
) {

    public static final AerodynamicStylePreset LEGACY_ADAPTIVE = new AerodynamicStylePreset(
            "legacy_adaptive", 0, 1.0, 1.0, 1.0f, 1.0f, 2.5, 1.0f
    );

    public static final AerodynamicStylePreset SUBTLE_REALISTIC = new AerodynamicStylePreset(
            "subtle_realistic", 1, 0.8, 0.8, 0.7f, 0.6f, 3.5, 2.0f
    );

    public static final AerodynamicStylePreset HEAVY_KINETIC = new AerodynamicStylePreset(
            "heavy_kinetic", 2, 1.4, 1.3, 1.3f, 1.0f, 2.0, 1.0f
    );

    public static final AerodynamicStylePreset ANIME_STYLIZED = new AerodynamicStylePreset(
            "anime_stylized", 3, 1.2, 1.5, 1.5f, 1.8f, 2.5, 0.5f
    );

    public static final AerodynamicStylePreset FLOW_CUT = new AerodynamicStylePreset(
            "flow_cut", 4, 1.4, 1.3, 1.3f, 1.0f, 2.0, 1.6f
    );

    /** Compact, pale pressure caps and a short nose-anchored envelope. */
    public static final AerodynamicStylePreset AIR_TUNNEL = new AerodynamicStylePreset(
            "air_tunnel", 5, 1.0, 1.0, 1.0f, 1.0f, 2.0, 1.0f
    );

    /**
     * Resolves the aerodynamic style preset by name. Falls back to LEGACY_ADAPTIVE if null,
     * empty, or unrecognized.
     *
     * @param name preset identifier string
     * @return the resolved AerodynamicStylePreset
     */
    public static AerodynamicStylePreset get(String name) {
        if (name == null || name.isBlank()) {
            return LEGACY_ADAPTIVE;
        }
        return switch (name.toLowerCase(Locale.ROOT).trim()) {
            case "subtle_realistic", "subtle" -> SUBTLE_REALISTIC;
            case "heavy_kinetic", "kinetic" -> HEAVY_KINETIC;
            case "anime_stylized", "anime" -> ANIME_STYLIZED;
            case "flow_cut" -> FLOW_CUT;
            case "air_tunnel", "air-tunnel" -> AIR_TUNNEL;
            default -> LEGACY_ADAPTIVE;
        };
    }

    /**
     * Resolves the aerodynamic style preset by integer ordinal.
     *
     * @param ordinal preset ordinal (0..5)
     * @return the resolved AerodynamicStylePreset
     */
    public static AerodynamicStylePreset fromOrdinal(int ordinal) {
        return switch (ordinal) {
            case 1 -> SUBTLE_REALISTIC;
            case 2 -> HEAVY_KINETIC;
            case 3 -> ANIME_STYLIZED;
            case 4 -> FLOW_CUT;
            case 5 -> AIR_TUNNEL;
            default -> LEGACY_ADAPTIVE;
        };
    }

    /**
     * Resolves the pulse spacing enforcing strict precedence:
     * <ol>
     *   <li>Explicit absolute distance ({@code pulse_interval_distance}) > 0 takes highest priority.</li>
     *   <li>Body factor ({@code pulse_spacing_body_factor}) > 0 multiplies physical diameter (2 * Rb).</li>
     *   <li>Default fallback: preset's default {@code pulseSpacingBodyFactor * (2 * Rb)}.</li>
     * </ol>
     *
     * @param absoluteDistance explicit absolute distance in meters (<= 0 if not specified)
     * @param bodyFactor explicit body factor multiplier (<= 0 if not specified)
     * @param physicalRb physical projected-area-equivalent base radius in meters
     * @param presetName preset identifier string
     * @return resolved physical spacing in meters
     */
    public static double resolveSpacing(double absoluteDistance, double bodyFactor, double physicalRb, String presetName) {
        if (Double.isFinite(absoluteDistance) && absoluteDistance > 0.0) {
            return absoluteDistance;
        }
        double diameter = 2.0 * physicalRb;
        if (Double.isFinite(bodyFactor) && bodyFactor > 0.0) {
            return bodyFactor * diameter;
        }
        AerodynamicStylePreset preset = get(presetName);
        return preset.pulseSpacingBodyFactor() * diameter;
    }
}
