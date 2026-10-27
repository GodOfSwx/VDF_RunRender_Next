package dev.archetype.vfx.core;

/** Allocation-free column-major rotation math shared by Core and render adapters. */
public final class OrientationMath {
    private OrientationMath() {}

    /** Maps an annulus's authored normal to the SURFACE_NORMAL forward column. */
    public static void alignAnnulusSurface(double[] m,int o,Model.GeometryPlane plane) {
        double rx=m[o],ry=m[o+1],rz=m[o+2],ux=m[o+3],uy=m[o+4],uz=m[o+5];
        double fx=m[o+6],fy=m[o+7],fz=m[o+8];
        if(plane==Model.GeometryPlane.XZ) {
            m[o+3]=fx;m[o+4]=fy;m[o+5]=fz;m[o+6]=-ux;m[o+7]=-uy;m[o+8]=-uz;
        } else if(plane==Model.GeometryPlane.YZ) {
            m[o]=fx;m[o+1]=fy;m[o+2]=fz;m[o+3]=rx;m[o+4]=ry;m[o+5]=rz;
            m[o+6]=ux;m[o+7]=uy;m[o+8]=uz;
        }
    }

    public static void rotateEuler(double[] m,int o,double x,double y,double z) {
        double sx=Math.sin(x),cx=Math.cos(x),sy=Math.sin(y),cy=Math.cos(y),sz=Math.sin(z),cz=Math.cos(z);
        double a=cy*cz,b=-cy*sz,c=sy,d=sx*sy*cz+cx*sz,e=-sx*sy*sz+cx*cz,f=-sx*cy;
        double g=-cx*sy*cz+sx*sz,h=cx*sy*sz+sx*cz,i=cx*cy;
        for(int row=0;row<3;row++) {
            double r=m[o+row],u=m[o+3+row],v=m[o+6+row];
            m[o+row]=r*a+u*d+v*g;m[o+3+row]=r*b+u*e+v*h;m[o+6+row]=r*c+u*f+v*i;
        }
    }

    /** Keeps the selected mesh axis at the normal and preserves projected in-plane heading. */
    public static void constrainPlane(double[] m,int o,Model.OrientationFrame frame) {
        if(frame==null||frame.planeNormal()==null)return;
        int axis=switch(frame.normalAxis()){case "X"->0;case "Y"->1;default->2;};
        int heading=(axis+1)%3,remaining=(axis+2)%3;
        var n=frame.planeNormal();double nx=n.x(),ny=n.y(),nz=n.z();
        int p=o+heading*3;
        double dot=m[p]*nx+m[p+1]*ny+m[p+2]*nz;
        double hx=m[p]-dot*nx,hy=m[p+1]-dot*ny,hz=m[p+2]-dot*nz;
        double length=Math.hypot(Math.hypot(hx,hy),hz);
        if(length<1e-9) {
            // Choose the least parallel axis; only used for an undefined projected heading.
            double ax=Math.abs(nx),ay=Math.abs(ny),az=Math.abs(nz);
            hx=ax<=ay&&ax<=az?1:0;hy=ay<ax&&ay<=az?1:0;hz=az<ax&&az<ay?1:0;
            dot=hx*nx+hy*ny+hz*nz;hx-=dot*nx;hy-=dot*ny;hz-=dot*nz;
            length=Math.hypot(Math.hypot(hx,hy),hz);
        }
        hx/=length;hy/=length;hz/=length;
        m[o+axis*3]=nx;m[o+axis*3+1]=ny;m[o+axis*3+2]=nz;
        m[p]=hx;m[p+1]=hy;m[p+2]=hz;
        int q=o+remaining*3;
        m[q]=ny*hz-nz*hy;m[q+1]=nz*hx-nx*hz;m[q+2]=nx*hy-ny*hx;
    }
}
