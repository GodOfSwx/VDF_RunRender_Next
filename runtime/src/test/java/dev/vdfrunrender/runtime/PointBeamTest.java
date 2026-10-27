package dev.vdfrunrender.runtime;

import com.google.gson.*;
import dev.archetype.vfx.core.*;
import dev.vdfrunrender.api.*;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class PointBeamTest {
    private static String text(String name)throws Exception{return dev.vdfrunrender.TestScenes.read(Path.of(System.getProperty("runrender.next.project")).resolve("runtime/src/main/resources/assets/vdfrunrender/vdf/audit/"+name+".vdf.json"));}
    private static VdfInstance authored(String name,Vec3 at,Vec3 direction)throws Exception{return new VdfInstance(VdfLoader.load(text(name)),at,direction,Map.of(),499);}
    private static PointBeam.Frame sample(VdfInstance e,float f){e.prepareRender(f);PointBeam.sample(e,f,e.pointBeam);return e.pointBeam;}
    private static VdfInstance bound(Node a,Node b)throws Exception{return new VdfRuntimeManager(4,1).playBetweenDefinition(VdfLoader.load(text("beam_points_fixed")),a,b,Map.of(),499);}
    @Test void authoredPortsRespectPlacementAndFullDirectionAtLargeCoordinates()throws Exception {
        var e=authored("beam_points_fixed",new Vec3(1e9,80,-1e9),new Vec3(1,0,0));e.tick(.5);var p=sample(e,.5F);
        assertTrue(p.visible);assertEquals(1e9+1,p.sx,1e-7);assertEquals(80,p.sy,1e-7);assertEquals(-1e9+2,p.sz,1e-7);
        assertEquals(1e9+3,p.tx,1e-7);assertEquals(80.8,p.ty,1e-7);assertEquals(-1e9-2,p.tz,1e-7);
        assertEquals(Math.sqrt(20.64),p.length,1e-7);
    }
    @Test void authoredMovingPortsChangeIndependentlyWithoutAdvancingCoreDuringSampling()throws Exception {
        var e=authored("beam_points_moving",Vec3.ZERO,new Vec3(0,0,1));e.tick(2);e.tick(.05);String checkpoint=e.core().exportCheckpointJson();
        var a=sample(e,0);double sx=a.sx,tx=a.tx,length=a.length;var b=sample(e,1);
        assertNotEquals(sx,b.sx);assertNotEquals(tx,b.tx);assertNotEquals(length,b.length);
        for(int i=0;i<100;i++)assertTrue(sample(e,i/100F).visible);
        assertEquals(checkpoint,e.core().exportCheckpointJson());
    }
    @Test void providerEndpointsInterpolateIndependentlyAndLeaveCoreIdenticalToTheAuthoredSimulation()throws Exception {
        var a=new Node(new Vec3(1e9,80,-1e9));var b=new Node(new Vec3(1e9+4,81,-1e9+2));
        var e=bound(a,b);var reference=authored("beam_points_fixed",a.p,b.p.subtract(a.p));
        a.p=a.p.add(2,1,0);b.p=b.p.add(-1,0,3);e.tick(.05);reference.tick(.05);var p=sample(e,.25F);
        assertEquals(1e9+.5,p.sx,1e-7);assertEquals(80.25,p.sy,1e-7);assertEquals(1e9+3.75,p.tx,1e-7);assertEquals(-1e9+2.75,p.tz,1e-7);
        assertEquals(reference.core().exportCheckpointJson(),e.core().exportCheckpointJson());
        assertEquals(p.sx,e.placementPosition(.25F).x,1e-7);
    }
    @Test void exactSubtickProvidersAreUsedAndPauseFreezesBothEndpoints()throws Exception {
        var a=new Node(Vec3.ZERO){public boolean hasRenderPose(){return true;}public Vec3 position(float f){return new Vec3(f*f,0,0);}};
        var b=new Node(new Vec3(4,0,0)){public boolean hasRenderPose(){return true;}public Vec3 position(float f){return new Vec3(4,f*f*2,0);}};
        var e=bound(a,b);a.p=new Vec3(1,0,0);b.p=new Vec3(4,2,0);e.tick(.05);var p=sample(e,.25F);
        assertEquals(.0625,p.sx,0);assertEquals(.125,p.ty,0);
        e.updateParameters(Map.of());assertEquals(1,sample(e,0).sx,0);
        e.tick(.05);assertEquals(.0625,sample(e,.25F).sx,0);
        e.setPaused(true);a.p=new Vec3(9,9,9);b.p=new Vec3(10,10,10);e.tick(.5);
        p=sample(e,.1F);double sx=p.sx,ty=p.ty;p=sample(e,.9F);assertEquals(sx,p.sx,0);assertEquals(ty,p.ty,0);assertEquals(1,p.sx,0);assertEquals(2,p.ty,0);
        b.p=null;e.tick(.05);assertTrue(e.isFinished());
    }
    @Test void coincidenceHidesTheStripAndReversalVerticalAndTeleportRemainValid()throws Exception {
        var a=new Node(Vec3.ZERO);var b=new Node(Vec3.ZERO);var e=bound(a,b);assertFalse(sample(e,1).visible);
        b.p=new Vec3(0,3,0);e.tick(.05);assertTrue(sample(e,1).visible);assertEquals(3,e.pointBeam.length,0);
        b.p=new Vec3(0,-3,0);e.tick(.05);assertFalse(sample(e,.5F).visible);assertTrue(sample(e,1).visible);
        a.p=new Vec3(100,0,0);b.p=new Vec3(0,-2,0);e.tick(.05);var p=sample(e,.25F);assertEquals(100,p.sx,0);assertEquals(-2.75,p.ty,0);
    }
    @Test void collapseDoesNotReviveOldEndpointsAndLossReleasesSceneBudget()throws Exception {
        var a=new Node(Vec3.ZERO);var b=new Node(new Vec3(4,0,0));var d=VdfLoader.load(text("beam_points_fixed"));var manager=new VdfRuntimeManager(1,1);
        var e=manager.playBetweenDefinition(d,a,b,Map.of(),1);assertThrows(IllegalStateException.class,()->manager.playBetweenDefinition(d,a,b,Map.of(),2));
        a.p=new Vec3(1,0,0);e.tick(.05);e.updateParameters(Map.of());assertEquals(1,sample(e,0).sx,0);
        b.p=null;manager.tick(.05);assertTrue(e.isFinished());assertEquals(0,manager.activeCount());b.p=new Vec3(4,0,0);
        var next=manager.playBetweenDefinition(d,a,b,Map.of(),3);manager.stopAll();assertTrue(next.isFinished());assertEquals(0,manager.activeCount());
    }
    @Test void wrongProfilesMissingPortsAndInvalidEndpointsAreRejected()throws Exception {
        var manager=new VdfRuntimeManager(1,1);var a=new Node(Vec3.ZERO);var b=new Node(new Vec3(1,0,0));
        assertThrows(IllegalArgumentException.class,()->manager.playBetweenDefinition(VdfLoader.load(text("beam_hand")),a,b,Map.of(),1));
        assertThrows(IllegalArgumentException.class,()->new BeamBinding(()->null,b));
        assertThrows(IllegalArgumentException.class,()->new BeamBinding(()->new Vec3(Double.NaN,0,0),b));
        var doc=JsonParser.parseString(text("beam_points_fixed")).getAsJsonObject();var list=doc.getAsJsonArray("components");
        list.remove(1);doc.getAsJsonObject("composition").getAsJsonArray("phases").get(0).getAsJsonObject().getAsJsonArray("components").remove(1);
        var errors=VdfDefinitionRegistry.parse(Map.of(ResourceLocation.parse(doc.get("id").getAsString()),doc.toString()),1).errors();assertEquals(1,errors.size());
        assertTrue(errors.values().iterator().next().contains("beam_source / beam_target"));
    }
    private static class Node implements AttachmentTarget {Vec3 p;Node(Vec3 p){this.p=p;}public Vec3 position(){return p;}}
}
