package dev.archetype.vfx.core;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ParticleTrailTest {
    private static String baseVdf() {
        return """
                {"vdf_version":1,"id":"particle_trail_test","paths":[],
                 "geometries":[{"id":"g","kind":"BILLBOARD","width":1,"height":1}],
                 "materials":[{"id":"m","color":[1,1,1,1],"blend":"ADDITIVE","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"emitter","role":"CORE","geometry":"g","material":"m","activation_seconds":0,
                   "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":2,
                     "motion":{"spawn_shape":"POINT","dimensions":[0,0,0],"velocity":[1,0,0],"velocity_variation":[0,0,0],"acceleration":[0,0,0],"drag":0,"seed":42},
                     "particle_simulation":{"capacity":2,"overflow":"DROP_OLDEST"}},"drivers":[]}],
                 "composition":{"initial_phase":"main","phases":[{"id":"main","components":["emitter"],"completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """;
    }
    private static String trailVdf(boolean collision) {
        var doc=JsonParser.parseString(baseVdf()).getAsJsonObject();
        var component=doc.getAsJsonArray("components").get(0).getAsJsonObject();
        var emission=component.getAsJsonObject("emission");
        var motion=emission.getAsJsonObject("motion");
        motion.add("velocity",JsonParser.parseString("[1,0,0]"));
        motion.add("acceleration",JsonParser.parseString("[0,0,0]"));
        motion.addProperty("drag",0);
        var simulation=emission.getAsJsonObject("particle_simulation");
        simulation.addProperty("particle_lifetime_seconds",2.0);
        simulation.add("trail",JsonParser.parseString("""
                {"lifetime_seconds":0.8,"sample_spacing_seconds":0.25,"max_points":5,
                 "width_over_life":[[0,0],[1,1]],
                 "color_over_life":[{"time":0,"color":[0,0,1,0]},{"time":1,"color":[1,0,0,1]}]}
                """));
        if(collision)simulation.add("collision_response",JsonParser.parseString("{\"mode\":\"BOUNCE\",\"restitution\":1,\"friction\":0}"));
        return doc.toString();
    }

    @Test void trailSamplesAreStableAcrossAdvancePartitioningAndUseBoundedBuffers() {
        var definition=VdfLoader.load(trailVdf(false));
        var whole=CoreEffectInstance.start(definition);var split=CoreEffectInstance.start(definition);
        whole.advance(0.75);split.advance(0.1);split.advance(0.15);split.advance(0.5);
        var a=whole.newParticleTrailBuffer();var b=split.newParticleTrailBuffer();
        whole.snapshotParticleTrailsInto(a);split.snapshotParticleTrailsInto(b);
        assertEquals(10,JsonParser.parseString(CoreCompiler.toIrJson(definition)).getAsJsonObject().get("irVersion").getAsInt());
        assertEquals(1,a.count);assertEquals(4,a.pointCount);assertEquals(a.count,b.count);assertEquals(a.pointCount,b.pointCount);
        assertEquals("emitter",a.componentIds[0]);assertEquals(0,a.spawnIndices[0]);
        for(int i=0;i<a.pointCount;i++) {
            assertEquals(i*0.25,a.pointTimes[i],1e-12);assertEquals(a.pointTimes[i],b.pointTimes[i],1e-12);
            assertEquals(a.pointTimes[i],a.x[i],1e-12);assertEquals(a.x[i],b.x[i],1e-12);
            assertEquals((double)i/3.0,a.normalizedAges[i],1e-12);
            assertTrue(a.width[i]>=0.0&&a.width[i]<=1.0);
        }
        assertEquals(0.0,a.width[0],1e-6);assertEquals(1.0,a.width[3],1e-6);
        assertEquals(1.0,a.colorR[3],1e-6);assertEquals(1.0,a.colorA[3],1e-6);
    }

    @Test void collisionRebasesOnlyTrailSamplesAfterTheHitAndCheckpointKeepsHistory() {
        var definition=VdfLoader.load(trailVdf(true));
        var effect=CoreEffectInstance.start(definition);effect.advance(1.0);
        var particles=effect.newParticleFrameBuffer();effect.snapshotParticlesInto(particles);
        effect.reportParticleCollisionAt("emitter",particles.spawnIndices[0],particles.phaseVisits[0],0.5,
                new Model.Vec3(0.5,0,0),new Model.Vec3(-1,0,0));
        var events=effect.newParticleEventBuffer();effect.drainParticleEventsInto(events);
        assertEquals(1,events.count);assertEquals(CoreEffectInstance.ParticleEventType.COLLISION,events.types[0]);
        assertEquals(1.0,events.velocityX[0],1e-12,"trail resampling must not overwrite the collision's incoming velocity");
        var trail=effect.newParticleTrailBuffer();effect.snapshotParticleTrailsInto(trail);
        assertEquals(4,trail.pointCount);
        assertArrayEquals(new double[]{0.25,0.5,0.25,0},java.util.Arrays.copyOf(trail.x,trail.pointCount),1e-12);
        String json=effect.exportCheckpointJson();assertTrue(json.contains("\"schemaVersion\":10"));
        var restored=CoreEffectInstance.start(definition);restored.restoreCheckpointJson(json);
        var restoredTrail=restored.newParticleTrailBuffer();restored.snapshotParticleTrailsInto(restoredTrail);
        assertEquals(trail.pointCount,restoredTrail.pointCount);
        assertArrayEquals(java.util.Arrays.copyOf(trail.x,trail.pointCount),java.util.Arrays.copyOf(restoredTrail.x,restoredTrail.pointCount),1e-12);
        assertArrayEquals(java.util.Arrays.copyOf(trail.pointTimes,trail.pointCount),java.util.Arrays.copyOf(restoredTrail.pointTimes,restoredTrail.pointCount),1e-12);
        // Fix-2 contract: schema-4 checkpoints predate the executionRevision
        // identity and are rejected by the revision gate (old physics law).
        var legacy=com.google.gson.JsonParser.parseString(json).getAsJsonObject();legacy.addProperty("schemaVersion",4);legacy.remove("executionRevision");
        var migrated=CoreEffectInstance.start(definition);
        var legacyError=assertThrows(CoreException.class,()->migrated.restoreCheckpointJson(legacy.toString()),
                "schema v4 checkpoint (old execution law) must be rejected");
        assertEquals("CORE_CHECKPOINT_REVISION",legacyError.code());
    }

    @Test void completedParticleLeavesItsTrailUntilTheHistoryWindowExpires() {
        var doc=JsonParser.parseString(trailVdf(false)).getAsJsonObject();
        var emission=doc.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("emission");
        emission.addProperty("element_lifetime_seconds",0.0);
        emission.getAsJsonObject("particle_simulation").addProperty("particle_lifetime_seconds",0.75);
        var effect=CoreEffectInstance.start(VdfLoader.load(doc.toString()));effect.advance(0.75);
        assertEquals(Model.EffectStatus.RUNNING,effect.status(),"the effect should remain active while its final trail can still be visible");
        var particles=effect.newParticleFrameBuffer();effect.snapshotParticlesInto(particles);assertEquals(0,particles.count);
        var trails=effect.newParticleTrailBuffer();effect.snapshotParticleTrailsInto(trails);
        assertEquals(1,trails.count);assertEquals(4,trails.trailPointCounts[0]);
        effect.advance(0.801);effect.snapshotParticleTrailsInto(trails);
        assertEquals(0,trails.count,"the final trail point should expire with the configured history window");
        assertEquals(Model.EffectStatus.COMPLETED,effect.status());
    }

    @Test void largeTimeJumpSamplesOnlyTheBoundedTrailWindow() {
        var doc=JsonParser.parseString(trailVdf(false)).getAsJsonObject();
        var emission=doc.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("emission");
        emission.addProperty("element_lifetime_seconds",3_610.0);
        var simulation=emission.getAsJsonObject("particle_simulation");
        simulation.addProperty("particle_lifetime_seconds",3_600.0);
        simulation.add("trail",JsonParser.parseString("""
                {"lifetime_seconds":0.001,"sample_spacing_seconds":0.001,"max_points":2,
                 "width_over_life":[[0,1],[1,1]],
                 "color_over_life":[{"time":0,"color":[1,1,1,1]},{"time":1,"color":[1,1,1,1]}]}
                """));

        var effect=CoreEffectInstance.start(VdfLoader.load(doc.toString()));
        effect.advance(3_599.0);

        var trails=effect.newParticleTrailBuffer();
        effect.snapshotParticleTrailsInto(trails);
        assertEquals(1,trails.count);
        assertTrue(trails.pointCount>=1&&trails.pointCount<=2,"the retained history must stay within the authored ring capacity");
        assertEquals(3_599.0,trails.pointTimes[trails.pointCount-1],1e-9,"the newest sample survives a large time jump");
        for(int i=1;i<trails.pointCount;i++)
            assertTrue(trails.pointTimes[i]>trails.pointTimes[i-1],"retained samples remain chronological");
    }

    @Test void trailsRequireIrV10AndRejectUndersizedHistory() {
        var definition=VdfLoader.load(trailVdf(false));
        var ir=JsonParser.parseString(CoreCompiler.toIrJson(definition)).getAsJsonObject();
        assertEquals(10,ir.get("irVersion").getAsInt());
        var ir9=CoreCompiler.loadCapabilities("""
                {"target":"ir9","nativePathKinds":["LINEAR"],"spaces":["WORLD"],"geometryKinds":["BILLBOARD"],
                 "propertyDrivers":[],"phaseTransitions":true,"terminalPoseHandoff":true,"irVersion":9,"particleSimulation":true}
                """);
        assertTrue(CoreCompiler.analyze(definition,ir9).stream().anyMatch(entry->entry.feature().equals("ir:v10")&&entry.status().equals("UNSUPPORTED")));
        var doc=JsonParser.parseString(trailVdf(false)).getAsJsonObject();
        doc.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("emission")
                .getAsJsonObject("particle_simulation").getAsJsonObject("trail").addProperty("max_points",3);
        var error=assertThrows(CoreException.class,()->VdfLoader.load(doc.toString()));
        assertEquals("CORE_PARTICLE_TRAIL",error.code());
        var oversized=JsonParser.parseString(trailVdf(false)).getAsJsonObject();
        var simulation=oversized.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("emission").getAsJsonObject("particle_simulation");
        simulation.addProperty("capacity",4096);simulation.getAsJsonObject("trail").addProperty("max_points",65);
        var capacityError=assertThrows(CoreException.class,()->VdfLoader.load(oversized.toString()));
        assertEquals("CORE_PARTICLE_TRAIL_CAPACITY",capacityError.code());
    }
}
