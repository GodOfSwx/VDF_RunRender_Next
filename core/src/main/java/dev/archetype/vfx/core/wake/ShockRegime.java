package dev.archetype.vfx.core.wake;

/**
 * Aerodynamic shockwave regimes for supersonic and subsonic projectiles.
 * Pure mathematical classification strictly decoupled from platform libraries (Iron Rule 1).
 */
public enum ShockRegime {
    /**
     * Subsonic motion (M <= 1.0) or subsonic medium: no shockwave is active, only wake.
     */
    SUBSONIC,

    /**
     * Supersonic motion with attached conical shock (slender nose Rn/Rb < 0.20,
     * cone half-angle below attachment limit, low angle of attack).
     */
    ATTACHED_CONICAL,

    /**
     * Supersonic motion with detached bow shock (blunt nose Rn/Rb >= 0.20,
     * high cone half-angle, or high angle of attack).
     */
    DETACHED_BOW;

    /**
     * Theoretical asymptotic limit of maximum attached cone half-angle for air (gamma = 1.4)
     * as Mach number approaches infinity (~57.5 degrees).
     * Reference: NACA Report 1135 (Ames Research Staff, 1953).
     */
    public static final double MAX_ATTACHED_CONE_ANGLE_INF = Math.toRadians(57.5);

    /**
     * Calculates an empirical heuristic approximation of the maximum cone semi-vertex angle (radians)
     * for an attached conical shockwave in air (gamma = 1.4) as a function of Mach number.
     *
     * <p><strong>Engineering Classification Model:</strong> This is a conservative, monotonic procedural
     * VFX heuristic designed for robust real-time visual classification in game rendering, without
     * solving the complete Taylor-Maccoll non-linear boundary value ODE at runtime.
     *
     * <p>Characteristics of this empirical envelope:
     * <ul>
     *   <li>M &le; 1.0: theta_max = 0.0 deg (subsonic, no attached shock possible)</li>
     *   <li>M = 1.2: theta_max ~ 13.8 deg</li>
     *   <li>M = 2.0: theta_max ~ 32.1 deg</li>
     *   <li>M = 2.35: theta_max ~ 35.9 deg (safely attaches standard sharp cones, e.g., 10-deg cone)</li>
     *   <li>M = 5.0: theta_max ~ 47.3 deg</li>
     *   <li>M &rarr; &infin;: theta_max &rarr; 57.5 deg (theoretical asymptotic limit for gamma = 1.4)</li>
     * </ul>
     *
     * <p>Note: This heuristic acts as a conservative lower bound for attachment to ensure visual stability
     * and prevent premature detached shock flicker on slender supersonic projectiles. It does not claim
     * point-by-point numerical identity with the full Taylor-Maccoll detachment limit curves.
     *
     * @param mach Mach number (speed / soundSpeed)
     * @return maximum attached cone half-angle in radians (0.0 for M <= 1.0)
     */
    public static double maxAttachedConeAngle(double mach) {
        if (!Double.isFinite(mach) || mach <= 1.0) {
            return 0.0;
        }
        double mMinus1 = mach - 1.0;
        double ratio = mMinus1 / (mMinus1 + 1.25);
        return MAX_ATTACHED_CONE_ANGLE_INF * Math.pow(ratio, 0.72);
    }

    /**
     * Classifies the aerodynamic shockwave regime based on Mach number,
     * nose bluntness ratio (Rn / Rb), cone semi-vertex angle, and angle of attack.
     *
     * @param mach Mach number (speed / soundSpeed, must be finite and >= 0)
     * @param noseBluntness ratio of nose radius to base radius Rn / Rb in [0.0, 1.0]
     * @param coneHalfAngleRad projectile cone semi-vertex angle in radians (must be in (0, pi/2])
     * @param angleOfAttackRad angle between flight axis and relative airflow in radians (|AoA| in [0, pi])
     * @return the classified ShockRegime
     * @throws IllegalArgumentException if any input is non-finite, out of physical range, or NaN
     */
    public static ShockRegime classify(double mach, double noseBluntness, double coneHalfAngleRad, double angleOfAttackRad) {
        if (!Double.isFinite(mach) || !Double.isFinite(noseBluntness) ||
                !Double.isFinite(coneHalfAngleRad) || !Double.isFinite(angleOfAttackRad)) {
            throw new IllegalArgumentException("Shock regime parameters must be finite numbers");
        }
        if (mach < 0.0) {
            throw new IllegalArgumentException("Mach number must be non-negative, got: " + mach);
        }
        if (noseBluntness < 0.0 || noseBluntness > 1.0) {
            throw new IllegalArgumentException("Nose bluntness ratio Rn/Rb must be in [0.0, 1.0], got: " + noseBluntness);
        }
        if (coneHalfAngleRad <= 0.0 || coneHalfAngleRad > Math.PI * 0.5) {
            throw new IllegalArgumentException("coneHalfAngleRad must be in (0, pi/2], got: " + coneHalfAngleRad);
        }
        if (Math.abs(angleOfAttackRad) > Math.PI) {
            throw new IllegalArgumentException("angleOfAttackRad magnitude must be in [0, pi], got: " + angleOfAttackRad);
        }

        if (mach <= 1.0) {
            return SUBSONIC;
        }

        // Blunt nose threshold: Rn / Rb >= 0.20 always produces a detached bow shock
        if (noseBluntness >= 0.20) {
            return DETACHED_BOW;
        }

        // Total effective deflection angle: cone semi-vertex angle + angle of attack
        double effectiveDeflection = coneHalfAngleRad + Math.abs(angleOfAttackRad);
        double thetaMax = maxAttachedConeAngle(mach);

        if (effectiveDeflection <= thetaMax) {
            return ATTACHED_CONICAL;
        }

        return DETACHED_BOW;
    }
}
