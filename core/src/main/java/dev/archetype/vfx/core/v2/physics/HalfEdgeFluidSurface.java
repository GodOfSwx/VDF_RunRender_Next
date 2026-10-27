package dev.archetype.vfx.core.v2.physics;

import dev.archetype.vfx.core.FluidCouplingSurface;
import dev.archetype.vfx.core.SoftBodySpec;
import dev.archetype.vfx.core.v2.topology.HalfEdgeMesh;

/** Derived contact view of the live V2 mesh, including cuts and active faces. */
public final class HalfEdgeFluidSurface implements FluidCouplingSurface {
    private final HalfEdgeMesh mesh;
    private SoftBodySpec spec;
    private double[] positions=new double[0],velocities=new double[0];
    private int[] triangles=new int[0];
    private int triangleCount;
    public HalfEdgeFluidSurface(HalfEdgeMesh mesh,SoftBodySpec spec){this.mesh=java.util.Objects.requireNonNull(mesh);reconfigure(spec);}
    public void reconfigure(SoftBodySpec spec){this.spec=java.util.Objects.requireNonNull(spec);}
    @Override public String couplingGroup(){return spec.couplingGroup();}
    @Override public double couplingThickness(){return spec.thickness();}
    @Override public void prepareCoupling(){
        int n=Math.multiplyExact(mesh.vertexCount,3),faces=Math.multiplyExact(mesh.faceCount,3);
        if(positions.length<n){positions=new double[Math.max(n,positions.length*2)];velocities=new double[positions.length];}
        if(triangles.length<faces)triangles=new int[Math.max(faces,triangles.length*2)];
        for(int v=0;v<mesh.vertexCount;v++){
            int p=v*3;positions[p]=mesh.posX[v];positions[p+1]=mesh.posY[v];positions[p+2]=mesh.posZ[v];
            velocities[p]=mesh.velX[v];velocities[p+1]=mesh.velY[v];velocities[p+2]=mesh.velZ[v];
        }
        triangleCount=0;
        for(int f=0;f<mesh.faceCount;f++)if(mesh.faceActive[f]){
            int a=mesh.faceHalfEdge[f],b=mesh.edgeNext[a],c=mesh.edgeNext[b];
            int va=mesh.edgeOrigin[a],vb=mesh.edgeOrigin[b],vc=mesh.edgeOrigin[c];
            if(!mesh.vertexActive[va]||!mesh.vertexActive[vb]||!mesh.vertexActive[vc])continue;
            int p=triangleCount++*3;triangles[p]=va;triangles[p+1]=vb;triangles[p+2]=vc;
        }
    }
    @Override public double[] couplingPositions(){return positions;}
    @Override public double[] couplingVelocities(){return velocities;}
    @Override public int[] couplingTriangles(){return triangles;}
    @Override public int couplingTriangleCount(){return triangleCount;}
    @Override public double couplingInverseMass(int v){return mesh.vertexActive[v]&&!mesh.isPinned[v]?mesh.invMass[v]:0;}
    @Override public void commitCoupling(){
        for(int v=0;v<mesh.vertexCount;v++)if(mesh.vertexActive[v]&&!mesh.isPinned[v]){
            int p=v*3;mesh.posX[v]=positions[p];mesh.posY[v]=positions[p+1];mesh.posZ[v]=positions[p+2];
            mesh.velX[v]=velocities[p];mesh.velY[v]=velocities[p+1];mesh.velZ[v]=velocities[p+2];
        }
    }
}
