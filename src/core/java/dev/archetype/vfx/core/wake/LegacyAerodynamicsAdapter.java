package dev.archetype.vfx.core.wake;

import dev.archetype.vfx.core.Model;
import java.util.Map;

/**
 * Adapter ensuring 100% backward compatibility with legacy procedural profiles and parameter aliases.
 * Adheres strictly to the activation precedence in Section 6 and Section 10.A of the Aerodynamics Feature Contract.
 */
public final class LegacyAerodynamicsAdapter {

    private LegacyAerodynamicsAdapter() {}

    /**
     * Resolves the effective AerodynamicsSpec for a definition.
     * Evaluates explicit component bindings first, followed by legacy synthesis if applicable.
     */
    public static Model.AerodynamicsSpec resolveAerodynamics(Model.Definition def) {
        if (def == null) return Model.AerodynamicsSpec.DISABLED;

        // 1. Check for explicitly enabled component
        for (var comp : def.components().values()) {
            var aero = comp.aerodynamics();
            if (aero != null && aero.enabled()) {
                return aero;
            }
        }

        // 2. Resolve candidate bound component
        String boundId = resolveBoundComponentId(def);
        if (boundId == null) {
            return Model.AerodynamicsSpec.DISABLED;
        }

        // 3. Check legacy triggers
        if (!hasLegacyTriggers(def)) {
            return Model.AerodynamicsSpec.DISABLED;
        }

        // 4. Synthesize legacy_adaptive spec using legacy parameter aliases
        return synthesizeLegacySpec(def);
    }

    /**
     * Resolves the bound component ID for aerodynamics simulation.
     * Returns the explicitly bound component ID, or selects a candidate for legacy VFX,
     * or null if aerodynamics is inactive or explicitly disabled.
     */
    public static String resolveBoundComponentId(Model.Definition def) {
        if (def == null || def.components().isEmpty()) return null;

        // Priority 1: Component with explicitly enabled aerodynamics
        for (var comp : def.components().values()) {
            if (comp.aerodynamics() != null && comp.aerodynamics().enabled()) {
                return comp.id();
            }
        }

        // If no component has enabled == true, check if legacy triggers are present
        if (!hasLegacyTriggers(def)) {
            return null;
        }

        // Check priority candidate components with role "CORE" or id "head" or "projectile"
        for (var comp : def.components().values()) {
            if ("CORE".equalsIgnoreCase(comp.role()) || "head".equalsIgnoreCase(comp.id()) || "projectile".equalsIgnoreCase(comp.id())) {
                if (comp.aerodynamics() != null && comp.aerodynamics().explicit() && !comp.aerodynamics().enabled()) {
                    // Explicitly disabled: do NOT reactivate!
                    continue;
                }
                return comp.id();
            }
        }

        // Fallback: first component that is not explicitly disabled
        for (var comp : def.components().values()) {
            if (comp.aerodynamics() == null || !comp.aerodynamics().explicit() || comp.aerodynamics().enabled()) {
                return comp.id();
            }
        }

        return null;
    }

    /**
     * Detects whether the definition includes legacy aerodynamic profiles or parameters.
     */
    public static boolean hasLegacyTriggers(Model.Definition def) {
        if (def == null) return false;

        // Global disable check
        var params = def.defaultParameters();
        if (params != null) {
            Double aeroEnabled = params.get("aerodynamic_enabled");
            if (aeroEnabled != null && aeroEnabled <= 0.0) {
                return false;
            }
        }

        // Procedural Profile aliases
        String profile = def.metadata() != null ? def.metadata().proceduralProfile() : null;
        if ("runrender:aerodynamics".equals(profile) || "runrender:aerodynamic_vfx".equals(profile)) {
            return true;
        }

        // Parameter aliases for legacy aerodynamic activation
        if (params != null) {
            if (params.containsKey("aerodynamic_base_radius")
                    || (params.containsKey("aerodynamic_vfx") && params.get("aerodynamic_vfx") > 0.0)
                    || (params.containsKey("aerodynamic_enabled") && params.get("aerodynamic_enabled") > 0.0)) {
                return true;
            }
        }

        return false;
    }

    private static Model.AerodynamicsSpec synthesizeLegacySpec(Model.Definition def) {
        var params = def.defaultParameters() != null ? def.defaultParameters() : Map.<String, Double>of();

        double soundSpeed = params.containsKey("sound_speed") ? params.get("sound_speed") : Double.NaN;
        double baseRadius = params.containsKey("aerodynamic_base_radius") ? params.get("aerodynamic_base_radius")
                : params.getOrDefault("wake_radius", 0.25);
        double bluntness = Double.NaN;
        if (params.containsKey("wake_nose_radius")) {
            double noseRadius = params.get("wake_nose_radius");
            bluntness = baseRadius > 1e-6 ? (noseRadius / baseRadius) : Double.NaN;
        } else if (params.containsKey("wake_epsilon")) {
            bluntness = params.get("wake_epsilon");
        }
        double coneHalfAngleDeg = params.containsKey("cone_half_angle") ? params.get("cone_half_angle") : Double.NaN;
        double scaleRadius = params.containsKey("wake_scale_radius") ? params.get("wake_scale_radius") : Double.NaN;
        double scaleLength = params.containsKey("wake_scale_length") ? params.get("wake_scale_length") : Double.NaN;
        // Legacy aerodynamic wake uses adaptive spacing max(5.0 * Rb, (v * tau_min) / N_budget).
        // Legacy wake_spacing is preserved for non-aerodynamic wake and computeSubSteps,
        // and must NOT be mapped to V1 explicit absolute distance override.
        double pulseIntervalDist = Double.NaN;
        double pulseSpacingBodyFactor = Double.NaN;
        double rimBrightness = params.containsKey("wake_rim_brightness") ? params.get("wake_rim_brightness") : Double.NaN;
        double edgeSharpness = params.containsKey("wake_edge_sharpness") ? params.get("wake_edge_sharpness") : Double.NaN;

        return new Model.AerodynamicsSpec(
                false, // synthesized, not explicitly authored
                true,  // enabled
                "legacy_adaptive",
                soundSpeed,
                bluntness,
                coneHalfAngleDeg,
                scaleRadius,
                scaleLength,
                pulseIntervalDist,
                pulseSpacingBodyFactor,
                rimBrightness,
                edgeSharpness
        );
    }
}
