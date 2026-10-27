package dev.archetype.vfx.core;

/** Reusable inverse affine basis, including nonuniform emitter scale. */
final class AffineFieldFrame {
    final double[] matrix={1,0,0,0,1,0,0,0,1},inverse={1,0,0,0,1,0,0,0,1};
    double x,y,z;boolean valid=true;
    void set(boolean local,double x,double y,double z,double a,double b,double c,double d,double e,double f,double g,double h,double i) {
        this.x=x;this.y=y;this.z=z;
        if(!local){a=e=i=1;b=c=d=f=g=h=0;}
        matrix[0]=a;matrix[1]=b;matrix[2]=c;matrix[3]=d;matrix[4]=e;matrix[5]=f;matrix[6]=g;matrix[7]=h;matrix[8]=i;
        double det=a*(e*i-f*h)-b*(d*i-f*g)+c*(d*h-e*g);
        valid=Double.isFinite(det)&&Math.abs(det)>1e-12;if(!valid)return;
        inverse[0]=(e*i-f*h)/det;inverse[1]=(c*h-b*i)/det;inverse[2]=(b*f-c*e)/det;
        inverse[3]=(f*g-d*i)/det;inverse[4]=(a*i-c*g)/det;inverse[5]=(c*d-a*f)/det;
        inverse[6]=(d*h-e*g)/det;inverse[7]=(b*g-a*h)/det;inverse[8]=(a*e-b*d)/det;
    }
}
