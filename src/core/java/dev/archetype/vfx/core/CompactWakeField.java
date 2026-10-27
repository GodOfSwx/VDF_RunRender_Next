package dev.archetype.vfx.core;

/** Compact solenoidal jet behind a unit axis. Length is radius; tube radius is length/4.
 * Uses curl(0.5 J(q,r) axis cross radial), including the radial return flow.
 * This is an artistic wake field, not a compressible supersonic fluid solver.
 */
public final class CompactWakeField {
    private CompactWakeField() { }
    public static void sample(double x,double y,double z,double time,double ax,double ay,double az,
            double length,double strength,double frequency,double temporalSpeed,int seed,double[] out) {
        out[0]=out[1]=out[2]=0;
        double q=-(x*ax+y*ay+z*az);
        if(q<=0||q>=length)return;
        double rx=x+q*ax,ry=y+q*ay,rz=z+q*az,rr=length*length/16;
        double s=(rx*rx+ry*ry+rz*rz)/rr;
        if(s>=1)return;
        double u=q/length,v=1-u,radial=1-s,r2=radial*radial,r3=r2*radial;
        double envelope=64*u*u*u*v*v*v;
        double derivative=192*u*u*v*v*(1-2*u)/length;
        double forward=strength*envelope*r2*(1-4*s);
        double returning=.5*strength*derivative*r3;
        if(temporalSpeed>0) {
            double g=-6*r2*envelope/rr,h=-r3*derivative;
            DivergenceFreeTurbulence.sampleEnvelope(x,y,z,time,frequency,temporalSpeed,seed,
                    r3*envelope,g*rx+h*ax,g*ry+h*ay,g*rz+h*az,out);
            out[0]*=strength*.3;out[1]*=strength*.3;out[2]*=strength*.3;
        }
        out[0]+=forward*ax+returning*rx;out[1]+=forward*ay+returning*ry;out[2]+=forward*az+returning*rz;
    }
}
