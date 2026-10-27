package dev.archetype.vfx.core;

/** Two-way, mass-weighted surface contact and viscous drag. Scratch grows only with topology. */
public final class FluidSolidCoupler {
    private TriangleBvh bvh;
    private int triangleCapacity;
    private final int[] candidates=new int[4];
    private final double[] closest=new double[8],best=new double[8],weights=new double[3];
    private final int[] nodes=new int[3];
    private boolean swept;
    private double candidateSweepTime;
    private final double[] sweptNormal=new double[3],candidateNormal=new double[3],sweepClosest=new double[8];
    public FluidSolidCoupler(int maxTriangles){triangleCapacity=Math.max(1,maxTriangles);bvh=new TriangleBvh(triangleCapacity);}
    public void cloth(GpuParticleBuffer fluid,SphFluidSpec spec,FluidCouplingSurface cloth,
                      double ox,double oy,double oz,double dt) {
        if(spec.coupling()==null||!spec.coupling().group().equals(cloth.couplingGroup()))return;
        double r=spec.coupling().radius()+cloth.couplingThickness();
        cloth.prepareCoupling();
        int count=cloth.couplingTriangleCount();
        if(count>triangleCapacity){triangleCapacity=Math.min(100000,Math.max(count,triangleCapacity*2));bvh=new TriangleBvh(triangleCapacity);}
        double[] positions=cloth.couplingPositions(),velocities=cloth.couplingVelocities();
        int[] triangles=cloth.couplingTriangles();
        bvh.rebuild(positions,triangles,count);
        for(int iteration=0;iteration<spec.coupling().iterations();iteration++) {
            bvh.refit();
            for(int i=0;i<fluid.aliveCount;i++) {
                double x=fluid.posX[i]-ox,y=fluid.posY[i]-oy,z=fluid.posZ[i]-oz,px=fluid.previousPosX[i]-ox,py=fluid.previousPosY[i]-oy,pz=fluid.previousPosZ[i]-oz,min=r*r,firstHit=Double.POSITIVE_INFINITY;int face=-1;swept=false;
                bvh.query(Math.min(x,px)-r,Math.min(y,py)-r,Math.min(z,pz)-r,Math.max(x,px)+r,Math.max(y,py)+r,Math.max(z,pz)+r);int n;
                while((n=bvh.nextLeaf(candidates))>0)for(int k=0;k<n;k++) {
                    int t=candidates[k]*3;int[] indices=triangles;
                    ContactGeometry.triangle(x,y,z,positions,indices[t],indices[t+1],indices[t+2],closest);
                    double dx=x-closest[0],dy=y-closest[1],dz=z-closest[2],d=dx*dx+dy*dy+dz*dz;
                    boolean crossed=iteration==0&&sweepTriangle(px,py,pz,x,y,z,positions,indices[t],indices[t+1],indices[t+2]);
                    if(crossed&&candidateSweepTime<firstHit||!crossed&&!swept&&d<min){min=crossed?0:d;face=t;swept=crossed;System.arraycopy(closest,0,best,0,6);if(crossed){firstHit=candidateSweepTime;System.arraycopy(candidateNormal,0,sweptNormal,0,3);}}
                }
                if(face<0)continue;
                for(int k=0;k<3;k++){nodes[k]=triangles[face+k];weights[k]=best[3+k];}
                contact(fluid,i,spec,positions,velocities,cloth,null,ox,oy,oz,r,dt/spec.coupling().iterations());
            }
        }
        cloth.commitCoupling();
    }
    public void rod(GpuParticleBuffer fluid,SphFluidSpec spec,XpbdRodSolver rod,double dt) {
        if(spec.coupling()==null||!spec.coupling().group().equals(rod.spec().softBody().couplingGroup()))return;
        double r=spec.coupling().radius()+rod.spec().softBody().thickness();
        for(int iteration=0;iteration<spec.coupling().iterations();iteration++)for(int i=0;i<fluid.aliveCount;i++) {
            double min=r*r;int edge=-1;
            for(int a=0;a<rod.spec().nodes()-1;a++) {
                int p=a*3,q=p+3;double dx=rod.positions[q]-rod.positions[p],dy=rod.positions[q+1]-rod.positions[p+1],dz=rod.positions[q+2]-rod.positions[p+2];
                double len=dx*dx+dy*dy+dz*dz,u=len>1e-20?Math.clamp(((fluid.posX[i]-rod.positions[p])*dx+(fluid.posY[i]-rod.positions[p+1])*dy+(fluid.posZ[i]-rod.positions[p+2])*dz)/len,0,1):0;
                double x=rod.positions[p]+u*dx,y=rod.positions[p+1]+u*dy,z=rod.positions[p+2]+u*dz,d=(fluid.posX[i]-x)*(fluid.posX[i]-x)+(fluid.posY[i]-y)*(fluid.posY[i]-y)+(fluid.posZ[i]-z)*(fluid.posZ[i]-z);
                if(d<min){min=d;edge=a;best[0]=x;best[1]=y;best[2]=z;best[3]=u;}
            }
            if(edge<0)continue;nodes[0]=edge;nodes[1]=edge+1;nodes[2]=edge;weights[0]=1-best[3];weights[1]=best[3];weights[2]=0;
            swept=false;
            contact(fluid,i,spec,rod.positions,rod.velocities,null,rod,0,0,0,r,dt/spec.coupling().iterations());
        }
    }
    private void contact(GpuParticleBuffer fluid,int i,SphFluidSpec spec,double[] p,double[] v,FluidCouplingSurface cloth,XpbdRodSolver rod,
                         double ox,double oy,double oz,double radius,double dt) {
        double nx=fluid.posX[i]-ox-best[0],ny=fluid.posY[i]-oy-best[1],nz=fluid.posZ[i]-oz-best[2],length=Math.sqrt(nx*nx+ny*ny+nz*nz);
        double sx=0,sy=0,sz=0,denom=1/spec.particleMass();
        for(int k=0;k<3;k++){int o=nodes[k]*3;double w=cloth!=null?cloth.couplingInverseMass(nodes[k]):rod.inverseMass(nodes[k]);denom+=w*weights[k]*weights[k];sx+=weights[k]*v[o];sy+=weights[k]*v[o+1];sz+=weights[k]*v[o+2];}
        double vx=fluid.velX[i]-sx,vy=fluid.velY[i]-sy,vz=fluid.velZ[i]-sz;
        if(length>1e-12){nx/=length;ny/=length;nz/=length;}
        else if(cloth!=null){int a=nodes[0]*3,b=nodes[1]*3,c=nodes[2]*3;double ax=p[b]-p[a],ay=p[b+1]-p[a+1],az=p[b+2]-p[a+2],bx=p[c]-p[a],by=p[c+1]-p[a+1],bz=p[c+2]-p[a+2];nx=ay*bz-az*by;ny=az*bx-ax*bz;nz=ax*by-ay*bx;double l=Math.sqrt(nx*nx+ny*ny+nz*nz);if(l<1e-12)return;nx/=l;ny/=l;nz/=l;if(nx*vx+ny*vy+nz*vz>0){nx=-nx;ny=-ny;nz=-nz;}}
        else {int a=nodes[0]*3,b=nodes[1]*3;double ax=p[b]-p[a],ay=p[b+1]-p[a+1],az=p[b+2]-p[a+2];nx=Math.abs(ax)<Math.abs(ay)?0:-az;ny=Math.abs(ax)<Math.abs(ay)?az:0;nz=Math.abs(ax)<Math.abs(ay)?-ay:ax;double l=Math.sqrt(nx*nx+ny*ny+nz*nz);if(l<1e-12){nx=1;ny=0;nz=0;}else{nx/=l;ny/=l;nz/=l;}}
        double depth=radius-length;
        if(swept){nx=sweptNormal[0];ny=sweptNormal[1];nz=sweptNormal[2];depth=radius-((fluid.posX[i]-ox-best[0])*nx+(fluid.posY[i]-oy-best[1])*ny+(fluid.posZ[i]-oz-best[2])*nz);}
        double vn=vx*nx+vy*ny+vz*nz,normal=-(1+spec.coupling().restitution())*Math.min(vn,0)/denom;
        double drag=-Math.expm1(-spec.coupling().drag()*dt)/denom;
        double jx=normal*nx-drag*(vx-vn*nx),jy=normal*ny-drag*(vy-vn*ny),jz=normal*nz-drag*(vz-vn*nz),position=depth/denom;
        double wf=1/spec.particleMass();fluid.velX[i]+=(float)(wf*jx);fluid.velY[i]+=(float)(wf*jy);fluid.velZ[i]+=(float)(wf*jz);
        fluid.posX[i]+=(float)(wf*position*nx);fluid.posY[i]+=(float)(wf*position*ny);fluid.posZ[i]+=(float)(wf*position*nz);
        for(int k=0;k<3;k++){int o=nodes[k]*3;double w=(cloth!=null?cloth.couplingInverseMass(nodes[k]):rod.inverseMass(nodes[k]))*weights[k];v[o]-=w*jx;v[o+1]-=w*jy;v[o+2]-=w*jz;p[o]-=w*position*nx;p[o+1]-=w*position*ny;p[o+2]-=w*position*nz;}
    }
    private boolean sweepTriangle(double px,double py,double pz,double x,double y,double z,double[] p,int a,int b,int c){
        int ia=a*3,ib=b*3,ic=c*3;double ax=p[ib]-p[ia],ay=p[ib+1]-p[ia+1],az=p[ib+2]-p[ia+2],bx=p[ic]-p[ia],by=p[ic+1]-p[ia+1],bz=p[ic+2]-p[ia+2];
        double nx=ay*bz-az*by,ny=az*bx-ax*bz,nz=ax*by-ay*bx,len=Math.sqrt(nx*nx+ny*ny+nz*nz);if(len<1e-12)return false;nx/=len;ny/=len;nz/=len;
        double old=(px-p[ia])*nx+(py-p[ia+1])*ny+(pz-p[ia+2])*nz,now=(x-p[ia])*nx+(y-p[ia+1])*ny+(z-p[ia+2])*nz;if(old*now>=0)return false;
        double t=old/(old-now),qx=px+t*(x-px),qy=py+t*(y-py),qz=pz+t*(z-pz);
        candidateSweepTime=t;
        ContactGeometry.triangle(qx,qy,qz,p,a,b,c,sweepClosest);if(Math.abs(qx-sweepClosest[0])+Math.abs(qy-sweepClosest[1])+Math.abs(qz-sweepClosest[2])>1e-8)return false;System.arraycopy(sweepClosest,0,closest,0,6);
        double sign=old<0?-1:1;candidateNormal[0]=nx*sign;candidateNormal[1]=ny*sign;candidateNormal[2]=nz*sign;return true;
    }
}
