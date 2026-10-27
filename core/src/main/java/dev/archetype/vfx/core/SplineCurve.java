package dev.archetype.vfx.core;

/** Shared uniform Catmull-Rom coordinate kernel; callers validate point buffers. */
final class SplineCurve {
    private SplineCurve() {}
    static double coordinate(double[] p,int count,double t,int axis) {
        double scaled=t*(count-1);int segment=Math.min(count-2,(int)scaled);double u=scaled-segment,u2=u*u,u3=u2*u;
        double p0=p[Math.max(0,segment-1)*3+axis],p1=p[segment*3+axis],p2=p[(segment+1)*3+axis],p3=p[Math.min(count-1,segment+2)*3+axis];
        return .5*(2*p1+(-p0+p2)*u+(2*p0-5*p1+4*p2-p3)*u2+(-p0+3*p1-3*p2+p3)*u3);
    }
}
