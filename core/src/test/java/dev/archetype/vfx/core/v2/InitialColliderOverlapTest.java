package dev.archetype.vfx.core.v2;

import dev.archetype.vfx.core.v2.collision.QueryStatus;
import dev.archetype.vfx.core.v2.collision.V2ContinuousCollider;
import dev.archetype.vfx.core.v2.topology.HalfEdgeMesh;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class InitialColliderOverlapTest {
    @Test void initialSphereOverlapNearPinnedEdgeCannotLaunchTheFreeVertex() {
        for(int permutation=0;permutation<3;permutation++) for(double translation:new double[]{0,1e6}) {
            var m=new HalfEdgeMesh(16,16);
            double[][] positions={{-2,0,0},{2,0,0},{0,1,0},{0,.0001,.01}};
            for(var p:positions) {
                for(int i=0;i<permutation;i++){double x=p[0];p[0]=p[1];p[1]=p[2];p[2]=x;}
                p[0]+=translation;
            }
            for(int i=0;i<3;i++)m.addVertex(positions[i][0],positions[i][1],positions[i][2],0,0,1,i<2);
            m.addTriangle(0,1,2);m.linkTwins();
            var p=positions[3];var c=V2ContinuousCollider.sphere(p[0],p[1],p[2],.05,0,0);
            var r=c.queryTriangleMotion(m.posX[0],m.posY[0],m.posZ[0],m.posX[1],m.posY[1],m.posZ[1],m.posX[2],m.posY[2],m.posZ[2],
                    m.posX[0],m.posY[0],m.posZ[0],m.posX[1],m.posY[1],m.posZ[1],m.posX[2],m.posY[2],m.posZ[2],0,1);
            assertEquals(QueryStatus.CONTACT,r.status);assertEquals(0,r.toi,0);
            double[] out=new double[27];
            c.computeTriangleResponse(m.posX[0],m.posY[0],m.posZ[0],m.posX[1],m.posY[1],m.posZ[1],m.posX[2],m.posY[2],m.posZ[2],
                    m.posX[0],m.posY[0],m.posZ[0],m.posX[1],m.posY[1],m.posZ[1],m.posX[2],m.posY[2],m.posZ[2],0,1,.016,r,m,0,1,2,out);
            double displacement=Math.hypot(Math.hypot(out[18]-m.posX[2],out[19]-m.posY[2]),out[20]-m.posZ[2]);
            assertTrue(displacement>0&&displacement<=.05+5e-9,"Initial overlap must resolve gradually; shift="+displacement);
            for(int v=0;v<2;v++) {
                assertEquals(m.posX[v],out[v*9],0);assertEquals(m.posY[v],out[v*9+1],0);assertEquals(m.posZ[v],out[v*9+2],0);
            }
        }
    }
}
