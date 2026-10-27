package dev.archetype.vfx.core;

/** Adapter-owned bounded collision geometry in the solver's position space. */
public final class SoftCollisionScene {
    private final double[] boxes,vertices;
    private final int[] triangles;
    private final TriangleBvh bvh,boxBvh;
    private final int[] candidates=new int[4];
    private final double[] closest=new double[6];
    private int boxCount,triangleCount;
    private boolean dirty;
    public SoftCollisionScene(int maxBoxes,int maxTriangles) {
        if(maxBoxes<0||maxBoxes>65536||maxTriangles<0||maxTriangles>65536)throw new IllegalArgumentException("Collision capacity");
        boxes=new double[maxBoxes*6];vertices=new double[maxTriangles*9];triangles=new int[maxTriangles*3];
        bvh=new TriangleBvh(Math.max(1,maxTriangles));
        boxBvh=new TriangleBvh(Math.max(1,maxBoxes));
        for(int i=0;i<triangles.length;i++)triangles[i]=i;
    }
    public void clear(){boxCount=triangleCount=0;dirty=true;}
    public int boxCount(){return boxCount;}
    public int triangleCount(){return triangleCount;}
    public void addBox(double x0,double y0,double z0,double x1,double y1,double z1) {
        if(boxCount*6==boxes.length)throw new CoreException("CORE_COLLISION_CAPACITY","boxes","World collider budget exceeded");
        if(!Double.isFinite(x0+y0+z0+x1+y1+z1)||x0>=x1||y0>=y1||z0>=z1)throw new IllegalArgumentException("Collision box");
        int o=boxCount++*6;boxes[o]=x0;boxes[o+1]=y0;boxes[o+2]=z0;boxes[o+3]=x1;boxes[o+4]=y1;boxes[o+5]=z1;dirty=true;
    }
    public void addTriangle(double ax,double ay,double az,double bx,double by,double bz,double cx,double cy,double cz) {
        if(triangleCount*9==vertices.length)throw new CoreException("CORE_COLLISION_CAPACITY","triangles","Mesh collider budget exceeded");
        if(!Double.isFinite(ax+ay+az+bx+by+bz+cx+cy+cz))throw new IllegalArgumentException("Finite triangle");
        int o=triangleCount++*9;vertices[o]=ax;vertices[o+1]=ay;vertices[o+2]=az;vertices[o+3]=bx;vertices[o+4]=by;vertices[o+5]=bz;vertices[o+6]=cx;vertices[o+7]=cy;vertices[o+8]=cz;dirty=true;
    }
    public void resolve(double[] p,double[] previous,int offset,double radius,double friction) {
        double x=p[offset],y=p[offset+1],z=p[offset+2],ox=previous[offset],oy=previous[offset+1],oz=previous[offset+2];
        if(dirty){bvh.rebuild(vertices,triangles,triangleCount);boxBvh.rebuildBounds(boxes,boxCount);dirty=false;}
        boxBvh.query(Math.min(x,ox)-radius,Math.min(y,oy)-radius,Math.min(z,oz)-radius,Math.max(x,ox)+radius,Math.max(y,oy)+radius,Math.max(z,oz)+radius);
        int boxCandidates;while((boxCandidates=boxBvh.nextLeaf(candidates))>0)for(int candidate=0;candidate<boxCandidates;candidate++) {
            int box=candidates[candidate];
            int b=box*6;double loX=boxes[b]-radius,loY=boxes[b+1]-radius,loZ=boxes[b+2]-radius;
            double hiX=boxes[b+3]+radius,hiY=boxes[b+4]+radius,hiZ=boxes[b+5]+radius;
            double nx=0,ny=0,nz=0;
            if(x>loX&&x<hiX&&y>loY&&y<hiY&&z>loZ&&z<hiZ) {
                double depth=x-loX;nx=-1;
                if(hiX-x<depth){depth=hiX-x;nx=1;}
                if(y-loY<depth){depth=y-loY;nx=0;ny=-1;}
                if(hiY-y<depth){depth=hiY-y;nx=0;ny=1;}
                if(z-loZ<depth){depth=z-loZ;nx=ny=0;nz=-1;}
                if(hiZ-z<depth){depth=hiZ-z;nx=ny=0;nz=1;}
                x+=nx*depth;y+=ny*depth;z+=nz*depth;
            } else {
                double enter=0,exit=1,dx=x-ox,dy=y-oy,dz=z-oz;
                for(int axis=0;axis<3;axis++) {
                    double origin=axis==0?ox:axis==1?oy:oz,delta=axis==0?dx:axis==1?dy:dz;
                    double lo=axis==0?loX:axis==1?loY:loZ,hi=axis==0?hiX:axis==1?hiY:hiZ;
                    if(Math.abs(delta)<1e-15){if(origin<lo||origin>hi){exit=-1;break;}continue;}
                    double a=(lo-origin)/delta,c=(hi-origin)/delta,sign=-1;if(a>c){double t=a;a=c;c=t;sign=1;}
                    if(a>enter){enter=a;nx=axis==0?sign:0;ny=axis==1?sign:0;nz=axis==2?sign:0;}
                    exit=Math.min(exit,c);if(enter>exit)break;
                }
                if(enter<=exit&&enter>=0&&enter<=1&&(nx!=0||ny!=0||nz!=0)) {
                    // Retain tangential motion after the first swept face contact.
                    double remaining=(1-enter)*(dx*nx+dy*ny+dz*nz);
                    x-=remaining*nx;y-=remaining*ny;z-=remaining*nz;
                } else {nx=ny=nz=0;}
            }
            if(nx!=0||ny!=0||nz!=0){double dx=x-ox,dy=y-oy,dz=z-oz,dot=dx*nx+dy*ny+dz*nz;x-=friction*(dx-dot*nx);y-=friction*(dy-dot*ny);z-=friction*(dz-dot*nz);}
        }
        bvh.query(Math.min(x,ox)-radius,Math.min(y,oy)-radius,Math.min(z,oz)-radius,Math.max(x,ox)+radius,Math.max(y,oy)+radius,Math.max(z,oz)+radius);
        int n;
        while((n=bvh.nextLeaf(candidates))>0)for(int j=0;j<n;j++) {
            boolean contact=false;
            int a=candidates[j]*3,b=a+1,c=a+2;
            ContactGeometry.triangle(x,y,z,vertices,a,b,c,closest);
            double nx=x-closest[0],ny=y-closest[1],nz=z-closest[2],len=Math.sqrt(nx*nx+ny*ny+nz*nz);
            double ex=vertices[b*3]-vertices[a*3],ey=vertices[b*3+1]-vertices[a*3+1],ez=vertices[b*3+2]-vertices[a*3+2];
            double fx=vertices[c*3]-vertices[a*3],fy=vertices[c*3+1]-vertices[a*3+1],fz=vertices[c*3+2]-vertices[a*3+2];
            double tx=ey*fz-ez*fy,ty=ez*fx-ex*fz,tz=ex*fy-ey*fx,tl=Math.sqrt(tx*tx+ty*ty+tz*tz);if(tl<1e-15)continue;
            tx/=tl;ty/=tl;tz/=tl;double side=(ox-vertices[a*3])*tx+(oy-vertices[a*3+1])*ty+(oz-vertices[a*3+2])*tz;
            if(side<0){tx=-tx;ty=-ty;tz=-tz;}
            double signed=(x-vertices[a*3])*tx+(y-vertices[a*3+1])*ty+(z-vertices[a*3+2])*tz;
            if(len<radius){if(len>1e-12&&signed>=0){nx/=len;ny/=len;nz/=len;}else{nx=tx;ny=ty;nz=tz;len=signed;}double correction=radius-len;x+=nx*correction;y+=ny*correction;z+=nz*correction;contact=true;}
            else if(signed<0&&side!=0) {
                // Test the projected point, so a sweep does not hit the infinite plane outside its triangle.
                double t=Math.abs(side)/(Math.abs(side)-signed),sx=ox+t*(x-ox),sy=oy+t*(y-oy),sz=oz+t*(z-oz);
                ContactGeometry.triangle(sx,sy,sz,vertices,a,b,c,closest);
                if(Math.abs(sx-closest[0])+Math.abs(sy-closest[1])+Math.abs(sz-closest[2])<1e-8){x+=(radius-signed)*tx;y+=(radius-signed)*ty;z+=(radius-signed)*tz;nx=tx;ny=ty;nz=tz;contact=true;}
            }
            if(contact){double dx=x-ox,dy=y-oy,dz=z-oz,dot=dx*nx+dy*ny+dz*nz;x-=friction*(dx-dot*nx);y-=friction*(dy-dot*ny);z-=friction*(dz-dot*nz);}
        }
        p[offset]=x;p[offset+1]=y;p[offset+2]=z;
    }
}
