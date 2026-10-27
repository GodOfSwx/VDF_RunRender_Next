package dev.archetype.vfx.core;

/** Unit quaternion/SO(3) and small block solve kernels (xyzw storage). */
public final class QuaternionRodMath {
    private QuaternionRodMath() { }
    public static void matrix(double[] q,int o,double[] r) {
        double x=q[o],y=q[o+1],z=q[o+2],w=q[o+3];
        r[0]=1-2*(y*y+z*z);r[1]=2*(x*y-z*w);r[2]=2*(x*z+y*w);
        r[3]=2*(x*y+z*w);r[4]=1-2*(x*x+z*z);r[5]=2*(y*z-x*w);
        r[6]=2*(x*z-y*w);r[7]=2*(y*z+x*w);r[8]=1-2*(x*x+y*y);
    }
    public static void fromMatrix(double[] r,double[] q,int o) {
        double trace=r[0]+r[4]+r[8],x,y,z,w;
        if(trace>0){double s=Math.sqrt(trace+1)*2;w=.25*s;x=(r[7]-r[5])/s;y=(r[2]-r[6])/s;z=(r[3]-r[1])/s;}
        else if(r[0]>r[4]&&r[0]>r[8]){double s=Math.sqrt(1+r[0]-r[4]-r[8])*2;w=(r[7]-r[5])/s;x=.25*s;y=(r[1]+r[3])/s;z=(r[2]+r[6])/s;}
        else if(r[4]>r[8]){double s=Math.sqrt(1+r[4]-r[0]-r[8])*2;w=(r[2]-r[6])/s;x=(r[1]+r[3])/s;y=.25*s;z=(r[5]+r[7])/s;}
        else {double s=Math.sqrt(1+r[8]-r[0]-r[4])*2;w=(r[3]-r[1])/s;x=(r[2]+r[6])/s;y=(r[5]+r[7])/s;z=.25*s;}
        q[o]=x;q[o+1]=y;q[o+2]=z;q[o+3]=w;normalize(q,o);
    }
    public static void normalize(double[] q,int o){double n=Math.sqrt(q[o]*q[o]+q[o+1]*q[o+1]+q[o+2]*q[o+2]+q[o+3]*q[o+3]);if(n<1e-15||!Double.isFinite(n))throw new IllegalStateException("Invalid rod quaternion");for(int j=0;j<4;j++)q[o+j]/=n;}
    public static void rotate(double[] q,int o,double x,double y,double z) {
        double angle=Math.sqrt(x*x+y*y+z*z),s=angle>1e-12?Math.sin(angle*.5)/angle:.5;
        double ax=x*s,ay=y*s,az=z*s,aw=Math.cos(angle*.5),bx=q[o],by=q[o+1],bz=q[o+2],bw=q[o+3];
        q[o]=bw*ax+bx*aw+by*az-bz*ay;q[o+1]=bw*ay-bx*az+by*aw+bz*ax;q[o+2]=bw*az+bx*ay-by*ax+bz*aw;q[o+3]=bw*aw-bx*ax-by*ay-bz*az;normalize(q,o);
    }
    public static void relativeLog(double[] a,int ao,double[] b,int bo,double[] out) {
        double ax=-a[ao],ay=-a[ao+1],az=-a[ao+2],aw=a[ao+3],bx=b[bo],by=b[bo+1],bz=b[bo+2],bw=b[bo+3];
        double x=aw*bx+ax*bw+ay*bz-az*by,y=aw*by-ax*bz+ay*bw+az*bx,z=aw*bz+ax*by-ay*bx+az*bw,w=aw*bw-ax*bx-ay*by-az*bz;
        if(w<0){x=-x;y=-y;z=-z;w=-w;}double norm=Math.sqrt(x*x+y*y+z*z),s=norm>1e-12?2*Math.atan2(norm,w)/norm:2;
        out[0]=x*s;out[1]=y*s;out[2]=z*s;
    }
    public static void logJacobian(double x,double y,double z,boolean right,double[] out) {
        double angle2=x*x+y*y+z*z,angle=Math.sqrt(angle2);
        double a=angle<1e-4?1.0/12+angle2/720:(1-.5*angle/Math.tan(.5*angle))/angle2,s=right?.5:-.5;
        out[0]=1-a*(y*y+z*z);out[1]=a*x*y-s*z;out[2]=a*x*z+s*y;
        out[3]=a*x*y+s*z;out[4]=1-a*(x*x+z*z);out[5]=a*y*z-s*x;
        out[6]=a*x*z-s*y;out[7]=a*y*z+s*x;out[8]=1-a*(x*x+y*y);
    }
    public static boolean solve(double[] a,double[] b,double[] x) {
        double det=a[0]*(a[4]*a[8]-a[5]*a[7])-a[1]*(a[3]*a[8]-a[5]*a[6])+a[2]*(a[3]*a[7]-a[4]*a[6]);
        if(!Double.isFinite(det)||Math.abs(det)<1e-30)return false;
        x[0]=((a[4]*a[8]-a[5]*a[7])*b[0]+(a[2]*a[7]-a[1]*a[8])*b[1]+(a[1]*a[5]-a[2]*a[4])*b[2])/det;
        x[1]=((a[5]*a[6]-a[3]*a[8])*b[0]+(a[0]*a[8]-a[2]*a[6])*b[1]+(a[2]*a[3]-a[0]*a[5])*b[2])/det;
        x[2]=((a[3]*a[7]-a[4]*a[6])*b[0]+(a[1]*a[6]-a[0]*a[7])*b[1]+(a[0]*a[4]-a[1]*a[3])*b[2])/det;return true;
    }
}
