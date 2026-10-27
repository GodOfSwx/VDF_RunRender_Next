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

class ProjectileFlightTest {
    private static String text(String name)throws Exception{return FlightDocuments.resolve(Files.readString(Path.of(System.getProperty("runrender.next.project")).resolve("runtime/src/main/resources/assets/vdfrunrender/vdf/audit/"+name+".vdf.json")));}
    private static ProjectileRequest request(String name,Vec3 a,Vec3 b,double speed){return new ProjectileRequest(ResourceLocation.parse("vdfrunrender:audit/"+name),a,b,speed,499);}
    private static VdfInstance shot(String name,Vec3 a,Vec3 b,double speed)throws Exception{return new VdfRuntimeManager(4,4096).playProjectileDefinition(VdfLoader.load(text(name)),request(name,a,b,speed));}
    private static Vec3 sample(VdfInstance e,String id,float fraction){e.prepareRender(fraction);for(int i=0;i<e.current.count;i++)if(id.equals(e.current.ids[i])){e.sampleComponent(i,fraction);return new Vec3(e.sample.x,e.sample.y,e.sample.z);}throw new AssertionError(id);}
    private static void near(Vec3 expected,Vec3 actual){assertEquals(expected.x,actual.x,3e-7);assertEquals(expected.y,actual.y,3e-7);assertEquals(expected.z,actual.z,3e-7);}

