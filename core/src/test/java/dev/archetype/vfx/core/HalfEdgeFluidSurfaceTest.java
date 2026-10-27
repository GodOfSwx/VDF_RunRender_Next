package dev.archetype.vfx.core;

import dev.archetype.vfx.core.v2.physics.HalfEdgeFluidSurface;
import dev.archetype.vfx.core.v2.topology.HalfEdgeMesh;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class HalfEdgeFluidSurfaceTest {
    private static HalfEdgeMesh triangle(int axis,boolean pinned){
        var m=new HalfEdgeMesh(8,8);
        for(int v=0;v<3;v++){
            double[] p=new double[3];p[axis]=v==1?2:0;p[(axis+1)%3]=v==2?2:0;
            m.addVertex(p[0],p[1],p[2],0,0,1,pinned&&v==0);
        }
        m.addTriangle(0,1,2);return m;
    }
    private static HalfEdgeFluidSurface surface(HalfEdgeMesh mesh){return new HalfEdgeFluidSurface(mesh,new SoftBodySpec(.02,false,0,false,false,0,0,0,"water"));}
    @Test void liveMeshReceivesBilateralImpulseWhilePinStaysFixed(){
        var mesh=triangle(0,true);var s=surface(mesh);var p=new GpuParticleBuffer(1);p.spawn(.3f,.3f,.03f,0,0,-2,2,1,1,1,1,1,1);
        new FluidSolidCoupler(1).cloth(p,FluidCouplingSurfaceTest.fluid(),s,0,0,0,.01);
        assertEquals(0,mesh.posZ[0],0);assertEquals(0,mesh.velZ[0],0);
        assertTrue(mesh.velZ[1]<0&&mesh.velZ[2]<0);assertTrue(p.velZ[0]>-2);
        // The pin supplies an external reaction; momentum conservation is checked on a free mesh.
        mesh=triangle(0,false);s=surface(mesh);p=new GpuParticleBuffer(1);p.spawn(.3f,.3f,.03f,0,0,-2,2,1,1,1,1,1,1);
        new FluidSolidCoupler(1).cloth(p,FluidCouplingSurfaceTest.fluid(),s,0,0,0,.01);
        assertEquals(-.2,.1*p.velZ[0]+mesh.velZ[0]+mesh.velZ[1]+mesh.velZ[2],3e-8);
    }
    @Test void tangentMotionAndSafeClearanceRemainExactlyUnchangedAcrossAxesAndOrigins(){
        for(int axis=0;axis<3;axis++)for(float origin:new float[]{0,1_000_000}) {
            var mesh=triangle(axis,false);var s=surface(mesh);int normal=(axis+2)%3;
            double[] xyz={.3,.3,.3};xyz[normal]=.75;
            var p=new GpuParticleBuffer(1);p.spawn((float)(xyz[0]+origin),(float)(xyz[1]+origin),(float)(xyz[2]+origin),1,2,3,2,1,1,1,1,1,1);
            // Motion in the tangent plane may pass the edge; it never crosses the surface.
            p.previousPosX[0]=p.posX[0];p.previousPosY[0]=p.posY[0];p.previousPosZ[0]=p.posZ[0];
            if(axis==0)p.previousPosX[0]-=2;else if(axis==1)p.previousPosY[0]-=2;else p.previousPosZ[0]-=2;
            float x=p.posX[0],y=p.posY[0],z=p.posZ[0];double[] a=mesh.posX.clone(),b=mesh.posY.clone(),c=mesh.posZ.clone();
            new FluidSolidCoupler(1).cloth(p,FluidCouplingSurfaceTest.fluid(),s,origin,origin,origin,.01);
            assertArrayEquals(a,mesh.posX,0);assertArrayEquals(b,mesh.posY,0);assertArrayEquals(c,mesh.posZ,0);
            assertEquals(x,p.posX[0],0);assertEquals(y,p.posY[0],0);assertEquals(z,p.posZ[0],0);
            assertEquals(1,p.velX[0],0);assertEquals(2,p.velY[0],0);assertEquals(3,p.velZ[0],0);
        }
    }
    @Test void removedFacesStopCouplingAndNewTopologyGrowsScratch(){
        var mesh=triangle(0,false);var s=surface(mesh);var coupler=new FluidSolidCoupler(1);
        s.prepareCoupling();assertEquals(1,s.couplingTriangleCount());mesh.faceActive[0]=false;
        var p=new GpuParticleBuffer(1);p.spawn(.3f,.3f,.03f,0,0,-2,2,1,1,1,1,1,1);coupler.cloth(p,FluidCouplingSurfaceTest.fluid(),s,0,0,0,.01);
        assertEquals(-2,p.velZ[0],0);assertEquals(0,s.couplingTriangleCount());
        int a=mesh.addVertex(0,0,0,0,0,1,false),b=mesh.addVertex(2,0,0,0,0,1,false),c=mesh.addVertex(0,2,0,0,0,1,false);
        mesh.addTriangle(a,b,c);mesh.faceActive[0]=true;
        coupler.cloth(p,FluidCouplingSurfaceTest.fluid(),s,0,0,0,.01);
        assertEquals(2,s.couplingTriangleCount());assertTrue(p.velZ[0]>-2);
    }
    @Test void warmedSurfaceCouplingAllocatesNoHeap(){
        var bean=(com.sun.management.ThreadMXBean)java.lang.management.ManagementFactory.getThreadMXBean();bean.setThreadAllocatedMemoryEnabled(true);
        var mesh=triangle(0,false);var surface=surface(mesh);var coupler=new FluidSolidCoupler(1);var spec=FluidCouplingSurfaceTest.fluid();var p=new GpuParticleBuffer(1);
        p.spawn(.3f,.3f,1,0,0,0,2,1,1,1,1,1,1);
        for(int i=0;i<5000;i++)coupler.cloth(p,spec,surface,0,0,0,.01);
        long id=Thread.currentThread().threadId();assertTrue(bean.getThreadAllocatedBytes(id)>=0);long before=bean.getThreadAllocatedBytes(id);
        for(int i=0;i<500;i++)coupler.cloth(p,spec,surface,0,0,0,.01);
        assertEquals(0,bean.getThreadAllocatedBytes(id)-before);
    }
    @Test void onlySubstepCouplingApiRemains(){
        assertThrows(NoSuchMethodException.class,()->dev.archetype.vfx.core.v2.physics.V2SoftBodyCoupler.class.getMethod("solve",double.class));
    }
}
