package dev.archetype.vfx.core;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.lang.reflect.Field;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CoreAuditCompletionTest {
    private static JsonObject document(int rate,int burst,int capacity,double lifetime) {
        return JsonParser.parseString("""
                {"vdf_version":1,"id":"audit_completion","paths":[],
                 "geometries":[{"id":"g","kind":"BILLBOARD","width":1,"height":1}],
                 "materials":[{"id":"m","color":[1,1,1,1],"blend":"ADDITIVE","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"c","role":"CORE","geometry":"g","material":"m","drivers":[],
                   "emission":{"burst_count":%d,"rate_per_second":%d,"element_lifetime_seconds":10,
                     "motion":{"spawn_shape":"POINT","dimensions":[0,0,0],"velocity":[1,0,0],"velocity_variation":[0,0,0],"acceleration":[0,0,0],"drag":0},
                     "particle_simulation":{"capacity":%d,"particle_lifetime_seconds":%s,
                       "force_fields":[{"type":"ATTRACT","position":[10,0,0],"radius":20,"strength":0}]}}}],
                 "composition":{"initial_phase":"main","phases":[{"id":"main","components":["c"],"completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """.formatted(burst,rate,capacity,lifetime)).getAsJsonObject();
    }
    private static JsonObject component(JsonObject d) {return d.getAsJsonArray("components").get(0).getAsJsonObject();}
    private static JsonObject simulation(JsonObject d) {return component(d).getAsJsonObject("emission").getAsJsonObject("particle_simulation");}
    private static CoreEffectInstance start(JsonObject d) {return CoreEffectInstance.start(VdfLoader.load(d.toString()));}
    private static Object field(Object o,String name) throws Exception {Field f=o.getClass().getDeclaredField(name);f.setAccessible(true);return f.get(o);}
    private static List<?> saved(CorePlaybackTimeline t) throws Exception {return (List<?>)field(t,"checkpoints");}
    private static double checkpointTime(Object saved) throws Exception {var m=saved.getClass().getDeclaredMethod("timelineSeconds");m.setAccessible(true);return (double)m.invoke(saved);}
    private static CheckpointArchive.Packet packet(Object saved) throws Exception {var m=saved.getClass().getDeclaredMethod("packed");m.setAccessible(true);return (CheckpointArchive.Packet)m.invoke(saved);}
    private static CoreEffectInstance.ParticleEventBuffer events(CoreEffectInstance e) {var out=e.newParticleEventBuffer();e.drainParticleEventsInto(out);return out;}
    private static void triggers(JsonObject d) {simulation(d).add("sub_emitters",JsonParser.parseString("{\"on_birth\":\"begin\",\"on_death\":\"end\",\"on_distance_step\":{\"id\":\"distance\",\"distance\":0.0005},\"on_speed_below\":{\"id\":\"slow\",\"threshold\":2}}"));}

    @Test void inheritedEmitterPoseKeepsParentRotationScaleAndLaunchVelocity() {
        var d=document(0,1,4,2);var child=component(d);var parent=child.deepCopy();parent.addProperty("id","parent");
        parent.getAsJsonObject("emission").remove("particle_simulation");parent.getAsJsonObject("emission").remove("motion");parent.getAsJsonObject("emission").addProperty("burst_count",0);
        parent.add("offset",JsonParser.parseString("[3,0,0]"));parent.add("scale",JsonParser.parseString("[2,2,2]"));parent.add("rotation",JsonParser.parseString("[0,1.5707963267948966,0]"));
        child.addProperty("parent","parent");child.addProperty("offset_space","PARENT");child.add("offset",JsonParser.parseString("[1,0,0]"));child.add("scale",JsonParser.parseString("[0.5,0.5,0.5]"));
        child.add("inherit",JsonParser.parseString("[\"POSITION\",\"ROTATION\",\"SCALE\"]"));simulation(d).addProperty("inherit_emitter_velocity",true);
        d.getAsJsonArray("components").add(parent);d.getAsJsonObject("composition").getAsJsonArray("phases").get(0).getAsJsonObject().add("components",JsonParser.parseString("[\"parent\",\"c\"]"));
        var e=start(d);var frame=e.newParticleFrameBuffer();e.snapshotParticlesInto(frame);
        assertEquals(1,frame.count);assertEquals(3,frame.x[0],1e-12);assertEquals(-2,frame.z[0],1e-12);
        assertEquals(0,frame.velocityX[0],1e-12);assertEquals(-1,frame.velocityZ[0],1e-12);
    }

    @Test void deepHierarchyEvaluationIsLinearAndInvalidatesForParameterChanges() {
        int depth=16;var d=document(0,0,4,2);d.add("parameters",JsonParser.parseString("{\"scale\":{\"default\":1,\"min\":0,\"max\":2,\"mutability\":\"RUNTIME\"}}"));
        var template=component(d).deepCopy();d.getAsJsonArray("components").asList().clear();var ids=new com.google.gson.JsonArray();
        for(int i=0;i<depth;i++) {
            var c=template.deepCopy();c.addProperty("id","c"+i);c.add("offset",JsonParser.parseString("[1,0,0]"));c.add("scale",JsonParser.parseString("[{\"parameter\":\"scale\"},1,1]"));
            c.add("orientation_frame",JsonParser.parseString("{\"space\":\""+(i%2==0?"LOCAL":"WORLD")+"\"}"));
            if(i>0){c.addProperty("parent","c"+(i-1));c.addProperty("offset_space","PARENT");c.add("inherit",JsonParser.parseString("[\"POSITION\",\"ROTATION\",\"SCALE\"]"));}
            d.getAsJsonArray("components").add(c);ids.add("c"+i);
        }
        d.getAsJsonObject("composition").getAsJsonArray("phases").get(0).getAsJsonObject().add("components",ids);
        int[] calls={0};CoreEffectInstance.BufferedSpaceResolver resolver=(space,p,x,y,z,time)->{calls[0]++;p[0]+=x;p[1]+=y;p[2]+=z;};
        var e=CoreEffectInstance.start(VdfLoader.load(d.toString()),Model.Vec3.ZERO,resolver);var frame=e.newFrameBuffer();
        e.advance(.5);calls[0]=0;e.snapshotInto(frame);assertTrue(calls[0]<40*depth,"Resolver calls="+calls[0]);
        for(int i=0;i<depth;i++)assertEquals(i+1,frame.x[i],1e-10);
        e.updateParameters(Map.of("scale",2.0));calls[0]=0;e.snapshotInto(frame);assertTrue(calls[0]<40*depth);
        for(int i=0;i<depth;i++)assertEquals(Math.scalb(1.0,i+1)-1,frame.x[i],1e-8);
    }





    @Test void overwrittenSlotsCaptureEveryOldIntervalBeforeTheNextBirth() {
        var d=document(1000,0,1,.01);triggers(d);var e=start(d);e.newParticleEventBuffer();e.advance(.004);var out=events(e);
        int distances=0,speeds=0;Set<Long> speedSpawns=new HashSet<>();Map<Long,Integer> bySpawn=new HashMap<>();
        for(int i=0;i<out.count;i++){
            if(out.types[i]==CoreEffectInstance.ParticleEventType.DISTANCE_STEP){distances++;bySpawn.merge(out.spawnIndices[i],1,Integer::sum);}
            if(out.types[i]==CoreEffectInstance.ParticleEventType.SPEED_BELOW){speeds++;speedSpawns.add(out.spawnIndices[i]);}
        }
        assertEquals(6,distances);assertEquals(Map.of(0L,2,1L,2,2L,2),bySpawn);assertEquals(4,speeds);assertEquals(4,speedSpawns.size());
    }

    @Test void zeroLifetimeReuseCapturesOneDeathAndSpeedEventForEveryBirth() {
        var d=document(1000,0,1,0);triggers(d);var e=start(d);e.newParticleEventBuffer();e.advance(.004);var out=events(e);
        int births=0,deaths=0,speeds=0;for(int i=0;i<out.count;i++)switch(out.types[i]){case BIRTH->births++;case DEATH->deaths++;case SPEED_BELOW->speeds++;default->{}}
        assertEquals(4,births);assertEquals(4,deaths);assertEquals(4,speeds);
    }

    @Test void triggerIndexesAreRebuiltForDurableCheckpointRestore() {
        var d=document(0,1,8,.02);triggers(d);var e=start(d);e.newParticleEventBuffer();e.advance(.003);events(e);
        var restored=start(d);restored.restoreCheckpointJson(e.exportCheckpointJson());e.advance(.022);restored.advance(.022);
        var a=events(e);var b=events(restored);assertEquals(a.count,b.count);
        for(int i=0;i<a.count;i++){assertEquals(a.types[i],b.types[i]);assertEquals(a.spawnIndices[i],b.spawnIndices[i]);assertEquals(a.effectTimes[i],b.effectTimes[i],0);assertEquals(a.x[i],b.x[i],0);}
    }

    @Test void detachedDeltaDescendantsStayLosslessWithoutRetainingThePrunedPacket() {
        var random=new Random(7);char[] chars=new char[8192];for(int i=0;i<chars.length;i++)chars[i]=(char)(' '+random.nextInt(90));
        var packets=new ArrayList<CheckpointArchive.Packet>();String last="";CheckpointArchive.Packet prev=null;
        for(int i=0;i<8;i++){chars[i]=(char)('a'+i);last=new String(chars)+" tiếng Việt";prev=CheckpointArchive.pack(last,prev);packets.add(prev);}
        var removed=packets.get(3);assertNotNull(packets.get(4).base);
        var detached=CheckpointArchive.detach(packets.getLast(),removed,new IdentityHashMap<>());
        assertEquals(last,CheckpointArchive.unpack(detached));assertTrue(detached.depth<=7);
        for(var p=detached;p!=null;p=p.base)assertNotSame(removed,p);
    }

    @Test void boundedCheckpointSetsCoverTheWholeTimelineAndProtectItsLatestState() throws Exception {
        for(var mode:CorePlaybackTimeline.StorageMode.values()) {
            var e=start(document(0,1,8,2));var t=new CorePlaybackTimeline(e,1,mode,8,64L*1024*1024);
            for(int i=0;i<128;i++)t.advance(.01);
            var checkpoints=saved(t);assertEquals(8,checkpoints.size());assertEquals(0,checkpointTime(checkpoints.getFirst()),0);
            assertEquals(t.durationSeconds(),checkpointTime(checkpoints.getLast()),0);
            assertTrue(checkpointTime(checkpoints.get(1))<t.durationSeconds()*.4);
            double largest=0;for(int i=1;i<checkpoints.size();i++)largest=Math.max(largest,checkpointTime(checkpoints.get(i))-checkpointTime(checkpoints.get(i-1)));
            assertTrue(largest<t.durationSeconds()*.4,"Largest gap="+largest);
            var expected=JsonParser.parseString(e.exportCheckpointJson());t.seekTo(.31);t.seekTo(t.durationSeconds());assertEquals(expected,JsonParser.parseString(e.exportCheckpointJson()));
        }
    }

    @Test void deltaBudgetPruningKeepsReachablePayloadBoundedAndSupportsBranching() throws Exception {
        var e=start(document(0,1,8,2));var probe=new CorePlaybackTimeline(e,1,CorePlaybackTimeline.StorageMode.DELTA);
        long budget=probe.storedCheckpointBytes()*2+4096;
        var t=new CorePlaybackTimeline(e,1,CorePlaybackTimeline.StorageMode.DELTA,64,budget);
        for(int i=0;i<128;i++)t.advance(.01);
        assertTrue(t.storedCheckpointBytes()<=budget);assertTrue(t.checkpointCount()>1);
        assertEquals(t.durationSeconds(),checkpointTime(saved(t).getLast()),0);
        var retained=Collections.newSetFromMap(new IdentityHashMap<CheckpointArchive.Packet,Boolean>());for(var c:saved(t))retained.add(packet(c));
        for(var c:saved(t))for(var p=packet(c);p!=null;p=p.base)assertTrue(retained.contains(p),"Pruned base must not remain hidden in the packet graph");
        t.seekTo(.4);t.setParticleRandomSeed(5);assertEquals(.4,t.durationSeconds(),0);assertTrue(t.storedCheckpointBytes()<=budget);
        t.seekTo(0);t.seekTo(.4);assertEquals(5,e.particleRandomSeed());
    }

    @Test void insufficientBudgetKeepsOriginReplayAvailable() {
        var e=start(document(0,1,8,2));var t=new CorePlaybackTimeline(e,1,CorePlaybackTimeline.StorageMode.DELTA,8,1);
        t.advance(.02);assertEquals(1,t.checkpointCount());t.seekTo(0);assertEquals(0,e.effectTimeSeconds(),0);t.seekTo(.02);assertEquals(.02,e.effectTimeSeconds(),0);
    }

    @Test void ordinaryAndDecodedCheckpointsRemainIndependentOfLaterLiveMutation() {
        var d=document(0,1,8,2);var e=start(d);e.advance(.03);
        var checkpoint=e.checkpoint();String json=e.exportCheckpointJson();
        var expected=JsonParser.parseString(json);
        e.advance(.05);e.restore(checkpoint);
        assertEquals(expected,JsonParser.parseString(e.exportCheckpointJson()));
        var decoded=start(d);decoded.restoreCheckpointJson(json);var durable=decoded.checkpoint();
        decoded.advance(.05);e.advance(.05);
        assertEquals(JsonParser.parseString(e.exportCheckpointJson()),JsonParser.parseString(decoded.exportCheckpointJson()));
        decoded.restore(durable);assertEquals(expected,JsonParser.parseString(decoded.exportCheckpointJson()));
        decoded.advance(.01);decoded.restore(durable);assertEquals(expected,JsonParser.parseString(decoded.exportCheckpointJson()));
        assertEquals(.03,decoded.effectTimeSeconds(),0);
    }

    @Test void checkpointTemplateCacheRestoresDefaultsAndUpdatedParametersAtomically() {
        var d=document(0,1,8,2);d.add("parameters",JsonParser.parseString("{\"scale\":{\"default\":1,\"min\":0,\"max\":2,\"mutability\":\"RUNTIME\"}}"));
        component(d).add("scale",JsonParser.parseString("[{\"parameter\":\"scale\"},1,1]"));
        var e=start(d);e.advance(.03);String original=e.exportCheckpointJson();e.updateParameters(Map.of("scale",2.0));String updated=e.exportCheckpointJson();
        e.restoreCheckpointJson(original);assertEquals(1,e.parameter("scale",0));e.restoreCheckpointJson(updated);assertEquals(2,e.parameter("scale",0));e.restoreCheckpointJson(original);assertEquals(1,e.parameter("scale",0));
        var broken=JsonParser.parseString(original).getAsJsonObject();broken.getAsJsonObject("state").getAsJsonArray("particleLifetimes").set(0,new com.google.gson.JsonPrimitive(-1));
        assertThrows(CoreException.class,()->e.restoreCheckpointJson(broken.toString()));assertEquals(JsonParser.parseString(original),JsonParser.parseString(e.exportCheckpointJson()));
    }

    @Test void reusedRetargetWorkspacesDoNotMutatePreviouslyReturnedPaths() {
        var d=document(0,0,8,2);d.add("paths",JsonParser.parseString("[{\"id\":\"p\",\"kind\":\"LINEAR\",\"space\":\"WORLD\",\"start\":[0,0,0],\"end\":[10,0,0]}]"));component(d).addProperty("path","p");
        var e=start(d);e.advance(.2);e.updatePathTarget("c",new Model.Vec3(20,0,0));var first=e.resolvedComponentPath("c");var expected=first.evaluate(.7);
        e.updateMovingTarget("c",new Model.Vec3(30,2,0),new Model.Vec3(1,0,0),e.effectTimeSeconds(),.2);assertEquals(expected,first.evaluate(.7));
    }
}
