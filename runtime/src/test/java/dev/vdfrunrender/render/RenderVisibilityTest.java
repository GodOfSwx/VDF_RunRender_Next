package dev.vdfrunrender.render;

import dev.vdfrunrender.runtime.*;
import dev.vdfrunrender.api.ParticleAttachmentMode;
import dev.archetype.vfx.core.*;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class RenderVisibilityTest {
    private static final Path ROOT=Path.of(System.getProperty("runrender.next.project"));
    private static dev.archetype.vfx.core.Model.Definition definition(String name)throws Exception{return FlightDocuments.load(dev.vdfrunrender.TestScenes.read(ROOT.resolve("runtime/src/main/resources/assets/vdfrunrender/vdf/audit/"+name+".vdf.json")));}
    private static VdfInstance effect(String name,Vec3 at)throws Exception{var e=new VdfInstance(definition(name),at,new Vec3(0,0,1),Map.of(),499);for(int i=0;i<20;i++)e.tick(.05);return e;}
    private static Frustum frustum(Vec3 at,float degrees){var f=new Frustum(new Matrix4f(),new Matrix4f().setPerspective((float)Math.toRadians(degrees),1.5F,.05F,1024));f.prepare(at.x,at.y,at.z);return f;}
    private static void prepare(VdfInstance e,float alpha){e.prepareRender(alpha);if(e.pointBeam!=null)PointBeam.sample(e,e.renderFraction(alpha),e.pointBeam);}
    private static void contains(RenderBounds b,double x,double y,double z){assertFalse(b.empty);assertTrue(x>=b.minX-1e-5&&x<=b.maxX+1e-5&&y>=b.minY-1e-5&&y<=b.maxY+1e-5&&z>=b.minZ-1e-5&&z<=b.maxZ+1e-5,"point outside rendered bounds");}
    @Test void rangeUsesNearestGeometryAndSettingsAreLocalToObserver()throws Exception{
        var e=effect("beam_billboard",new Vec3(0,0,-132));var a=new RenderVisibility();var b=new RenderVisibility();prepare(e,1);
        assertEquals(1,a.select(List.of(e),Vec3.ZERO,1,null).size(),"beam endpoint reaches inside 128 blocks");
        b.setDistance(64);assertTrue(b.select(List.of(e),Vec3.ZERO,1,null).isEmpty());assertEquals(1,b.stats().distance());
        b.setEnabled(false);assertEquals(1,b.select(List.of(e),Vec3.ZERO,1,null).size());assertEquals(128,a.distance());assertTrue(a.enabled());
        assertThrows(IllegalArgumentException.class,()->a.setDistance(Double.NaN));assertThrows(IllegalArgumentException.class,()->a.setDistance(15));
    }
    @Test void actualProjectionAndCameraPositionControlVisibilityAtLargeCoordinates()throws Exception{
        var camera=new Vec3(1e9,80,-1e9);var e=effect("orb_core",camera.add(9,0,-10));prepare(e,1);var v=new RenderVisibility();
        assertTrue(v.select(List.of(e),camera,1,frustum(camera,25)).isEmpty());assertEquals(1,v.stats().frustum());
        assertEquals(1,v.select(List.of(e),camera,1,frustum(camera,100)).size());
        var other=camera.add(0,0,-30);assertTrue(v.select(List.of(e),other,1,frustum(other,100)).isEmpty());
        assertEquals(1,v.select(List.of(e),camera,1,frustum(camera,100)).size());
    }
    @Test void pointBeamCrossesViewEvenWhenBothEndpointsAreOutside()throws Exception{
        AttachmentTarget source=()->new Vec3(-30,0,-10),target=()->new Vec3(30,0,-10);
        var manager=new VdfRuntimeManager(4,1);var e=manager.playBetweenDefinition(definition("beam_points_fixed"),source,target,Map.of(),499);e.tick(.5);prepare(e,1);
        assertTrue(e.pointBeam.visible);assertEquals(1,new RenderVisibility().select(List.of(e),Vec3.ZERO,1,frustum(Vec3.ZERO,30)).size());
        var b=new RenderBounds();b.sample(e,1);contains(b,-30,0,-10);contains(b,30,0,-10);
    }
    @Test void cullingAndReentryNeverPauseOrRestartTheSimulation()throws Exception{
        var e=effect("orb_aura_moving",new Vec3(0,0,-8));var reference=effect("orb_aura_moving",new Vec3(0,0,-8));var v=new RenderVisibility();var far=new Vec3(0,0,1000);
        for(int i=0;i<35;i++){e.tick(.05);reference.tick(.05);prepare(e,.35F);String checkpoint=e.core().exportCheckpointJson();assertTrue(v.select(List.of(e),far,.35F,frustum(far,60)).isEmpty());assertEquals(checkpoint,e.core().exportCheckpointJson());}
        assertEquals(reference.core().exportCheckpointJson(),e.core().exportCheckpointJson());prepare(e,1);
        assertEquals(1,v.select(List.of(e),new Vec3(0,0,2),1,frustum(new Vec3(0,0,2),80)).size());
        assertEquals(reference.core().exportCheckpointJson(),e.core().exportCheckpointJson());
    }
    @Test void detachedParticlesAreBoundedAtTheirPresentedWorldPosition()throws Exception{
        class Target implements AttachmentTarget{Vec3 p=new Vec3(0,0,-4);public Vec3 position(){return p;}}
        var target=new Target();var e=new VdfInstance(definition("orb_aura"),target.p,new Vec3(0,0,1),Map.of(),499,target,ParticleAttachmentMode.STAY_IN_WORLD);
        for(int i=0;i<20;i++)e.tick(.05);target.p=new Vec3(200,0,-4);e.tick(.05);prepare(e,1);assertTrue(e.currentParticles.count>0);
        var b=new RenderBounds();b.sample(e,1);double[] position=new double[3];
        for(int row=0;row<e.currentParticles.count;row++){e.sampleParticlePosition(row,1,position);contains(b,position[0],position[1],position[2]);}
        assertTrue(b.minX<5);assertTrue(b.maxX>190);assertEquals(1,new RenderVisibility().select(List.of(e),Vec3.ZERO,1,frustum(Vec3.ZERO,60)).size());
    }
    @Test void completedEmitterKeepsItsVisibleRibbonTail()throws Exception{
        var json=com.google.gson.JsonParser.parseString(definition("trail_hand").toVdfJson()).getAsJsonObject();
        for(var c:json.getAsJsonArray("components"))c.getAsJsonObject().getAsJsonObject("emission").addProperty("element_lifetime_seconds",.3);
        class Target implements AttachmentTarget{Vec3 p=new Vec3(0,0,-4);public Vec3 position(){return p;}}
        var target=new Target();var e=new VdfInstance(VdfLoader.load(json.toString()),target.p,new Vec3(0,0,1),Map.of(),499,target,ParticleAttachmentMode.FOLLOW_TARGET);
        for(int i=1;i<=5;i++){target.p=target.p.add(.1,0,0);e.tick(.05);}e.tick(.05);prepare(e,1);
        assertEquals(dev.archetype.vfx.core.Model.EffectStatus.COMPLETED,e.core().status());assertFalse(e.isFinished());
        var v=new RenderVisibility();assertEquals(1,v.select(List.of(e),Vec3.ZERO,1,frustum(Vec3.ZERO,60)).size());
        e.tick(.5);prepare(e,1);assertTrue(v.select(List.of(e),Vec3.ZERO,1,frustum(Vec3.ZERO,60)).isEmpty());assertEquals(1,v.stats().empty());
    }
    @Test void smoothRibbonBoundsContainActualMeshIncludingCurveOvershoot(){
        var f=new RibbonTrails.TrailFrame(4);f.count=4;
        f.x[0]=0;f.y[0]=0;f.x[1]=1;f.y[1]=2;f.x[2]=2;f.y[2]=2;f.x[3]=3;f.y[3]=0;
        for(int i=0;i<4;i++){f.z[i]=-5;f.width[i]=.4;f.a[i]=1;}
        var b=new RenderBounds();b.ribbon(f,true);assertTrue(b.maxY>2.2);
        var out=new com.mojang.blaze3d.vertex.VertexConsumer(){
            public com.mojang.blaze3d.vertex.VertexConsumer addVertex(float x,float y,float z){contains(b,x,y,z);return this;}
            public com.mojang.blaze3d.vertex.VertexConsumer setColor(int r,int g,int bl,int a){return this;}
            public com.mojang.blaze3d.vertex.VertexConsumer setUv(float u,float v){return this;}
            public com.mojang.blaze3d.vertex.VertexConsumer setUv1(int u,int v){return this;}
            public com.mojang.blaze3d.vertex.VertexConsumer setUv2(int u,int v){return this;}
            public com.mojang.blaze3d.vertex.VertexConsumer setNormal(float x,float y,float z){return this;}
        };
        new RibbonMesh().submit(out,f,true,Vec3.ZERO,new Matrix4f(),false);
    }
    @Test void allCurrentPresetsSamplePurelyAcrossSubticksAndPause()throws Exception{
        try(var paths=Files.list(ROOT.resolve("runtime/src/main/resources/assets/vdfrunrender/vdf/audit"))){
            for(var path:paths.filter(p->p.toString().endsWith(".json")).toList()){
                var e=new VdfInstance(FlightDocuments.load(Files.readString(path)),new Vec3(1e9,80,-1e9),new Vec3(.4,.3,.8),Map.of(),499);
                for(int tick=0;tick<30;tick++)e.tick(.05);String checkpoint=e.core().exportCheckpointJson();
                for(float fraction:new float[]{0,.2F,.8F,1}){prepare(e,fraction);var b=new RenderBounds();b.sample(e,fraction);assertFalse(b.unknown,path.toString());assertEquals(checkpoint,e.core().exportCheckpointJson(),path.toString());}
                e.setPaused(true);prepare(e,.1F);var a=new RenderBounds();a.sample(e,e.renderFraction(.1F));prepare(e,.9F);var b=new RenderBounds();b.sample(e,e.renderFraction(.9F));assertEquals(a.minX,b.minX);assertEquals(a.maxY,b.maxY);
            }
        }
    }
    @Test void invalidBoundsFailOpenAndPendingNetworkScenesStayHidden()throws Exception{
        var b=new RenderBounds();b.include(Double.NaN,0,0,1,1,1);assertTrue(b.unknown);
        var invalid=effect("texture_smoke",Vec3.ZERO);assertTrue(invalid.currentParticles.count>0);invalid.currentParticles.x[0]=Double.NaN;prepare(invalid,1);
        assertEquals(1,new RenderVisibility().select(List.of(invalid),new Vec3(0,0,1000),1,null).size());
        var e=effect("orb_core",new Vec3(0,0,-4));e.setPresentationReady(false);var v=new RenderVisibility();v.setEnabled(false);
        assertTrue(v.select(List.of(e),Vec3.ZERO,1,null).isEmpty());assertEquals(1,v.stats().pending());
    }
    @Test void effectsFinishAndReleaseBudgetsWhileAlwaysOutsideRange()throws Exception{
        var manager=new VdfRuntimeManager(1,131072);var e=manager.playDefinition(definition("explosion_burst"),new Vec3(0,0,-500),new Vec3(0,0,1),Map.of(),499);var v=new RenderVisibility();
        int frames=0;while(manager.activeCount()>0&&frames++<300){manager.tick(.05);prepare(e,1);assertTrue(v.select(manager.active(),Vec3.ZERO,1,null).isEmpty());}
        assertEquals(0,manager.activeCount());assertEquals(0,manager.failureCount());assertTrue(e.isFinished());
        assertNotNull(manager.playDefinition(definition("explosion_burst"),Vec3.ZERO,new Vec3(0,0,1),Map.of(),500));
    }
}
