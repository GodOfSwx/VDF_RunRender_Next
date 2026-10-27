package dev.vdfrunrender.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.archetype.vfx.core.*;
import dev.vdfrunrender.runtime.*;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class FlameBillboardTest {
    @Test void bottomStaysAnchoredAndUvsStayInsideImageAtLargeCoordinates() {
        var renderer=new FlameBillboard();
        for(double time:new double[]{0,.5,2,2.001,11.9}) {
            var frame=capture(renderer,time,false);
            assertEquals(FlameBillboard.COLUMNS*FlameBillboard.ROWS*4,frame.points.size());
            for(int col=0;col<FlameBillboard.COLUMNS;col++)for(int corner=0;corner<2;corner++) {
                float[] p=frame.points.get(col*4+corner);
                assertEquals(3+((double)(col+corner)/FlameBillboard.COLUMNS-.5)*1.2,p[0],1e-6);
                assertEquals(2,p[1],1e-6);assertEquals(1,p[2],1e-6);
            }
            for(var uv:frame.uvs)for(float value:uv)assertTrue(value>=0&&value<=1,Float.toString(value));
            for(var point:frame.points)for(float value:point)assertTrue(Float.isFinite(value));
        }
    }
    @Test void deformationIsContinuousAndFrozenTimeRepeatsExactly() {
        var renderer=new FlameBillboard();var a=capture(renderer,2,false);var b=capture(renderer,2.001,false);var frozen=capture(renderer,2,false);
        double largest=0;
        for(int i=0;i<a.points.size();i++) {
            assertArrayEquals(a.points.get(i),frozen.points.get(i),0);
            assertArrayEquals(a.uvs.get(i),frozen.uvs.get(i),0);
            for(int axis=0;axis<3;axis++)largest=Math.max(largest,Math.abs(a.points.get(i)[axis]-b.points.get(i)[axis]));
        }
        assertTrue(largest>1e-6);assertTrue(largest<.003,"Discontinuous flame step: "+largest);
    }
    @Test void wireframeUsesTheDeformedGridWithoutTextureAttributes() {
        var renderer=new FlameBillboard();var normal=capture(renderer,2,false);var wire=capture(renderer,2,true);
        assertEquals(normal.points.size()*2,wire.points.size());assertTrue(wire.uvs.isEmpty());
        for(int i=0;i<normal.points.size();i++)assertArrayEquals(normal.points.get(i),wire.points.get(i*2),0);
    }
    @Test void flameBodyIsNotRespawnedAsParticleCards()throws Exception {
        var file=Path.of(System.getProperty("runrender.next.project")).resolve("runtime/src/main/resources/assets/vdfrunrender/vdf/audit/fire_plume.vdf.json");
        var e=new VdfInstance(VdfLoader.load(dev.vdfrunrender.TestScenes.read(file)),Vec3.ZERO,new Vec3(0,0,1),Map.of(),499);
        assertTrue(FlameBillboard.enabled(e.definition()));
        for(String id:List.of("flame_body","flame_side","hot_core"))assertNull(e.definition().components().get(id).emission().particleSimulation());
        for(int tick=0;tick<110;tick++) {
            e.tick(.1);
            for(String id:List.of("flame_body","flame_side","hot_core")) {
                int row=-1;for(int i=0;i<e.current.count;i++)if(id.equals(e.current.ids[i]))row=i;
                assertTrue(row>=0);assertEquals(1,e.current.emitted[row],"Flame sheet must stay alive: "+id);
                assertTrue(e.current.opacity[row]>0);
            }
            for(int i=0;i<e.currentParticles.count;i++)assertTrue(Set.of("embers","thin_smoke").contains(e.currentParticles.componentIds[i]));
        }
    }
    private static Recorded capture(FlameBillboard renderer,double time,boolean wire) {
        var out=new Recorded();renderer.submit(out,new double[]{1,0,0,0,1,0,0,0,1},1.2,2,1e9+3,82,-1e9+1,1,.8F,.2F,.5F,
            new Vec3(1e9,80,-1e9),new Matrix4f(),time,.7,wire);return out;
    }
    private static final class Recorded implements VertexConsumer {
        final List<float[]> points=new ArrayList<>(),uvs=new ArrayList<>();
        @Override public VertexConsumer addVertex(float x,float y,float z){points.add(new float[]{x,y,z});return this;}
        @Override public VertexConsumer setColor(float r,float g,float b,float a){return this;}
        @Override public VertexConsumer setColor(int r,int g,int b,int a){return this;}
        @Override public VertexConsumer setUv(float u,float v){uvs.add(new float[]{u,v});return this;}
        @Override public VertexConsumer setUv1(int u,int v){return this;}
        @Override public VertexConsumer setUv2(int u,int v){return this;}
        @Override public VertexConsumer setNormal(float x,float y,float z){return this;}
    }
}
