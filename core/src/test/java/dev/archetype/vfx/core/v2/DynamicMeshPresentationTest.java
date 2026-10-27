package dev.archetype.vfx.core.v2;

import dev.archetype.vfx.core.v2.render.DynamicMeshRenderBuffer;
import dev.archetype.vfx.core.v2.topology.HalfEdgeMesh;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DynamicMeshPresentationTest {
    @Test void interpolatesStableIdsAfterCompactionAndNeverBlendsNewVerticesFromOrigin() {
        var m=new HalfEdgeMesh(16,16);
        int unused=m.addVertex(99,99,99,0,0,1,false);
        int a=m.addVertex(1,0,0,0,0,1,false),b=m.addVertex(2,0,0,1,0,1,false),c=m.addVertex(1,1,0,0,1,1,false);
        int old=m.addTriangle(a,b,c);
        var buffer=new DynamicMeshRenderBuffer(16,16);buffer.doubleSided=true;buffer.update(m);
        double[] history=new double[16*6];boolean[] present=new boolean[16];
        buffer.captureVertexHistory(m,history,present);assertFalse(present[unused]);
        m.posX[a]+=2;m.posX[b]+=2;m.posX[c]+=2;
        m.faceActive[old]=false;
        int newborn=m.addVertex(20,20,0,.5f,.5f,1,false);m.addTriangle(a,newborn,c);
        buffer.update(m);
        float[] current=new float[48],half=new float[48];buffer.copyUnindexedVertices(current);
        long revision=buffer.revision();int vertexPosition=buffer.getVertexBuffer().position(),indexPosition=buffer.getIndexBuffer().position();
        assertEquals(48,buffer.copyUnindexedVerticesInterpolated(history,present,.5,half));
        assertEquals(2,half[0]);assertEquals(20,half[8]);assertEquals(20,half[9]);
        // Front and reversed back faces share positions and have opposite unit normals.
        assertEquals(half[0],half[24]);assertEquals(-half[5],half[29],1e-6);
        for(int p=0;p<48;p+=8)assertEquals(1,half[p+3]*half[p+3]+half[p+4]*half[p+4]+half[p+5]*half[p+5],1e-6);
        assertEquals(revision,buffer.revision());assertEquals(vertexPosition,buffer.getVertexBuffer().position());assertEquals(indexPosition,buffer.getIndexBuffer().position());
        float[] unchanged=new float[48];buffer.copyUnindexedVertices(unchanged);assertArrayEquals(current,unchanged);
        assertEquals(-1,buffer.copyUnindexedVerticesInterpolated(history,present,.5,new float[1]));
        assertThrows(IllegalArgumentException.class,()->buffer.copyUnindexedVerticesInterpolated(history,present,Double.NaN,half));
        buffer.copyUnindexedVerticesInterpolated(history,present,1,half);
        for(int p=0;p<48;p+=8)for(int axis=0;axis<3;axis++)assertEquals(current[p+axis],half[p+axis]);
    }
}
