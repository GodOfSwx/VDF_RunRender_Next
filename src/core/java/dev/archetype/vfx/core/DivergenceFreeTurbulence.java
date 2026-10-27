package dev.archetype.vfx.core;

/** Analytic curl of a smooth, compactly supported vector potential; never normalizes the curl. */
public final class DivergenceFreeTurbulence {
    private DivergenceFreeTurbulence() { }

    public static void sample(double x, double y, double z, double time, double frequency,
                              double temporalSpeed, int seed, double radius, double[] out) {
        double r2 = x*x + y*y + z*z;
        if (r2 >= radius*radius) { out[0]=0; out[1]=0; out[2]=0; return; }
        double u=1-r2/(radius*radius), g=-4*u/(radius*radius);
        sampleEnvelope(x,y,z,time,frequency,temporalSpeed,seed,u*u,g*x,g*y,g*z,out);
    }

    /** Analytic curl(w A) for a caller-supplied differentiable compact envelope. */
    public static void sampleEnvelope(double x,double y,double z,double time,double frequency,
            double temporalSpeed,int seed,double w,double gx,double gy,double gz,double[] out) {
        double k = 2*Math.PI*frequency;
        double temporal = 2*Math.PI*temporalSpeed*time;
        double bx = temporal + phase(seed, 0x243F6A8885A308D3L);
        double by = temporal + phase(seed, 0x13198A2E03707344L);
        double bz = temporal + phase(seed, 0xA4093822299F31D0L);
        double sx=Math.sin(k*x+bx), sy=Math.sin(k*y+by), sz=Math.sin(k*z+bz);
        double cx=Math.cos(k*x+bx), cy=Math.cos(k*y+by), cz=Math.cos(k*z+bz);
        // Subtract a constant gauge to avoid a large 1/frequency potential near the origin.
        double ax=(sy*cz-Math.sin(by)*Math.cos(bz))/k;
        double ay=(sz*cx-Math.sin(bz)*Math.cos(bx))/k;
        double az=(sx*cy-Math.sin(bx)*Math.cos(by))/k;
        // curl(w A) = w curl(A) + grad(w) cross A, so the envelope preserves zero divergence.
        out[0]=w*(-sx*sy-cz*cx)+gy*az-gz*ay;
        out[1]=w*(-sy*sz-cx*cy)+gz*ax-gx*az;
        out[2]=w*(-sz*sx-cy*cz)+gx*ay-gy*ax;
    }

    private static double phase(int seed, long salt) {
        long value=(seed&0xffffffffL)+salt;
        value=(value^(value>>>30))*0xBF58476D1CE4E5B9L;
        value=(value^(value>>>27))*0x94D049BB133111EBL;
        value^=value>>>31;
        return (value>>>11)*0x1.0p-53*(2*Math.PI);
    }
    /** Bake exact seed phases on the CPU for float GLSL implementations without 64-bit integers. */
    public static double phase(int seed, int axis) {
        return phase(seed, switch(axis) {
            case 0 -> 0x243F6A8885A308D3L;
            case 1 -> 0x13198A2E03707344L;
            case 2 -> 0xA4093822299F31D0L;
            default -> throw new IllegalArgumentException("axis must be 0, 1 or 2");
        });
    }
}
