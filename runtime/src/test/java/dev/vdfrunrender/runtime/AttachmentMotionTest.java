package dev.vdfrunrender.runtime;

import com.google.gson.*;
import dev.archetype.vfx.core.*;
import dev.vdfrunrender.api.ParticleAttachmentMode;
import dev.vdfrunrender.client.*;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class AttachmentMotionTest {
    private static final Vec3 ORIGIN=new Vec3(1e9,80,-1e9),FORWARD=new Vec3(0,0,1);
    private static final class Target implements AttachmentTarget {Vec3 point=ORIGIN;public Vec3 position(){return point;}}
    private static Model.Definition fixture()throws Exception {
        var path=Path.of(System.getProperty("runrender.next.project")).resolve("runtime/src/main/resources/assets/vdfrunrender/vdf/audit/endpoint_velocity.vdf.json");
        var doc=JsonParser.parseString(dev.vdfrunrender.TestScenes.read(path)).getAsJsonObject();
        doc.getAsJsonArray("paths").get(0).getAsJsonObject().add("end",JsonParser.parseString("[0,0,0]"));
        var components=doc.getAsJsonArray("components");
        for(var item:components){var emission=item.getAsJsonObject().getAsJsonObject("emission");emission.addProperty("element_lifetime_seconds",4);}
        var emission=components.get(1).getAsJsonObject().getAsJsonObject("emission");
        emission.addProperty("rate_per_second",20);var sim=emission.getAsJsonObject("particle_simulation");
        sim.addProperty("particle_lifetime_seconds",.55);sim.addProperty("capacity",16);sim.addProperty("inherit_emitter_velocity",false);
        return VdfLoader.load(doc.toString());
    }
    private static VdfInstance make(Model.Definition definition,Target target,ParticleAttachmentMode mode){return new VdfInstance(definition,ORIGIN,FORWARD,Map.of(),499,target,mode);}
    private static Vec3 particle(VdfInstance e,int row,float fraction){var out=new double[3];e.sampleParticlePosition(row,fraction,out);return new Vec3(out[0],out[1],out[2]);}
    private static int row(VdfInstance e,long spawn){for(int i=0;i<e.currentParticles.count;i++)if(e.currentParticles.spawnIndices[i]==spawn)return i;throw new AssertionError("Missing spawn "+spawn);}
    @Test void componentsMarkerAndFollowingParticlesShareSmoothTranslationWithoutChangingCore()throws Exception {
        var d=fixture();var target=new Target();var moving=make(d,target,ParticleAttachmentMode.FOLLOW_TARGET);var fixed=make(d,null,ParticleAttachmentMode.FOLLOW_TARGET);
        moving.tick(.1);fixed.tick(.1);target.point=ORIGIN.add(4,2,-3);moving.tick(.1);fixed.tick(.1);
        for(float t:new float[]{0,.25F,.5F,.75F,1}) {
            var delta=new Vec3(4*t,2*t,-3*t);
            assertEquals(ORIGIN.add(delta),VdfPlaybackMarkerOverlay.samplePosition(moving,t));
            moving.sampleComponent(0,t);fixed.sampleComponent(0,t);
            assertEquals(delta.x,moving.sample.x-fixed.sample.x,1e-7);assertEquals(delta.y,moving.sample.y-fixed.sample.y,1e-7);assertEquals(delta.z,moving.sample.z-fixed.sample.z,1e-7);
            assertTrue(particle(moving,0,t).distanceTo(particle(fixed,0,t).add(delta))<1e-6);
        }
        assertEquals(JsonParser.parseString(fixed.core().exportCheckpointJson()),JsonParser.parseString(moving.core().exportCheckpointJson()));
        String checkpoint=moving.core().exportCheckpointJson();for(int i=0;i<120;i++){moving.interpolatedComponents(i/120F);particle(moving,0,i/120F);}
        assertEquals(checkpoint,moving.core().exportCheckpointJson());
    }
    @Test void detachedParticlesKeepTheirBirthFrameAndNewBirthsUseWithinTickPositions()throws Exception {
        var target=new Target();var e=make(fixture(),target,ParticleAttachmentMode.STAY_IN_WORLD);e.tick(.1);
        var old=particle(e,row(e,0),1);target.point=ORIGIN.add(10,2,0);e.tick(.1);
        assertEquals(old,particle(e,row(e,0),1));
        for(int i=0;i<e.currentParticles.count;i++) {
            double birth=e.currentParticles.effectTime-e.currentParticles.age[i];
            double f=Math.clamp((birth-.1)/.1,0,1);
            var expected=ORIGIN.add(10*f,2*f,0);
            assertTrue(particle(e,i,1).distanceTo(expected)<1e-6,"birth "+birth+" at "+particle(e,i,1));
        }
        target.point=ORIGIN.add(12,3,1);e.tick(.1);
        assertEquals(old,particle(e,row(e,0),1));
    }
    @Test void birthOffsetsSurvivePoolRowReuseAndParameterUpdates()throws Exception {
        var target=new Target();var e=make(fixture(),target,ParticleAttachmentMode.STAY_IN_WORLD);
        for(int tick=1;tick<=50;tick++) {
            target.point=ORIGIN.add(tick*.1,0,0);e.tick(.05);
            if(tick%7==0)e.updateParameters(Map.of());
            for(int row=0;row<e.currentParticles.count;row++) {
                double birth=e.currentParticles.effectTime-e.currentParticles.age[row];
                assertEquals(ORIGIN.x+birth*2,particle(e,row,1).x,1e-6,"spawn "+e.currentParticles.spawnIndices[row]);
            }
        }
        assertTrue(e.currentParticles.spawnIndices[e.currentParticles.count-1]>16);
    }
    @Test void teleportSnapsFollowingParticlesAndDoesNotDrawAParticleBridge()throws Exception {
        for(var mode:ParticleAttachmentMode.values()) {
            var target=new Target();var e=make(fixture(),target,mode);e.tick(.1);
            target.point=ORIGIN.add(100,0,0);e.tick(.1);
            assertEquals(target.point,e.placementPosition(0));assertEquals(target.point,e.placementPosition(.5F));assertEquals(target.point,e.placementPosition(1));
            if(mode==ParticleAttachmentMode.FOLLOW_TARGET)assertEquals(ORIGIN.x+100,particle(e,0,0).x,0);
            else {
                assertEquals(ORIGIN.x,particle(e,row(e,0),1).x,0);
                for(int i=0;i<e.currentParticles.count;i++){double birth=e.currentParticles.effectTime-e.currentParticles.age[i];if(birth>.1+1e-9)assertEquals(ORIGIN.x+100,particle(e,i,1).x,0);}
            }
        }
    }
    @Test void pauseFreezesAttachmentAndLostTargetStopsEvenWhilePaused()throws Exception {
        var target=new Target();var e=make(fixture(),target,ParticleAttachmentMode.FOLLOW_TARGET);
        e.tick(.1);target.point=ORIGIN.add(2,0,0);e.tick(.1);e.setPaused(true);
        target.point=ORIGIN.add(5,0,0);e.tick(.5);assertEquals(ORIGIN.add(2,0,0),e.placementPosition(0));assertEquals(.2,e.core().effectTimeSeconds(),1e-9);
        e.setPaused(false);e.tick(.1);assertEquals(target.point,e.placementPosition(1));
        e.setPaused(true);target.point=null;e.tick(.05);assertTrue(e.isFinished());
    }
    @Test void managerRemovesLostOwnersAndStopAllInvalidatesHandles()throws Exception {
        var manager=new VdfRuntimeManager(4,1024);var a=new Target();var b=new Target();var d=fixture();
        var first=manager.playDefinition(d,ORIGIN,FORWARD,Map.of(),1,a,ParticleAttachmentMode.FOLLOW_TARGET);
        var second=manager.playDefinition(d,ORIGIN,FORWARD,Map.of(),2,b,ParticleAttachmentMode.STAY_IN_WORLD);
        a.point=null;manager.tick(.05);assertTrue(first.isFinished());assertEquals(1,manager.activeCount());assertFalse(second.isFinished());
        manager.stopAll();assertTrue(second.isFinished());assertEquals(0,manager.activeCount());
    }
    @Test void attachmentDoesNotDoubleApplyToHierarchyOrPhaseHandoff()throws Exception {
        for(String name:List.of("hierarchy","phase_handoff","lightning_strike","fire_plume")) {
            var path=Path.of(System.getProperty("runrender.next.project")).resolve("runtime/src/main/resources/assets/vdfrunrender/vdf/audit/"+name+".vdf.json");
            var d=VdfLoader.load(dev.vdfrunrender.TestScenes.read(path));var t=new Target();var moving=make(d,t,ParticleAttachmentMode.FOLLOW_TARGET);var fixed=make(d,null,ParticleAttachmentMode.FOLLOW_TARGET);
            for(int tick=0;tick<70;tick++){t.point=ORIGIN.add(tick*.04,tick*.01,0);moving.tick(.05);fixed.tick(.05);}
            for(int row=0;row<moving.current.count;row++) {
                moving.sampleComponent(row,.5F);fixed.sampleComponent(row,.5F);
                assertEquals(moving.placementPosition(.5F).x-ORIGIN.x,moving.sample.x-fixed.sample.x,1e-6,name);
            }
        }
    }
    @Test void detachedIdentityUsesPhaseVisitAsWellAsSpawnIndex() {
        var target=new Target();var motion=new AttachmentMotion(target,ParticleAttachmentMode.STAY_IN_WORLD,ORIGIN,2);
        var before=new ParticleRenderBuffer(2);var after=new ParticleRenderBuffer(2);var index=new ParticleFrameIndex(2);
        after.count=1;after.componentIds[0]="a";after.spawnIndices[0]=0;after.phaseVisits[0]=1;after.effectTime=1;after.age[0]=0;
        target.point=ORIGIN.add(2,0,0);motion.beginTick();motion.capture(before,after,index);
        before=after;after=new ParticleRenderBuffer(2);after.count=1;after.componentIds[0]="a";after.spawnIndices[0]=0;after.phaseVisits[0]=2;after.effectTime=2;
        index.rebuildRenderFrame(before);target.point=ORIGIN.add(4,0,0);motion.beginTick();motion.capture(before,after,index);
        assertEquals(4,motion.particleOffset(0,0,1),0);
    }
    @Test void panelAddsOneCompactRowAndKeepsPlacementConventionsSeparate() {
        for(int h:new int[]{260,480,900}) {
            var p=VdfPlaybackPanelLayout.fit(1000,h);assertEquals(20,p.attachmentY()-p.secondActionsY());assertTrue(p.listTop()>p.attachmentY()+16);
        }
        var offset=VdfPlaybackPlacement.modelOffset(1,2,3);var eye=new Vec3(100,70,200);
        assertEquals(new Vec3(97,72,201),VdfPlaybackPlacement.offsetFromPlayerAxes(eye,90,offset));
        assertEquals(new Vec3(95,72,201),VdfPlaybackPlacement.playerModelPoint(eye,90,offset));
    }
}
