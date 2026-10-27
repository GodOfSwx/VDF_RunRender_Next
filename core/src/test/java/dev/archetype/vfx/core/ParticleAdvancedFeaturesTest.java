package dev.archetype.vfx.core;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ParticleAdvancedFeaturesTest {
    private static String baseVdf() {
        return """
                {
                  "vdf_version":1,"id":"advanced_particles","paths":[],
                  "geometries":[{"id":"g","kind":"BILLBOARD","width":1,"height":1}],
                  "materials":[{"id":"m","color":[1,1,1,1],"blend":"ADDITIVE","lighting":"FULLBRIGHT"}],
                  "components":[{"id":"emitter","role":"CORE","geometry":"g","material":"m","activation_seconds":0,"drivers":[],
                    "emission":{"burst_count":1,"rate_per_second":1,"element_lifetime_seconds":2,
                      "motion":{"spawn_shape":"POINT","dimensions":[0,0,0],"velocity":[0,0,0],"velocity_variation":[0,0,0],"acceleration":[0,0,0],"drag":0},
                      "particle_simulation":{"capacity":8,"particle_lifetime_seconds":2}}}],
                  "composition":{"initial_phase":"main","phases":[{"id":"main","components":["emitter"],"completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}
                }
                """;
    }

    private static com.google.gson.JsonObject document() {
        return JsonParser.parseString(baseVdf()).getAsJsonObject();
    }
    private static com.google.gson.JsonObject motion(com.google.gson.JsonObject doc) {
        return doc.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("emission").getAsJsonObject("motion");
    }
    private static com.google.gson.JsonObject simulation(com.google.gson.JsonObject doc) {
        return doc.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("emission").getAsJsonObject("particle_simulation");
    }

    @Test void velocityAndAccelerationExpressionsAreEvaluatedForEachBirth() {
        var doc=document();
        doc.add("parameters",JsonParser.parseString("""
                {"speed":{"default":1,"min":0,"max":10,"mutability":"RUNTIME"},
                 "gravity":{"default":2,"min":0,"max":10,"mutability":"RUNTIME"}}
                """));
        motion(doc).add("velocity",JsonParser.parseString("[{\"parameter\":\"speed\"},0,0]"));
        motion(doc).add("acceleration",JsonParser.parseString("[0,{\"parameter\":\"gravity\"},0]"));

        var definition=VdfLoader.load(doc.toString());
        assertEquals(11,JsonParser.parseString(CoreCompiler.toIrJson(definition)).getAsJsonObject().get("irVersion").getAsInt());
        var effect=CoreEffectInstance.start(definition);var frame=effect.newParticleFrameBuffer();
        effect.advance(0.5);effect.updateParameters(java.util.Map.of("speed",3.0,"gravity",4.0));effect.advance(0.5);
        effect.snapshotParticlesInto(frame);
        assertEquals(2,frame.count);
        int oldParticle=frame.spawnIndices[0]==0?0:1,newParticle=frame.spawnIndices[0]==1?0:1;
        assertEquals(1.0,frame.velocityX[oldParticle],1e-9);
        assertEquals(2.0,frame.velocityY[oldParticle],1e-8);
        assertEquals(3.0,frame.velocityX[newParticle],1e-9);
        assertEquals(0.0,frame.velocityY[newParticle],1e-9);
        var ir10=CoreCompiler.loadCapabilities("""
                {"target":"ir10","nativePathKinds":["LINEAR"],"spaces":["WORLD"],"geometryKinds":["BILLBOARD"],
                 "propertyDrivers":[],"phaseTransitions":true,"terminalPoseHandoff":true,"irVersion":10,"particleSimulation":true}
                """);
        assertTrue(CoreCompiler.analyze(definition,ir10).stream().anyMatch(entry->entry.feature().equals("ir:v11")));
    }

    @Test void localParticlesFollowEffectAnchorAndWorldParticlesStayPut() {
        var local=document();simulation(local).addProperty("simulation_space","LOCAL");
        var composition=local.getAsJsonObject("composition");
        composition.add("phases",JsonParser.parseString("""
                [{"id":"main","components":["emitter"],"completion":{"kind":"ALL_COMPONENTS"}},
                 {"id":"after","components":[],"completion":{"kind":"ALL_COMPONENTS"}}]
                """));
        composition.add("transitions",JsonParser.parseString("""
                [{"id":"move","from":"main","to":"after","trigger":{"kind":"SIGNAL","signal":"move"}}]
                """));
        var localEffect=CoreEffectInstance.start(VdfLoader.load(local.toString()));var localFrame=localEffect.newParticleFrameBuffer();
        localEffect.snapshotParticlesInto(localFrame);assertEquals(1,localFrame.count);assertEquals(0.0,localFrame.x[0],1e-9);
        localEffect.signal("move",new CoreEffectInstance.SignalPayload(new Model.Vec3(10,0,0),null,null,null));
        localEffect.snapshotParticlesInto(localFrame);assertEquals(10.0,localFrame.x[0],1e-9);

        var world=document();simulation(world).addProperty("simulation_space","WORLD");
        world.getAsJsonObject("composition").add("phases",composition.getAsJsonArray("phases"));
        world.getAsJsonObject("composition").add("transitions",composition.getAsJsonArray("transitions"));
        var worldEffect=CoreEffectInstance.start(VdfLoader.load(world.toString()));var worldFrame=worldEffect.newParticleFrameBuffer();
        worldEffect.snapshotParticlesInto(worldFrame);worldEffect.signal("move",new CoreEffectInstance.SignalPayload(new Model.Vec3(10,0,0),null,null,null));
        worldEffect.snapshotParticlesInto(worldFrame);assertEquals(0.0,worldFrame.x[0],1e-9);
    }

    @Test void emitterVelocityCanBeInheritedAndLocalBasisFollowsAnchorDirection() {
        var moving=document();
        moving.getAsJsonArray("paths").add(JsonParser.parseString("""
                {"id":"travel","kind":"LINEAR","space":"WORLD","start":[0,0,0],"end":[10,0,0]}
                """));
        moving.getAsJsonArray("components").get(0).getAsJsonObject().addProperty("path","travel");
        simulation(moving).addProperty("inherit_emitter_velocity",true);
        var movingEffect=CoreEffectInstance.start(VdfLoader.load(moving.toString()));var movingFrame=movingEffect.newParticleFrameBuffer();
        movingEffect.snapshotParticlesInto(movingFrame);
        assertTrue(movingFrame.velocityX[0]>4.9&&movingFrame.velocityX[0]<5.1,
                "the emitter's path derivative should be inherited at birth");

        var local=document();simulation(local).addProperty("simulation_space","LOCAL");
        var component=local.getAsJsonArray("components").get(0).getAsJsonObject();
        component.add("offset",JsonParser.parseString("[1,0,0]"));
        var composition=local.getAsJsonObject("composition");
        composition.add("phases",JsonParser.parseString("""
                [{"id":"main","components":["emitter"],"completion":{"kind":"ALL_COMPONENTS"}},
                 {"id":"after","components":[],"completion":{"kind":"ALL_COMPONENTS"}}]
                """));
        composition.add("transitions",JsonParser.parseString("""
                [{"id":"turn","from":"main","to":"after","trigger":{"kind":"SIGNAL","signal":"turn"}}]
                """));
        var localEffect=CoreEffectInstance.start(VdfLoader.load(local.toString()));var localFrame=localEffect.newParticleFrameBuffer();
        localEffect.snapshotParticlesInto(localFrame);assertEquals(1.0,localFrame.x[0],1e-9);
        localEffect.signal("turn",new CoreEffectInstance.SignalPayload(null,null,new Model.Vec3(1,0,0),null));
        localEffect.snapshotParticlesInto(localFrame);
        assertEquals(0.0,localFrame.x[0],1e-9);assertEquals(-1.0,localFrame.z[0],1e-9);
    }

    @Test void forceFieldsUseFixedStepsAndSurviveCheckpoints() {
        var doc=document();
        doc.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("emission").addProperty("rate_per_second",0);
        simulation(doc).add("force_fields",JsonParser.parseString("""
                [{"type":"ATTRACT","position":[10,0,0],"radius":20,"strength":8}]
                """));
        var definition=VdfLoader.load(doc.toString());
        assertEquals(11,JsonParser.parseString(CoreCompiler.toIrJson(definition)).getAsJsonObject().get("irVersion").getAsInt());
        var whole=CoreEffectInstance.start(definition);var split=CoreEffectInstance.start(definition);
        whole.advance(0.75);split.advance(0.25);split.advance(0.5);
        var wholeFrame=whole.newParticleFrameBuffer();var splitFrame=split.newParticleFrameBuffer();
        whole.snapshotParticlesInto(wholeFrame);split.snapshotParticlesInto(splitFrame);
        assertEquals(wholeFrame.x[0],splitFrame.x[0],1e-10);
        assertEquals(wholeFrame.velocityX[0],splitFrame.velocityX[0],1e-10);
        assertTrue(wholeFrame.x[0]>0.5,"attraction should bend the particle toward the field center");

        var checkpoint=whole.exportCheckpointJson();
        var restored=CoreEffectInstance.start(definition);restored.restoreCheckpointJson(checkpoint);
        whole.advance(0.2);restored.advance(0.2);
        whole.snapshotParticlesInto(wholeFrame);restored.snapshotParticlesInto(splitFrame);
        assertEquals(wholeFrame.x[0],splitFrame.x[0],1e-10);
        assertEquals(wholeFrame.velocityX[0],splitFrame.velocityX[0],1e-10);
        restored.advance(1.1);
        restored.snapshotParticlesInto(splitFrame);
        assertEquals(0,splitFrame.count,"expired force particles should leave the sparse live-slot index");
        assertTrue(checkpoint.contains("\"schemaVersion\":10"));

        var repel=document();simulation(repel).add("force_fields",JsonParser.parseString("""
                [{"type":"REPEL","position":[0,0,0],"radius":4,"strength":10}]
                """));
        repel.getAsJsonArray("components").get(0).getAsJsonObject().add("offset",JsonParser.parseString("[2,0,0]"));
        motion(repel).add("spawn_shape",JsonParser.parseString("\"POINT\""));
        motion(repel).add("velocity",JsonParser.parseString("[0,0,0]"));
        var repelEffect=CoreEffectInstance.start(VdfLoader.load(repel.toString()));repelEffect.advance(0.5);
        var repelFrame=repelEffect.newParticleFrameBuffer();repelEffect.snapshotParticlesInto(repelFrame);
        assertTrue(repelFrame.x[0]>1.0,"repulsion should push away from the field center");

        var vortex=document();simulation(vortex).add("force_fields",JsonParser.parseString("""
                [{"type":"VORTEX","position":[0,0,0],"axis":[0,1,0],"radius":4,"strength":10}]
                """));
        vortex.getAsJsonArray("components").get(0).getAsJsonObject().add("offset",JsonParser.parseString("[2,0,0]"));
        var vortexEffect=CoreEffectInstance.start(VdfLoader.load(vortex.toString()));vortexEffect.advance(0.5);
        var vortexFrame=vortexEffect.newParticleFrameBuffer();vortexEffect.snapshotParticlesInto(vortexFrame);
        assertTrue(Math.abs(vortexFrame.z[0])>1e-4,"vortex force should turn motion around its axis");
    }

    @Test void windAndCurlTurbulenceDriveParticlesDeterministically() {
        var wind=document();simulation(wind).add("force_fields",JsonParser.parseString("""
                [{"type":"WIND","position":[0,0,0],"axis":[1,0,0],"radius":5,"strength":6}]
                """));
        var windDefinition=VdfLoader.load(wind.toString());
        assertEquals(13,JsonParser.parseString(CoreCompiler.toIrJson(windDefinition)).getAsJsonObject().get("irVersion").getAsInt());
        var legacyTarget=CoreCompiler.loadCapabilities("""
                {"target":"ir12","nativePathKinds":["LINEAR"],"spaces":["WORLD"],"geometryKinds":["BILLBOARD"],
                 "propertyDrivers":[],"phaseTransitions":true,"terminalPoseHandoff":true,"irVersion":12,"particleSimulation":true}
                """);
        assertTrue(CoreCompiler.analyze(windDefinition,legacyTarget).stream().anyMatch(entry->entry.feature().equals("ir:v13")));
        var windEffect=CoreEffectInstance.start(windDefinition);windEffect.advance(0.5);
        var windFrame=windEffect.newParticleFrameBuffer();windEffect.snapshotParticlesInto(windFrame);
        assertTrue(windFrame.x[0]>0.1&&windFrame.velocityX[0]>0.5,
                "wind should accelerate particles along its axis, including at the field center");

        var turbulence=document();simulation(turbulence).add("force_fields",JsonParser.parseString("""
                [{"type":"TURBULENCE","position":[0,0,0],"radius":5,"strength":8,"frequency":0.7,"temporal_speed":1.2,"seed":91}]
                """));
        var definition=VdfLoader.load(turbulence.toString());
        var whole=CoreEffectInstance.start(definition);var split=CoreEffectInstance.start(definition);
        whole.advance(0.5);split.advance(0.2);split.advance(0.3);
        var wholeFrame=whole.newParticleFrameBuffer();var splitFrame=split.newParticleFrameBuffer();
        whole.snapshotParticlesInto(wholeFrame);split.snapshotParticlesInto(splitFrame);
        assertEquals(wholeFrame.x[0],splitFrame.x[0],1e-10);
        assertEquals(wholeFrame.y[0],splitFrame.y[0],1e-10);
        assertEquals(wholeFrame.z[0],splitFrame.z[0],1e-10);
        assertTrue(Math.sqrt(wholeFrame.velocityX[0]*wholeFrame.velocityX[0]
                        +wholeFrame.velocityY[0]*wholeFrame.velocityY[0]
                        +wholeFrame.velocityZ[0]*wholeFrame.velocityZ[0])>0.1,
                "curl turbulence should create a nonzero, evolving acceleration at the field center");
    }

    @Test void timelineSeeksFromCheckpointsAndBranchesFromTheSelectedTime() {
        var doc=document();
        doc.add("parameters",JsonParser.parseString("""
                {"speed":{"default":1,"min":0,"max":10,"mutability":"RUNTIME"}}
                """));
        motion(doc).add("velocity",JsonParser.parseString("[{\"parameter\":\"speed\"},0,0]"));
        var definition=VdfLoader.load(doc.toString());
        var effect=CoreEffectInstance.start(definition);var timeline=new CorePlaybackTimeline(effect,2);
        timeline.advance(0.5);timeline.updateParameters(java.util.Map.of("speed",3.0));timeline.advance(0.5);
        assertEquals(1.0,timeline.durationSeconds(),1e-12);assertEquals(2,timeline.checkpointCount());
        timeline.seekTo(0.25);assertEquals(0.25,timeline.cursorSeconds(),1e-12);
        timeline.seekTo(1.0);assertEquals(1.0,effect.snapshot().effectTimeSeconds(),1e-12);
        var finalFrame=effect.newParticleFrameBuffer();effect.snapshotParticlesInto(finalFrame);
        assertEquals(2,finalFrame.count);

        timeline.seekTo(0.25);timeline.updateParameters(java.util.Map.of("speed",4.0));timeline.advance(0.25);
        assertEquals(0.5,timeline.durationSeconds(),1e-12);
        timeline.seekTo(0.5);assertEquals(0.5,effect.snapshot().effectTimeSeconds(),1e-12);
    }
}
