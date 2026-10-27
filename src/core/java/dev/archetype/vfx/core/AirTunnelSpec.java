package dev.archetype.vfx.core;

import java.util.Objects;

/**
 * Resolved, immutable configuration for the air tunnel wake, sheath, and ground presentation layers.
 */
public record AirTunnelSpec(
        int wakeCount,
        double sheathFrontRatio,
        double sheathRearRatio,
        double sheathRadiusScale,
        double sheathOpacityScale,
        double wakeRadiusStartRatio,
        double wakeRadiusEndRatio,
        double wakeExpansionStartSeconds,
        double wakeExpansionEndSeconds,
        double wakeFadeStartAfterFlightSeconds,
        double wakeFadeEndAfterFlightSeconds,
        GroundCompressionSpec ground
) {
    public static final AirTunnelSpec DEFAULT = new AirTunnelSpec(
            8,
            0.49 / 0.42,
            0.74 / 0.42,
            1.0,
            1.0,
            2.0,
            2.6,
            0.02,
            0.42,
            0.19,
            0.53,
            GroundCompressionSpec.DEFAULT
    );

    public AirTunnelSpec(
            int wakeCount,
            double sheathFrontRatio,
            double sheathRearRatio,
            double sheathRadiusScale,
            double sheathOpacityScale
    ) {
        this(
                wakeCount,
                sheathFrontRatio,
                sheathRearRatio,
                sheathRadiusScale,
                sheathOpacityScale,
                2.0,
                2.6,
                0.02,
                0.42,
                0.19,
                0.53,
                GroundCompressionSpec.DEFAULT
        );
    }

    public AirTunnelSpec(
            int wakeCount,
            double sheathFrontRatio,
            double sheathRearRatio,
            double sheathRadiusScale,
            double sheathOpacityScale,
            double wakeRadiusStartRatio,
            double wakeRadiusEndRatio,
            double wakeExpansionStartSeconds,
            double wakeExpansionEndSeconds,
            double wakeFadeStartAfterFlightSeconds,
            double wakeFadeEndAfterFlightSeconds
    ) {
        this(
                wakeCount,
                sheathFrontRatio,
                sheathRearRatio,
                sheathRadiusScale,
                sheathOpacityScale,
                wakeRadiusStartRatio,
                wakeRadiusEndRatio,
                wakeExpansionStartSeconds,
                wakeExpansionEndSeconds,
                wakeFadeStartAfterFlightSeconds,
                wakeFadeEndAfterFlightSeconds,
                GroundCompressionSpec.DEFAULT
        );
    }

    public AirTunnelSpec {
        Objects.requireNonNull(ground, "ground is required");
        if (wakeCount < 2 || wakeCount > 64) {
            throw new CoreException("CORE_RANGE", "aerodynamics.overrides.air_tunnel.wake_count",
                    "wake_count must be an integer in [2, 64]");
        }
        if (!Double.isFinite(sheathFrontRatio) || sheathFrontRatio <= 0.0 || sheathFrontRatio > 16.0) {
            throw new CoreException("CORE_RANGE", "aerodynamics.overrides.air_tunnel.sheath_front_ratio",
                    "sheath_front_ratio must be in (0, 16]");
        }
        if (!Double.isFinite(sheathRearRatio) || sheathRearRatio <= 0.0 || sheathRearRatio > 16.0) {
            throw new CoreException("CORE_RANGE", "aerodynamics.overrides.air_tunnel.sheath_rear_ratio",
                    "sheath_rear_ratio must be in (0, 16]");
        }
        if (!Double.isFinite(sheathRadiusScale) || sheathRadiusScale <= 0.0 || sheathRadiusScale > 8.0) {
            throw new CoreException("CORE_RANGE", "aerodynamics.overrides.air_tunnel.sheath_radius_scale",
                    "sheath_radius_scale must be in (0, 8]");
        }
        if (!Double.isFinite(sheathOpacityScale) || sheathOpacityScale < 0.0 || sheathOpacityScale > 8.0) {
            throw new CoreException("CORE_RANGE", "aerodynamics.overrides.air_tunnel.sheath_opacity_scale",
                    "sheath_opacity_scale must be in [0, 8]");
        }

        if (!Double.isFinite(wakeRadiusStartRatio) || wakeRadiusStartRatio <= 0.0 || wakeRadiusStartRatio > 8.0) {
            throw new CoreException("CORE_RANGE", "aerodynamics.overrides.air_tunnel.wake_radius_start_ratio",
                    "wake_radius_start_ratio must be in (0, 8]");
        }
        if (!Double.isFinite(wakeRadiusEndRatio) || wakeRadiusEndRatio < wakeRadiusStartRatio || wakeRadiusEndRatio > 8.0) {
            throw new CoreException("CORE_RANGE", "aerodynamics.overrides.air_tunnel.wake_radius_end_ratio",
                    "wake_radius_end_ratio must be in [wake_radius_start_ratio, 8]");
        }
        if (!Double.isFinite(wakeExpansionStartSeconds) || wakeExpansionStartSeconds < 0.0 || wakeExpansionStartSeconds >= wakeExpansionEndSeconds) {
            throw new CoreException("CORE_RANGE", "aerodynamics.overrides.air_tunnel.wake_expansion_start_seconds",
                    "wake_expansion_start_seconds must be in [0, wake_expansion_end_seconds)");
        }
        if (!Double.isFinite(wakeExpansionEndSeconds) || wakeExpansionEndSeconds <= wakeExpansionStartSeconds || wakeExpansionEndSeconds > 10.0) {
            throw new CoreException("CORE_RANGE", "aerodynamics.overrides.air_tunnel.wake_expansion_end_seconds",
                    "wake_expansion_end_seconds must be in (wake_expansion_start_seconds, 10]");
        }
        if (!Double.isFinite(wakeFadeStartAfterFlightSeconds) || wakeFadeStartAfterFlightSeconds < 0.0 || wakeFadeStartAfterFlightSeconds >= wakeFadeEndAfterFlightSeconds) {
            throw new CoreException("CORE_RANGE", "aerodynamics.overrides.air_tunnel.wake_fade_start_after_flight_seconds",
                    "wake_fade_start_after_flight_seconds must be in [0, wake_fade_end_after_flight_seconds)");
        }
        if (!Double.isFinite(wakeFadeEndAfterFlightSeconds) || wakeFadeEndAfterFlightSeconds <= wakeFadeStartAfterFlightSeconds || wakeFadeEndAfterFlightSeconds > 10.0) {
            throw new CoreException("CORE_RANGE", "aerodynamics.overrides.air_tunnel.wake_fade_end_after_flight_seconds",
                    "wake_fade_end_after_flight_seconds must be in (wake_fade_start_after_flight_seconds, 10]");
        }
    }
}
