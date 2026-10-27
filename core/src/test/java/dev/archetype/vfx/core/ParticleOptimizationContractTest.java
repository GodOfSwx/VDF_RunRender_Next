package dev.archetype.vfx.core;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ParticleOptimizationContractTest {
    private static String definitionJson() {
        return """
                {"vdf_version":1,"id":"particle_optimization_contract","paths":[],
                 "geometries":[{"id":"g","kind":"BILLBOARD","width":1,"height":1}],
                 "materials":[{"id":"m","color":[1,1,1,1],"blend":"ADDITIVE","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"a","role":"CORE","geometry":"g","material":"m","activation_seconds":0,"drivers":[],
                   "emission":{"burst_count":1,"rate_per_second":4,"element_lifetime_seconds":2,
                     "motion":{"spawn_shape":"POINT","dimensions":[0,0,0],"velocity":[1,2,3],
                       "velocity_variation":[0,0,0],"acceleration":[0,-1,0],"drag":0.3},
                     "particle_simulation":{"capacity":8,"particle_lifetime_seconds":2,
                       "trail":{"lifetime_seconds":0.75,"sample_spacing_seconds":0.125,"max_points":7,
                         "width_over_life":[[0,0],[1,2]],
                         "color_over_life":[{"time":0,"color":[1,0,0,0]},{"time":1,"color":[1,0,0,1]}]}}}}],
                 "composition":{"initial_phase":"main","phases":[{"id":"main","components":["a"],
                   "completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """;
    }

    @Test void trailAppearanceKeepsDifferentVisibleCountsAndComponentProfiles() {
        var document=JsonParser.parseString(definitionJson()).getAsJsonObject();
        var components=document.getAsJsonArray("components");
        var second=components.get(0).getAsJsonObject().deepCopy();
        second.addProperty("id","b");
        var trail=second.getAsJsonObject("emission").getAsJsonObject("particle_simulation").getAsJsonObject("trail");
        trail.add("width_over_life",JsonParser.parseString("[[0,0],[1,4]]"));
        trail.add("color_over_life",JsonParser.parseString("""
                [{"time":0,"color":[0,0,1,0]},{"time":1,"color":[0,0,1,1]}]
                """));
        components.add(second);
        document.getAsJsonObject("composition").getAsJsonArray("phases").get(0).getAsJsonObject()
                .getAsJsonArray("components").add("b");
        var effect=CoreEffectInstance.start(VdfLoader.load(document.toString()));
        effect.advance(0.6);
        var out=effect.newParticleTrailBuffer();
        for(int snapshot=0;snapshot<2;snapshot++) {
            effect.snapshotParticleTrailsInto(out);
            assertEquals(6,out.count);
            assertEquals(18,out.pointCount);
            assertArrayEquals(new int[]{5,3,1,5,3,1},java.util.Arrays.copyOf(out.trailPointCounts,out.count));
            // Legacy scalar profiles use SMOOTH_STEP; these values are exact at quarter intervals.
            double[] widths={0,0.3125,1,1.6875,2,0,1,2,2,0,0.625,2,3.375,4,0,2,4,4};
            assertArrayEquals(widths,java.util.Arrays.copyOf(out.width,out.pointCount),0);
            for(int point=0;point<out.pointCount;point++) {
                assertEquals(point<9?1:0,out.colorR[point],0);
                assertEquals(point<9?0:1,out.colorB[point],0);
                assertEquals(out.normalizedAges[point],out.colorA[point],0);
            }
        }
    }

    @Test void restoringBeforeAndAfterEventSubscriptionKeepsDeathScheduling() {
        var document=JsonParser.parseString(definitionJson()).getAsJsonObject();
        var emission=document.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("emission");
        emission.addProperty("burst_count",3);emission.addProperty("rate_per_second",0);
        var simulation=emission.getAsJsonObject("particle_simulation");
        simulation.addProperty("particle_lifetime_seconds",1);
        simulation.remove("trail");
        var definition=VdfLoader.load(document.toString());
        var effect=CoreEffectInstance.start(definition);
        effect.advance(0.4);
        var unsubscribed=effect.checkpoint();
        var events=effect.newParticleEventBuffer();
        effect.advance(0.65);
        String subscribed=effect.exportCheckpointJson();
        var restored=CoreEffectInstance.start(definition);
        restored.restoreCheckpointJson(subscribed);
        var restoredEvents=restored.newParticleEventBuffer();
        restored.drainParticleEventsInto(restoredEvents);
        assertThreeDeaths(restoredEvents);
        effect.drainParticleEventsInto(events);
        assertThreeDeaths(events);
        effect.restore(unsubscribed);
        events=effect.newParticleEventBuffer();
        effect.advance(0.65);
        effect.drainParticleEventsInto(events);
        assertThreeDeaths(events);
    }

    private static void assertThreeDeaths(CoreEffectInstance.ParticleEventBuffer events) {
        assertEquals(3,events.count);
        for(int i=0;i<3;i++) {
            assertEquals(CoreEffectInstance.ParticleEventType.DEATH,events.types[i]);
            assertEquals(i,events.spawnIndices[i]);
            assertEquals(1,events.effectTimes[i],1e-12);
        }
    }
}
