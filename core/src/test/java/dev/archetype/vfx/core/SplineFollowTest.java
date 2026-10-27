package dev.archetype.vfx.core;

import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SplineFollowTest {
    static String document(double rate,String mode) {
        return SplineSpawnTest.json().replace("\"jitter\":0","\"jitter\":0,\"follow\":{\"cycles_per_second\":"+rate+",\"end_mode\":\""+mode+"\"}");
    }
    @Test void straightMotionHasKnownSpeedAndClampsBothEnds() {
        for(double rate:new double[]{.2,-.2}) {
            var a=CoreEffectInstance.start(VdfLoader.load(document(rate,"CLAMP")));
            a.advance(.5);var f=a.newParticleFrameBuffer();a.snapshotParticlesInto(f);
            for(int i=0;i<f.count;i++) {
                double raw=(f.spawnIndices[i]+.5)/10+rate*.5;
                assertEquals(10*Math.clamp(raw,0,1),f.z[i],1e-12);
                assertEquals(raw<=0||raw>=1?0:rate*10,f.velocityZ[i],2e-8);
                assertEquals(0,f.x[i],0);assertEquals(0,f.y[i],0);
            }
        }
    }
    @Test void loopWrapsInBothDirectionsWithoutTeleportVelocity() {
        for(double rate:new double[]{2,-2}) {
            var a=CoreEffectInstance.start(VdfLoader.load(document(rate,"LOOP")));
            a.advance(.025);var f=a.newParticleFrameBuffer();a.snapshotParticlesInto(f);
            for(int i=0;i<f.count;i++) {
                double raw=(f.spawnIndices[i]+.5)/10+rate*.025;
                assertEquals(10*(raw-Math.floor(raw)),f.z[i],1e-12);
                assertEquals(rate*10,f.velocityZ[i],2e-8);
            }
        }
    }
    @Test void dynamicSplineReevaluatesEveryLivingParticleAndReplaysExactly() {
        String json=document(.1,"CLAMP").replace("[0,0,10]","[0,0,{\"add\":[10,{\"time\":\"EFFECT_TIME\"}]}]");
        var a=CoreEffectInstance.start(VdfLoader.load(json));var b=CoreEffectInstance.start(VdfLoader.load(json));
        a.advance(.5);b.advance(.2);b.advance(.3);var fa=a.newParticleFrameBuffer();var fb=b.newParticleFrameBuffer();
        a.snapshotParticlesInto(fa);b.snapshotParticlesInto(fb);
        for(int i=0;i<fa.count;i++)assertEquals(10.5*((fa.spawnIndices[i]+.5)/10+.05),fa.z[i],1e-12);
        assertArrayEquals(fa.z,fb.z,0);
        var saved=a.checkpoint();String serialized=a.exportCheckpointJson();a.advance(.5);a.snapshotParticlesInto(fa);
        a.restore(saved);a.advance(.5);a.snapshotParticlesInto(fb);assertArrayEquals(fa.z,fb.z,0);assertArrayEquals(fa.velocityZ,fb.velocityZ,0);
        a.restoreCheckpointJson(serialized);a.advance(.5);a.snapshotParticlesInto(fb);assertArrayEquals(fa.z,fb.z,0);
    }
    @Test void sectionCoordinatesStayFixedWhileProgressAndParametersChange() {
        String json=document(.2,"LOOP").replace("\"jitter\":0","\"jitter\":0,\"section\":\"DISC\",\"radius\":0.3,\"inner_radius\":0.1")
                .replace("\"paths\":[],","\"paths\":[],\"parameters\":{\"len\":{\"default\":10,\"min\":1,\"max\":20,\"mutability\":\"RUNTIME\"}},")
                .replace("[0,0,10]","[0,0,{\"parameter\":\"len\"}]");
        var a=CoreEffectInstance.start(VdfLoader.load(json));var f=a.newParticleFrameBuffer();a.snapshotParticlesInto(f);
        double[] x=f.x.clone(),y=f.y.clone();a.advance(.5);a.updateParameters(Map.of("len",20.));a.snapshotParticlesInto(f);
        assertArrayEquals(x,f.x,0);assertArrayEquals(y,f.y,0);
        for(int i=0;i<f.count;i++) {
            double raw=(f.spawnIndices[i]+.5)/10+.1;
            assertEquals(20*(raw-Math.floor(raw)),f.z[i],1e-12);
            assertTrue(Math.hypot(f.x[i],f.y[i])>=.1&&Math.hypot(f.x[i],f.y[i])<=.3);
        }
    }
    @Test void historicalSamplingIsReadOnlyAndClampsBirthIdentity() {
        var a=CoreEffectInstance.start(VdfLoader.load(document(.2,"CLAMP")));a.advance(.5);
        var f=a.newParticleFrameBuffer();a.snapshotParticlesInto(f);String saved=a.exportCheckpointJson();double[] p=new double[6];
        assertTrue(a.sampleSplineFollowState("c",f.spawnIndices[0],f.phaseVisits[0],.25,p));
        assertEquals(10*((f.spawnIndices[0]+.5)/10+.05),p[2],1e-12);assertEquals(saved,a.exportCheckpointJson());
        assertFalse(a.sampleSplineFollowState("missing",0,1,.25,p));assertFalse(a.sampleSplineFollowState("c",0,1,1,p));
        assertFalse(CoreEffectInstance.start(VdfLoader.load(SplineSpawnTest.json())).sampleSplineFollowState("c",0,1,0,p));
    }
    @Test void phaseExitKeepsMaterialAgeAndUsesCurrentRootPose() {
        var root=JsonParser.parseString(document(.2,"CLAMP")).getAsJsonObject();var composition=root.getAsJsonObject("composition");
        var hold=root.getAsJsonArray("components").get(0).getAsJsonObject().deepCopy();hold.addProperty("id","hold");
        hold.getAsJsonObject("emission").remove("motion");hold.getAsJsonObject("emission").remove("particle_simulation");
        root.getAsJsonArray("components").add(hold);
        composition.add("phases",JsonParser.parseString("""
            [{"id":"main","components":["c"],"completion":{"kind":"ALL_COMPONENTS"}},
             {"id":"after","components":["hold"],"completion":{"kind":"ALL_COMPONENTS"}}]
            """));
        composition.add("transitions",JsonParser.parseString("""
            [{"id":"move","from":"main","to":"after","trigger":{"kind":"SIGNAL","signal":"move"}}]
            """));
        var a=CoreEffectInstance.start(VdfLoader.load(root.toString()));a.advance(.25);var f=a.newParticleFrameBuffer();a.snapshotParticlesInto(f);
        double[] before=f.z.clone();a.signal("move",new CoreEffectInstance.SignalPayload(new Model.Vec3(10,0,0),null,null,null));
        a.snapshotParticlesInto(f);assertArrayEquals(before,f.z,0);
        for(int i=0;i<f.count;i++)assertEquals(10,f.x[i],1e-12);
        String saved=a.exportCheckpointJson();a.advance(.1);a.snapshotParticlesInto(f);double[] expected=f.z.clone();
        a.restoreCheckpointJson(saved);a.advance(.1);a.snapshotParticlesInto(f);assertArrayEquals(expected,f.z,0);
    }
    @Test void corruptedCheckpointIsRejectedBeforeChangingState() {
        var a=CoreEffectInstance.start(VdfLoader.load(document(.2,"LOOP")));a.advance(.5);String saved=a.exportCheckpointJson();
        assertEquals(10,JsonParser.parseString(saved).getAsJsonObject().get("schemaVersion").getAsInt());
        for(String name:new String[]{"particleSplineFractions","particleSplineAngles","particleSplineRadii"}) {
            var root=JsonParser.parseString(saved).getAsJsonObject();root.getAsJsonObject("state").getAsJsonArray(name).set(0,new com.google.gson.JsonPrimitive(1.1));
            String invalid=root.toString();assertThrows(CoreException.class,()->a.restoreCheckpointJson(invalid));assertEquals(saved,a.exportCheckpointJson());
            root=JsonParser.parseString(saved).getAsJsonObject();root.getAsJsonObject("state").remove(name);String broken=root.toString();
            assertThrows(CoreException.class,()->a.restoreCheckpointJson(broken));assertEquals(saved,a.exportCheckpointJson());
        }
        var old=JsonParser.parseString(saved).getAsJsonObject();old.addProperty("schemaVersion",7);old.remove("executionRevision");
        assertThrows(CoreException.class,()->a.restoreCheckpointJson(old.toString()));assertEquals(saved,a.exportCheckpointJson());
        assertEquals(10,JsonParser.parseString(CoreEffectInstance.start(VdfLoader.load(SplineSpawnTest.json())).exportCheckpointJson()).getAsJsonObject().get("schemaVersion").getAsInt());
    }
    @Test void reverseLoopAtBirthSeamHasFiniteVelocity() {
        var a=CoreEffectInstance.start(VdfLoader.load(document(-2,"LOOP")));
        var frame=a.newParticleFrameBuffer();a.snapshotParticlesInto(frame);
        var root=JsonParser.parseString(a.exportCheckpointJson()).getAsJsonObject();
        root.getAsJsonObject("state").getAsJsonArray("particleSplineFractions").set(0,new com.google.gson.JsonPrimitive(0));
        a.restoreCheckpointJson(root.toString());a.snapshotParticlesInto(frame);
        assertEquals(0,frame.z[0],0);assertEquals(-20,frame.velocityZ[0],2e-8);
    }
    @Test void strictSchemaAndIrNegotiationDoNotSilentlyIgnoreIncompatibleMotion() throws Exception {
        String json=document(.2,"CLAMP");var d=VdfLoader.load(json);
        assertEquals(d.components().get("c").emission().motion().spline(),VdfLoader.load(d.toVdfJson()).components().get("c").emission().motion().spline());
        assertEquals(27,JsonParser.parseString(CoreCompiler.toIrJson(d)).getAsJsonObject().get("irVersion").getAsInt());
        var caps=JsonParser.parseString(Files.readString(Path.of("targets/vdf-runrender-0.5.capabilities.json"))).getAsJsonObject();caps.addProperty("irVersion",26);
        assertTrue(CoreCompiler.analyze(d,CoreCompiler.loadCapabilities(caps.toString())).stream().anyMatch(e->e.feature().equals("ir:v27")));
        for(String broken:new String[]{json.replace("\"cycles_per_second\":0.2","\"cycles_per_second\":65"),json.replace("CLAMP","WRONG"),
                json.replace("\"seed\":42","\"seed\":42,\"velocity\":[0,0,1]"),json.replace("\"seed\":42","\"seed\":42,\"acceleration\":[0,1,0]"),
                json.replace("\"seed\":42","\"seed\":42,\"drag\":0.1"),json.replace("\"jitter\":0","\"jitter\":0,\"tangent_speed\":1"),
                json.replace("\"simulation_space\":\"WORLD\"","\"simulation_space\":\"WORLD\",\"force_fields\":[{\"type\":\"WIND\"}]"),
                json.replace("\"simulation_space\":\"WORLD\"","\"simulation_space\":\"WORLD\",\"collision_response\":{\"mode\":\"BOUNCE\"}"),
                json.replace("\"simulation_space\":\"WORLD\"","\"simulation_space\":\"WORLD\",\"inherit_emitter_velocity\":true"),
                json.replace("\"simulation_space\":\"WORLD\"","\"simulation_space\":\"WORLD\",\"trail\":{}"),
                json.replace("\"simulation_space\":\"WORLD\"","\"simulation_space\":\"LOCAL\"")})
            assertThrows(CoreException.class,()->VdfLoader.load(broken));
        assertEquals(25,JsonParser.parseString(CoreCompiler.toIrJson(VdfLoader.load(SplineSpawnTest.json()))).getAsJsonObject().get("irVersion").getAsInt());
    }
}
