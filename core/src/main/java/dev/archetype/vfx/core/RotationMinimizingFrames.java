package dev.archetype.vfx.core;

/** Double-reflection frames with an optional arc-length-distributed seam correction. */
public final class RotationMinimizingFrames {
    private RotationMinimizingFrames() { }

    /** Packed xyz arrays; right[0..2] supplies the initial direction. No heap allocation. */
    public static void build(double[] positions,double[] tangents,double[] right,double[] up,int count,boolean closed) {
        if(count<2||positions.length<count*3||tangents.length<count*3||right.length<count*3||up.length<count*3)
            throw new IllegalArgumentException("Frame arrays require at least two samples");
        orthogonalize(tangents,right,up,0);
        double length=0;
        for(int i=1;i<count;i++) {
            int p=(i-1)*3,o=i*3;
            double x=positions[o]-positions[p],y=positions[o+1]-positions[p+1],z=positions[o+2]-positions[p+2];
            double c=x*x+y*y+z*z;
            length+=Math.sqrt(c);
            double rx=right[p],ry=right[p+1],rz=right[p+2];
            double tx=tangents[p],ty=tangents[p+1],tz=tangents[p+2];
            if(c>1e-24) {
                double a=2*(x*rx+y*ry+z*rz)/c,b=2*(x*tx+y*ty+z*tz)/c;
                rx-=a*x;ry-=a*y;rz-=a*z;tx-=b*x;ty-=b*y;tz-=b*z;
                x=tangents[o]-tx;y=tangents[o+1]-ty;z=tangents[o+2]-tz;c=x*x+y*y+z*z;
                if(c>1e-24){a=2*(x*rx+y*ry+z*rz)/c;rx-=a*x;ry-=a*y;rz-=a*z;}
            }
            right[o]=rx;right[o+1]=ry;right[o+2]=rz;
            orthogonalize(tangents,right,up,o);
        }
        if(!closed)return;
        int last=(count-1)*3;
        double dx=positions[last]-positions[0],dy=positions[last+1]-positions[1],dz=positions[last+2]-positions[2];
        double dot=tangents[0]*tangents[last]+tangents[1]*tangents[last+1]+tangents[2]*tangents[last+2];
        if(length<=1e-12||Math.sqrt(dx*dx+dy*dy+dz*dz)>Math.max(1e-8,length*1e-7)||dot<1-1e-6)
            throw new CoreException("CORE_FRAME_CLOSED","path","A closed frame requires matching endpoint positions and unit tangents");
        double cos=right[last]*right[0]+right[last+1]*right[1]+right[last+2]*right[2];
        double sin=up[last]*right[0]+up[last+1]*right[1]+up[last+2]*right[2];
        double correction=Math.atan2(sin,cos),distance=0;
        for(int i=1;i<count;i++) {
            int p=(i-1)*3,o=i*3;
            dx=positions[o]-positions[p];dy=positions[o+1]-positions[p+1];dz=positions[o+2]-positions[p+2];
            distance+=Math.sqrt(dx*dx+dy*dy+dz*dz);
            double a=correction*distance/length,c=Math.cos(a),s=Math.sin(a);
            double rx=right[o],ry=right[o+1],rz=right[o+2];
            right[o]=c*rx+s*up[o];right[o+1]=c*ry+s*up[o+1];right[o+2]=c*rz+s*up[o+2];
            up[o]=c*up[o]-s*rx;up[o+1]=c*up[o+1]-s*ry;up[o+2]=c*up[o+2]-s*rz;
        }
    }

    private static void orthogonalize(double[] t,double[] r,double[] u,int o) {
        double tx=t[o],ty=t[o+1],tz=t[o+2],d=tx*r[o]+ty*r[o+1]+tz*r[o+2];
        double x=r[o]-d*tx,y=r[o+1]-d*ty,z=r[o+2]-d*tz,n=Math.sqrt(x*x+y*y+z*z);
        if(n<1e-12){x=Math.abs(ty)<.95?0:1;y=Math.abs(ty)<.95?1:0;z=0;d=x*tx+y*ty;x-=d*tx;y-=d*ty;z-=d*tz;n=Math.sqrt(x*x+y*y+z*z);}
        r[o]=x/n;r[o+1]=y/n;r[o+2]=z/n;
        u[o]=ty*r[o+2]-tz*r[o+1];u[o+1]=tz*r[o]-tx*r[o+2];u[o+2]=tx*r[o+1]-ty*r[o];
    }
}
