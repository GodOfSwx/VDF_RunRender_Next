package dev.archetype.vfx.core.wake;

/**
 * Pure mathematical functions for quadric surfaces of revolution (elliptic, parabolic, hyperbolic).
 * Implicit form: F(x, y, z) = x^2 + y^2 - 2 * Rc * z + (1 - epsilon^2) * z^2 = 0
 * Decoupled 100% from any game engine or rendering libraries (Iron Rule 1).
 */
public final class QuadricProfileMath {

    private QuadricProfileMath() {}

    /**
     * Calculates the unit outward normal vector at a point (x, y, z) on the quadric surface
     * using the exact implicit gradient grad(F) = (2x, 2y, -2Rc + 2(1 - eps^2)z).
     * At apex (0, 0, 0), denominator is strictly Rc > 0, producing exact (0, 0, -1) with zero singularity.
     *
     * @param x coordinate on surface
     * @param y coordinate on surface
     * @param z axial coordinate on surface
     * @param rc nose radius of curvature (Rc > 0)
     * @param epsilon eccentricity (eps == 0: sphere, eps == 1: paraboloid, eps > 1: hyperboloid)
     * @param outNormal destination array of length 3 to store (nx, ny, nz)
     */
    public static void calculateNormal(double x, double y, double z, double rc, double epsilon, double[] outNormal) {
        if (rc <= 0.0) {
            throw new IllegalArgumentException("Nose radius of curvature Rc must be > 0, got: " + rc);
        }
        // Implicit gradient components (divided by 2):
        // grad(F)/2 = (x, y, (1 - eps^2)*z - rc)
        double gx = x;
        double gy = y;
        double gz = (1.0 - epsilon * epsilon) * z - rc;

        double lenSq = gx * gx + gy * gy + gz * gz;
        if (lenSq <= 1e-24) {
            outNormal[0] = 0.0;
            outNormal[1] = 0.0;
            outNormal[2] = -1.0;
            return;
        }

        double invLen = 1.0 / Math.sqrt(lenSq);
        outNormal[0] = gx * invLen;
        outNormal[1] = gy * invLen;
        outNormal[2] = gz * invLen;
    }

    /**
     * Calculates the cross-sectional radius r(z) at axial distance z from the apex.
     * r^2(z) = 2 * Rc * z - (1 - epsilon^2) * z^2.
     *
     * @param z axial distance (z >= 0)
     * @param rc nose radius of curvature (Rc > 0)
     * @param epsilon eccentricity
     * @return cross-sectional radius >= 0.0
     */
    public static double radiusAt(double z, double rc, double epsilon) {
        if (z <= 0.0) return 0.0;
        double rSq = 2.0 * rc * z - (1.0 - epsilon * epsilon) * z * z;
        return rSq > 0.0 ? Math.sqrt(rSq) : 0.0;
    }

    /**
     * Returns the maximum valid axial length for flaring profiles.
     * When epsilon < 1 (ellipsoid), dr/dz > 0 only for z <= Rc / (1 - eps^2).
     * For paraboloid (eps=1) and hyperboloid (eps>1), radius flares indefinitely.
     */
    public static double maxFlaringLength(double rc, double epsilon) {
        if (epsilon < 1.0) {
            return rc / (1.0 - epsilon * epsilon);
        }
        return Double.POSITIVE_INFINITY;
    }

    public static final double MAX_SUPPORTED_GEOMETRY_DIMENSION = 10_000.0;

