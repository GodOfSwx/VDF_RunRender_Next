package dev.archetype.vfx.core;

import com.google.gson.JsonElement;
import static dev.archetype.vfx.core.VdfLoader.object;
import static dev.archetype.vfx.core.validation.JsonValidation.numeric;

/** Optional bounded tangential energy release for fluid impacts. */
public record FluidImpactSplashSpec(double strength, double minSpeed) {
    public static final double DEFAULT_MIN_SPEED = 1.2;

    public FluidImpactSplashSpec {
        require(Double.isFinite(strength) && strength >= 0.0 && strength <= 1.0,
                "CORE_RANGE", "geometries.fluid.impact_splash.strength", "Strength must be within [0, 1]");
        require(Double.isFinite(minSpeed) && minSpeed >= 0.1,
                "CORE_RANGE", "geometries.fluid.impact_splash.min_speed", "Minimum speed must be finite and at least 0.1");
    }

    public static FluidImpactSplashSpec parse(JsonElement value) {
        var path = "geometries.fluid.impact_splash";
        var object = object(value, path, "strength", "min_speed");
        double strength = numeric(object.get("strength"), path + ".strength", 0.0, 1.0);
        double minSpeed = object.has("min_speed")
                ? numeric(object.get("min_speed"), path + ".min_speed", 0.1, Double.MAX_VALUE)
                : DEFAULT_MIN_SPEED;
        return new FluidImpactSplashSpec(strength, minSpeed);
    }

    private static void require(boolean condition, String code, String path, String message) {
        dev.archetype.vfx.core.validation.JsonValidation.require(condition, code, path, message);
    }
}
