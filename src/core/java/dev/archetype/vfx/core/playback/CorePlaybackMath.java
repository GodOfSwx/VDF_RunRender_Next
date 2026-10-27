package dev.archetype.vfx.core.playback;

import dev.archetype.vfx.core.*;



import static dev.archetype.vfx.core.Model.*;

import static dev.archetype.vfx.core.validation.JsonValidation.require;


/** Pure allocation-free basis and time arithmetic shared by playback modules. */
final class CorePlaybackMath {
    private CorePlaybackMath() {}

    static void prependBasis(double[] parent,int po,double[] right,double[] up,double[] forward) {
        CorePlaybackMath.prependBasis(parent,po,right,0,up,0,forward,0);
    }

    static void prependBasis(double[] parent,int po,double[] matrix,int ro,int uo,int fo) {
        CorePlaybackMath.prependBasis(parent,po,matrix,ro,matrix,uo,matrix,fo);
    }

    static void prependBasis(double[] p,int po,double[] r,int ro,double[] u,int uo,double[] f,int fo) {
        double r0=r[ro],r1=r[ro+1],r2=r[ro+2],u0=u[uo],u1=u[uo+1],u2=u[uo+2],f0=f[fo],f1=f[fo+1],f2=f[fo+2];
        r[ro]=p[po]*r0+p[po+3]*r1+p[po+6]*r2;r[ro+1]=p[po+1]*r0+p[po+4]*r1+p[po+7]*r2;r[ro+2]=p[po+2]*r0+p[po+5]*r1+p[po+8]*r2;
        u[uo]=p[po]*u0+p[po+3]*u1+p[po+6]*u2;u[uo+1]=p[po+1]*u0+p[po+4]*u1+p[po+7]*u2;u[uo+2]=p[po+2]*u0+p[po+5]*u1+p[po+8]*u2;
        f[fo]=p[po]*f0+p[po+3]*f1+p[po+6]*f2;f[fo+1]=p[po+1]*f0+p[po+4]*f1+p[po+7]*f2;f[fo+2]=p[po+2]*f0+p[po+5]*f1+p[po+8]*f2;
    }

    static void applyEuler(double[] matrix,int o,double x,double y,double z) {
        double sx=Math.sin(x),cx=Math.cos(x),sy=Math.sin(y),cy=Math.cos(y),sz=Math.sin(z),cz=Math.cos(z);
        double r00=cy*cz,r01=-cy*sz,r02=sy;
        double r10=sx*sy*cz+cx*sz,r11=-sx*sy*sz+cx*cz,r12=-sx*cy;
        double r20=-cx*sy*cz+sx*sz,r21=cx*sy*sz+sx*cz,r22=cx*cy;
        double b00=matrix[o],b10=matrix[o+1],b20=matrix[o+2],b01=matrix[o+3],b11=matrix[o+4],b21=matrix[o+5],b02=matrix[o+6],b12=matrix[o+7],b22=matrix[o+8];
        matrix[o]=b00*r00+b01*r10+b02*r20;matrix[o+1]=b10*r00+b11*r10+b12*r20;matrix[o+2]=b20*r00+b21*r10+b22*r20;
        matrix[o+3]=b00*r01+b01*r11+b02*r21;matrix[o+4]=b10*r01+b11*r11+b12*r21;matrix[o+5]=b20*r01+b21*r11+b22*r21;
        matrix[o+6]=b00*r02+b01*r12+b02*r22;matrix[o+7]=b10*r02+b11*r12+b12*r22;matrix[o+8]=b20*r02+b21*r12+b22*r22;
    }

    static void normalizeForward(double[] forward) {
        CorePlaybackMath.normalizeForward(forward,0);
    }

    static void normalizeForward(double[] forward,int offset) {
        double length=Math.hypot(Math.hypot(forward[offset],forward[offset+1]),forward[offset+2]);
        if(length<1e-12){forward[offset]=0;forward[offset+1]=0;forward[offset+2]=1;}
        else{forward[offset]/=length;forward[offset+1]/=length;forward[offset+2]/=length;}
    }

    static void basisFromForward(double[] forward,double[] right,double[] up) {
        CorePlaybackMath.basisFromForward(forward,0,right,0,up,0);
    }

    static void basisFromForward(double[] forward,int fo,double[] right,int ro,double[] up,int uo) {
        double fx=forward[fo],fy=forward[fo+1],fz=forward[fo+2];
        // Keep world +Y as up until it is parallel to forward, rather than changing frames at |fy|=.95.
        double ux=0,uy=1;
        double rx=uy*fz,ry=-ux*fz,rz=ux*fy-uy*fx;
        double length=Math.hypot(Math.hypot(rx,ry),rz);
        if(length<1e-12) {
            // A stateless world-up frame is singular at the vertical poles. Retain their legacy +X-up convention.
            rx=0;ry=-fz;rz=fy;
            length=Math.hypot(Math.hypot(rx,ry),rz);
        }
        if(length<1e-12){rx=1;ry=0;rz=0;}else{rx/=length;ry/=length;rz/=length;}
        right[ro]=rx;right[ro+1]=ry;right[ro+2]=rz;
        up[uo]=fy*rz-fz*ry;
        up[uo+1]=fz*rx-fx*rz;
        up[uo+2]=fx*ry-fy*rx;
    }

    static double clean(double value) { return Math.abs(value)<1e12 ? Math.rint(value*1e12)/1e12 : value; }
}
