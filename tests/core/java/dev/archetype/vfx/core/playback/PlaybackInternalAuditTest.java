package dev.archetype.vfx.core.playback;

import dev.archetype.vfx.core.*;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PlaybackInternalAuditTest {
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
    private static PlaybackEngine start(JsonObject d) {return PlaybackEngine.start(VdfLoader.load(d.toString()));}
    private static CoreEffectInstance.ParticleEventBuffer events(PlaybackEngine e) {var out=e.newParticleEventBuffer();e.drainParticleEventsInto(out);return out;}
    private static void triggers(JsonObject d) {simulation(d).add("sub_emitters",JsonParser.parseString("{\"on_birth\":\"begin\",\"on_death\":\"end\",\"on_distance_step\":{\"id\":\"distance\",\"distance\":0.0005},\"on_speed_below\":{\"id\":\"slow\",\"threshold\":2}}"));}

    @Test void scopedForceSamplesMatchIndependentEvaluationsWithoutCommittingPartialState() throws Exception {
        var d=document(0,1,2,2);simulation(d).getAsJsonArray("force_fields").get(0).getAsJsonObject().addProperty("strength",8);
        var e=start(d);e.advance(0);var p=e.particles;double[][] expected=new double[9][6];
        for(int i=0;i<9;i++){double[]x=new double[3],v=new double[3];p.motion.evaluateParticleStateAt(0,i*.05,x,v);System.arraycopy(x,0,expected[i],0,3);System.arraycopy(v,0,expected[i],3,3);}
        p.motion.beginParticleSampling(0);
        try {for(int i=0;i<9;i++){double[]x=new double[3],v=new double[3];p.motion.evaluateParticleStateAt(0,i*.05,x,v);assertArrayEquals(Arrays.copyOf(expected[i],3),x,0);assertArrayEquals(Arrays.copyOfRange(expected[i],3,6),v,0);}}
        finally {p.motion.endParticleSampling();}
        assertEquals(0,p.store.particleIntegratedTimes[0],0);assertEquals(0,p.store.particleForceX[0],0);
    }

    @Test void triggerIndexKeepsTheFinalIntervalAfterSnapshotSlotsAreRemoved() throws Exception {
        var d=document(0,1,8,.01);triggers(d);var e=start(d);e.newParticleEventBuffer();e.advance(0);
        // Snapshot visibility is a separate derived index; removing it must not cancel pending trigger work.
        Arrays.fill(e.particles.store.particleSnapshotSlotWords,0L);e.advance(.012);var out=events(e);
        int distances=0,deaths=0;for(int i=0;i<out.count;i++){if(out.types[i]==CoreEffectInstance.ParticleEventType.DISTANCE_STEP)distances++;if(out.types[i]==CoreEffectInstance.ParticleEventType.DEATH)deaths++;}
        assertEquals(20,distances);assertEquals(1,deaths);
    }
}