    /**
     * Solves for axial depth z(r) given radius r, nose curvature kappa = 1/Rc,
     * and asymptotic flaring angle tangent squared tan2Beta = epsilon^2 - 1.
     * Uses the Citardauq quadratic formulation to guarantee numerical stability
     * and zero loss of significance:
     * z(r) = (kappa * r^2) / (1 + sqrt(1 + tan2Beta * kappa^2 * r^2)).
     *
     * In the transonic limit as M -> 1+, kappa -> 0 and depth z(r) -> 0 smoothly
     * without division by zero, floating point overflow, or singularity.
     *
     * <p>For non-physical, ultra-high curvatures on paraboloids (tan2Beta == 0), depth scales
     * analytically as 0.5 * kappa * r^2. If kappa * r^2 exceeds Double.MAX_VALUE, Double.POSITIVE_INFINITY
     * is returned according to standard IEEE 754 arithmetic.
     *
     * @param r cross-sectional radius (0 <= r <= MAX_SUPPORTED_GEOMETRY_DIMENSION)
     * @param kappa nose curvature (1 / Rc >= 0)
     * @param tan2Beta asymptotic flaring angle tan^2(beta) >= 0 (for M > 1, 1 / (M^2 - 1))
     * @return axial depth z >= 0
     * @throws IllegalArgumentException if parameters are non-finite, out of physical range, or exceed MAX_SUPPORTED_GEOMETRY_DIMENSION
     */
    public static double depthAtRadiusCurvature(double r, double kappa, double tan2Beta) {
        if (!Double.isFinite(r) || !Double.isFinite(kappa) || !Double.isFinite(tan2Beta)) {
            throw new IllegalArgumentException("Parameters must be finite, got r=" + r + ", kappa=" + kappa + ", tan2Beta=" + tan2Beta);
        }
        if (kappa < 0.0 || tan2Beta < 0.0) {
            throw new IllegalArgumentException("Curvature kappa and tan2Beta must be non-negative");
        }
        if (r > MAX_SUPPORTED_GEOMETRY_DIMENSION) {
            throw new IllegalArgumentException("Radius exceeds maximum supported geometry dimension: " + r);
        }
        if (r <= 0.0 || kappa <= 0.0) {
            return 0.0;
        }

        // Dimensionless product u = kappa * r
        double u = kappa * r;
        if (tan2Beta == 0.0) {
            // Paraboloid (epsilon == 1.0): exact analytical solution z = kappa * r^2 / 2
            return 0.5 * u * r;
        }
        if (u > 1.0e7) {
            // Asymptotic reformulation for large u = kappa * r:
            // z(r) = r / (1/u + sqrt(tan2Beta + 1/u^2))
            // Uses Math.hypot to avoid underflow/overflow when squaring invU or sqrt(tan2Beta)
            double invU = 1.0 / u;
            double hypotTerm = Math.hypot(Math.sqrt(tan2Beta), invU);
            double denom = invU + hypotTerm;
            return r / denom;
        }

        // For moderate u, use Citardauq quadratic formulation with Math.hypot
        // to prevent overflow of (sqrt(tan2Beta) * u)^2
        double w = Math.sqrt(tan2Beta) * u;
        double sqrtTerm = Math.hypot(1.0, w);
        return (u * r) / (1.0 + sqrtTerm);
    }

    /**
     * Inverse quadric depth solver from nose radius of curvature rc and eccentricity epsilon.
     * Overload for direct geometry parametrization.
     *
     * <p>For ellipsoids (epsilon &lt; 1.0), the real cross-sectional radius cannot exceed the equatorial
     * radius {@code rMax = rc / sqrt(1 - eps^2)}. To accommodate floating-point round-off, a numerical
     * tolerance window of {@code [rMax, rMax + 1e-9]} is supported, clamping the returned depth to the
     * equatorial apex-to-equator depth {@code z = rc / (1 - eps^2)}. Any radius exceeding {@code rMax + 1e-9}
     * throws {@link IllegalArgumentException}.
     *
     * @param r cross-sectional radius (0 <= r <= rMax for ellipsoid)
     * @param rc nose radius of curvature (rc > 0)
     * @param epsilon eccentricity (eps >= 0)
     * @return axial depth z >= 0
     * @throws IllegalArgumentException if r exceeds the maximum real radius of an ellipsoid (epsilon < 1)
     *                                  beyond the numerical tolerance window (r > rMax + 1e-9),
     *                                  or if parameters are non-finite or non-positive
     */
    public static double depthAtRadius(double r, double rc, double epsilon) {
        if (!Double.isFinite(r) || !Double.isFinite(rc) || !Double.isFinite(epsilon)) {
            throw new IllegalArgumentException("Parameters must be finite, got r=" + r + ", rc=" + rc + ", epsilon=" + epsilon);
        }
        if (rc <= 0.0 || epsilon < 0.0) {
            throw new IllegalArgumentException("rc must be > 0 and epsilon must be >= 0");
        }
        if (r > MAX_SUPPORTED_GEOMETRY_DIMENSION) {
            throw new IllegalArgumentException("Radius exceeds maximum supported geometry dimension: " + r);
        }
        if (r <= 0.0) {
            return 0.0;
        }

        double kappa = 1.0 / rc;
        double tan2Beta = epsilon * epsilon - 1.0;
        if (tan2Beta >= 0.0) {
            return depthAtRadiusCurvature(r, kappa, tan2Beta);
        } else {
            // Ellipsoid flaring branch (epsilon < 1):
            // Maximum real cross-sectional radius is at the equator: rMax = rc / sqrt(1 - eps^2)
            double oneMinusEps2 = 1.0 - epsilon * epsilon;
            double rMax = rc / Math.sqrt(oneMinusEps2);

            if (r > rMax + 1e-9) {
                throw new IllegalArgumentException("Requested radius " + r + " exceeds maximum ellipsoid radius " + rMax +
                        " for rc=" + rc + ", epsilon=" + epsilon);
            }
            if (r >= rMax - 1e-9) {
                return rc / oneMinusEps2;
            }

            double a = oneMinusEps2 * kappa;
            double disc = 1.0 - a * kappa * r * r;
            // Handle numerical boundary precision around disc = 0 within [rMax, rMax + 1e-9]
            if (disc <= 0.0) {
                return rc / oneMinusEps2;
            }
            return (kappa * r * r) / (1.0 + Math.sqrt(disc));
        }
    }

