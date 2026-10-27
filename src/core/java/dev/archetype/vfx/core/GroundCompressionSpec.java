package dev.archetype.vfx.core;

/**
 * Resolved, immutable configuration for the cosmetic ground compression response of an air tunnel.
 */
public record GroundCompressionSpec(
        boolean enabled,
        double widthScale,
        double surfaceReliefScale,
        double opacityScale,
        double recoverySeconds
) {
    public static final GroundCompressionSpec DEFAULT = new GroundCompressionSpec(true, 1.0, 1.0, 1.0, 2.50);

    public GroundCompressionSpec {
        if (!Double.isFinite(widthScale) || widthScale < 0.5 || widthScale > 2.0) {
            throw new CoreException("CORE_RANGE", "aerodynamics.overrides.air_tunnel.ground.width_scale",
                    "width_scale must be in [0.5, 2.0]");
        }
        if (!Double.isFinite(surfaceReliefScale) || surfaceReliefScale < 0.0 || surfaceReliefScale > 2.0) {
            throw new CoreException("CORE_RANGE", "aerodynamics.overrides.air_tunnel.ground.surface_relief_scale",
                    "surface_relief_scale must be in [0, 2]");
        }
        if (!Double.isFinite(opacityScale) || opacityScale < 0.0 || opacityScale > 2.0) {
            throw new CoreException("CORE_RANGE", "aerodynamics.overrides.air_tunnel.ground.opacity_scale",
                    "opacity_scale must be in [0, 2]");
        }
        if (!Double.isFinite(recoverySeconds) || recoverySeconds < 0.10 || recoverySeconds > 10.0) {
            throw new CoreException("CORE_RANGE", "aerodynamics.overrides.air_tunnel.ground.recovery_seconds",
                    "recovery_seconds must be in [0.10, 10]");
        }
    }
}
