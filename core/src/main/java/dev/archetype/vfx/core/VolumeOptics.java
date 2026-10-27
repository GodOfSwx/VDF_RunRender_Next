package dev.archetype.vfx.core;

/**
 * Optical integration kernel for volumetric participating media.
 * Evaluates extinction, emission, transmittance, and compositing with zero heap allocation.
 */
public final class VolumeOptics {

    private VolumeOptics() {}

    /**
     * Integrates optical properties over a single homogeneous segment of length L.
     * Computes transmittance T = exp(-sigma * L) and emitted radiance E = j * K.
     *
     * @param sigma  extinction coefficient (absorption * rho), non-negative and finite
     * @param j      source radiance (emission * rho * sampleScalar), non-negative and finite
     * @param L      world segment length, non-negative and finite
     * @param out    caller-owned output array, receives [T, E] at offset
     * @param offset destination offset in out
     */
    public static void integrate(double sigma, double j, double L, double[] out, int offset) {
        if (out == null || offset < 0 || offset + 2 > out.length) {
            throw new IllegalArgumentException("Invalid output array or offset");
        }
        if (Double.isNaN(sigma) || Double.isInfinite(sigma) || sigma < 0.0
                || Double.isNaN(j) || Double.isInfinite(j) || j < 0.0
                || Double.isNaN(L) || Double.isInfinite(L) || L < 0.0) {
            throw new IllegalArgumentException("Optical inputs must be finite and non-negative");
        }

        double T;
        double E;

        if (L == 0.0) {
            T = 1.0;
            E = 0.0;
        } else if (j == 0.0) {
            E = 0.0;
            T = StrictMath.exp(-sigma * L);
        } else if (sigma == 0.0) {
            T = 1.0;
            E = j * L;
        } else {
            double tau = sigma * L;
            if (Double.isInfinite(tau)) {
                // Large L/sigma limit with finite inputs: T -> 0, K -> 1/sigma, E -> j/sigma
                T = 0.0;
                E = j / sigma;
            } else if (tau == 0.0) {
                T = 1.0;
                E = j * L;
            } else {
                T = StrictMath.exp(-tau);
                double phi = -StrictMath.expm1(-tau) / tau;
                double K = L * phi;
                E = j * K;
            }
        }

        if (!Double.isFinite(T) || !Double.isFinite(E)) {
            throw new ArithmeticException("Optical integration result overflowed finite range");
        }

        out[offset] = T;
        out[offset + 1] = E;
    }

    /**
     * Integrates 3-channel RGB optical properties over a homogeneous segment of length L.
     *
     * @param sigma  extinction coefficient, non-negative and finite
     * @param jR     source radiance red channel, non-negative and finite
     * @param jG     source radiance green channel, non-negative and finite
     * @param jB     source radiance blue channel, non-negative and finite
     * @param L      world segment length, non-negative and finite
     * @param out    caller-owned output array, receives [T, Er, Eg, Eb] at offset
     * @param offset destination offset in out
     */
    public static void integrateRgb(
            double sigma, double jR, double jG, double jB, double L,
            double[] out, int offset
    ) {
        if (out == null || offset < 0 || offset + 4 > out.length) {
            throw new IllegalArgumentException("Invalid output array or offset");
        }
        if (Double.isNaN(sigma) || Double.isInfinite(sigma) || sigma < 0.0
                || Double.isNaN(jR) || Double.isInfinite(jR) || jR < 0.0
                || Double.isNaN(jG) || Double.isInfinite(jG) || jG < 0.0
                || Double.isNaN(jB) || Double.isInfinite(jB) || jB < 0.0
                || Double.isNaN(L) || Double.isInfinite(L) || L < 0.0) {
            throw new IllegalArgumentException("Optical inputs must be finite and non-negative");
        }

        double T;
        double Er;
        double Eg;
        double Eb;

        if (L == 0.0) {
            T = 1.0;
            Er = 0.0;
            Eg = 0.0;
            Eb = 0.0;
        } else if (sigma == 0.0) {
            T = 1.0;
            Er = jR * L;
            Eg = jG * L;
            Eb = jB * L;
        } else {
            double tau = sigma * L;
            double K;
            if (Double.isInfinite(tau)) {
                T = 0.0;
                K = 1.0 / sigma;
            } else if (tau == 0.0) {
                T = 1.0;
                K = L;
            } else {
                T = StrictMath.exp(-tau);
                double phi = -StrictMath.expm1(-tau) / tau;
                K = L * phi;
            }
            Er = jR * K;
            Eg = jG * K;
            Eb = jB * K;
        }

        if (!Double.isFinite(T) || !Double.isFinite(Er) || !Double.isFinite(Eg) || !Double.isFinite(Eb)) {
            throw new ArithmeticException("Optical RGB integration result overflowed finite range");
        }

        out[offset] = T;
        out[offset + 1] = Er;
        out[offset + 2] = Eg;
        out[offset + 3] = Eb;
    }