    /**
     * Calculates the Billig empirical nose curvature kappa = 1 / Rc for a blunt body
     * or spherical cap at supersonic Mach number.
     * Rc / Rn = 1.143 * exp(0.54 / (M - 1)^1.2) for M > 1.0.
     * For M <= 1.0 (subsonic), returns 0.0 (transonic safe flat disk).
     *
     * @param rn physical nose radius (rn > 0)
     * @param mach Mach number
     * @return curvature kappa >= 0.0
     */
    public static double billigCurvature(double rn, double mach) {
        if (!Double.isFinite(rn) || rn <= 0.0) {
            throw new IllegalArgumentException("Nose radius Rn must be finite and > 0, got: " + rn);
        }
        if (!Double.isFinite(mach) || mach <= 1.0) {
            return 0.0;
        }
        double exponent = -0.54 / Math.pow(mach - 1.0, 1.2);
        if (exponent < -700.0) {
            return 0.0;
        }
        return (1.0 / (1.143 * rn)) * Math.exp(exponent);
    }

    /**
     * Calculates the asymptotic eccentricity of the hyperbolic bow shockwave.
     * epsilon = sec(beta) = M / sqrt(M^2 - 1) for M > 1.0.
     * For M <= 1.0, returns 1.0 (parabolic/neutral default).
     *
     * Asymptotically stable for arbitrarily large M (approaches 1.0 without overflow).
     *
     * @param mach Mach number
     * @return eccentricity epsilon >= 1.0
     */
    public static double hyperbolicEccentricity(double mach) {
        if (!Double.isFinite(mach) || mach <= 1.0) {
            return 1.0;
        }
        if (mach > 1e8) {
            return 1.0;
        }
        return mach / Math.sqrt(mach * mach - 1.0);
    }

    /**
     * Calculates tan^2(beta) = epsilon^2 - 1 = 1 / (M^2 - 1) for M > 1.0.
     *
     * @param mach Mach number
     * @return tan^2(beta) >= 0.0, or POSITIVE_INFINITY for M <= 1.0
     */
    public static double tangentSquaredMachAngle(double mach) {
        if (!Double.isFinite(mach) || mach <= 1.0) {
            return Double.POSITIVE_INFINITY;
        }
        if (mach > 1e8) {
            return 1.0 / (mach * mach);
        }
        return 1.0 / (mach * mach - 1.0);
    }

