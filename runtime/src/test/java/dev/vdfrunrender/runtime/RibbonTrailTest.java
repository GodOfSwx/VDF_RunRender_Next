package dev.vdfrunrender.runtime;
import com.google.gson.*;
import dev.archetype.vfx.core.*;
import dev.vdfrunrender.api.ParticleAttachmentMode;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class RibbonTrailTest {
    private static final Vec3 ORIGIN=new Vec3(1e9,80,-1e9);
    private static final class Target implements AttachmentTarget {Vec3 point=ORIGIN;public Vec3 position(){return point;}}
    private static String text(String name)throws Exception{return Files.readString(Path.of(System.getProperty("runrender.next.project")).resolve("runtime/src/main/resources/assets/vdfrunrender/vdf/audit/"+name+".vdf.json"));}
    private static VdfInstance instance(Target t)throws Exception{return new VdfInstance(VdfLoader.load(text("trail_hand")),ORIGIN,new Vec3(0,0,1),Map.of(),499,t,ParticleAttachmentMode.FOLLOW_TARGET);}
    private static RibbonTrails.TrailFrame frame(VdfInstance e,float f){e.prepareRender(f);return e.ribbons.frame(e.ribbons.channels().getFirst(),e,f);}
    @Test void stationaryEmitterDoesNotAccumulateOrRenderStacksOfPoints()throws Exception {
        var e=instance(new Target());for(int i=0;i<100;i++)e.tick(.05);
        assertEquals(1,e.ribbons.channels().getFirst().storedPoints());assertTrue(frame(e,1).count<2);
    }
    @Test void fastMovementEmitsDistanceCrossingsAndPreservesSmallOffsetsAtLargeCoordinates()throws Exception {
        var t=new Target();var e=instance(t);t.point=ORIGIN.add(4,0,0);e.tick(.05);var f=frame(e,1);
        assertTrue(f.count>100);assertEquals(ORIGIN.x+4,f.x[f.count-1],1e-6);
        for(int i=1;i<f.count;i++){assertTrue(f.x[i]>=f.x[i-1]-1e-7);assertTrue(f.x[i]-f.x[i-1]<=.026,"gap "+(f.x[i]-f.x[i-1]));assertEquals(80,f.y[i],1e-7);}
    }
    @Test void renderFractionClipsFutureSamplesAndUsesALiveHeadWithoutMutatingHistory()throws Exception {
        var t=new Target();var e=instance(t);t.point=ORIGIN.add(.2,0,0);e.tick(.05);t.point=ORIGIN.add(.4,0,0);e.tick(.05);
        int count=e.ribbons.channels().getFirst().storedPoints();String checkpoint=e.core().exportCheckpointJson();
        for(int i=0;i<120;i++){float fraction=i/120F;var f=frame(e,fraction);assertTrue(f.count>=2);assertEquals(ORIGIN.x+.2+.2*fraction,f.x[f.count-1],1e-6);for(int j=0;j<f.count;j++)assertTrue(f.x[j]<=f.x[f.count-1]+1e-6);}
        assertEquals(count,e.ribbons.channels().getFirst().storedPoints());assertEquals(checkpoint,e.core().exportCheckpointJson());
    }
    @Test void teleportBreaksTheTrailAndHistoryStaysInWorldWhenOwnerMovesOn()throws Exception {
        var t=new Target();var e=instance(t);t.point=ORIGIN.add(.2,0,0);e.tick(.05);double old=frame(e,1).x[0];
        t.point=ORIGIN.add(.4,0,0);e.tick(.05);assertEquals(old,frame(e,1).x[0],1e-7);
        t.point=ORIGIN.add(100,0,0);e.tick(.05);assertTrue(frame(e,1).count<2);
        t.point=ORIGIN.add(100.2,0,0);e.tick(.05);var f=frame(e,1);for(int i=0;i<f.count;i++)assertTrue(f.x[i]>=ORIGIN.x+99.99);
    }
    @Test void widthAndAlphaFadeAndTailOutlivesCoreGraphThenCompletes()throws Exception {
        var doc=JsonParser.parseString(text("trail_hand")).getAsJsonObject();for(var c:doc.getAsJsonArray("components"))c.getAsJsonObject().getAsJsonObject("emission").addProperty("element_lifetime_seconds",.3);
        var t=new Target();var e=new VdfInstance(VdfLoader.load(doc.toString()),ORIGIN,new Vec3(0,0,1),Map.of(),1,t,ParticleAttachmentMode.FOLLOW_TARGET);
        for(int i=1;i<=5;i++){t.point=ORIGIN.add(i*.1,0,0);e.tick(.05);}var f=frame(e,1);assertTrue(f.width[0]<f.width[f.count-1]);assertTrue(f.a[0]<f.a[f.count-1]);
        e.tick(.05);assertEquals(Model.EffectStatus.COMPLETED,e.core().status());assertFalse(e.isFinished());e.tick(.5);assertTrue(e.isFinished());assertEquals(0,frame(e,1).count);
    }
    @Test void pauseFreezesHistoryAndRemovingOwnerOrStoppingClearsIt()throws Exception {
        var t=new Target();var e=instance(t);t.point=ORIGIN.add(.2,0,0);e.tick(.05);int count=e.ribbons.channels().getFirst().storedPoints();e.setPaused(true);t.point=ORIGIN.add(4,0,0);e.tick(1);
        assertEquals(count,e.ribbons.channels().getFirst().storedPoints());assertEquals(ORIGIN.x+.2,frame(e,1).x[frame(e,1).count-1],1e-6);
        t.point=null;e.tick(.05);assertTrue(e.isFinished());assertEquals(0,e.ribbons.channels().getFirst().storedPoints());
    }
    @Test void historiesStayBoundedAndCanRebaseWithoutLosingWorldPlacement()throws Exception {
        var t=new Target();var e=instance(t);
        for(int i=1;i<=300;i++){t.point=ORIGIN.add(i,0,0);e.tick(.01);assertTrue(e.ribbons.channels().getFirst().storedPoints()<=256);}
        var f=frame(e,1);assertTrue(f.count>10);assertEquals(ORIGIN.x+300,f.x[f.count-1],1e-5);for(int i=0;i<f.count;i++){assertTrue(Double.isFinite(f.x[i]));if(i>0)assertTrue(f.x[i]-f.x[i-1]<=.051,"rebase gap "+(f.x[i]-f.x[i-1]));}
    }
    @Test void collapseInterpolationAlignsTrailClockWithComponentClock()throws Exception {
        var e=new VdfInstance(VdfLoader.load(text("trail_orbit")),ORIGIN,new Vec3(0,0,1),Map.of(),1);e.tick(3);e.collapseInterpolation();
        var a=frame(e,0);assertTrue(a.count>2);double head=a.x[a.count-1];var b=frame(e,1);assertEquals(head,b.x[b.count-1],1e-7);
    }
    @Test void invisibleIntervalDoesNotReconnectAsABrightSegment()throws Exception {
        var doc=JsonParser.parseString(text("trail_hand")).getAsJsonObject();
        for(var c:doc.getAsJsonArray("components"))c.getAsJsonObject().getAsJsonArray("drivers").add(JsonParser.parseString("""
            {"property":"material.opacity","clock":"ELEMENT_AGE","interpolation":"CONSTANT","keys":[{"time":0,"value":1},{"time":0.1,"value":0},{"time":0.3,"value":1}]}
            """));
        var t=new Target();var e=new VdfInstance(VdfLoader.load(doc.toString()),ORIGIN,new Vec3(0,0,1),Map.of(),1,t,ParticleAttachmentMode.FOLLOW_TARGET);
        for(int i=1;i<=8;i++){t.point=ORIGIN.add(i*.1,0,0);e.tick(.05);}var f=frame(e,1);int hidden=0;
        for(int i=0;i<f.count;i++)if(f.x[i]>ORIGIN.x+.3&&f.x[i]<ORIGIN.x+.55){assertEquals(0,f.a[i],1e-8);hidden++;}
        assertTrue(hidden>3);
    }
    @Test void scenePointBudgetRejectsAnotherRibbonBeforeAllocation()throws Exception {
        var d=VdfLoader.load(text("trail_hand"));var manager=new VdfRuntimeManager(8,1024,512);
        var e=manager.playDefinition(d,Vec3.ZERO,new Vec3(0,0,1),Map.of(),1);assertThrows(IllegalStateException.class,()->manager.playDefinition(d,Vec3.ZERO,new Vec3(0,0,1),Map.of(),2));
        e.stop();assertDoesNotThrow(()->manager.playDefinition(d,Vec3.ZERO,new Vec3(0,0,1),Map.of(),3));manager.stopAll();
    }
    @Test void unsupportedFacingAndRodAndTooManyPointsDoNotSlipThroughCapabilities()throws Exception {
        for(String change:List.of("facing","max_points")){
            var doc=JsonParser.parseString(text("trail_hand")).getAsJsonObject();var g=doc.getAsJsonArray("geometries").get(0).getAsJsonObject();if(change.equals("facing"))g.addProperty(change,"FIXED_AXIS");else g.addProperty(change,2048);
            assertThrows(IllegalArgumentException.class,()->VdfDefinitionRegistry.validate(VdfLoader.load(doc.toString())));
        }
    }
}
