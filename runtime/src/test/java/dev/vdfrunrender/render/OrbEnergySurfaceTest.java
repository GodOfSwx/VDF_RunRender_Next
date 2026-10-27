package dev.vdfrunrender.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class OrbEnergySurfaceTest {
    private static final double[] BASIS={1,0,0,0,1,0,0,0,1};
    @Test void rimIsTransparentInFrontAndAtSilhouetteWithBrightBandBetween(){
        assertEquals(0,OrbEnergySurface.alpha(2,1,0,0,1,0));assertEquals(0,OrbEnergySurface.alpha(2,0,1,0,0,0));
        assertTrue(OrbEnergySurface.alpha(2,.2,1,0,0,0)>.35);
        for(int role:new int[]{1,2,3})for(int i=-100;i<=100;i++){double a=OrbEnergySurface.alpha(role,i/100.,.3,.8,.4,12);assertTrue(a>=0&&a<=1);}
    }
    @Test void coreFlowHasBoundedUvsAndPreservesJoinedMeridianAndPoles(){
        var mesh=TexturedSphereMesh.mesh(40);var a=record(1,0,new Vec3(0,0,3));var b=record(1,1,new Vec3(0,0,3));boolean changed=false;
        for(int i=0;i<a.uv.size();i++){var uv=a.uv.get(i);assertTrue(uv[0]>0&&uv[0]<1);assertTrue(uv[1]>0&&uv[1]<1);if(!Arrays.equals(uv,b.uv.get(i)))changed=true;}
        assertTrue(changed);
        for(int ring=0;ring<20;ring++)for(int[] pair:new int[][]{{ring*40*4,(ring*40+39)*4+1},{ring*40*4+3,(ring*40+39)*4+2}})assertArrayEquals(a.uv.get(pair[0]),a.uv.get(pair[1]),1e-6F);
        assertEquals(mesh.length/5,a.xyz.size());
    }
    @Test void observersChangeOnlyViewAndRimResponseWhileCoreSurfaceStaysInWorld(){
        var eyeA=new Vec3(0,0,3);var eyeB=new Vec3(3,0,0);var a=record(1,1,eyeA);var b=record(1,1,eyeB);
        for(int i=0;i<a.xyz.size();i++){assertArrayEquals(a.uv.get(i),b.uv.get(i));for(int axis=0;axis<3;axis++){double da=axis==2?3:0,db=axis==0?3:0;assertEquals(a.xyz.get(i)[axis]+da,b.xyz.get(i)[axis]+db,3e-7);}}
        for(int role:new int[]{2,3}){var plain=record(role,1,eyeA);assertTrue(plain.uv.isEmpty());assertEquals(a.xyz.size(),plain.xyz.size());}
    }
    private static Recorded record(int role,double time,Vec3 eye){var out=new Recorded();OrbEnergySurface.submit(out,TexturedSphereMesh.mesh(40),BASIS,1,1,1,0,0,0,1,1,1,1,eye,new Matrix4f(),role,time,1024,512);return out;}
    private static final class Recorded implements VertexConsumer{
        final List<float[]> xyz=new ArrayList<>(),uv=new ArrayList<>();
        public VertexConsumer addVertex(float x,float y,float z){xyz.add(new float[]{x,y,z});return this;}
        public VertexConsumer setColor(float r,float g,float b,float a){return this;}
        public VertexConsumer setColor(int r,int g,int b,int a){return this;}
        public VertexConsumer setUv(float u,float v){uv.add(new float[]{u,v});return this;}
        public VertexConsumer setUv1(int u,int v){return this;}public VertexConsumer setUv2(int u,int v){return this;}
        public VertexConsumer setNormal(float x,float y,float z){return this;}
    }
}
