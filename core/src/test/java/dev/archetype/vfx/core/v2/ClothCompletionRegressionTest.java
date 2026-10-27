package dev.archetype.vfx.core.v2;

import dev.archetype.vfx.core.v2.collision.*;
import dev.archetype.vfx.core.v2.physics.*;
import dev.archetype.vfx.core.v2.topology.HalfEdgeMesh;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ClothCompletionRegressionTest {
    @Test void aerodynamicLoadsCannotAddStillAirEnergyAtTinyMasses() {
        for (double drag : new double[]{0, .8}) {
            HalfEdgeMesh m=new HalfEdgeMesh(16,16);
            m.addVertex(0,0,0,0,0,1e12,false);m.addVertex(1,0,0,0,0,1,false);m.addVertex(0,1,0,0,0,2,false);
            m.addTriangle(0,1,2);
            DynamicXpbdCloth c=new DynamicXpbdCloth(m);c.gravY=0;c.damping=0;c.tearStrain=0;c.drag=drag;c.lift=.3;
            for(int v=0;v<3;v++){m.velX[v]=3;m.velY[v]=4;m.velZ[v]=12;}
            c.substepPredict(.05);
            for(int v=0;v<3;v++) {
                double speed=Math.hypot(Math.hypot(m.velX[v],m.velY[v]),m.velZ[v]);
                assertTrue(Double.isFinite(speed));
                assertTrue(speed<=13+1e-10,"Air must not inject energy at a light vertex");
                if(drag==0)assertEquals(13,speed,1e-10,"Lift preserves speed");
            }
        }
    }

    @Test void planeCcdRetainsTangentialCoordinatesAndRestitution() {
        for(double e:new double[]{0,.5,1}) {
            HalfEdgeMesh m=new HalfEdgeMesh(16,16);m.addVertex(7,2,-3,0,0,1,false);
            m.velY[0]=-300;
            DynamicXpbdCloth c=new DynamicXpbdCloth(m);c.gravY=0;c.damping=0;c.tearStrain=0;
            c.addCollider(V2ContinuousCollider.plane(0,0,0,0,1,0,0,e));c.step(.01);
            assertEquals(7,m.posX[0],1e-9);assertEquals(-3,m.posZ[0],1e-9);
            assertEquals(e,m.posY[0],1e-9);assertEquals(300*e,m.velY[0],1e-8);
        }
        V2ContinuousCollider p=V2ContinuousCollider.plane(0,0,0,1,1,1,0,0);
        var result=p.queryTriangleMotion(1,1,1,2,1,1,1,2,1,-1,-1,-1,2,1,1,1,2,1,0,1);
        assertEquals(QueryStatus.CONTACT,result.status);assertEquals(.5,result.toi,1e-12);
    }

    @Test void budgetFallbackAccountsForBothVertexAndTriangleCouplingImpulses() {
        for(boolean triangles:new boolean[]{false,true}) {
            HalfEdgeMesh m=new HalfEdgeMesh(256,128);
            BranchingCosseratRod r=new BranchingCosseratRod(256,128);
            for(int i=0;i<80;i++) {
                double start=triangles?2+.01*i:1.01+.01*i;
                int v=m.addVertex(triangles?-2:start,triangles?-2:0,triangles?start:0,0,0,1,false);
                if(triangles) {
                    int b=m.addVertex(2,-2,start,0,0,1,false),d=m.addVertex(0,2,start,0,0,1,false);
                    m.addTriangle(v,b,d);m.velZ[v]=m.velZ[b]=m.velZ[d]=-300;
                } else m.velX[v]=-100;
                int root=r.addNode(m.posX[v],10,m.posZ[v],1,true),node=r.addNode(m.posX[v],m.posY[v],m.posZ[v],1,false);
                r.addSegment(root,node,0);if(triangles)r.velZ[node]=-300;else r.velX[node]=-100;
            }
            DynamicXpbdCloth c=new DynamicXpbdCloth(m);c.gravY=0;c.damping=0;c.drag=0;c.lift=0;c.tearStrain=0;c.stretchCompliance=1e30;c.bendCompliance=1000;
            r.gravY=0;r.damping=0;r.tearStrain=0;r.stretchCompliance=1e30;
            c.addCollider(V2ContinuousCollider.sphere(0,0,0,triangles?.5:1,0,0));
            V2SoftBodyCoupler k=new V2SoftBodyCoupler(c,r);
            for(int i=0;i<80;i++)k.weld(triangles?i*3:i,i*2+1);
            k.step(.01,1);
            for(int i=0;i<80;i++) {
                assertTrue(k.getCouplingForce(i)>1,"Every stopped rod records transferred impulse, pair "+i);
                if(!triangles){assertEquals(1,m.posX[i],1e-8);assertEquals(10000,k.getCouplingForce(i),1e-5);}
            }
        }
    }

    @Test void slicingPreservesMaterialCoordinatesAfterTransformAndDeformation() {
        V2ClothInstance c=new V2ClothInstance(64,64);c.initGrid(4,4,2,2,1,false);
        for(int v=0;v<c.mesh.vertexCount;v++) {
            c.mesh.posX[v]=10+2*c.mesh.localX[v];c.mesh.posY[v]=3*c.mesh.localY[v];c.mesh.posZ[v]=5;
        }
        assertTrue(c.slicePlane(0,-3,0,0,1,0)>0);
        for(int v=16;v<c.mesh.vertexCount;v++) {
            assertEquals((c.mesh.posX[v]-10)/2,c.mesh.localX[v],1e-9);
            assertEquals(c.mesh.posY[v]/3,c.mesh.localY[v],1e-9);
            assertEquals(0,c.mesh.localZ[v],1e-9);
        }
    }

    @Test void snapshotRestoresProceduralFieldTime() {
        V2ClothInstance c=new V2ClothInstance(16,16);c.initGrid(2,2,1,1,1,false);c.solver.step(.1);
        c.solver.setForceFieldOrigin(3,4,5);
        var snapshot=c.saveSnapshot();double time=c.solver.simulationTime();
        c.solver.setForceFieldOrigin(6,7,8);
        c.solver.step(.1);c.restoreSnapshot(snapshot);assertEquals(time,c.solver.simulationTime(),1e-12);
        assertEquals(3,c.solver.forceFieldOriginX());assertEquals(4,c.solver.forceFieldOriginY());assertEquals(5,c.solver.forceFieldOriginZ());
    }
}
