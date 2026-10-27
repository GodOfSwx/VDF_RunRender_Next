package dev.archetype.vfx.core.wake;

import dev.archetype.vfx.core.AirTunnelSpec;

/**
 * Deterministic, platform-independent timing and shape profile for the compact air-tunnel effect.
 *
 * <p>The projectile remains owned by the normal Core path. This profile only describes the
 * presentation layers shown around that path.</p>
 */
public final class AirTunnelProfile {
    public static final int DEFAULT_WAKE_COUNT = AirTunnelSpec.DEFAULT.wakeCount();
    @Deprecated
    public static final int WAKE_COUNT = DEFAULT_WAKE_COUNT;
    public static final int SHEATH_POINT_COUNT = 11;
    public static final double LAUNCH_TIME = 0.0;
    public static final double WAKE_FADE_AFTER_FLIGHT_START = AirTunnelSpec.DEFAULT.wakeFadeStartAfterFlightSeconds();
    public static final double WAKE_FADE_AFTER_FLIGHT_END = AirTunnelSpec.DEFAULT.wakeFadeEndAfterFlightSeconds();
    public static final double SHEATH_AFTER_FLIGHT = 0.01;
    private static final double REFERENCE_RADIUS = 0.42;
    private static final double FRONT_DEFAULT = 0.49 / 0.42;
    private static final double REAR_DEFAULT = 0.74 / 0.42;
    private static final double[] SHEATH_OFFSETS = {
            0.49, 0.47, 0.42, 0.32, 0.16, 0.0, -0.20, -0.37, -0.52, -0.65, -0.74
    };
    private static final double[] SHEATH_RADII = {
            0.0, 0.12, 0.25, 0.36, 0.435, 0.455, 0.46, 0.468, 0.48, 0.49, 0.49
    };
    private static final double[] SHEATH_ALPHAS = {
            0.065, 0.065, 0.060, 0.055, 0.048, 0.042, 0.032, 0.025, 0.014, 0.005, 0.0
    };
    private static final double[] WAKE_RADIAL_FRACTIONS = {0.0, 0.35, 0.70, 0.82, 0.90, 0.96, 1.0};
    private static final double[] WAKE_LAYER_ALPHA = {0.004, 0.006, 0.012, 0.04, 0.17, 0.55, 0.0};

    private final double range;
    private final double speed;
    private final double radius;
    private final double flightDuration;
    private final AirTunnelSpec spec;

    public AirTunnelProfile(double range, double speed, double radius, AirTunnelSpec spec) {
        if (!Double.isFinite(range) || range < 0.0) {
            throw new IllegalArgumentException("range must be nonnegative and finite");
        }
        if (!Double.isFinite(speed) || speed <= 0.0) {
            throw new IllegalArgumentException("speed must be positive and finite");
        }
        if (!Double.isFinite(radius) || radius <= 0.0) {
            throw new IllegalArgumentException("radius must be positive and finite");
        }
        double duration = range / speed;
        if (!Double.isFinite(duration) || duration < 0.0) {
            throw new IllegalArgumentException("range / speed must be nonnegative and finite");
        }
        this.range = range;
        this.speed = speed;
        this.radius = radius;
        this.flightDuration = duration;
        this.spec = spec != null ? spec : AirTunnelSpec.DEFAULT;

        if (range > 0.0) {
            double flightEnd = LAUNCH_TIME + duration;
            if (!Double.isFinite(flightEnd)) {
                throw new IllegalArgumentException("flightEnd must be finite");
            }
            double fadeStart = flightEnd + this.spec.wakeFadeStartAfterFlightSeconds();
            double wakeFadeEnd = flightEnd + this.spec.wakeFadeEndAfterFlightSeconds();
            if (!Double.isFinite(fadeStart) || !Double.isFinite(wakeFadeEnd)) {
                throw new IllegalArgumentException("Derived fade interval must be finite");
            }
            if (wakeFadeEnd <= fadeStart) {
                throw new IllegalArgumentException("Derived wake fade end must be strictly greater than fade start");
            }
        }
    }

    public AirTunnelProfile(double range, double speed, double radius) {
        this(range, speed, radius, AirTunnelSpec.DEFAULT);
    }

