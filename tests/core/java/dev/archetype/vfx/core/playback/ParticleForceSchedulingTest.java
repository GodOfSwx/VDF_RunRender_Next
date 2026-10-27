package dev.archetype.vfx.core.playback;

import dev.archetype.vfx.core.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ParticleForceSchedulingTest {
    private static final double STEP=CoreParticlePlayback.PARTICLE_FORCE_STEP_SECONDS;
    private static final double TOLERANCE=1e-10;

    private static JsonObject document(int rate,int burst,double activation,double lifetime) {
        return JsonParser.parseString("""
                {"vdf_version":1,"id":"force_schedule","paths":[],
                 "geometries":[{"id":"g","kind":"BILLBOARD","width":1,"height":1}],
                 "materials":[{"id":"m","color":[1,1,1,1],"blend":"ADDITIVE","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"c","role":"CORE","geometry":"g","material":"m","activation_seconds":%s,"drivers":[],
                   "emission":{"burst_count":%d,"rate_per_second":%d,"element_lifetime_seconds":2,
                     "motion":{"spawn_shape":"POINT","dimensions":[0,0,0],"velocity":[1,0,0],
                       "velocity_variation":[0,0,0],"acceleration":[0,0,0],"drag":0},
                     "particle_simulation":{"capacity":2048,"particle_lifetime_seconds":%s,
                       "force_fields":[{"type":"ATTRACT","position":[10,0,0],"radius":20,"strength":8}]}}}],
                 "composition":{"initial_phase":"main","phases":[{"id":"main","components":["c"],
                   "completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """.formatted(activation,burst,rate,lifetime)).getAsJsonObject();
    }
    private static JsonObject emission(JsonObject doc) {
        return doc.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("emission");
    }
    private static JsonObject simulation(JsonObject doc) { return emission(doc).getAsJsonObject("particle_simulation"); }
    private static PlaybackEngine start(JsonObject doc) { return PlaybackEngine.start(VdfLoader.load(doc.toString())); }
    private static Object field(Object owner,String name) throws ReflectiveOperationException {
        Field f=owner.getClass().getDeclaredField(name);f.setAccessible(true);return f.get(owner);
    }
    private static CoreParticlePlayback particles(PlaybackEngine effect) {
        return effect.particles;
    }
    private static CorePlaybackContext state(PlaybackEngine effect) {
        return effect.state;
    }
    private static void assertSameParticles(PlaybackEngine a,PlaybackEngine b) {
        var x=a.newParticleFrameBuffer();var y=b.newParticleFrameBuffer();a.snapshotParticlesInto(x);b.snapshotParticlesInto(y);
        assertEquals(x.count,y.count);assertEquals(x.droppedCount,y.droppedCount);
        assertArrayEquals(Arrays.copyOf(x.spawnIndices,x.count),Arrays.copyOf(y.spawnIndices,y.count));
        assertArrayEquals(Arrays.copyOf(x.phaseVisits,x.count),Arrays.copyOf(y.phaseVisits,y.count));
        for(var pair:new double[][][]{ {x.x,y.x},{x.y,y.y},{x.z,y.z},
                {x.velocityX,y.velocityX},{x.velocityY,y.velocityY},{x.velocityZ,y.velocityZ} })
            assertArrayEquals(Arrays.copyOf(pair[0],x.count),Arrays.copyOf(pair[1],y.count),TOLERANCE);
    }

    @Test void incommensurateEmissionUsesAtMostFourEffectStepsPerFiftyMilliseconds() throws Exception {
        for(int rate:new int[]{100,250,499,500,1000}) {
            var effect=start(document(rate,0,0,2));effect.advance(1);
            var phase=state(effect).phaseState;
            var original=(CorePhaseMachine.Runtime)field(phase,"runtime");
            List<Double> targets=new ArrayList<>();
            var recording=new CorePhaseMachine.Runtime() {
                public double componentLifetime(Model.Component c) { return original.componentLifetime(c); }
                public double componentCompletionHorizon(Model.Component c) { return original.componentCompletionHorizon(c); }
                public double transitionSeconds(Model.Transition t) { return original.transitionSeconds(t); }
                public Model.Vec3 anchorPose(Model.Transition t) { return original.anchorPose(t); }
                public void resetEmissionState() { original.resetEmissionState(); }
                public boolean preValidateSimulation(double time) { return original.preValidateSimulation(time); }
                public void processParticleEvents(double a,double b,double c,double d) { original.processParticleEvents(a,b,c,d); }
                public boolean integrateForceParticlesTo(double time) { targets.add(time); return original.integrateForceParticlesTo(time); }
                public double nextParticleForceBoundary() { return original.nextParticleForceBoundary(); }
            };
            Field runtime=CorePhaseMachine.class.getDeclaredField("runtime");runtime.setAccessible(true);runtime.set(phase,recording);
            effect.advance(.05);
            assertTrue(targets.size()>=3&&targets.size()<=4,"rate="+rate+" steps="+targets.size());
            assertEquals(1.05,effect.effectTimeSeconds(),1e-12);
            var split=start(document(rate,0,0,2));split.advance(1);split.advance(.013);split.advance(.007);split.advance(.030);
            assertSameParticles(effect,split);
        }
    }

    @Test void gridAlwaysMovesForwardAroundRoundedBoundariesAndRejectsUnrepresentableSteps() {
        for(double time:new double[]{0,STEP-2e-10,STEP-5e-13,STEP,STEP+5e-13,1,1000}) {
            double boundary=CoreParticleMotion.nextForceGridBoundary(time);
            assertTrue(boundary>time+CorePhaseMachine.EPSILON);
            assertTrue(boundary-time<=STEP+2*CorePhaseMachine.EPSILON);
        }
        var error=assertThrows(CoreException.class,()->CoreParticleMotion.nextForceGridBoundary(Double.MAX_VALUE));
        assertTrue(error.getMessage().contains("CORE_CLOCK_STALL"));
    }

    @Test void absentExpiredAndZeroLifetimeForceParticlesDoNotScheduleWakeups() throws Exception {
        var empty=start(document(0,0,0,2));empty.advance(0);
        assertEquals(Double.POSITIVE_INFINITY,particles(empty).motion.nextParticleForceBoundary());
        var zero=start(document(0,1,0,0));zero.advance(0);
        assertEquals(Double.POSITIVE_INFINITY,particles(zero).motion.nextParticleForceBoundary());
        var expired=start(document(0,1,0,.003));expired.advance(.004);
        assertEquals(Double.POSITIVE_INFINITY,particles(expired).motion.nextParticleForceBoundary());
        var noForce=document(0,1,0,2);simulation(noForce).remove("force_fields");
        var analytic=start(noForce);analytic.advance(0);
        assertEquals(Double.POSITIVE_INFINITY,particles(analytic).motion.nextParticleForceBoundary());
    }

    @Test void birthsNearGridKeepTheirOwnRk4ScheduleAndDoNotCommitPartialTicks() throws Exception {
        for(double birth:new double[]{.0007,STEP-2e-10,STEP,STEP+2e-10}) {
            var whole=start(document(0,1,birth,2));var split=start(document(0,1,birth,2));
            whole.advance(birth+.005);split.advance(birth);split.advance(.005);
            var store=particles(whole).store;
            assertEquals(birth,store.particleIntegratedTimes[0],1e-12,"A partial RK4 step must remain scratch-only");
            whole.advance(.05);split.advance(.013);split.advance(.007);split.advance(.03);
            assertSameParticles(whole,split);
            double steps=(store.particleIntegratedTimes[0]-birth)/STEP;
            assertEquals(Math.rint(steps),steps,1e-8,"Stored RK4 nodes stay relative to birth");
        }
    }

    @Test void retroactiveCollisionsNearGridPreserveRebasedStepsAndCheckpointReplay() throws Exception {
        for(double hitTime:new double[]{STEP-2e-10,STEP,STEP+2e-10}) {
            var doc=document(0,1,0,2);
            simulation(doc).add("collision_response",JsonParser.parseString("{\"mode\":\"BOUNCE\",\"restitution\":1,\"friction\":0}"));
            var effect=start(doc);effect.advance(.04);
            effect.reportParticleCollisionAt("c",0,0,hitTime,new Model.Vec3(.02,0,0),new Model.Vec3(-1,0,0));
            assertEquals(hitTime,particles(effect).store.particleIntegratedTimes[0],0);
            var restored=start(doc);restored.restoreCheckpointJson(effect.exportCheckpointJson());
            effect.advance(.05);restored.advance(.013);restored.advance(.007);restored.advance(.03);
            assertSameParticles(effect,restored);
            double steps=(particles(effect).store.particleIntegratedTimes[0]-hitTime)/STEP;
            assertEquals(Math.rint(steps),steps,1e-8);
        }
    }

    @Test void deathBetweenGridLinesKeepsFinalTrailSampleAndExactlyOneDeathEvent() throws Exception {
        var doc=document(0,1,.003,.01);
        simulation(doc).add("trail",JsonParser.parseString("{\"lifetime_seconds\":0.02,\"sample_spacing_seconds\":0.002,\"max_points\":16}"));
        simulation(doc).add("sub_emitters",JsonParser.parseString("{\"on_death\":\"end\"}"));
        var whole=start(doc);var split=start(doc);var a=whole.newParticleEventBuffer();var b=split.newParticleEventBuffer();
        whole.advance(.018);split.advance(.008);split.advance(.010);
        whole.drainParticleEventsInto(a);split.drainParticleEventsInto(b);
        assertEquals(a.count,b.count);int deaths=0;
        for(int i=0;i<a.count;i++)if(a.types[i]==CoreEffectInstance.ParticleEventType.DEATH) {
            deaths++;assertEquals(.013,a.effectTimes[i],1e-12);assertEquals("end",a.subEmitterIds[i]);
            assertEquals(a.types[i],b.types[i]);assertEquals(a.x[i],b.x[i],TOLERANCE);
        }
        assertEquals(1,deaths);assertSameParticles(whole,split);
        assertEquals(Double.POSITIVE_INFINITY,particles(whole).motion.nextParticleForceBoundary());
        var x=whole.newParticleTrailBuffer();var y=split.newParticleTrailBuffer();
        whole.snapshotParticleTrailsInto(x);split.snapshotParticleTrailsInto(y);
        assertEquals(6,x.pointCount);assertEquals(x.pointCount,y.pointCount);
        assertEquals(.013,x.pointTimes[x.pointCount-1],1e-12);
        assertArrayEquals(Arrays.copyOf(x.pointTimes,x.pointCount),Arrays.copyOf(y.pointTimes,y.pointCount),1e-12);
        assertArrayEquals(Arrays.copyOf(x.x,x.pointCount),Arrays.copyOf(y.x,y.pointCount),TOLERANCE);
    }

    @Test void completedGraphAdvancesForceParticlesAndTrailsAcrossPartitionsAndRestore() {
        var doc=document(0,1,0,.12);
        simulation(doc).add("trail",JsonParser.parseString("{\"lifetime_seconds\":0.05,\"sample_spacing_seconds\":0.004,\"max_points\":32}"));
        var composition=doc.getAsJsonObject("composition");
        composition.getAsJsonArray("phases").add(JsonParser.parseString("{\"id\":\"done\",\"components\":[],\"completion\":{\"kind\":\"ALL_COMPONENTS\"}}"));
        composition.getAsJsonArray("transitions").add(JsonParser.parseString("{\"id\":\"finish\",\"from\":\"main\",\"to\":\"done\",\"trigger\":{\"kind\":\"SIGNAL\",\"signal\":\"finish\"}}"));
        var effect=start(doc);effect.advance(.04);effect.signal("finish");assertEquals(Model.EffectStatus.COMPLETED,effect.status());
        var restored=start(doc);restored.restoreCheckpointJson(effect.exportCheckpointJson());
        effect.advanceParticleSimulation(.05);restored.advanceParticleSimulation(.013);restored.advanceParticleSimulation(.007);restored.advanceParticleSimulation(.03);
        assertSameParticles(effect,restored);
        var x=effect.newParticleTrailBuffer();var y=restored.newParticleTrailBuffer();
        effect.snapshotParticleTrailsInto(x);restored.snapshotParticleTrailsInto(y);
        assertEquals(x.pointCount,y.pointCount);assertArrayEquals(Arrays.copyOf(x.x,x.pointCount),Arrays.copyOf(y.x,y.pointCount),TOLERANCE);
        effect.advanceParticleSimulation(.1);restored.advanceParticleSimulation(.1);assertSameParticles(effect,restored);
        effect.snapshotParticleTrailsInto(x);assertEquals(0,x.pointCount);
    }

    @Test void phaseHandoffUsesEffectGridWhileKeepingParticlesFromThePreviousVisit() throws Exception {
        var doc=document(0,1,0,2);
        var composition=doc.getAsJsonObject("composition");
        composition.getAsJsonArray("phases").add(JsonParser.parseString("{\"id\":\"next\",\"components\":[\"c\"],\"completion\":{\"kind\":\"ALL_COMPONENTS\"}}"));
        composition.getAsJsonArray("transitions").add(JsonParser.parseString("{\"id\":\"next\",\"from\":\"main\",\"to\":\"next\",\"trigger\":{\"kind\":\"SIGNAL\",\"signal\":\"next\"}}"));
        var effect=start(doc);effect.advance(.023);effect.signal("next");
        assertEquals(0,state(effect).phaseState.phaseTime,0);assertEquals(.023,effect.effectTimeSeconds(),1e-12);
        assertEquals(2*STEP,particles(effect).motion.nextParticleForceBoundary(),1e-12);
        var frame=effect.newParticleFrameBuffer();effect.snapshotParticlesInto(frame);
        assertEquals(2,frame.count);assertArrayEquals(new long[]{0,1},Arrays.copyOf(frame.phaseVisits,2));
        var restored=start(doc);restored.restoreCheckpointJson(effect.exportCheckpointJson());
        effect.advance(.05);restored.advance(.013);restored.advance(.037);assertSameParticles(effect,restored);
    }

    @Test void boundedPoolsKeepOverflowResultsAcrossCallerPartitions() {
        for(String overflow:new String[]{"DROP_OLDEST","DROP_NEWEST"}) {
            var doc=document(499,0,0,.05);
            simulation(doc).addProperty("capacity",8);simulation(doc).addProperty("overflow",overflow);
            var whole=start(doc);var split=start(doc);whole.advance(.4);split.advance(.4);
            whole.advance(.05);split.advance(.013);split.advance(.007);split.advance(.030);
            assertSameParticles(whole,split);
        }
    }

    @Test void subEmitterEventsAreCapturedWithoutDuplicatesAcrossPartitionsAndDeltaSeek() {
        var doc=document(0,1,0,.09);
        // Straight constant motion gives a partition-independent distance reference while exercising force sampling.
        simulation(doc).getAsJsonArray("force_fields").get(0).getAsJsonObject().addProperty("strength",0);
        simulation(doc).add("sub_emitters",JsonParser.parseString("""
                {"on_birth":"begin","on_death":"end","on_distance_step":{"id":"distance","distance":0.01},
                 "on_speed_below":{"id":"slow","threshold":2}}
                """));
        var whole=start(doc);var split=start(doc);var a=whole.newParticleEventBuffer();var b=split.newParticleEventBuffer();
        whole.advance(.1);split.advance(.013);split.advance(.007);split.advance(.03);split.advance(.05);
        whole.drainParticleEventsInto(a);split.drainParticleEventsInto(b);
        assertEquals(12,a.count);assertEquals(a.count,b.count);
        for(int i=0;i<a.count;i++) {
            assertEquals(a.types[i],b.types[i]);assertEquals(a.subEmitterIds[i],b.subEmitterIds[i]);
            assertEquals(a.effectTimes[i],b.effectTimes[i],TOLERANCE);assertEquals(a.x[i],b.x[i],TOLERANCE);
        }
        var effect=CoreEffectInstance.start(VdfLoader.load(doc.toString()));effect.newParticleEventBuffer();
        var timeline=new CorePlaybackTimeline(effect,1,CorePlaybackTimeline.StorageMode.DELTA);
        timeline.advance(.023);timeline.advance(.027);timeline.advance(.05);
        var expected=JsonParser.parseString(effect.exportCheckpointJson());
        timeline.seekTo(.031);timeline.seekTo(.1);
        assertEquals(expected,JsonParser.parseString(effect.exportCheckpointJson()));
    }
}
