package dev.archetype.vfx.core;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class SoftContactTest {
    private static ClothSpec cloth(boolean self,boolean tear) {return new ClothSpec(5,5,2,2,1,16,0,.001,.02,1,0,0,ClothSpec.PinningMode.NONE,new Model.Vec3(0,0,1),Model.Vec3.ZERO,List.of(),List.of(),new SoftBodySpec(.03,self,.1,true,tear,0,0,0,""));}
    @Test void cutSplitsFaceFansAndPreservesMassAndCheckpoint() {
        var s=new XpbdClothSolver(cloth(false,true));s.setAnchor(0,0,0);
        assertTrue(s.cutPlane(0,-1,0,0,1,0)>0);assertTrue(s.nodeCount>25);
        double mass=0;for(int n=0;n<s.nodeCount;n++)mass+=1/s.inverseMass(n);assertEquals(1,mass,1e-12);
        var mesh=new ClothMeshBuffer(s.spec());mesh.updateTopology(s.topology);mesh.update(s.positions,s.normals);
        assertEquals(s.nodeCount,mesh.vertexCount);for(int i:mesh.indices)assertTrue(i<s.nodeCount);
        var state=s.saveState();s.step(.05);double[] expected=s.positions.clone();s.clear();s.restoreState(state);s.step(.05);assertArrayEquals(expected,s.positions,1e-12);
        // Components on opposite sides of the seam must have no vertex in common.
        var upper=new java.util.HashSet<Integer>();var lower=new java.util.HashSet<Integer>();
        for(int t=0;t<s.triangleCount;t++){int[] ids=s.topology.indices;double y=0;for(int j=0;j<3;j++)y+=s.positions[ids[t*3+j]*3+1];var set=y/3>-1?upper:lower;for(int j=0;j<3;j++)set.add(ids[t*3+j]);}
        upper.retainAll(lower);assertTrue(upper.isEmpty(),"cut pieces must move independently");
    }
    @Test void worldBoxesHandlePenetrationAndSweptTunneling() {
        var scene=new SoftCollisionScene(2,2);scene.addBox(-1,0,-1,1,1,1);
        double[] p={0,-2,0},previous={0,3,0};scene.resolve(p,previous,0,.05,0);assertEquals(1.05,p[1],1e-12);
        p=new double[]{0,.5,0};scene.resolve(p,p.clone(),0,.05,0);assertTrue(p[0]<=-1.05||p[1]<=-.05||p[1]>=1.05||p[2]<=-1.05);
        scene.clear();scene.addTriangle(-2,0,-2,2,0,-2,0,0,2);p=new double[]{0,-1,0};scene.resolve(p,new double[]{0,1,0},0,.02,0);assertEquals(.02,p[1],1e-10);
    }
    @Test void bvhMatchesBruteForceCandidateCoverage() {
        double[] p={0,0,0,1,0,0,0,1,0, 5,0,0,6,0,0,5,1,0};int[] indices={0,1,2,3,4,5};var bvh=new TriangleBvh(2);bvh.rebuild(p,indices,2);
        int[] output=new int[4];bvh.query(-.1,-.1,-.1,1.1,1.1,.1);int count=bvh.nextLeaf(output);assertTrue(count>0);boolean found=false;for(int j=0;j<count;j++)found|=output[j]==0;assertTrue(found);
    }
    @Test void stackedNonIncidentFacesSeparateWithoutNan() {
        var s=new XpbdClothSolver(cloth(true,false));s.setAnchor(0,0,0);
        // Fold the bottom two rows over the upper two rows with a small initial clearance.
        for(int n=15;n<25;n++){s.positions[n*3+1]+=1.5;s.positions[n*3+2]=.01;}
        var before=s.positions.clone();s.step(1.0/120);
        double movement=0;for(int i=0;i<s.positions.length;i++){assertTrue(Double.isFinite(s.positions[i]));movement+=Math.abs(s.positions[i]-before[i]);}assertTrue(movement>.01);
    }
    @Test void tornWindClothRemainsFinite()throws Exception{
        var file=java.nio.file.Path.of("examples/advanced_soft.vdf.json");if(!java.nio.file.Files.exists(file))file=java.nio.file.Path.of("core/examples/advanced_soft.vdf.json");var definition=VdfLoader.load(java.nio.file.Files.readString(file));var spec=((Model.ClothGeometry)definition.geometries().get("banner_cloth").spec()).cloth();var solver=new XpbdClothSolver(spec);solver.setAnchor(0,0,0);
        for(int tick=0;tick<8;tick++)solver.step(.05);assertTrue(solver.cutPlane(0,-1.2,0,0,1,0)>0);
        for(int tick=0;tick<20;tick++){solver.step(.05);for(int i=0;i<solver.nodeCount*3;i++)assertTrue(Double.isFinite(solver.positions[i]),"tick="+tick+" coord="+i);}
    }
    @Test void selfContactSeparatesLayersAndConservesMassWeightedCenter(){
        var s=new XpbdClothSolver(cloth(true,true));s.setAnchor(0,0,0);
        for(int edge=0;edge<s.topology.edgeCount;edge++)s.cutEdge(edge);
        int[] ids=s.topology.indices;double[] w=new double[s.nodeCount];
        for(int t=0;t<s.triangleCount;t++)for(int j=0;j<3;j++){
            int n=ids[t*3+j],o=n*3;s.positions[o]=t*10+(j==1?1:0);s.positions[o+1]=j==2?1:0;s.positions[o+2]=0;w[n]=s.inverseMass(n);
        }
        for(int j=0;j<3;j++){int o=ids[3+j]*3;s.positions[o]=.2+(j==1?.3:0);s.positions[o+1]=.2+(j==2?.3:0);s.positions[o+2]=.01;}
        double[] previous=s.positions.clone(),before=center(s.positions,w);var contacts=new ClothSelfCollision(s.triangleCount);
        for(int pass=0;pass<10;pass++){contacts.solve(s.positions,previous,w,s.nodeCount,s.topology,.03,0);contacts.solveCached(s.positions,previous,w,.03,0);}
        assertArrayEquals(before,center(s.positions,w),1e-10,"internal contact corrections conserve center of mass");
        double[] closest=new double[8];for(int j=0;j<3;j++){int o=ids[3+j]*3;ContactGeometry.triangle(s.positions[o],s.positions[o+1],s.positions[o+2],s.positions,ids[0],ids[1],ids[2],closest);double distance=0;for(int axis=0;axis<3;axis++)distance+=Math.pow(s.positions[o+axis]-closest[axis],2);assertTrue(Math.sqrt(distance)>=.055,"stacked faces retain thickness");}
    }
    private static double[] center(double[] p,double[] w){double[] c=new double[3];double mass=0;for(int i=0;i<w.length;i++){double m=1/w[i];mass+=m;for(int axis=0;axis<3;axis++)c[axis]+=m*p[i*3+axis];}for(int axis=0;axis<3;axis++)c[axis]/=mass;return c;}
    @Test void boxHierarchyKeepsDistantAndSweptContacts(){
        var scene=new SoftCollisionScene(2048,0);for(int i=0;i<2048;i++)scene.addBox(i*3,0,0,i*3+1,1,1);
        double[] p={1900*3+.5,-2,.5},previous={1900*3+.5,3,.5};scene.resolve(p,previous,0,.05,0);assertEquals(1.05,p[1],1e-10);
        scene.clear();p[1]=-2;scene.resolve(p,previous,0,.05,0);assertEquals(-2,p[1],0,"clear invalidates both hierarchies");
    }
}
