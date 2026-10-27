package dev.archetype.vfx.core.v2.collision;

/** Normalization of optional separating directions, not physical contact normals. */
public final class CandidateDirection {
    private CandidateDirection() {}

    /**
     * Use one hardware square root at ordinary scales; preserve robust hypot
     * for overflow, tiny candidates and the caller's 1e-12 degeneracy threshold.
     * The resulting direction need not be exactly unit length: CCD projection
     * certificates still bound radius times its actual length, with outward
     * rounding. Never use this approximation to bypass sweep certification.
     */
    public static double length(double x,double y,double z) {
        double squared=x*x+y*y+z*z;
        return squared>1e-20 && Double.isFinite(squared)
                ? Math.sqrt(squared) : Math.hypot(Math.hypot(x,y),z);
    }
}
