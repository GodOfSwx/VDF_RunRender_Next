package dev.archetype.vfx.core;

/** Float-order mirror of the material vertex shader. Inputs are validated by the owning caller.
 * GPU sin/normalization can differ by a few ULPs; this is a sampled triangle contract. */
public final class SplineShaderWave {
    private static final float TAU=(float)(Math.PI*2);
    private SplineShaderWave() {}
    public static float displacement(float u,float v,float amplitude,float frequency,float phase,float speed,float time,float fade) {
        float angle=v*frequency*TAU+u*TAU+time*speed+phase;
        float envelope=1;
        if(fade>0) {
            float a=Math.max(0,Math.min(1,v/fade)),b=Math.max(0,Math.min(1,(1-v)/fade));
            envelope=a*a*(3-2*a)*b*b*(3-2*b);
        }
        return amplitude*(float)Math.sin(angle)*envelope;
    }
    public static void positionInto(float x,float y,float z,float nx,float ny,float nz,float displacement,float[] out,int offset) {
        float length=(float)Math.sqrt(nx*nx+ny*ny+nz*nz);
        if(length>.0001f){nx/=length;ny/=length;nz/=length;}else{nx=0;ny=1;nz=0;}
        out[offset]=x+nx*displacement;out[offset+1]=y+ny*displacement;out[offset+2]=z+nz*displacement;
    }
}