    @Test void speedAndDirectionAreWorldSpaceAndSubtickSamplingIsPure()throws Exception {
        var origin=new Vec3(1e9,80,-1e9);
        for(Vec3 delta:List.of(new Vec3(8,0,0),new Vec3(0,8,0),new Vec3(0,-8,0),new Vec3(-4,3,-8)))for(double speed:new double[]{2,8,80}) {
            double duration=delta.length()/speed;var e=shot("projectile_sparks",origin,origin.add(delta),speed);
            e.tick(duration*.25);e.tick(duration*.25);
            near(origin.add(delta.scale(.375)),sample(e,"head",.5F));
            assertEquals(delta.length()*.5,sample(e,"head",1).distanceTo(origin),3e-7);
            String checkpoint=e.core().exportCheckpointJson();for(int i=0;i<=120;i++)sample(e,"head",i/120F);
            assertEquals(checkpoint,e.core().exportCheckpointJson());assertEquals("flight",e.current.phaseId);
        }
    }
    @Test void arrivalHandsOffExactlyAtTheTargetOnceIncludingTheRemainderOfATick()throws Exception {
        var source=new Vec3(10000,70,-12000);var target=source.add(-4,3,8);double duration=source.distanceTo(target)/8;
        var e=shot("projectile_sparks",source,target,8);e.tick(duration-.001);assertEquals("flight",e.current.phaseId);assertEquals(0,e.currentParticles.count);
        e.tick(.014);assertEquals("impact",e.current.phaseId);assertEquals(1,e.current.phaseVisit);
        var anchor=e.core().snapshot().phaseAnchor();near(target,new Vec3(anchor.x(),anchor.y(),anchor.z()));
        near(target,sample(e,"impact_flash",1));assertEquals(28,e.currentParticles.count);
        for(int i=0;i<e.currentParticles.count;i++)assertEquals(.013,e.currentParticles.age[i],1e-7);
        e.tick(.05);assertEquals(1,e.current.phaseVisit);assertEquals(28,e.currentParticles.count);
        for(var channel:e.ribbons.channels())assertEquals(0,channel.storedPoints(),"Flight trail must disappear on arrival");
    }
    @Test void coarseAndFineTickPartitionsGiveTheSameImpactParticles()throws Exception {
        var a=shot("projectile_sparks",Vec3.ZERO,new Vec3(0,0,8),8);var b=shot("projectile_sparks",Vec3.ZERO,new Vec3(0,0,8),8);
        a.tick(1.17);for(int i=0;i<23;i++)b.tick(.05);b.tick(.02);
        assertEquals("impact",a.current.phaseId);assertEquals(a.current.phaseVisit,b.current.phaseVisit);assertEquals(28,a.currentParticles.count);assertEquals(a.currentParticles.count,b.currentParticles.count);
        for(int i=0;i<a.currentParticles.count;i++) {
            assertEquals(a.currentParticles.spawnIndices[i],b.currentParticles.spawnIndices[i]);assertEquals(a.currentParticles.age[i],b.currentParticles.age[i],1e-7);
            assertEquals(a.currentParticles.x[i],b.currentParticles.x[i],1e-7);assertEquals(a.currentParticles.y[i],b.currentParticles.y[i],1e-7);assertEquals(a.currentParticles.z[i],b.currentParticles.z[i],1e-7);
        }
    }
    @Test void shortRibbonEndsAtTheHeadAndRenderingDoesNotAppendHistory()throws Exception {
        var e=shot("projectile_sparks",Vec3.ZERO,new Vec3(0,0,8),8);for(int i=0;i<8;i++)e.tick(.05);
        var channel=e.ribbons.channels().get(0);int stored=channel.storedPoints();assertTrue(stored>2);String state=e.core().exportCheckpointJson();
        for(float fraction:new float[]{0,.25F,.5F,.75F,1}) {
            var head=sample(e,"head",fraction);var frame=e.ribbons.frame(channel,e,fraction);assertTrue(frame.count>2);int last=frame.count-1;
            near(head,new Vec3(frame.x[last],frame.y[last],frame.z[last]));assertTrue(head.distanceTo(new Vec3(frame.x[0],frame.y[0],frame.z[0]))<=8*.12+.001);
        }
        assertEquals(stored,channel.storedPoints());assertEquals(state,e.core().exportCheckpointJson());
    }
    @Test void pauseFreezesFlightArrivalAndParticleTailAndStopCancelsTheWholeChain()throws Exception {
        var manager=new VdfRuntimeManager(1,64);var d=VdfLoader.load(text("projectile_sparks"));var r=request("projectile_sparks",Vec3.ZERO,new Vec3(0,0,8),8);
        var e=manager.playProjectileDefinition(d,r);manager.tick(.9);e.setPaused(true);manager.tick(5);
        assertEquals("flight",e.current.phaseId);assertEquals(.9,e.core().effectTimeSeconds(),1e-10);near(sample(e,"head",0),sample(e,"head",1));
        e.setPaused(false);manager.tick(.15);assertEquals("impact",e.current.phaseId);e.setPaused(true);double age=e.currentParticles.age[0];manager.tick(2);assertEquals(age,e.currentParticles.age[0]);
        e.setPaused(false);manager.tick(.2);assertEquals(Model.EffectStatus.COMPLETED,e.core().status());assertTrue(e.currentParticles.count>0);e.setPaused(true);age=e.currentParticles.age[0];manager.tick(2);assertEquals(age,e.currentParticles.age[0]);
        e.stop();assertTrue(e.isFinished());manager.tick(.05);assertEquals(0,manager.activeCount());
        e=manager.playProjectileDefinition(d,r);manager.tick(.3);manager.stopAll();manager.tick(5);assertTrue(e.isFinished());assertEquals(0,manager.activeCount());
    }
    @Test void zeroDistanceGoesStraightToImpactWithoutNaNsOrAnExtraTickOfFlight()throws Exception {
        var p=new Vec3(3,70,4);var e=shot("projectile_sparks",p,p,8);e.tick(.001);
        assertEquals("impact",e.current.phaseId);near(p,sample(e,"impact_flash",1));assertEquals(28,e.currentParticles.count);assertEquals(1,e.current.phaseVisit);
    }
    @Test void explosionSmokeAndGravityKeepWorldAxesForVerticalAndReversedShots()throws Exception {
        VdfInstance reference=null;Vec3 referenceTarget=new Vec3(0,0,8);
        for(Vec3 target:List.of(referenceTarget,new Vec3(0,8,0),new Vec3(-8,0,0))) {
            var e=shot("projectile_explosion",Vec3.ZERO,target,8);for(int i=0;i<27;i++)e.tick(.05);
            assertEquals("impact",e.current.phaseId);assertTrue(e.currentParticles.count>20);
            if(reference==null){reference=e;continue;}
            assertEquals(reference.currentParticles.count,e.currentParticles.count);
            for(int i=0;i<e.currentParticles.count;i++) {
                assertEquals(reference.currentParticles.componentIds[i],e.currentParticles.componentIds[i]);
                near(new Vec3(reference.currentParticles.x[i]-referenceTarget.x,reference.currentParticles.y[i]-referenceTarget.y,reference.currentParticles.z[i]-referenceTarget.z),
                    new Vec3(e.currentParticles.x[i]-target.x,e.currentParticles.y[i]-target.y,e.currentParticles.z[i]-target.z));
                assertEquals(reference.currentParticles.velocityY[i],e.currentParticles.velocityY[i],1e-8);
            }
        }
    }
    @Test void futureImpactCapacityIsReservedAndBothChainsEventuallyReleaseTheirSlot()throws Exception {
        var request=request("projectile_sparks",Vec3.ZERO,new Vec3(0,0,8),8);var d=VdfLoader.load(text("projectile_sparks"));
        assertThrows(IllegalStateException.class,()->new VdfRuntimeManager(1,31).playProjectileDefinition(d,request));
        assertThrows(IllegalStateException.class,()->new VdfRuntimeManager(1,32,255).playProjectileDefinition(d,request));
        for(String name:List.of("projectile_sparks","projectile_explosion")) {
            var manager=new VdfRuntimeManager(1,256);var e=manager.playProjectileDefinition(VdfLoader.load(text(name)),request(name,Vec3.ZERO,new Vec3(0,0,8),8));
            for(int i=0;i<100;i++)manager.tick(.05);assertTrue(e.isFinished());assertEquals(0,manager.activeCount());assertEquals(0,manager.failureCount());
        }
    }
    @Test void invalidInputsAndTemplatesFailBeforeAllocationAndLaunchParametersCannotChange()throws Exception {
        var id=ResourceLocation.parse("vdfrunrender:audit/projectile_sparks");
        for(double speed:new double[]{0,-1,.09,257,Double.NaN,Double.POSITIVE_INFINITY})assertThrows(IllegalArgumentException.class,()->new ProjectileRequest(id,Vec3.ZERO,new Vec3(0,0,8),speed));
        assertThrows(IllegalArgumentException.class,()->new ProjectileRequest(id,Vec3.ZERO,new Vec3(Double.NaN,0,0),8));
        assertThrows(IllegalArgumentException.class,()->new ProjectileRequest(id,Vec3.ZERO,new Vec3(4097,0,0),8));
        var manager=new VdfRuntimeManager(1,64);var r=new ProjectileRequest(id,Vec3.ZERO,new Vec3(0,0,8),8);
        assertThrows(IllegalArgumentException.class,()->manager.playProjectileDefinition(VdfLoader.load(text("beam_points_fixed")),r));assertEquals(0,manager.activeCount());
        var doc=JsonParser.parseString(text("projectile_sparks")).getAsJsonObject();doc.getAsJsonObject("parameters").getAsJsonObject("range").addProperty("max",4);
        assertThrows(IllegalArgumentException.class,()->manager.playProjectileDefinition(VdfLoader.load(doc.toString()),r));assertEquals(0,manager.activeCount());
        var e=manager.playProjectileDefinition(VdfLoader.load(text("projectile_sparks")),r);e.tick(.3);
        assertThrows(CoreException.class,()->e.updateParameters(Map.of("range",4D)));assertThrows(CoreException.class,()->e.updateParameters(Map.of("speed",16D)));
        e.tick(.7);assertEquals("impact",e.current.phaseId);near(r.target(),sample(e,"impact_flash",1));
    }
}
