package dev.archetype.vfx.core;

/** BVH broad phase with mass-weighted vertex/triangle and edge/edge thickness constraints. */
public final class ClothSelfCollision {
    private final TriangleBvh bvh;
    private final int[] candidates=new int[4];
    private final double[] closest=new double[8],oldClosest=new double[8];
    private final int[] visitedEdges;
    private int edgeQuery;
    private final int[] contactNodes;
    private final double[] contactWeights,contactNormals;
    private int contactCount;
    private int version=Integer.MIN_VALUE;
    public ClothSelfCollision(int triangles){bvh=new TriangleBvh(triangles);visitedEdges=new int[triangles*6];int capacity=Math.min(131072,Math.max(1024,triangles*24));contactNodes=new int[capacity*4];contactWeights=new double[capacity*4];contactNormals=new double[capacity*3];}
    public void solve(double[] p,double[] previous,double[] w,int count,ClothTopology topology,double thickness,double friction) {
        contactCount=0;
        int[] indices=topology.indices;
        if(version!=topology.version()){bvh.rebuild(p,indices,indices.length/3);version=topology.version();}else bvh.refit();
        double radius=thickness*2;
        for(int node=0;node<count;node++) {
            int o=node*3;double x=p[o],y=p[o+1],z=p[o+2];
            bvh.query(Math.min(x,previous[o])-radius,Math.min(y,previous[o+1])-radius,Math.min(z,previous[o+2])-radius,
                    Math.max(x,previous[o])+radius,Math.max(y,previous[o+1])+radius,Math.max(z,previous[o+2])+radius);
            int n;while((n=bvh.nextLeaf(candidates))>0)for(int k=0;k<n;k++) {
                int t=candidates[k]*3,a=indices[t],b=indices[t+1],c=indices[t+2];if(node==a||node==b||node==c)continue;
                if(!overlapsVertex(p,previous,node,a,b,c,radius))continue;
                ContactGeometry.triangle(p[o],p[o+1],p[o+2],p,a,b,c,closest);
                double dx=p[o]-closest[0],dy=p[o+1]-closest[1],dz=p[o+2]-closest[2],len=Math.sqrt(dx*dx+dy*dy+dz*dz);
                // Crossing is a change of triangle-plane side, not a dot product of closest-point
                // vectors: the latter falsely classifies in-plane sliding as penetration.
                double ex=p[b*3]-p[a*3],ey=p[b*3+1]-p[a*3+1],ez=p[b*3+2]-p[a*3+2],fx=p[c*3]-p[a*3],fy=p[c*3+1]-p[a*3+1],fz=p[c*3+2]-p[a*3+2];
                double tx=ey*fz-ez*fy,ty=ez*fx-ex*fz,tz=ex*fy-ey*fx;
                double signed=dx*tx+dy*ty+dz*tz,oldSigned=(previous[o]-previous[a*3])*tx+(previous[o+1]-previous[a*3+1])*ty+(previous[o+2]-previous[a*3+2])*tz;
                boolean crossed=signed*oldSigned<0&&closest[3]>1e-8&&closest[4]>1e-8&&closest[5]>1e-8;
                if(len>=radius&&!crossed)continue;
                double pl=Math.sqrt(tx*tx+ty*ty+tz*tz),px=oldSigned<0?-tx:tx,py=oldSigned<0?-ty:ty,pz=oldSigned<0?-tz:tz;
                double nx,ny,nz,depth=radius-len;
                if(crossed&&pl>1e-12){nx=px/pl;ny=py/pl;nz=pz/pl;depth=radius-(dx*nx+dy*ny+dz*nz);}
                else if(len>1e-12){nx=dx/len;ny=dy/len;nz=dz/len;}
                else {
                    nx=ey*fz-ez*fy;ny=ez*fx-ex*fz;nz=ex*fy-ey*fx;double l=Math.sqrt(nx*nx+ny*ny+nz*nz);if(l<1e-12)continue;nx/=l;ny/=l;nz/=l;
                    if(nx*px+ny*py+nz*pz<0){nx=-nx;ny=-ny;nz=-nz;}
                }
                cacheAndCorrect(p,previous,w,node,a,b,c,1,-closest[3],-closest[4],-closest[5],nx,ny,nz,depth,friction);
            }
        }
        // Traverse each unique live edge against candidate faces, excluding incident/shared endpoints.
        bvh.refit();
        for(int edge=0;edge<topology.edgeCount;edge++)for(int side=0;side<2;side++) {
            int face=side==0?topology.faceA[edge]:topology.faceB[edge];if(face<0||side==1&&!topology.cut[edge])continue;
            int a=-1,b=-1;for(int j=0;j<3;j++){int v=indices[face*3+j];if(topology.original[v]==topology.edgeA[edge])a=v;if(topology.original[v]==topology.edgeB[edge])b=v;}
            if(a<0||b<0)continue;
            if(++edgeQuery==0){java.util.Arrays.fill(visitedEdges,0);edgeQuery=1;}
            bvh.query(Math.min(p[a*3],p[b*3])-radius,Math.min(p[a*3+1],p[b*3+1])-radius,Math.min(p[a*3+2],p[b*3+2])-radius,
                    Math.max(p[a*3],p[b*3])+radius,Math.max(p[a*3+1],p[b*3+1])+radius,Math.max(p[a*3+2],p[b*3+2])+radius);
            int n;while((n=bvh.nextLeaf(candidates))>0)for(int k=0;k<n;k++)for(int j=0;j<3;j++) {
                int faceId=candidates[k],otherEdge=topology.faceEdges[faceId*3+j];
                int otherId=otherEdge*2+(topology.cut[otherEdge]&&faceId==topology.faceB[otherEdge]?1:0);
                if(visitedEdges[otherId]==edgeQuery)continue;visitedEdges[otherId]=edgeQuery;
                int c=indices[candidates[k]*3+j],d=indices[candidates[k]*3+(j+1)%3];
                if(a==c||a==d||b==c||b==d||edge*2+side>=otherId||!overlapsEdge(p,a,b,c,d,radius))continue;
                ContactGeometry.segments(p,a,b,c,d,closest);
                double dx=closest[0]-closest[3],dy=closest[1]-closest[4],dz=closest[2]-closest[5],len=Math.sqrt(dx*dx+dy*dy+dz*dz);
                if(len>=radius)continue;
                double s=closest[6],t=closest[7],nx,ny,nz;
                if(len>1e-12){nx=dx/len;ny=dy/len;nz=dz/len;}
                else {ContactGeometry.segments(previous,a,b,c,d,oldClosest);nx=oldClosest[0]-oldClosest[3];ny=oldClosest[1]-oldClosest[4];nz=oldClosest[2]-oldClosest[5];double l=Math.sqrt(nx*nx+ny*ny+nz*nz);if(l<1e-12){double ex=p[b*3]-p[a*3],ey=p[b*3+1]-p[a*3+1],ez=p[b*3+2]-p[a*3+2];nx=Math.abs(ex)<Math.abs(ey)?0:-ez;ny=Math.abs(ex)<Math.abs(ey)?ez:0;nz=Math.abs(ex)<Math.abs(ey)?-ey:ex;l=Math.sqrt(nx*nx+ny*ny+nz*nz);if(l<1e-12){nx=1;ny=nz=0;}else{nx/=l;ny/=l;nz/=l;}}else{nx/=l;ny/=l;nz/=l;}}
                cacheAndCorrect(p,previous,w,a,b,c,d,1-s,s,-(1-t),-t,nx,ny,nz,radius-len,friction);
            }
        }
    }
    /** Reproject active unilateral contacts between broad-phase refreshes. */
    public void solveCached(double[] p,double[] previous,double[] w,double thickness,double friction){
        for(int i=0;i<contactCount;i++){
            int o=i*4,n=i*3,a=contactNodes[o],b=contactNodes[o+1],c=contactNodes[o+2],d=contactNodes[o+3];
            double wa=contactWeights[o],wb=contactWeights[o+1],wc=contactWeights[o+2],wd=contactWeights[o+3],nx=contactNormals[n],ny=contactNormals[n+1],nz=contactNormals[n+2];
            double dx=wa*p[a*3]+wb*p[b*3]+wc*p[c*3]+wd*p[d*3],dy=wa*p[a*3+1]+wb*p[b*3+1]+wc*p[c*3+1]+wd*p[d*3+1],dz=wa*p[a*3+2]+wb*p[b*3+2]+wc*p[c*3+2]+wd*p[d*3+2];
            double depth=thickness*2-dx*nx-dy*ny-dz*nz;
            if(depth>0)correct(p,previous,w,a,b,c,d,wa,wb,wc,wd,nx,ny,nz,depth,friction);
        }
    }
    private void cacheAndCorrect(double[] p,double[] previous,double[] w,int a,int b,int c,int d,double wa,double wb,double wc,double wd,double nx,double ny,double nz,double depth,double friction){
        if(w[a]*wa*wa+w[b]*wb*wb+w[c]*wc*wc+w[d]*wd*wd<1e-20)return;
        if(contactCount==contactNormals.length/3)throw new CoreException("CORE_SELF_CONTACT_BUDGET","cloth.self_collision","Self-contact candidate pool exhausted");
        int o=contactCount*4,n=contactCount++*3;contactNodes[o]=a;contactNodes[o+1]=b;contactNodes[o+2]=c;contactNodes[o+3]=d;contactWeights[o]=wa;contactWeights[o+1]=wb;contactWeights[o+2]=wc;contactWeights[o+3]=wd;contactNormals[n]=nx;contactNormals[n+1]=ny;contactNormals[n+2]=nz;
        correct(p,previous,w,a,b,c,d,wa,wb,wc,wd,nx,ny,nz,depth,friction);
    }
    private static boolean overlapsVertex(double[] p,double[] previous,int n,int a,int b,int c,double r){
        for(int axis=0;axis<3;axis++){double lo=Math.min(p[n*3+axis],previous[n*3+axis])-r,hi=Math.max(p[n*3+axis],previous[n*3+axis])+r;
            if(Math.min(p[a*3+axis],Math.min(p[b*3+axis],p[c*3+axis]))>hi||Math.max(p[a*3+axis],Math.max(p[b*3+axis],p[c*3+axis]))<lo)return false;}return true;
    }
    private static boolean overlapsEdge(double[] p,int a,int b,int c,int d,double r){
        for(int axis=0;axis<3;axis++)if(Math.min(p[a*3+axis],p[b*3+axis])-r>Math.max(p[c*3+axis],p[d*3+axis])||Math.max(p[a*3+axis],p[b*3+axis])+r<Math.min(p[c*3+axis],p[d*3+axis]))return false;return true;
    }
    private static void correct(double[] p,double[] previous,double[] w,int a,int b,int c,int d,
            double wa,double wb,double wc,double wd,double nx,double ny,double nz,double depth,double friction) {
        double denominator=w[a]*wa*wa+w[b]*wb*wb+w[c]*wc*wc+w[d]*wd*wd;if(denominator<1e-20)return;
        double dx=wa*(p[a*3]-previous[a*3])+wb*(p[b*3]-previous[b*3])+wc*(p[c*3]-previous[c*3])+wd*(p[d*3]-previous[d*3]);
        double dy=wa*(p[a*3+1]-previous[a*3+1])+wb*(p[b*3+1]-previous[b*3+1])+wc*(p[c*3+1]-previous[c*3+1])+wd*(p[d*3+1]-previous[d*3+1]);
        double dz=wa*(p[a*3+2]-previous[a*3+2])+wb*(p[b*3+2]-previous[b*3+2])+wc*(p[c*3+2]-previous[c*3+2])+wd*(p[d*3+2]-previous[d*3+2]);
        double dot=dx*nx+dy*ny+dz*nz;dx-=dot*nx;dy-=dot*ny;dz-=dot*nz;double length=Math.sqrt(dx*dx+dy*dy+dz*dz);
        double f=length>1e-15?Math.min(1,friction*depth/length):0;
        double cx=(depth*nx-f*dx)/denominator,cy=(depth*ny-f*dy)/denominator,cz=(depth*nz-f*dz)/denominator;
        for(int k=0;k<4;k++){int node=k==0?a:k==1?b:k==2?c:d;double weight=w[node]*(k==0?wa:k==1?wb:k==2?wc:wd);p[node*3]+=weight*cx;p[node*3+1]+=weight*cy;p[node*3+2]+=weight*cz;}
    }
}
