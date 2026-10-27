package dev.archetype.vfx.core.v2;

import dev.archetype.vfx.core.v2.topology.HalfEdgeMesh;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MaterialAreaScaleTest {
    private static int vertex(HalfEdgeMesh mesh,double x,double y) {
        return mesh.addVertex(x,y,0,0,0,1,false);
    }

    @Test void positiveMaterialAreaCannotBecomeDeformedAreaBelowAnAbsoluteThreshold() {
        for(double scale:new double[]{1e-7,1e-6,1}) {
            var mesh=new HalfEdgeMesh(16,16);
            int a=vertex(mesh,0,0),b=vertex(mesh,scale,0),c=vertex(mesh,0,scale);
            int face=mesh.addTriangle(a,b,c);
            double rest=mesh.faceRestArea[face];assertTrue(rest>0);
            mesh.posX[b]=10;mesh.posY[c]=1;
            assertEquals(5,mesh.computeFaceArea(face),1e-14);
            assertEquals(rest,mesh.computeFaceRestArea(face),0,"Material area must not depend on deformation or absolute scale");
        }
    }

    @Test void slicingAStretchedTinyMaterialFaceConservesRestAreaAndMass() {
        for(double scale:new double[]{1e-7,1e-6,1}) {
            var mesh=new HalfEdgeMesh(32,32);
            int a=vertex(mesh,0,0),b=vertex(mesh,scale,0),c=vertex(mesh,0,scale);
            int parent=mesh.addTriangle(a,b,c);mesh.linkTwins();
            double rest=mesh.faceRestArea[parent],mass=mesh.computeTotalMass();
            mesh.posX[b]=10;mesh.posY[c]=1;
            assertEquals(1,mesh.slicePlane(5,0,0,1,0,0));
            double childRest=0;
            for(int f=0;f<mesh.faceCount;f++)if(mesh.faceActive[f])childRest+=mesh.faceRestArea[f];
            assertEquals(rest,childRest,rest*1e-12,"Subdivision must partition material area rather than replace it with current area");
            assertEquals(mass,mesh.computeTotalMass(),mass*1e-12);
            for(int v=0;v<mesh.vertexCount;v++)if(mesh.vertexActive[v])assertTrue(Double.isFinite(mesh.invMass[v]));
        }
    }

    @Test void tearingTinyFacesUsesMaterialAreaRatiosInsteadOfEqualMassHalves() {
        for(double scale:new double[]{1e-7,1e-6,1}) {
            var mesh=new HalfEdgeMesh(16,16);
            int a=vertex(mesh,0,0),b=vertex(mesh,scale,0),c=vertex(mesh,0,scale),d=vertex(mesh,0,-2*scale);
            int face=mesh.addTriangle(a,b,c);int twinFace=mesh.addTriangle(b,a,d);mesh.linkTwins();
            double ratio=mesh.faceRestArea[twinFace]/(mesh.faceRestArea[face]+mesh.faceRestArea[twinFace]);
            double mass=mesh.computeTotalMass();int oldVertices=mesh.vertexCount;
            assertTrue(mesh.tearEdge(mesh.faceHalfEdge[face]));
            assertEquals(1-ratio,1/mesh.invMass[a],1e-14);
            assertEquals(1-ratio,1/mesh.invMass[b],1e-14);
            assertEquals(ratio,1/mesh.invMass[oldVertices],1e-14);
            assertEquals(ratio,1/mesh.invMass[oldVertices+1],1e-14);
            assertEquals(mass,mesh.computeTotalMass(),1e-14);
        }
    }
}
