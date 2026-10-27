package dev.vdfrunrender.render;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.vdfrunrender.runtime.RibbonTrails.TrailFrame;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
class RibbonMeshTest {
    private static TrailFrame frame(){var f=new TrailFrame(4);f.count=4;for(int i=0;i<4;i++){f.x[i]=1e9+i*.2;f.y[i]=80+(i==2?.1:0);f.z[i]=-1e9;f.width[i]=.2;f.r[i]=.2;f.g[i]=.7;f.b[i]=1;f.a[i]=.5;}return f;}
    @Test void adjacentQuadsShareExactlyTheSameEdgesIncludingSmoothing(){
        var mesh=new RibbonMesh();for(boolean smooth:new boolean[]{false,true}){
            var out=new Recorded();mesh.submit(out,frame(),smooth,new Vec3(1e9,80,-1e9+5),new Matrix4f(),false);int segments=smooth?12:3;assertEquals(segments*4,out.points.size());
            for(int i=0;i<segments-1;i++){assertArrayEquals(out.points.get(i*4+2),out.points.get((i+1)*4+1),0);assertArrayEquals(out.points.get(i*4+3),out.points.get((i+1)*4),0);}
            for(var uv:out.uvs){assertTrue(uv[0]==0||uv[0]==1);assertEquals(.5F,uv[1],0);}
            for(var c:out.colors)assertEquals(.5F,c[3],0);
        }
    }
    @Test void twoViewersSeeDifferentWidthsAroundIdenticalWorldCenters(){
        var mesh=new RibbonMesh();var f=frame();var images=new ArrayList<Recorded>();var cameras=List.of(new Vec3(1e9,80,-1e9+5),new Vec3(1e9,85,-1e9));
        for(var camera:cameras){var out=new Recorded();mesh.submit(out,f,false,camera,new Matrix4f(),false);images.add(out);for(int segment=0;segment<3;segment++)for(int end=0;end<2;end++){var a=out.points.get(segment*4+(end==0?0:3));var b=out.points.get(segment*4+(end==0?1:2));int node=segment+end;assertEquals(f.x[node]-camera.x,(a[0]+b[0])*.5,1e-6);assertEquals(f.y[node]-camera.y,(a[1]+b[1])*.5,1e-6);assertEquals(f.z[node]-camera.z,(a[2]+b[2])*.5,1e-6);}}
        assertFalse(Arrays.equals(images.get(0).points.getFirst(),images.get(1).points.getFirst()));
    }
    @Test void degenerateTurnsAndCameraOnAxisStayFiniteAndDoNotExplodeWidth(){
        var mesh=new RibbonMesh();var f=frame();f.x[2]=f.x[0];f.x[3]=f.x[0];f.y[2]=f.y[0];f.y[3]=f.y[0];
        var out=new Recorded();mesh.submit(out,f,true,new Vec3(1e9,80,-1e9),new Matrix4f(),false);
        for(var p:out.points)for(float value:p){assertTrue(Float.isFinite(value));assertTrue(Math.abs(value)<1);}
    }
    @Test void wireframeUsesTheSameMeshWithoutTextureAttributes(){var mesh=new RibbonMesh();var a=new Recorded();var b=new Recorded();mesh.submit(a,frame(),true,Vec3.ZERO,new Matrix4f(),false);mesh.submit(b,frame(),true,Vec3.ZERO,new Matrix4f(),true);assertEquals(a.points.size()*2,b.points.size());assertTrue(b.uvs.isEmpty());for(int i=0;i<a.points.size();i++)assertArrayEquals(a.points.get(i),b.points.get(i*2),0);}
    private static final class Recorded implements VertexConsumer {
        final List<float[]> points=new ArrayList<>(),uvs=new ArrayList<>(),colors=new ArrayList<>();
        public VertexConsumer addVertex(float x,float y,float z){points.add(new float[]{x,y,z});return this;}public VertexConsumer setColor(float r,float g,float b,float a){colors.add(new float[]{r,g,b,a});return this;}public VertexConsumer setColor(int r,int g,int b,int a){return this;}public VertexConsumer setUv(float u,float v){uvs.add(new float[]{u,v});return this;}public VertexConsumer setUv1(int u,int v){return this;}public VertexConsumer setUv2(int u,int v){return this;}public VertexConsumer setNormal(float x,float y,float z){return this;}
    }
}