    /**
     * Computes the maximum safe cross-sectional radius for quadric surface sampling
     * such that depth z(r) <= lMax for all r in [0, rSafe], preventing mesh vertices
     * from exceeding axial cutoff length lMax while guaranteeing all vertices lie
     * strictly on the analytical quadric surface F(x, y, z) = 0.
     *
     * @param rVisual requested visual radius (rVisual > 0)
     * @param lMax maximum allowable axial length (lMax > 0)
     * @param rc nose radius of curvature (rc > 0)
     * @param epsilon eccentricity (epsilon >= 0)
     * @return safe domain radius in (0, rVisual]
     */
    public static double computeSafeDomainRadius(double rVisual, double lMax, double rc, double epsilon) {
        if (!Double.isFinite(rVisual) || !Double.isFinite(lMax) || !Double.isFinite(rc) || !Double.isFinite(epsilon)) {
            throw new IllegalArgumentException("Parameters must be finite");
        }
        if (rVisual <= 0.0 || lMax <= 0.0 || rc <= 0.0 || epsilon < 0.0) {
            throw new IllegalArgumentException("Radii and lengths must be positive, epsilon >= 0");
        }
        if (rVisual > MAX_SUPPORTED_GEOMETRY_DIMENSION) {
            throw new IllegalArgumentException("rVisual exceeds maximum supported geometry dimension: " + rVisual);
        }

        double effectiveLMax = lMax;
        if (epsilon < 1.0) {
            double maxFlaringL = rc / (1.0 - epsilon * epsilon);
            effectiveLMax = Math.min(lMax, maxFlaringL);
        }

        double rAtLMax = radiusAt(effectiveLMax, rc, epsilon);
        return Math.min(rVisual, rAtLMax);
    }

    /**
     * Computes the maximum safe cross-sectional radius using curvature kappa and tan^2(beta)
     * such that depthAtRadiusCurvature(rSafe, kappa, tan2Beta) <= lMax.
     *
     * <p>First checks if the depth at requested {@code rVisual} already satisfies {@code depth(rVisual) <= lMax}.
     * If so, {@code rVisual} is returned directly, avoiding division {@code 2.0 / kappa} when kappa is extremely small.
     * Otherwise, analytically solves the quadric boundary at {@code z = lMax}.
     *
     * @param rVisual requested visual radius (rVisual > 0)
     * @param lMax maximum allowable axial length (lMax > 0)
     * @param kappa nose curvature (kappa >= 0)
     * @param tan2Beta tan^2(beta) >= 0
     * @return safe domain radius in (0, rVisual]
     */
    public static double computeSafeDomainRadiusCurvature(double rVisual, double lMax, double kappa, double tan2Beta) {
        if (!Double.isFinite(rVisual) || !Double.isFinite(lMax) || !Double.isFinite(kappa) || !Double.isFinite(tan2Beta)) {
            throw new IllegalArgumentException("Parameters must be finite");
        }
        if (rVisual <= 0.0 || lMax <= 0.0 || kappa < 0.0 || tan2Beta < 0.0) {
            throw new IllegalArgumentException("Radii and lengths must be positive, kappa >= 0, tan2Beta >= 0");
        }
        if (rVisual > MAX_SUPPORTED_GEOMETRY_DIMENSION) {
            throw new IllegalArgumentException("rVisual exceeds maximum supported geometry dimension: " + rVisual);
        }
        if (kappa <= 0.0) {
            // Transonic flat disk: z is identically 0 <= lMax for any finite radius
            return rVisual;
        }

        // Fast-path: if depth at requested rVisual already satisfies axial cutoff lMax,
        // rVisual is safe and we avoid any inverse boundary calculations.
        double zVisual = depthAtRadiusCurvature(rVisual, kappa, tan2Beta);
        if (zVisual <= lMax) {
            return rVisual;
        }

        // Analytical quadric radius at z = lMax:
        // r^2 = 2 * (lMax / kappa) + (sqrt(tan2Beta) * lMax)^2
        // Group (lMax / kappa) and (sqrt(tan2Beta) * lMax) to eliminate intermediate overflow
        // when kappa is subnormal or near Double.MIN_NORMAL (e.g. kappa = 1e-310).
        double termLinear = 2.0 * (lMax / kappa);
        double wL = Math.sqrt(tan2Beta) * lMax;
        double rSqAtLMax = termLinear + wL * wL;
        double rAtLMax = rSqAtLMax > 0.0 ? Math.sqrt(rSqAtLMax) : 0.0;

        return Math.min(rVisual, rAtLMax);
    }
}
