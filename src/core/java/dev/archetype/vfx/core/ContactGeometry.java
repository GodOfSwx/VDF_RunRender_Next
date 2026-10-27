package dev.archetype.vfx.core;

/** Closest-point kernels. Output is xyz followed by barycentric weights; no temporary objects. */
public final class ContactGeometry {
    private ContactGeometry() { }
    public static void triangle(double px,double py,double pz,double[] p,int a,int b,int c,double[] out) {
        a*=3;b*=3;c*=3;
        double ax=p[a],ay=p[a+1],az=p[a+2],bx=p[b],by=p[b+1],bz=p[b+2],cx=p[c],cy=p[c+1],cz=p[c+2];
        double abx=bx-ax,aby=by-ay,abz=bz-az,acx=cx-ax,acy=cy-ay,acz=cz-az;
        double apx=px-ax,apy=py-ay,apz=pz-az;
        double d1=abx*apx+aby*apy+abz*apz,d2=acx*apx+acy*apy+acz*apz;
        double u,v,w;
        if(d1<=0&&d2<=0){u=1;v=0;w=0;}
        else {
            double bpx=px-bx,bpy=py-by,bpz=pz-bz,d3=abx*bpx+aby*bpy+abz*bpz,d4=acx*bpx+acy*bpy+acz*bpz;
            if(d3>=0&&d4<=d3){u=0;v=1;w=0;}
            else {
                double vc=d1*d4-d3*d2;
                if(vc<=0&&d1>=0&&d3<=0){v=d1/(d1-d3);u=1-v;w=0;}
                else {
                    double cpx=px-cx,cpy=py-cy,cpz=pz-cz,d5=abx*cpx+aby*cpy+abz*cpz,d6=acx*cpx+acy*cpy+acz*cpz;
                    if(d6>=0&&d5<=d6){u=0;v=0;w=1;}
                    else {
                        double vb=d5*d2-d1*d6,va=d3*d6-d5*d4;
                        if(vb<=0&&d2>=0&&d6<=0){w=d2/(d2-d6);u=1-w;v=0;}
                        else if(va<=0&&d4-d3>=0&&d5-d6>=0){w=(d4-d3)/(d4-d3+d5-d6);v=1-w;u=0;}
                        else {double denom=va+vb+vc;if(Math.abs(denom)<1e-30){u=1;v=w=0;}else{v=vb/denom;w=vc/denom;u=1-v-w;}}
                    }
                }
            }
        }
        out[0]=u*ax+v*bx+w*cx;out[1]=u*ay+v*by+w*cy;out[2]=u*az+v*bz+w*cz;
        out[3]=u;out[4]=v;out[5]=w;
    }
    /** Closest points on two segments; output xyz, xyz, parameter s, parameter t. */
    public static void segments(double[] p,int a,int b,int c,int d,double[] out) {
        a*=3;b*=3;c*=3;d*=3;
        double ux=p[b]-p[a],uy=p[b+1]-p[a+1],uz=p[b+2]-p[a+2];
        double vx=p[d]-p[c],vy=p[d+1]-p[c+1],vz=p[d+2]-p[c+2];
        double rx=p[a]-p[c],ry=p[a+1]-p[c+1],rz=p[a+2]-p[c+2];
        double aa=ux*ux+uy*uy+uz*uz,bb=ux*vx+uy*vy+uz*vz,cc=vx*vx+vy*vy+vz*vz;
        double dd=ux*rx+uy*ry+uz*rz,ee=vx*rx+vy*ry+vz*rz,s,t;
        if(aa<1e-24){s=0;t=cc<1e-24?0:Math.clamp(ee/cc,0,1);}
        else if(cc<1e-24){t=0;s=Math.clamp(-dd/aa,0,1);}
        else {double denom=aa*cc-bb*bb;s=denom>1e-24?Math.clamp((bb*ee-cc*dd)/denom,0,1):0;t=(bb*s+ee)/cc;
            if(t<0){t=0;s=Math.clamp(-dd/aa,0,1);}else if(t>1){t=1;s=Math.clamp((bb-dd)/aa,0,1);}}
        out[0]=p[a]+s*ux;out[1]=p[a+1]+s*uy;out[2]=p[a+2]+s*uz;
        out[3]=p[c]+t*vx;out[4]=p[c+1]+t*vy;out[5]=p[c+2]+t*vz;out[6]=s;out[7]=t;
    }
}