    /**
     * Composes near and far optical properties along a ray:
     * T = Tnear * Tfar
     * E = Enear + Tnear * Efar
     * Enforces physical transmittance T in [0, 1].
     */
    public static void compose(double tNear, double eNear, double tFar, double eFar, double[] out, int offset) {
        if (out == null || offset < 0 || offset + 2 > out.length) {
            throw new IllegalArgumentException("Invalid output array or offset");
        }
        if (!Double.isFinite(tNear) || tNear < 0.0 || tNear > 1.0
                || !Double.isFinite(eNear) || eNear < 0.0
                || !Double.isFinite(tFar) || tFar < 0.0 || tFar > 1.0
                || !Double.isFinite(eFar) || eFar < 0.0) {
            throw new IllegalArgumentException("Optical inputs must be finite and non-negative, with transmittance in [0, 1]");
        }

        double t = tNear * tFar;
        double e = eNear + tNear * eFar;

        if (!Double.isFinite(t) || !Double.isFinite(e)) {
            throw new ArithmeticException("Composed optical results overflowed finite range");
        }

        out[offset] = t;
        out[offset + 1] = e;
    }

    /**
     * Composes near and far 3-channel RGB optical properties along a ray.
     * Enforces physical transmittance T in [0, 1].
     */
    public static void composeRgb(
            double tNear, double erNear, double egNear, double ebNear,
            double tFar, double erFar, double egFar, double ebFar,
            double[] out, int offset
    ) {
        if (out == null || offset < 0 || offset + 4 > out.length) {
            throw new IllegalArgumentException("Invalid output array or offset");
        }
        if (!Double.isFinite(tNear) || tNear < 0.0 || tNear > 1.0
                || !Double.isFinite(erNear) || erNear < 0.0
                || !Double.isFinite(egNear) || egNear < 0.0
                || !Double.isFinite(ebNear) || ebNear < 0.0
                || !Double.isFinite(tFar) || tFar < 0.0 || tFar > 1.0
                || !Double.isFinite(erFar) || erFar < 0.0
                || !Double.isFinite(egFar) || egFar < 0.0
                || !Double.isFinite(ebFar) || ebFar < 0.0) {
            throw new IllegalArgumentException("Optical inputs must be finite and non-negative, with transmittance in [0, 1]");
        }

        double t = tNear * tFar;
        double er = erNear + tNear * erFar;
        double eg = egNear + tNear * egFar;
        double eb = ebNear + tNear * ebFar;

        if (!Double.isFinite(t) || !Double.isFinite(er) || !Double.isFinite(eg) || !Double.isFinite(eb)) {
            throw new ArithmeticException("Composed optical RGB results overflowed finite range");
        }

        out[offset] = t;
        out[offset + 1] = er;
        out[offset + 2] = eg;
        out[offset + 3] = eb;
    }
}