    public AirTunnelSpec spec() { return spec; }
    public int wakeCount() { return spec.wakeCount(); }
    public double range() { return range; }
    public double speed() { return speed; }
    public double radius() { return radius; }
    public double launchTime() { return LAUNCH_TIME; }
    public double flightDuration() { return flightDuration; }
    public double flightEndTime() { return LAUNCH_TIME + flightDuration; }
    public double fadeStartTime() { return flightEndTime() + spec.wakeFadeStartAfterFlightSeconds(); }
    public double wakeFadeEndTime() { return flightEndTime() + spec.wakeFadeEndAfterFlightSeconds(); }
    public double sheathEndTime() { return flightEndTime() + SHEATH_AFTER_FLIGHT; }
    public double endTime() { return range == 0.0 ? LAUNCH_TIME : Math.max(wakeFadeEndTime(), sheathEndTime()); }

    public double wakeBirthTime(int index) {
        checkWakeIndex(index);
        return LAUNCH_TIME + flightDuration * index / (spec.wakeCount() - 1.0);
    }

    public double wakeDistance(int index) {
        checkWakeIndex(index);
        return range * index / (spec.wakeCount() - 1.0);
    }

    public double wakeRadius(double age) {
        double deltaRatio = (spec.wakeRadiusStartRatio() == 2.0 && spec.wakeRadiusEndRatio() == 2.6)
                ? 0.6
                : (spec.wakeRadiusEndRatio() - spec.wakeRadiusStartRatio());
        return radius * (spec.wakeRadiusStartRatio() + deltaRatio * expansion(age));
    }

    /** Axial cap depth scales with the sphere while preserving the preview's .30..48 block span. */
    public double wakeDepth(double age) {
        return radius * (0.30 + 0.18 * expansion(age)) / REFERENCE_RADIUS;
    }

    /** One shared fade envelope makes the pressure caps disappear as a group. */
    public double wakeFade(double effectTime) {
        return 1.0 - smooth(fadeStartTime(), wakeFadeEndTime(), effectTime);
    }

    public double wakeOpacity(double age, double effectTime) {
        return 0.24 * smooth(0.0, 0.018, age) * wakeFade(effectTime);
    }

    /** The rotating two-lobe mask keeps the open cap rim visibly broken. */
    public double wakeAngularMask(double angle, int sequence) {
        checkWakeIndex(sequence);
        return 0.35 + 0.65 * smooth(-0.4, 0.3, Math.cos(2.0 * angle + sequence * 0.4));
    }

    public double wakeRadialFraction(int ring) {
        if (ring < 0 || ring >= WAKE_RADIAL_FRACTIONS.length) throw new IndexOutOfBoundsException(ring);
        return WAKE_RADIAL_FRACTIONS[ring];
    }

    public double wakeLayerAlpha(int ring) {
        if (ring < 0 || ring >= WAKE_LAYER_ALPHA.length) throw new IndexOutOfBoundsException(ring);
        return WAKE_LAYER_ALPHA[ring];
    }

    public double sheathOffset(int point) {
        checkSheathPoint(point);
        double z = SHEATH_OFFSETS[point];
        if (z > 0.0) {
            return (radius * z / REFERENCE_RADIUS) * (spec.sheathFrontRatio() / FRONT_DEFAULT);
        } else if (z < 0.0) {
            return (radius * z / REFERENCE_RADIUS) * (spec.sheathRearRatio() / REAR_DEFAULT);
        } else {
            return 0.0;
        }
    }

    public double sheathRadius(int point) {
        checkSheathPoint(point);
        return (radius * SHEATH_RADII[point] / REFERENCE_RADIUS) * spec.sheathRadiusScale();
    }

    public double sheathAlpha(int point) {
        checkSheathPoint(point);
        return Math.clamp(SHEATH_ALPHAS[point] * spec.sheathOpacityScale(), 0.0, 1.0);
    }

    public boolean sheathActive(double effectTime) {
        return range > 0.0 && effectTime >= LAUNCH_TIME && effectTime <= sheathEndTime();
    }

    public static double smooth(double low, double high, double value) {
        if (value <= low) return 0.0;
        if (value >= high) return 1.0;
        double t = (value - low) / (high - low);
        return t * t * (3.0 - 2.0 * t);
    }

    public double expansion(double age) {
        return smooth(spec.wakeExpansionStartSeconds(), spec.wakeExpansionEndSeconds(), Math.max(0.0, age));
    }

    private void checkWakeIndex(int index) {
        if (index < 0 || index >= spec.wakeCount()) throw new IndexOutOfBoundsException(index);
    }

    private void checkSheathPoint(int point) {
        if (point < 0 || point >= SHEATH_POINT_COUNT) throw new IndexOutOfBoundsException(point);
    }
}
