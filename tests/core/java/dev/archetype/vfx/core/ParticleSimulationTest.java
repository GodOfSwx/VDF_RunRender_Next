package dev.archetype.vfx.core;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ParticleSimulationTest {
    private static String vdf(int burst, double rate, int capacity, String overflow, String shape) {
        return """
                {
                  "vdf_version":1,"id":"particle_sim_test","paths":[],
                  "geometries":[{"id":"g","kind":"BILLBOARD","width":1,"height":1}],
                  "materials":[{"id":"m","color":[1,1,1,1],"blend":"ADDITIVE","lighting":"FULLBRIGHT"}],
                  "components":[{"id":"emitter","role":"CORE","geometry":"g","material":"m","activation_seconds":0,
                    "emission":{"burst_count":%d,"rate_per_second":%s,"element_lifetime_seconds":2,
                      "motion":{"spawn_shape":"%s","dimensions":[2,2,2],"velocity":[1,0,0],"velocity_variation":[0,0,0],"acceleration":[0,-1,0],"drag":0.5,"seed":42},
                      "particle_simulation":{"capacity":%d,"overflow":"%s",
                        "size_over_life":[[0,2],[1,0]],"opacity_over_life":[[0,1],[1,0]],
                        "color_over_life":[{"time":0,"color":[1,0,0,1]},{"time":1,"color":[0,0,1,0]}]}},"drivers":[]}],
                  "composition":{"initial_phase":"main","phases":[{"id":"main","components":["emitter"],"completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}
                }
                """.formatted(burst, rate, shape, capacity, overflow);
    }

    private static String flipbookVdf(String mode, boolean randomStart, boolean interpolate) {
        var doc=JsonParser.parseString(vdf(4,0,8,"DROP_OLDEST","POINT")).getAsJsonObject();
        var material=doc.getAsJsonArray("materials").get(0).getAsJsonObject();
        material.add("surface",JsonParser.parseString("""
                {"flipbook":{"columns":2,"rows":2,"fps":4,"interpolate_frames":%s}}
                """.formatted(interpolate)));
        var simulation=doc.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("emission")
                .getAsJsonObject("particle_simulation");
        simulation.add("flipbook",JsonParser.parseString("""
                {"mode":"%s","random_start":%s}
                """.formatted(mode,randomStart)));
        return doc.toString();
    }

    @Test void burstAndRateProduceDeterministicPerParticleMotion() {
        var definition=VdfLoader.load(vdf(2,2,8,"DROP_OLDEST","POINT"));
        assertEquals(Model.DEFAULT_PARTICLE_TYPE_ID,
                definition.components().get("emitter").emission().motion().particleType());
        var directMotion = new Model.ParticleMotion(Model.SpawnShape.POINT, Model.Vec3.ZERO,
                Model.Vec3.ZERO, Model.Vec3.ZERO, Model.Vec3.ZERO, 0.0, 42L);
        assertEquals(Model.DEFAULT_PARTICLE_TYPE_ID, directMotion.particleType());
        var whole=CoreEffectInstance.start(definition);
        var split=CoreEffectInstance.start(definition);
        var a=whole.newParticleFrameBuffer(); var b=split.newParticleFrameBuffer();
        whole.snapshotParticlesInto(a); split.snapshotParticlesInto(b);
        assertEquals(2,a.count);
        assertArrayEquals(new long[]{0,1}, java.util.Arrays.copyOf(a.spawnIndices,a.count));
        assertEquals(1.0,a.colorR[0],1e-6); assertEquals(0.0,a.colorB[0],1e-6);

        whole.advance(0.5);
        split.advance(0.1); split.advance(0.15); split.advance(0.25);
        whole.snapshotParticlesInto(a); split.snapshotParticlesInto(b);
        assertEquals(3,a.count); assertEquals(a.count,b.count);
        for (int i=0;i<a.count;i++) {
            assertEquals(a.spawnIndices[i],b.spawnIndices[i]);
            assertEquals(a.age[i],b.age[i],1e-9);
            assertEquals(a.x[i],b.x[i],1e-9);
            assertEquals(a.y[i],b.y[i],1e-9);
            assertEquals(a.velocityX[i],b.velocityX[i],1e-9);
        }
        int oldest=0;
        for (int i=1;i<a.count;i++) if (a.spawnIndices[i]<a.spawnIndices[oldest]) oldest=i;
        assertEquals((1-Math.exp(-0.25))/0.5,a.x[oldest],1e-8);
        assertEquals(Math.exp(-0.25),a.velocityX[oldest],1e-8);
        assertTrue(a.size[oldest]<2.0&&a.size[oldest]>1.0);
        assertTrue(a.opacity[oldest]<1.0&&a.opacity[oldest]>0.5);
        assertTrue(a.colorB[oldest]>0.0&&a.colorR[oldest]<1.0);
    }

    @Test void runtimeParameterCannotChangeAllocatedParticleCapacity() {
        var doc=JsonParser.parseString(vdf(2,0,2,"DROP_OLDEST","POINT")).getAsJsonObject();
        doc.add("parameters",JsonParser.parseString("""
                {"capacity_param":{"default":2,"min":1,"max":8,"mutability":"RUNTIME"}}
                """));
        var simulation=doc.getAsJsonArray("components").get(0).getAsJsonObject()
                .getAsJsonObject("emission").getAsJsonObject("particle_simulation");
        simulation.add("capacity",JsonParser.parseString("{\"parameter\":\"capacity_param\"}"));

        var definition=VdfLoader.load(doc.toString());
        var instance=CoreEffectInstance.start(definition);
        var beforeValues=instance.parameterValues();
        var beforeParticles=instance.newParticleFrameBuffer();
        instance.snapshotParticlesInto(beforeParticles);
        long beforeVersion=instance.parameterVersion();

        CoreException error=assertThrows(CoreException.class,()->
                instance.updateParameters(java.util.Map.of("capacity_param",4.0)));

        assertEquals("CORE_PARAMETER_REBUILD_REQUIRED",error.code());
        assertSame(definition,instance.definition());
        assertEquals(beforeVersion,instance.parameterVersion());
        assertArrayEquals(beforeValues,instance.parameterValues(),1e-12);
        var afterParticles=instance.newParticleFrameBuffer();
        instance.snapshotParticlesInto(afterParticles);
        assertEquals(beforeParticles.count,afterParticles.count);
        assertEquals(2,instance.checkpoint().particleSlotCapacity());

        var trailDoc=JsonParser.parseString(vdf(2,0,2,"DROP_OLDEST","POINT")).getAsJsonObject();
        trailDoc.add("parameters",JsonParser.parseString("""
                {"trail_points":{"default":2,"min":2,"max":8,"mutability":"RUNTIME"}}
                """));
        var trailSimulation=trailDoc.getAsJsonArray("components").get(0).getAsJsonObject()
                .getAsJsonObject("emission").getAsJsonObject("particle_simulation");
        trailSimulation.add("trail",JsonParser.parseString("""
                {"lifetime_seconds":0.1,"sample_spacing_seconds":0.1,"max_points":{"parameter":"trail_points"}}
                """));
        var trailDefinition=VdfLoader.load(trailDoc.toString());
        var trailInstance=CoreEffectInstance.start(trailDefinition);
        CoreException trailError=assertThrows(CoreException.class,()->
                trailInstance.updateParameters(java.util.Map.of("trail_points",5.0)));
        assertEquals("CORE_PARAMETER_REBUILD_REQUIRED",trailError.code());
        assertSame(trailDefinition,trailInstance.definition());
        assertEquals(2,trailInstance.checkpoint().particleSlotCapacity());
    }

    @Test void perInstanceParticleSeedsVaryInstancesWithoutChangingDefaultSequence() {
        var definition=VdfLoader.load(vdf(8,0,8,"DROP_OLDEST","SPHERE"));
        var legacy=CoreEffectInstance.start(definition);
        var explicitZero=CoreEffectInstance.start(definition); explicitZero.setParticleRandomSeed(0L);
        var first=CoreEffectInstance.start(definition); first.setParticleRandomSeed(1234L);
        var repeat=CoreEffectInstance.start(definition); repeat.setParticleRandomSeed(1234L);
        var different=CoreEffectInstance.start(definition); different.setParticleRandomSeed(5678L);
        var a=legacy.newParticleFrameBuffer(); var b=explicitZero.newParticleFrameBuffer();
        var c=first.newParticleFrameBuffer(); var d=repeat.newParticleFrameBuffer(); var e=different.newParticleFrameBuffer();
        legacy.snapshotParticlesInto(a); explicitZero.snapshotParticlesInto(b);
        first.snapshotParticlesInto(c); repeat.snapshotParticlesInto(d); different.snapshotParticlesInto(e);
        assertEquals(0L,legacy.particleRandomSeed());
        assertArrayEquals(java.util.Arrays.copyOf(a.x,a.count),java.util.Arrays.copyOf(b.x,b.count),1e-12);
        boolean distinct=false;
        for(int i=0;i<a.count;i++) {
            assertEquals(c.x[i],d.x[i],1e-12); assertEquals(c.y[i],d.y[i],1e-12); assertEquals(c.z[i],d.z[i],1e-12);
            if(Math.abs(c.x[i]-e.x[i])>1e-12||Math.abs(c.y[i]-e.y[i])>1e-12||Math.abs(c.z[i]-e.z[i])>1e-12)distinct=true;
        }
        assertTrue(distinct,"different instance seeds should produce different spawn samples");
    }

    @Test void particleRotationAndSpinAreDeterministicAndRequireIrV7() {
        var doc=JsonParser.parseString(vdf(4,0,8,"DROP_OLDEST","POINT")).getAsJsonObject();
        var motion=doc.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("emission").getAsJsonObject("motion");
        motion.addProperty("initial_rotation_radians",0.25);
        motion.addProperty("angular_velocity_radians_per_second",-2.0);
        var definition=VdfLoader.load(doc.toString());
        var ir=JsonParser.parseString(CoreCompiler.toIrJson(definition)).getAsJsonObject();
        assertEquals(7,ir.get("irVersion").getAsInt());
        assertEquals(0.25,ir.getAsJsonObject("components").getAsJsonObject("emitter")
                .getAsJsonObject("emission").getAsJsonObject("motion").get("initialRotationRadians").getAsDouble(),1e-12);
        var v6=CoreCompiler.loadCapabilities("""
                {"target":"v6","nativePathKinds":["LINEAR"],"spaces":["WORLD"],"geometryKinds":["BILLBOARD"],
                 "propertyDrivers":[],"phaseTransitions":true,"terminalPoseHandoff":true,"irVersion":6,"particleSimulation":true}
                """);
        assertTrue(CoreCompiler.analyze(definition,v6).stream().anyMatch(e->e.feature().equals("ir:v7")&&e.status().equals("UNSUPPORTED")));
        var v7=CoreCompiler.loadCapabilities("""
                {"target":"v7","nativePathKinds":["LINEAR"],"spaces":["WORLD"],"geometryKinds":["BILLBOARD"],
                 "propertyDrivers":[],"phaseTransitions":true,"terminalPoseHandoff":true,"irVersion":7,"particleSimulation":true}
                """);
        assertFalse(CoreCompiler.analyze(definition,v7).stream().anyMatch(e->e.feature().equals("ir:v7")));

        var effect=CoreEffectInstance.start(definition); var particles=effect.newParticleFrameBuffer();
        effect.snapshotParticlesInto(particles);
        assertEquals(4,particles.count);
        for(int i=0;i<particles.count;i++)assertEquals(0.25,particles.rotationRadians[i],1e-12);
        effect.advance(0.5); effect.snapshotParticlesInto(particles);
        for(int i=0;i<particles.count;i++)assertEquals(-0.75,particles.rotationRadians[i],1e-12);

        motion.addProperty("initial_rotation_variation_radians",1.0);
        motion.addProperty("angular_velocity_variation_radians_per_second",0.5);
        var varied=VdfLoader.load(doc.toString());
        var one=CoreEffectInstance.start(varied); one.setParticleRandomSeed(123L);
        var two=CoreEffectInstance.start(varied); two.setParticleRandomSeed(123L);
        var three=CoreEffectInstance.start(varied); three.setParticleRandomSeed(124L);
        var oneFrame=one.newParticleFrameBuffer(); var twoFrame=two.newParticleFrameBuffer(); var threeFrame=three.newParticleFrameBuffer();
        one.advance(0.5); two.advance(0.5); three.advance(0.5);
        one.snapshotParticlesInto(oneFrame); two.snapshotParticlesInto(twoFrame); three.snapshotParticlesInto(threeFrame);
        boolean differentSpin=false;
        for(int i=0;i<oneFrame.count;i++)assertEquals(oneFrame.rotationRadians[i],twoFrame.rotationRadians[i],1e-12);
        for(int i=0;i<oneFrame.count;i++)if(Math.abs(oneFrame.rotationRadians[i]-threeFrame.rotationRadians[i])>1e-12)differentSpin=true;
        assertTrue(differentSpin,"different instance seeds should vary particle spin");
    }

    @Test void particleFlipbookFollowsAgeInterpolatesAndRequiresIrV8() {
        var authored=JsonParser.parseString(flipbookVdf("LOOP",false,true)).getAsJsonObject();
        var material=authored.getAsJsonArray("materials").get(0).getAsJsonObject();
        material.remove("surface");
        var missingAtlas=assertThrows(CoreException.class,()->VdfLoader.load(authored.toString()));
        assertEquals("CORE_PARTICLE_FLIPBOOK",missingAtlas.code());
        material.add("surface",JsonParser.parseString("""
                {"flipbook":{"columns":2,"rows":2,"fps":4,"interpolate_frames":true}}
                """));
        var definition=VdfLoader.load(authored.toString());
        var ir=JsonParser.parseString(CoreCompiler.toIrJson(definition)).getAsJsonObject();
        assertEquals(8,ir.get("irVersion").getAsInt());
        var irFlipbook=ir.getAsJsonObject("components").getAsJsonObject("emitter").getAsJsonObject("emission")
                .getAsJsonObject("particleSimulation").getAsJsonObject("flipbook");
        assertEquals("LOOP",irFlipbook.get("mode").getAsString());
        assertFalse(irFlipbook.get("randomStart").getAsBoolean());

        var v7=CoreCompiler.loadCapabilities("""
                {"target":"v7","nativePathKinds":["LINEAR"],"spaces":["WORLD"],"geometryKinds":["BILLBOARD"],
                 "propertyDrivers":[],"phaseTransitions":true,"terminalPoseHandoff":true,"irVersion":7,"particleSimulation":true}
                """);
        assertTrue(CoreCompiler.analyze(definition,v7).stream().anyMatch(e->e.feature().equals("ir:v8")&&e.status().equals("UNSUPPORTED")));
        var v8=CoreCompiler.loadCapabilities("""
                {"target":"v8","nativePathKinds":["LINEAR"],"spaces":["WORLD"],"geometryKinds":["BILLBOARD"],
                 "propertyDrivers":[],"phaseTransitions":true,"terminalPoseHandoff":true,"irVersion":8,"particleSimulation":true}
                """);
        assertFalse(CoreCompiler.analyze(definition,v8).stream().anyMatch(e->e.feature().equals("ir:v8")));

        var effect=CoreEffectInstance.start(definition);
        var particles=effect.newParticleFrameBuffer();
        effect.snapshotParticlesInto(particles);
        assertEquals(4,particles.count);
        for(int i=0;i<particles.count;i++) {
            assertEquals(0,particles.flipbookFrame[i]);
            assertEquals(1,particles.flipbookNextFrame[i]);
            assertEquals(0.0,particles.flipbookBlend[i],1e-12);
        }
        effect.advance(0.125); effect.snapshotParticlesInto(particles);
        for(int i=0;i<particles.count;i++) {
            assertEquals(0,particles.flipbookFrame[i]);
            assertEquals(1,particles.flipbookNextFrame[i]);
            assertEquals(0.5,particles.flipbookBlend[i],1e-12);
        }
        effect.advance(0.875); effect.snapshotParticlesInto(particles);
        for(int i=0;i<particles.count;i++) {
            assertEquals(0,particles.flipbookFrame[i]);
            assertEquals(1,particles.flipbookNextFrame[i]);
            assertEquals(0.0,particles.flipbookBlend[i],1e-12);
        }

        var hold=CoreEffectInstance.start(VdfLoader.load(flipbookVdf("HOLD_LAST",false,true)));
        var held=hold.newParticleFrameBuffer(); hold.advance(1.25); hold.snapshotParticlesInto(held);
        for(int i=0;i<held.count;i++) {
            assertEquals(3,held.flipbookFrame[i]);
            assertEquals(3,held.flipbookNextFrame[i]);
            assertEquals(0.0,held.flipbookBlend[i],1e-12);
        }

        var noInterpolation=CoreEffectInstance.start(VdfLoader.load(flipbookVdf("LOOP",false,false)));
        var stepped=noInterpolation.newParticleFrameBuffer(); noInterpolation.advance(0.125); noInterpolation.snapshotParticlesInto(stepped);
        for(int i=0;i<stepped.count;i++) {
            assertEquals(0,stepped.flipbookFrame[i]);
            assertEquals(0,stepped.flipbookNextFrame[i]);
            assertEquals(0.0,stepped.flipbookBlend[i],1e-12);
        }
    }

    @Test void randomFlipbookStartIsPerParticleSeededAndRepeatable() {
        var doc=JsonParser.parseString(flipbookVdf("LOOP",true,false)).getAsJsonObject();
        var simulation=doc.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("emission")
                .getAsJsonObject("particle_simulation");
        simulation.addProperty("capacity",32);
        var definition=VdfLoader.load(doc.toString());
        var first=CoreEffectInstance.start(definition); first.setParticleRandomSeed(1991);
        var repeat=CoreEffectInstance.start(definition); repeat.setParticleRandomSeed(1991);
        var different=CoreEffectInstance.start(definition); different.setParticleRandomSeed(1992);
        var a=first.newParticleFrameBuffer(); var b=repeat.newParticleFrameBuffer(); var c=different.newParticleFrameBuffer();
        first.snapshotParticlesInto(a); repeat.snapshotParticlesInto(b); different.snapshotParticlesInto(c);
        assertEquals(4,a.count);
        boolean hasDifferentStarts=false;
        for(int i=0;i<a.count;i++) {
            assertEquals(a.flipbookFrame[i],b.flipbookFrame[i]);
            assertEquals(a.flipbookFrame[i],a.flipbookNextFrame[i]);
            if(a.flipbookFrame[i]!=c.flipbookFrame[i])hasDifferentStarts=true;
        }
        assertTrue(hasDifferentStarts,"a different instance seed should change at least one particle's start frame");
    }

    @Test void overLifeCurvesSelectInterpolationWithoutChangingLegacyDefaults() {
        var constantCurve=new Model.ScalarCurve(java.util.List.of(
                new Model.ScalarKey(0.0,0.0),new Model.ScalarKey(0.5,1.0),new Model.ScalarKey(1.0,0.25)),
                Model.Interpolation.CONSTANT,null);
        assertEquals(0.0,constantCurve.sample(0.499f),1e-6);
        assertEquals(1.0,constantCurve.sample(0.5f),1e-6,"step curves switch to the new value exactly at a key");
        assertEquals(0.25,constantCurve.sample(1.0f),1e-6);
        var constantGradient=new Model.ColorGradient(java.util.List.of(
                new Model.GradientKey(0.0,0,0,0,1),new Model.GradientKey(0.5,1,0.5,0,0.5)),
                Model.Interpolation.CONSTANT,null);
        float[] steppedColor=new float[4]; constantGradient.sample(0.5f,steppedColor,0);
        assertArrayEquals(new float[]{1,0.5f,0,0.5f},steppedColor,1e-6f);

        var malformed=JsonParser.parseString(vdf(1,0,8,"DROP_OLDEST","POINT")).getAsJsonObject();
        malformed.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("emission")
                .getAsJsonObject("particle_simulation").add("size_over_life",JsonParser.parseString("{\"interpolation\":\"EASE_IN\"}"));
        var curveError=assertThrows(CoreException.class,()->VdfLoader.load(malformed.toString()));
        assertEquals("CORE_CURVE_INTERPOLATION",curveError.code());

        var doc=JsonParser.parseString(vdf(1,0,8,"DROP_OLDEST","POINT")).getAsJsonObject();
        var simulation=doc.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("emission")
                .getAsJsonObject("particle_simulation");
        simulation.addProperty("particle_lifetime_seconds",1.0);
        simulation.add("size_over_life",JsonParser.parseString("""
                {"interpolation":"EASE_IN","keys":[[0,0],[1,1]]}
                """));
        simulation.add("opacity_over_life",JsonParser.parseString("""
                {"interpolation":"CONSTANT","keys":[[0,1],[1,0]]}
                """));
        simulation.add("color_over_life",JsonParser.parseString("""
                {"interpolation":"EASE_OUT","keys":[
                  {"time":0,"color":[0,0,0,1]},
                  {"time":1,"color":[1,1,1,0]}
                ]}
                """));
        var definition=VdfLoader.load(doc.toString());
        var spec=definition.components().get("emitter").emission().particleSimulation();
        assertEquals(Model.Interpolation.EASE_IN,spec.sizeOverLife().interpolation());
        assertEquals(Model.Interpolation.CONSTANT,spec.opacityOverLife().interpolation());
        assertEquals(Model.Interpolation.EASE_OUT,spec.colorOverLife().interpolation());
        assertEquals(9,JsonParser.parseString(CoreCompiler.toIrJson(definition)).getAsJsonObject().get("irVersion").getAsInt());

        var v8=CoreCompiler.loadCapabilities("""
                {"target":"v8","nativePathKinds":["LINEAR"],"spaces":["WORLD"],"geometryKinds":["BILLBOARD"],
                 "propertyDrivers":[],"phaseTransitions":true,"terminalPoseHandoff":true,"irVersion":8,"particleSimulation":true}
                """);
        assertTrue(CoreCompiler.analyze(definition,v8).stream().anyMatch(e->e.feature().equals("ir:v9")&&e.status().equals("UNSUPPORTED")));
        var v9=CoreCompiler.loadCapabilities("""
                {"target":"v9","nativePathKinds":["LINEAR"],"spaces":["WORLD"],"geometryKinds":["BILLBOARD"],
                 "propertyDrivers":[],"phaseTransitions":true,"terminalPoseHandoff":true,"irVersion":9,"particleSimulation":true}
                """);
        assertFalse(CoreCompiler.analyze(definition,v9).stream().anyMatch(e->e.feature().equals("ir:v9")));

        var effect=CoreEffectInstance.start(definition); effect.advance(0.5);
        var particles=effect.newParticleFrameBuffer(); effect.snapshotParticlesInto(particles);
        assertEquals(1,particles.count);
        assertEquals(0.25,particles.size[0],0.025);
        assertEquals(1.0,particles.opacity[0],0.01,"CONSTANT holds the first key until the next key time");
        assertEquals(0.75,particles.colorR[0],0.025);
        assertEquals(0.25,particles.colorA[0],0.025);

        var legacy=VdfLoader.load(vdf(1,0,8,"DROP_OLDEST","POINT"));
        var legacySpec=legacy.components().get("emitter").emission().particleSimulation();
        assertEquals(Model.Interpolation.SMOOTH_STEP,legacySpec.sizeOverLife().interpolation());
        assertEquals(Model.Interpolation.SMOOTH_STEP,legacySpec.opacityOverLife().interpolation());
        assertEquals(Model.Interpolation.LINEAR,legacySpec.colorOverLife().interpolation());
        assertFalse(CoreCompiler.analyze(legacy,v8).stream().anyMatch(e->e.feature().equals("ir:v9")));
    }

    @Test void boundedPoolsApplyTheDeclaredOverflowPolicy() {
        var oldest=CoreEffectInstance.start(VdfLoader.load(vdf(4,0,2,"DROP_OLDEST","BOX")));
        var oldBuffer=oldest.newParticleFrameBuffer(); oldest.snapshotParticlesInto(oldBuffer);
        assertEquals(2,oldBuffer.count); assertEquals(2,oldBuffer.droppedCount);
        assertArrayEquals(new long[]{2,3},java.util.Arrays.copyOf(oldBuffer.spawnIndices,oldBuffer.count));

        var newest=CoreEffectInstance.start(VdfLoader.load(vdf(4,0,2,"DROP_NEWEST","SPHERE")));
        var newBuffer=newest.newParticleFrameBuffer(); newest.snapshotParticlesInto(newBuffer);
        assertEquals(2,newBuffer.count); assertEquals(2,newBuffer.droppedCount);
        assertArrayEquals(new long[]{0,1},java.util.Arrays.copyOf(newBuffer.spawnIndices,newBuffer.count));
        for (int i=0;i<newBuffer.count;i++) {
            assertTrue(Math.abs(newBuffer.x[i])<=1.0);
            assertTrue(Math.abs(newBuffer.y[i])<=1.0);
            assertTrue(Math.abs(newBuffer.z[i])<=1.0);
        }
        var repeated=CoreEffectInstance.start(VdfLoader.load(vdf(4,0,2,"DROP_NEWEST","SPHERE")));
        var repeatedBuffer=repeated.newParticleFrameBuffer(); repeated.snapshotParticlesInto(repeatedBuffer);
        for (int i=0;i<newBuffer.count;i++) {
            assertEquals(newBuffer.x[i],repeatedBuffer.x[i],1e-12);
            assertEquals(newBuffer.y[i],repeatedBuffer.y[i],1e-12);
            assertEquals(newBuffer.z[i],repeatedBuffer.z[i],1e-12);
        }
    }

    @Test void simulationIsOptInAndRequiresMotion() {
        var without=JsonParser.parseString(vdf(0,0,2,"DROP_OLDEST","POINT")).getAsJsonObject();
        var emission=without.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("emission");
        emission.remove("particle_simulation");
        var legacy=VdfLoader.load(without.toString());
        assertNull(legacy.components().get("emitter").emission().particleSimulation());

        emission.add("particle_simulation",JsonParser.parseString("{\"capacity\":8}"));
        emission.remove("motion");
        CoreException ex=assertThrows(CoreException.class,()->VdfLoader.load(without.toString()));
        assertEquals("CORE_PARTICLE_SIMULATION",ex.code());
    }

    @Test void simulationUsesIrV3AndOldTargetsAreFlagged() {
        var definition=VdfLoader.load(vdf(1,0,4,"DROP_OLDEST","RING"));
        var ir=JsonParser.parseString(CoreCompiler.toIrJson(definition)).getAsJsonObject();
        assertEquals(3,ir.get("irVersion").getAsInt());
        var target=CoreCompiler.loadCapabilities("""
                {"target":"legacy","nativePathKinds":["LINEAR"],"spaces":["WORLD"],"geometryKinds":["BILLBOARD"],
                 "propertyDrivers":[],"phaseTransitions":true,"terminalPoseHandoff":true,"irVersion":2,"particleMotion":true}
                """);
        var report=CoreCompiler.analyze(definition,target);
        assertTrue(report.stream().anyMatch(e->e.feature().equals("ir:v3")&&e.status().equals("UNSUPPORTED")));
        assertTrue(report.stream().anyMatch(e->e.feature().equals("emission:emitter:particle-simulation")&&e.status().equals("UNSUPPORTED")));
        var supported=CoreCompiler.loadCapabilities("""
                {"target":"particle-v3","nativePathKinds":["LINEAR"],"spaces":["WORLD"],"geometryKinds":["BILLBOARD"],
                 "propertyDrivers":[],"phaseTransitions":true,"terminalPoseHandoff":true,"irVersion":3,"particleMotion":true,"particleSimulation":true}
                """);
        assertFalse(CoreCompiler.analyze(definition,supported).stream().anyMatch(e->e.feature().contains("particle-simulation")||e.feature().equals("ir:v3")));
    }

    @Test void particleTailKeepsThePhaseAliveAndParticlesExpireExactly() {
        var definition=VdfLoader.load(vdf(1,2,8,"DROP_OLDEST","POINT"));
        var instance=CoreEffectInstance.start(definition);
        instance.advance(4.0);
        assertEquals(Model.EffectStatus.COMPLETED,instance.status());
        var particles=instance.newParticleFrameBuffer(); instance.snapshotParticlesInto(particles);
        assertEquals(0,particles.count);
    }

    @Test void parameterUpdateBeforeFirstSnapshotDoesNotLoseBurst() {
        var doc=JsonParser.parseString(vdf(2,0,8,"DROP_OLDEST","POINT")).getAsJsonObject();
        doc.add("parameters",JsonParser.parseString("{\"rate\":{\"default\":0,\"min\":0,\"max\":10,\"mutability\":\"RUNTIME\"}}"));
        var emission=doc.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("emission");
        emission.add("rate_per_second",JsonParser.parseString("{\"parameter\":\"rate\"}"));
        var instance=CoreEffectInstance.start(VdfLoader.load(doc.toString()));
        instance.updateParameters(java.util.Map.of("rate",1.0));
        var particles=instance.newParticleFrameBuffer(); instance.snapshotParticlesInto(particles);
        assertEquals(2,particles.count);
    }

    @Test void continuousSpawnSamplesTheEmitterPoseAtItsExactBirthTime() {
        var doc=JsonParser.parseString(vdf(0,2,8,"DROP_OLDEST","POINT")).getAsJsonObject();
        doc.getAsJsonArray("paths").add(JsonParser.parseString("{\"id\":\"travel\",\"kind\":\"LINEAR\",\"space\":\"WORLD\",\"start\":[0,0,0],\"end\":[10,0,0]}"));
        doc.getAsJsonArray("components").get(0).getAsJsonObject().addProperty("path","travel");
        var instance=CoreEffectInstance.start(VdfLoader.load(doc.toString()));
        instance.advance(0.5);
        var particles=instance.newParticleFrameBuffer(); instance.snapshotParticlesInto(particles);
        assertEquals(1,particles.count);
        assertEquals(2.5,particles.x[0],1e-6);
    }

    @Test void reusableParticleHotPathAllocatesNoHeapMemory() {
        var doc=JsonParser.parseString(vdf(1,0,8,"DROP_OLDEST","POINT")).getAsJsonObject();
        var emission=doc.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("emission");
        emission.addProperty("element_lifetime_seconds",1000);
        var simulation=emission.getAsJsonObject("particle_simulation");
        simulation.addProperty("particle_lifetime_seconds",1000);
        simulation.add("sub_emitters",JsonParser.parseString("""
                {"on_distance_step":{"id":"distance_event","distance":0.25},
                 "on_speed_below":{"id":"slow_event","threshold":2}}
                """));
        var instance=CoreEffectInstance.start(VdfLoader.load(doc.toString()));
        instance.newParticleEventBuffer();
        var frame=instance.newParticleFrameBuffer();
        var bean=(com.sun.management.ThreadMXBean)java.lang.management.ManagementFactory.getThreadMXBean();
        org.junit.jupiter.api.Assumptions.assumeTrue(bean.isThreadAllocatedMemorySupported(),
                "Thread allocation tracking is unavailable");
        bean.setThreadAllocatedMemoryEnabled(true);
        for(int i=0;i<12000;i++){instance.advance(0.001);instance.snapshotParticlesInto(frame);}
        long id=Thread.currentThread().threadId(),start=bean.getThreadAllocatedBytes(id);
        for(int i=0;i<20000;i++){instance.advance(0.001);instance.snapshotParticlesInto(frame);}
        assertEquals(0L,bean.getThreadAllocatedBytes(id)-start,"advance + particle-buffer snapshot must not allocate after warmup");
    }

    @Test void emissionRateDriverIsIntegratedToFindBirthTime() {
        var doc=JsonParser.parseString(vdf(0,0,8,"DROP_OLDEST","POINT")).getAsJsonObject();
        var component=doc.getAsJsonArray("components").get(0).getAsJsonObject();
        component.add("drivers",JsonParser.parseString("""
                [{"property":"emission.rate","clock":"ELEMENT_AGE","interpolation":"LINEAR",
                  "scalar_keys":[{"time":0,"value":0},{"time":2,"value":4}]}]
                """));
        var instance=CoreEffectInstance.start(VdfLoader.load(doc.toString()));
        instance.advance(1.25);
        var particles=instance.newParticleFrameBuffer(); instance.snapshotParticlesInto(particles);
        assertEquals(1,particles.count);
        assertEquals(0.25,particles.age[0],1e-6);
    }

    @Test void v4SpawnDistributionsStayInsideTheirDeclaredVolumes() {
        for (String shape : new String[]{"CYLINDER", "DISC", "CONE"}) {
            var doc=JsonParser.parseString(vdf(48,0,48,"DROP_OLDEST",shape)).getAsJsonObject();
            var motion=doc.getAsJsonArray("components").get(0).getAsJsonObject()
                    .getAsJsonObject("emission").getAsJsonObject("motion");
            motion.add("dimensions",JsonParser.parseString("[4,6,8]"));
            motion.add("velocity",JsonParser.parseString("[0,0,0]"));
            motion.add("acceleration",JsonParser.parseString("[0,0,0]"));
            motion.addProperty("drag",0);
            var first=CoreEffectInstance.start(VdfLoader.load(doc.toString()));
            var second=CoreEffectInstance.start(VdfLoader.load(doc.toString()));
            var a=first.newParticleFrameBuffer(); var b=second.newParticleFrameBuffer();
            first.snapshotParticlesInto(a); second.snapshotParticlesInto(b);
            assertEquals(48,a.count,shape);
            for(int i=0;i<a.count;i++) {
                assertEquals(a.x[i],b.x[i],1e-12,shape+" deterministic x");
                assertEquals(a.y[i],b.y[i],1e-12,shape+" deterministic y");
                assertEquals(a.z[i],b.z[i],1e-12,shape+" deterministic z");
                double ellipse=a.x[i]*a.x[i]/4.0+a.z[i]*a.z[i]/16.0;
                if(shape.equals("CYLINDER")) {
                    assertTrue(ellipse<=1.0+1e-12); assertTrue(Math.abs(a.y[i])<=3.0+1e-12);
                } else if(shape.equals("DISC")) {
                    assertTrue(ellipse<=1.0+1e-12); assertEquals(0.0,a.y[i],1e-12);
                } else {
                    double along=(a.y[i]+3.0)/6.0;
                    assertTrue(along>=-1e-12&&along<=1.0+1e-12);
                    assertTrue(ellipse<=(1.0-along)*(1.0-along)+1e-12);
                }
            }
        }
    }

    @Test void radialVelocityAndLifetimeVariationAreStableAndRequireIrV4() {
        var doc=JsonParser.parseString(vdf(16,0,16,"DROP_OLDEST","DISC")).getAsJsonObject();
        var emission=doc.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("emission");
        var motion=emission.getAsJsonObject("motion");
        motion.add("velocity",JsonParser.parseString("[0,0,0]"));
        motion.add("acceleration",JsonParser.parseString("[0,0,0]"));
        motion.addProperty("drag",0);
        motion.addProperty("radial_speed",2.0);
        var simulation=emission.getAsJsonObject("particle_simulation");
        simulation.addProperty("particle_lifetime_seconds",3.0);
        simulation.addProperty("particle_lifetime_variation",0.25);

        var definition=VdfLoader.load(doc.toString());
        var ir=JsonParser.parseString(CoreCompiler.toIrJson(definition)).getAsJsonObject();
        assertEquals(4,ir.get("irVersion").getAsInt());
        var target=CoreCompiler.loadCapabilities("""
                {"target":"v3","nativePathKinds":["LINEAR"],"spaces":["WORLD"],"geometryKinds":["BILLBOARD"],
                 "propertyDrivers":[],"phaseTransitions":true,"terminalPoseHandoff":true,"irVersion":3,"particleMotion":true,"particleSimulation":true}
                """);
        assertTrue(CoreCompiler.analyze(definition,target).stream().anyMatch(e->e.feature().equals("ir:v4")&&e.status().equals("UNSUPPORTED")));
        var instance=CoreEffectInstance.start(definition);
        var particles=instance.newParticleFrameBuffer(); instance.snapshotParticlesInto(particles);
        assertEquals(16,particles.count);
        for(int i=0;i<particles.count;i++) {
            assertEquals(2.0,Math.sqrt(particles.velocityX[i]*particles.velocityX[i]
                    +particles.velocityY[i]*particles.velocityY[i]+particles.velocityZ[i]*particles.velocityZ[i]),1e-10);
            assertTrue(particles.lifetime[i]>=2.25&&particles.lifetime[i]<=3.75);
            assertEquals(0.0,particles.y[i],1e-12);
        }
        var repeated=CoreEffectInstance.start(definition);
        var repeatedParticles=repeated.newParticleFrameBuffer(); repeated.snapshotParticlesInto(repeatedParticles);
        for(int i=0;i<particles.count;i++) {
            assertEquals(particles.lifetime[i],repeatedParticles.lifetime[i],1e-12);
            assertEquals(particles.velocityX[i],repeatedParticles.velocityX[i],1e-12);
        }
        var legacy=JsonParser.parseString(CoreCompiler.toIrJson(VdfLoader.load(vdf(1,0,4,"DROP_OLDEST","POINT")))).getAsJsonObject();
        assertEquals(3,legacy.get("irVersion").getAsInt());
    }

    @Test void checkpointReplaysPlaybackSignalsRetargetsAndLiveParticles() {
        var doc=JsonParser.parseString(vdf(2,4,16,"DROP_OLDEST","SPHERE")).getAsJsonObject();
        doc.add("parameters",JsonParser.parseString("""
                {"rate":{"default":4,"min":0,"max":10,"mutability":"RUNTIME"}}
                """));
        var component=doc.getAsJsonArray("components").get(0).getAsJsonObject();
        component.getAsJsonObject("emission").getAsJsonObject("motion").addProperty("initial_rotation_variation_radians",0.75);
        component.getAsJsonObject("emission").getAsJsonObject("motion").addProperty("angular_velocity_radians_per_second",3.0);
        component.getAsJsonObject("emission").getAsJsonObject("motion").addProperty("angular_velocity_variation_radians_per_second",0.25);
        component.addProperty("path","travel");
        component.getAsJsonObject("emission").add("rate_per_second",JsonParser.parseString("{\"parameter\":\"rate\"}"));
        doc.getAsJsonArray("paths").add(JsonParser.parseString("""
                {"id":"travel","kind":"LINEAR","space":"WORLD","start":[0,0,0],"end":[10,0,0]}
                """));
        var definition=VdfLoader.load(doc.toString());
        var original=CoreEffectInstance.start(definition);
        original.setParticleRandomSeed(987654321L);
        var expectedEvents=original.newParticleEventBuffer();
        original.updateParameters(java.util.Map.of("rate",6.0));
        original.updatePathTarget("emitter",new Model.Vec3(9,1,0));
        original.advance(0.5);
        original.pause();
        original.signal("deferred",new CoreEffectInstance.SignalPayload(new Model.Vec3(2,3,4),Model.Vec3.UP,
                new Model.Vec3(1,0,0),java.util.Map.of("rate",8.0)));
        var checkpoint=original.checkpoint();
        assertEquals("particle_sim_test",checkpoint.definitionId());
        assertEquals("main",checkpoint.phaseId());
        assertEquals(Model.EffectStatus.PAUSED,checkpoint.status());
        assertEquals(1,checkpoint.pendingSignalCount());
        assertEquals(5,checkpoint.pendingParticleEventCount());
        assertEquals(987654321L,original.particleRandomSeed());
        assertEquals(0.5,checkpoint.effectTimeSeconds(),1e-12);

        original.resume(); original.advance(0.5);
        var replay=CoreEffectInstance.start(VdfLoader.load(doc.toString()));
        var actualEvents=replay.newParticleEventBuffer();
        replay.restore(checkpoint);
        assertEquals(987654321L,replay.particleRandomSeed());
        assertEquals(1,replay.pendingSignalCount());
        replay.resume(); replay.advance(0.5);
        assertEquals(original.snapshot(),replay.snapshot());
        var expected=original.newParticleFrameBuffer(); var actual=replay.newParticleFrameBuffer();
        original.snapshotParticlesInto(expected); replay.snapshotParticlesInto(actual);
        assertEquals(expected.count,actual.count);
        assertEquals(expected.droppedCount,actual.droppedCount);
        for(int i=0;i<expected.count;i++) {
            assertEquals(expected.spawnIndices[i],actual.spawnIndices[i]);
            assertEquals(expected.lifetime[i],actual.lifetime[i],1e-12);
            assertEquals(expected.x[i],actual.x[i],1e-12);
            assertEquals(expected.y[i],actual.y[i],1e-12);
            assertEquals(expected.z[i],actual.z[i],1e-12);
            assertEquals(expected.velocityX[i],actual.velocityX[i],1e-12);
            assertEquals(expected.rotationRadians[i],actual.rotationRadians[i],1e-12);
        }
        original.drainParticleEventsInto(expectedEvents); replay.drainParticleEventsInto(actualEvents);
        assertEquals(expectedEvents.count,actualEvents.count);
        assertEquals(expectedEvents.droppedCount,actualEvents.droppedCount);
        for(int i=0;i<expectedEvents.count;i++) {
            assertEquals(expectedEvents.types[i],actualEvents.types[i]);
            assertEquals(expectedEvents.spawnIndices[i],actualEvents.spawnIndices[i]);
            assertEquals(expectedEvents.effectTimes[i],actualEvents.effectTimes[i],1e-12);
            assertEquals(expectedEvents.x[i],actualEvents.x[i],1e-12);
        }

        var incompatible=CoreEffectInstance.start(VdfLoader.load(vdf(3,4,16,"DROP_OLDEST","POINT")));
        var error=assertThrows(CoreException.class,()->incompatible.restore(checkpoint));
        assertEquals("CORE_CHECKPOINT_DEFINITION",error.code());
    }

    @Test void lifecycleEventsCarryExactBirthAndDeathTimesInStableOrder() {
        var doc=JsonParser.parseString(vdf(1,1,8,"DROP_OLDEST","POINT")).getAsJsonObject();
        var simulation=doc.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("emission")
                .getAsJsonObject("particle_simulation");
        simulation.addProperty("particle_lifetime_seconds",0.5);
        var instance=CoreEffectInstance.start(VdfLoader.load(doc.toString()));
        var events=instance.newParticleEventBuffer();
        instance.advance(1.0);
        instance.drainParticleEventsInto(events);
        assertEquals(3,events.count);
        assertEquals(CoreEffectInstance.ParticleEventType.BIRTH,events.types[0]);
        assertEquals(0L,events.spawnIndices[0]); assertEquals(0.0,events.effectTimes[0],1e-12);
        assertEquals(CoreEffectInstance.ParticleEventType.DEATH,events.types[1]);
        assertEquals(0L,events.spawnIndices[1]); assertEquals(0.5,events.effectTimes[1],1e-12);
        assertEquals(0.5,events.ages[1],1e-12); assertEquals(0.5,events.lifetimes[1],1e-12);
        assertEquals(CoreEffectInstance.ParticleEventType.BIRTH,events.types[2]);
        assertEquals(1L,events.spawnIndices[2]); assertEquals(1.0,events.effectTimes[2],1e-12);
    }

    @Test void adapterReportedCollisionJoinsTheSameOrderedEventStream() {
        var instance=CoreEffectInstance.start(VdfLoader.load(vdf(1,0,8,"DROP_OLDEST","POINT")));
        var events=instance.newParticleEventBuffer();
        var particles=instance.newParticleFrameBuffer(); instance.snapshotParticlesInto(particles);
        instance.reportParticleCollision("emitter",particles.spawnIndices[0],particles.phaseVisits[0],
                new Model.Vec3(4,5,6),Model.Vec3.UP);
        instance.drainParticleEventsInto(events);
        assertEquals(2,events.count);
        assertEquals(CoreEffectInstance.ParticleEventType.BIRTH,events.types[0]);
        assertEquals(CoreEffectInstance.ParticleEventType.COLLISION,events.types[1]);
        assertEquals("emitter",events.componentIds[1]);
        assertEquals(0L,events.spawnIndices[1]);
        assertEquals(4.0,events.x[1],1e-12); assertEquals(5.0,events.y[1],1e-12); assertEquals(6.0,events.z[1],1e-12);
        assertEquals(1.0,events.normalY[1],1e-12);
    }

    @Test void subEmitterRoutesAreIncludedInEventsAndRequireIrV5() {
        var doc=JsonParser.parseString(vdf(1,0,8,"DROP_OLDEST","POINT")).getAsJsonObject();
        var simulation=doc.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("emission")
                .getAsJsonObject("particle_simulation");
        simulation.addProperty("particle_lifetime_seconds",0.25);
        simulation.add("sub_emitters",JsonParser.parseString("""
                {"on_birth":"spark_trail","on_death":"smoke_puff","on_collision":"impact_sparks"}
                """));
        var definition=VdfLoader.load(doc.toString());
        var ir=JsonParser.parseString(CoreCompiler.toIrJson(definition)).getAsJsonObject();
        assertEquals(5,ir.get("irVersion").getAsInt());
        var emitterIr=ir.getAsJsonObject("components").getAsJsonObject("emitter");
        assertEquals("spark_trail",emitterIr.getAsJsonObject("emission").getAsJsonObject("particleSimulation")
                .getAsJsonObject("subEmitters").get("onBirth").getAsString());

        var v4=CoreCompiler.loadCapabilities("""
                {"target":"ir4","nativePathKinds":["LINEAR"],"spaces":["WORLD"],"geometryKinds":["BILLBOARD"],
                 "propertyDrivers":[],"phaseTransitions":true,"terminalPoseHandoff":true,"irVersion":4,"particleSimulation":true}
                """);
        assertTrue(CoreCompiler.analyze(definition,v4).stream()
                .anyMatch(e->e.feature().equals("ir:v5")&&e.status().equals("UNSUPPORTED")));
        var v5=CoreCompiler.loadCapabilities("""
                {"target":"ir5","nativePathKinds":["LINEAR"],"spaces":["WORLD"],"geometryKinds":["BILLBOARD"],
                 "propertyDrivers":[],"phaseTransitions":true,"terminalPoseHandoff":true,"irVersion":5,"particleSimulation":true}
                """);
        assertFalse(CoreCompiler.analyze(definition,v5).stream().anyMatch(e->e.feature().equals("ir:v5")));

        var instance=CoreEffectInstance.start(definition);
        var events=instance.newParticleEventBuffer();
        var particles=instance.newParticleFrameBuffer();
        instance.snapshotParticlesInto(particles);
        instance.reportParticleCollision("emitter",particles.spawnIndices[0],particles.phaseVisits[0],
                new Model.Vec3(1,2,3),Model.Vec3.UP);
        instance.advance(0.25);
        instance.drainParticleEventsInto(events);
        assertEquals(3,events.count);
        assertEquals(CoreEffectInstance.ParticleEventType.BIRTH,events.types[0]);
        assertEquals("spark_trail",events.subEmitterIds[0]);
        assertEquals(CoreEffectInstance.ParticleEventType.COLLISION,events.types[1]);
        assertEquals("impact_sparks",events.subEmitterIds[1]);
        assertEquals(CoreEffectInstance.ParticleEventType.DEATH,events.types[2]);
        assertEquals("smoke_puff",events.subEmitterIds[2]);
    }

    @Test void distanceAndSpeedTriggersAreDeterministicAndCheckpointed() {
        var doc=JsonParser.parseString(vdf(1,0,8,"DROP_OLDEST","POINT")).getAsJsonObject();
        var component=doc.getAsJsonArray("components").get(0).getAsJsonObject();
        var motion=component.getAsJsonObject("emission").getAsJsonObject("motion");
        motion.add("velocity",JsonParser.parseString("[4,0,0]"));
        motion.add("acceleration",JsonParser.parseString("[-4,0,0]"));motion.addProperty("drag",0);
        var simulation=component.getAsJsonObject("emission").getAsJsonObject("particle_simulation");
        simulation.addProperty("particle_lifetime_seconds",2);
        simulation.add("sub_emitters",JsonParser.parseString("""
                {"on_distance_step":{"id":"trail_spark","distance":0.25},
                 "on_speed_below":{"id":"slow_burst","threshold":2}}
                """));
        var definition=VdfLoader.load(doc.toString());
        var whole=CoreEffectInstance.start(definition);var events=whole.newParticleEventBuffer();
        whole.advance(1.0);whole.drainParticleEventsInto(events);
        int distanceCount=0;double speedEventTime=Double.NaN;
        for(int i=0;i<events.count;i++) {
            if(events.types[i]==CoreEffectInstance.ParticleEventType.DISTANCE_STEP) {
                distanceCount++;assertEquals("trail_spark",events.subEmitterIds[i]);
                assertEquals(0.25*(distanceCount),events.x[i],0.04);
            }
            if(events.types[i]==CoreEffectInstance.ParticleEventType.SPEED_BELOW) {
                assertTrue(Double.isNaN(speedEventTime),"speed trigger is one-shot");
                speedEventTime=events.effectTimes[i];assertEquals("slow_burst",events.subEmitterIds[i]);
            }
        }
        assertTrue(distanceCount>=7&&distanceCount<=8,"distance triggers follow the traveled path length");
        assertEquals(0.5,speedEventTime,1e-5);

        var split=CoreEffectInstance.start(definition);var splitEvents=split.newParticleEventBuffer();
        for(int tick=0;tick<4;tick++)split.advance(0.25);
        split.drainParticleEventsInto(splitEvents);
        assertEquals(events.count,splitEvents.count,"distance and speed routes survive different frame partitions");
        for(int i=0;i<events.count;i++) {
            assertEquals(events.types[i],splitEvents.types[i]);
            assertEquals(events.subEmitterIds[i],splitEvents.subEmitterIds[i]);
            assertEquals(events.x[i],splitEvents.x[i],1e-7);
            assertEquals(events.effectTimes[i],splitEvents.effectTimes[i],0.005);
        }

        var checkpointed=CoreEffectInstance.start(definition);var first=checkpointed.newParticleEventBuffer();
        checkpointed.advance(0.375);
        String checkpoint=checkpointed.exportCheckpointJson();
        assertTrue(checkpoint.contains("\"schemaVersion\":10"));
        var restored=CoreEffectInstance.start(definition);restored.restoreCheckpointJson(checkpoint);
        checkpointed.advance(0.625);restored.advance(0.625);
        checkpointed.drainParticleEventsInto(first);
        var replay=restored.newParticleEventBuffer();restored.drainParticleEventsInto(replay);
        assertEquals(first.count,replay.count);
        for(int i=0;i<first.count;i++) {
            assertEquals(first.types[i],replay.types[i]);assertEquals(first.subEmitterIds[i],replay.subEmitterIds[i]);
            assertEquals(first.effectTimes[i],replay.effectTimes[i],1e-12);assertEquals(first.x[i],replay.x[i],1e-12);
        }
    }

    @Test void eventQueueIsBoundedAndReportsDestinationCapacityErrorsWithoutDraining() {
        var instance=CoreEffectInstance.start(VdfLoader.load(vdf(8200,0,4096,"DROP_OLDEST","POINT")));
        var tooSmall=instance.newParticleEventBuffer(1);
        var particles=instance.newParticleFrameBuffer(); instance.snapshotParticlesInto(particles);
        assertEquals(4096,particles.count);
        assertEquals(4104,particles.droppedCount);
        assertEquals(8192,instance.pendingParticleEventCount());
        var bufferError=assertThrows(CoreException.class,()->instance.drainParticleEventsInto(tooSmall));
        assertEquals("CORE_BUFFER_SIZE",bufferError.code());
        assertEquals(8192,instance.pendingParticleEventCount());
        var events=instance.newParticleEventBuffer(8192);
        instance.drainParticleEventsInto(events);
        assertEquals(8192,events.count);
        assertEquals(8,events.droppedCount);
    }

    @Test void eventTimelineIsInvariantWhenAdvanceIsSplit() {
        var doc=JsonParser.parseString(vdf(1,4,16,"DROP_OLDEST","POINT")).getAsJsonObject();
        doc.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("emission")
                .getAsJsonObject("particle_simulation").addProperty("particle_lifetime_seconds",0.5);
        var definition=VdfLoader.load(doc.toString());
        var whole=CoreEffectInstance.start(definition); var split=CoreEffectInstance.start(definition);
        var wholeEvents=whole.newParticleEventBuffer(); var splitEvents=split.newParticleEventBuffer();
        whole.advance(1.25);
        split.advance(0.2); split.advance(0.3); split.advance(0.25); split.advance(0.5);
        whole.drainParticleEventsInto(wholeEvents); split.drainParticleEventsInto(splitEvents);
        assertEquals(wholeEvents.count,splitEvents.count);
        for(int i=0;i<wholeEvents.count;i++) {
            assertEquals(wholeEvents.types[i],splitEvents.types[i]);
            assertEquals(wholeEvents.spawnIndices[i],splitEvents.spawnIndices[i]);
            assertEquals(wholeEvents.effectTimes[i],splitEvents.effectTimes[i],1e-9);
            assertEquals(wholeEvents.x[i],splitEvents.x[i],1e-9);
            assertEquals(wholeEvents.y[i],splitEvents.y[i],1e-9);
            assertEquals(wholeEvents.velocityX[i],splitEvents.velocityX[i],1e-9);
        }
    }

    @Test void adapterCollisionResponseRebasesMotionAtExactTimeAndSurvivesCheckpoint() {
        var doc=JsonParser.parseString(vdf(1,0,8,"DROP_OLDEST","POINT")).getAsJsonObject();
        var component=doc.getAsJsonArray("components").get(0).getAsJsonObject();
        var motion=component.getAsJsonObject("emission").getAsJsonObject("motion");
        motion.add("velocity",JsonParser.parseString("[1,2,0]"));
        motion.add("acceleration",JsonParser.parseString("[0,0,0]"));
        motion.addProperty("drag",0);
        component.getAsJsonObject("emission").getAsJsonObject("particle_simulation")
                .add("collision_response",JsonParser.parseString("""
                        {"mode":"BOUNCE","restitution":0.5,"friction":0.25}
                        """));
        var definition=VdfLoader.load(doc.toString());
        var ir=JsonParser.parseString(CoreCompiler.toIrJson(definition)).getAsJsonObject();
        assertEquals(6,ir.get("irVersion").getAsInt());
        assertEquals("BOUNCE",ir.getAsJsonObject("components").getAsJsonObject("emitter")
                .getAsJsonObject("emission").getAsJsonObject("particleSimulation")
                .getAsJsonObject("collisionResponse").get("mode").getAsString());

        var v5=CoreCompiler.loadCapabilities("""
                {"target":"ir5","nativePathKinds":["LINEAR"],"spaces":["WORLD"],"geometryKinds":["BILLBOARD"],
                 "propertyDrivers":[],"phaseTransitions":true,"terminalPoseHandoff":true,"irVersion":5,"particleSimulation":true}
                """);
        assertTrue(CoreCompiler.analyze(definition,v5).stream()
                .anyMatch(e->e.feature().equals("ir:v6")&&e.status().equals("UNSUPPORTED")));
        var v6=CoreCompiler.loadCapabilities("""
                {"target":"ir6","nativePathKinds":["LINEAR"],"spaces":["WORLD"],"geometryKinds":["BILLBOARD"],
                 "propertyDrivers":[],"phaseTransitions":true,"terminalPoseHandoff":true,"irVersion":6,"particleSimulation":true}
                """);
        assertFalse(CoreCompiler.analyze(definition,v6).stream().anyMatch(e->e.feature().equals("ir:v6")));

        var whole=CoreEffectInstance.start(definition); var split=CoreEffectInstance.start(definition);
        var wholeEvents=whole.newParticleEventBuffer(); var splitEvents=split.newParticleEventBuffer();
        var wholeParticles=whole.newParticleFrameBuffer(); var splitParticles=split.newParticleFrameBuffer();
        whole.snapshotParticlesInto(wholeParticles); split.snapshotParticlesInto(splitParticles);
        whole.advance(1.0);
        whole.reportParticleCollisionAt("emitter",0,wholeParticles.phaseVisits[0],0.5,0.5,0,0,-1,0,0);
        split.advance(0.5);
        split.reportParticleCollisionAt("emitter",0,splitParticles.phaseVisits[0],0.5,new Model.Vec3(0.5,0,0),new Model.Vec3(-1,0,0));
        split.advance(0.5);
        whole.snapshotParticlesInto(wholeParticles); split.snapshotParticlesInto(splitParticles);
        assertEquals(0.25,wholeParticles.x[0],1e-12); assertEquals(-0.5,wholeParticles.velocityX[0],1e-12);
        assertEquals(0.75,wholeParticles.y[0],1e-12); assertEquals(1.5,wholeParticles.velocityY[0],1e-12);
        assertEquals(wholeParticles.x[0],splitParticles.x[0],1e-12);
        assertEquals(wholeParticles.velocityX[0],splitParticles.velocityX[0],1e-12);
        assertEquals(wholeParticles.y[0],splitParticles.y[0],1e-12);
        assertEquals(wholeParticles.velocityY[0],splitParticles.velocityY[0],1e-12);
        whole.drainParticleEventsInto(wholeEvents); split.drainParticleEventsInto(splitEvents);
        assertEquals(wholeEvents.count,splitEvents.count);
        assertEquals(0.5,wholeEvents.effectTimes[1],1e-12);
        assertEquals(1.0,wholeEvents.velocityX[1],1e-12); // Collision event records incoming velocity.
        assertEquals(wholeEvents.effectTimes[1],splitEvents.effectTimes[1],1e-12);

        var checkpoint=whole.checkpoint();
        var replay=CoreEffectInstance.start(definition); replay.restore(checkpoint);
        whole.advance(0.25); replay.advance(0.25);
        whole.snapshotParticlesInto(wholeParticles); replay.snapshotParticlesInto(splitParticles);
        assertEquals(wholeParticles.x[0],splitParticles.x[0],1e-12);
        assertEquals(wholeParticles.velocityX[0],splitParticles.velocityX[0],1e-12);
        var orderError=assertThrows(CoreException.class,()->whole.reportParticleCollisionAt("emitter",0,
                wholeParticles.phaseVisits[0],0.4,new Model.Vec3(0.4,0,0),new Model.Vec3(-1,0,0)));
        assertEquals("CORE_PARTICLE_COLLISION_ORDER",orderError.code());
        whole.advance(0.75);
        whole.drainParticleEventsInto(wholeEvents);
        assertEquals(1,wholeEvents.count);
        assertEquals(CoreEffectInstance.ParticleEventType.DEATH,wholeEvents.types[0]);
        assertEquals(2.0,wholeEvents.effectTimes[0],1e-12);
        assertEquals(-0.25,wholeEvents.x[0],1e-12);
        assertEquals(2.25,wholeEvents.y[0],1e-12);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings={"WORLD","LOCAL"})
    void adapterSlideImpulsePreservesGravityAfterContactRelease(String simulationSpace) {
        var doc=JsonParser.parseString(vdf(1,0,8,"DROP_OLDEST","POINT")).getAsJsonObject();
        var component=doc.getAsJsonArray("components").get(0).getAsJsonObject();
        var motion=component.getAsJsonObject("emission").getAsJsonObject("motion");
        motion.add("velocity",JsonParser.parseString("[2.0,-4.0,0.0]"));
        motion.add("acceleration",JsonParser.parseString("[0.0,-9.81,0.0]"));
        motion.addProperty("drag",0.0);
        var simulation=component.getAsJsonObject("emission").getAsJsonObject("particle_simulation");
        simulation.addProperty("simulation_space",simulationSpace);
        simulation.add("trail",JsonParser.parseString("""
                {"lifetime_seconds":2,"sample_spacing_seconds":0.25,"max_points":16}
                """));
        simulation.add("collision_response",JsonParser.parseString("""
                        {"mode":"SLIDE","restitution":0.0,"friction":0.25}
                        """));
        var definition=VdfLoader.load(doc.toString());
        var whole=CoreEffectInstance.start(definition); var split=CoreEffectInstance.start(definition);
        var wholeParticles=whole.newParticleFrameBuffer(); var splitParticles=split.newParticleFrameBuffer();
        whole.snapshotParticlesInto(wholeParticles); split.snapshotParticlesInto(splitParticles);
        whole.advance(1.0);
        whole.reportParticleCollisionAt("emitter",0,wholeParticles.phaseVisits[0],0.5,new Model.Vec3(1.0,0.0,0.0),new Model.Vec3(0.0,1.0,0.0));
        split.advance(0.5);
        split.reportParticleCollisionAt("emitter",0,splitParticles.phaseVisits[0],0.5,new Model.Vec3(1.0,0.0,0.0),new Model.Vec3(0.0,1.0,0.0));
        split.advance(0.5);
        whole.snapshotParticlesInto(wholeParticles); split.snapshotParticlesInto(splitParticles);
        // A report is an instantaneous impulse. Contact is not renewed after this hit.
        // Tangent velocity scales by (1 - friction), while gravity acts after release.
        assertEquals(1.5,wholeParticles.velocityX[0],1e-12);
        assertEquals(-4.905,wholeParticles.velocityY[0],1e-12);
        // Over 0.5s after collision at 1.5m/s: x = 1.0 + 1.5 * 0.5 = 1.75.
        assertEquals(1.75,wholeParticles.x[0],1e-12);
        assertEquals(-1.22625,wholeParticles.y[0],1e-12);
        assertEquals(wholeParticles.x[0],splitParticles.x[0],1e-12);
        assertEquals(wholeParticles.y[0],splitParticles.y[0],1e-12);
        assertEquals(wholeParticles.velocityX[0],splitParticles.velocityX[0],1e-12);
        assertEquals(wholeParticles.velocityY[0],splitParticles.velocityY[0],1e-12);

        var wholeTrail=whole.newParticleTrailBuffer(); var splitTrail=split.newParticleTrailBuffer();
        whole.snapshotParticleTrailsInto(wholeTrail); split.snapshotParticleTrailsInto(splitTrail);
        assertEquals(wholeTrail.pointCount,splitTrail.pointCount);
        for(int i=0;i<wholeTrail.pointCount;i++) {
            assertEquals(wholeTrail.pointTimes[i],splitTrail.pointTimes[i],1e-12);
            assertEquals(wholeTrail.x[i],splitTrail.x[i],1e-12);
            assertEquals(wholeTrail.y[i],splitTrail.y[i],1e-12);
        }
        assertEquals(-1.22625,wholeTrail.y[wholeTrail.pointCount-1],1e-12);

        // Checkpoints retain gravity and the released trajectory, not an infinite support plane.
        var checkpoint=whole.checkpoint();
        var replay=CoreEffectInstance.start(definition); replay.restore(checkpoint);
        whole.advance(0.5); replay.advance(0.5);
        whole.snapshotParticlesInto(wholeParticles); replay.snapshotParticlesInto(splitParticles);
        assertEquals(wholeParticles.x[0],splitParticles.x[0],1e-12);
        assertEquals(wholeParticles.y[0],splitParticles.y[0],1e-12);
        assertEquals(-4.905,wholeParticles.y[0],1e-12);
        assertEquals(-9.81,wholeParticles.velocityY[0],1e-12);
        assertEquals(wholeParticles.velocityY[0],splitParticles.velocityY[0],1e-12);
    }

    @Test void adapterRenewsSlideContactsWithoutRemovingGravityAfterLastReport() {
        var doc=JsonParser.parseString(vdf(1,0,8,"DROP_OLDEST","POINT")).getAsJsonObject();
        var emission=doc.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("emission");
        var motion=emission.getAsJsonObject("motion");
        motion.add("velocity",JsonParser.parseString("[2,-4,0]"));
        motion.add("acceleration",JsonParser.parseString("[0,-9.81,0]"));
        motion.addProperty("drag",0);
        emission.getAsJsonObject("particle_simulation").add("collision_response",JsonParser.parseString("""
                {"mode":"SLIDE","friction":0,"restitution":0}
                """));
        var effect=CoreEffectInstance.start(VdfLoader.load(doc.toString()));
        var particles=effect.newParticleFrameBuffer();effect.snapshotParticlesInto(particles);
        long phaseVisit=particles.phaseVisits[0];
        effect.advance(0.5);
        effect.reportParticleCollisionAt("emitter",0,phaseVisit,0.5,new Model.Vec3(1,0,0),Model.Vec3.UP);
        effect.advance(0.25);
        effect.reportParticleCollisionAt("emitter",0,phaseVisit,0.75,new Model.Vec3(1.5,0,0),Model.Vec3.UP);
        effect.advance(0.25);
        effect.reportParticleCollisionAt("emitter",0,phaseVisit,1.0,new Model.Vec3(2,0,0),Model.Vec3.UP);
        effect.snapshotParticlesInto(particles);
        assertEquals(2,particles.x[0],1e-12);
        assertEquals(0,particles.y[0],1e-12);
        assertEquals(0,particles.velocityY[0],1e-12);
        // The adapter stops renewing contact at the platform edge x=2.
        effect.advance(0.5);effect.snapshotParticlesInto(particles);
        assertEquals(3,particles.x[0],1e-12);
        assertEquals(-1.22625,particles.y[0],1e-12);
        assertEquals(-4.905,particles.velocityY[0],1e-12);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings={"WORLD","LOCAL"})
    void confirmedSlideSupportCorrectsStateAndTrailsWithoutExtraImpulseOrPermanentGravityLoss(String simulationSpace) {
        var doc=JsonParser.parseString(vdf(1,0,8,"DROP_OLDEST","POINT")).getAsJsonObject();
        var emission=doc.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("emission");
        var motion=emission.getAsJsonObject("motion");
        motion.add("velocity",JsonParser.parseString("[2,-4,0]"));
        motion.add("acceleration",JsonParser.parseString("[0,-9.81,0]"));motion.addProperty("drag",0);
        var simulation=emission.getAsJsonObject("particle_simulation");simulation.addProperty("simulation_space",simulationSpace);
        simulation.add("collision_response",JsonParser.parseString("""
                {"mode":"SLIDE","friction":0.25,"restitution":0}
                """));
        simulation.add("trail",JsonParser.parseString("""
                {"lifetime_seconds":2,"sample_spacing_seconds":0.25,"max_points":16}
                """));
        var definition=VdfLoader.load(doc.toString());var effect=CoreEffectInstance.start(definition);var vectorApi=CoreEffectInstance.start(definition);
        var events=effect.newParticleEventBuffer();var particles=effect.newParticleFrameBuffer();var vectorParticles=vectorApi.newParticleFrameBuffer();
        effect.snapshotParticlesInto(particles);vectorApi.snapshotParticlesInto(vectorParticles);
        long visit=particles.phaseVisits[0];effect.advance(1);vectorApi.advance(1);
        effect.reportParticleCollisionAt("emitter",0,visit,0.5,1,0,0,0,1,0);
        vectorApi.reportParticleCollisionAt("emitter",0,visit,0.5,new Model.Vec3(1,0,0),Model.Vec3.UP);
        int pending=effect.pendingParticleEventCount();
        effect.constrainParticleContact("emitter",0,visit,0,0,0,0,1,0);
        vectorApi.constrainParticleContact("emitter",0,visit,Model.Vec3.ZERO,Model.Vec3.UP);
        effect.snapshotParticlesInto(particles);
        vectorApi.snapshotParticlesInto(vectorParticles);
        assertEquals(1.75,particles.x[0],1e-12);assertEquals(0,particles.y[0],1e-12);
        assertEquals(1.5,particles.velocityX[0],1e-12);assertEquals(0,particles.velocityY[0],1e-12);
        assertEquals(particles.x[0],vectorParticles.x[0],1e-12);assertEquals(particles.y[0],vectorParticles.y[0],1e-12);
        assertEquals(particles.velocityX[0],vectorParticles.velocityX[0],1e-12);assertEquals(particles.velocityY[0],vectorParticles.velocityY[0],1e-12);
        assertEquals(pending,effect.pendingParticleEventCount(),"support must not emit a second collision");
        var trail=effect.newParticleTrailBuffer();effect.snapshotParticleTrailsInto(trail);
        for(int i=0;i<trail.pointCount;i++)if(trail.pointTimes[i]>=0.5)assertEquals(0,trail.y[i],1e-12);
        var replay=CoreEffectInstance.start(definition);replay.restoreCheckpointJson(effect.exportCheckpointJson());
        effect.advance(0.5);replay.advance(0.5);effect.snapshotParticlesInto(particles);
        assertEquals(-1.22625,particles.y[0],1e-12);assertEquals(-4.905,particles.velocityY[0],1e-12);
        assertEquals(effect.exportCheckpointJson(),replay.exportCheckpointJson());
        effect.constrainParticleContact("emitter",0,visit,Model.Vec3.ZERO,Model.Vec3.UP);
        effect.snapshotParticlesInto(particles);
        assertEquals(2.5,particles.x[0],1e-12);assertEquals(0,particles.y[0],1e-12);
        assertEquals(1.5,particles.velocityX[0],1e-12);assertEquals(0,particles.velocityY[0],1e-12);
        effect.drainParticleEventsInto(events);assertEquals(pending,events.count);
    }

    @Test void supportedBounceCorrectionRemovesPenetrationWithoutCancelingOutboundVelocity() {
        var doc=JsonParser.parseString(vdf(1,0,8,"DROP_OLDEST","POINT")).getAsJsonObject();
        var emission=doc.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("emission");
        emission.getAsJsonObject("motion").add("velocity",JsonParser.parseString("[0,-2,0]"));
        emission.getAsJsonObject("motion").add("acceleration",JsonParser.parseString("[0,0,0]"));
        emission.getAsJsonObject("motion").addProperty("drag",0);
        emission.getAsJsonObject("particle_simulation").add("collision_response",JsonParser.parseString("""
                {"mode":"BOUNCE","restitution":0.5,"friction":0}
                """));
        var effect=CoreEffectInstance.start(VdfLoader.load(doc.toString()));var particles=effect.newParticleFrameBuffer();
        effect.snapshotParticlesInto(particles);long visit=particles.phaseVisits[0];effect.advance(1);
        effect.reportParticleCollisionAt("emitter",0,visit,1,0,-0.01,0,0,1,0);
        effect.correctParticlePenetration("emitter",0,visit,0,0,0,0,1,0);
        effect.snapshotParticlesInto(particles);
        assertEquals(0,particles.y[0],1e-12);
        assertEquals(1,particles.velocityY[0],1e-12,"Correction must keep the BOUNCE response's outward velocity");
    }

    @Test void durableCheckpointJsonRestoresParticleEventsAndRejectsCorruptOrForeignState() {
        var doc=JsonParser.parseString(vdf(1,2,8,"DROP_OLDEST","SPHERE")).getAsJsonObject();
        doc.getAsJsonArray("materials").get(0).getAsJsonObject().add("surface",JsonParser.parseString("""
                {"flipbook":{"columns":2,"rows":2,"fps":4,"interpolate_frames":true}}
                """));
        var simulation=doc.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("emission")
                .getAsJsonObject("particle_simulation");
        simulation.add("flipbook",JsonParser.parseString("""
                {"mode":"LOOP","random_start":true}
                """));
        var motion=doc.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("emission").getAsJsonObject("motion");
        motion.addProperty("initial_rotation_radians",0.35);
        motion.addProperty("initial_rotation_variation_radians",0.9);
        motion.addProperty("angular_velocity_radians_per_second",-1.25);
        motion.addProperty("angular_velocity_variation_radians_per_second",0.4);
        simulation.addProperty("particle_lifetime_seconds",0.75);
        simulation.add("sub_emitters",JsonParser.parseString("{\"on_birth\":\"spark\",\"on_collision\":\"impact\"}"));
        var definition=VdfLoader.load(doc.toString());
        var original=CoreEffectInstance.start(definition);
        original.setParticleRandomSeed(-123456789L);
        var originalEvents=original.newParticleEventBuffer();
        var originalParticles=original.newParticleFrameBuffer();
        original.snapshotParticlesInto(originalParticles);
        original.advance(0.25);
        original.snapshotParticlesInto(originalParticles);
        original.reportParticleCollision("emitter",originalParticles.spawnIndices[0],originalParticles.phaseVisits[0],
                new Model.Vec3(0.2,0,0),Model.Vec3.UP);
        original.pause();
        var payload=new CoreEffectInstance.SignalPayload(new Model.Vec3(3,4,5),Model.Vec3.UP,Model.Vec3.FORWARD,
                java.util.Map.of("charge",0.75));
        original.signal("deferred",payload);
        String json=original.exportCheckpointJson();
        assertTrue(json.contains("\"schemaVersion\":10"));

        var checkpointWithAdapterDefault=JsonParser.parseString(json).getAsJsonObject();
        var queuedEvents=checkpointWithAdapterDefault.getAsJsonObject("state")
                .getAsJsonObject("particleEventQueue").getAsJsonArray("events");
        queuedEvents.get(0).getAsJsonObject().addProperty("particleType","legacy:adapter-default");
        var defaultMigrated=CoreEffectInstance.start(definition);
        defaultMigrated.restoreCheckpointJson(checkpointWithAdapterDefault.toString());
        var migratedEvents=defaultMigrated.newParticleEventBuffer();
        defaultMigrated.drainParticleEventsInto(migratedEvents);
        assertEquals(Model.DEFAULT_PARTICLE_TYPE_ID,migratedEvents.particleTypes[0],
                "portable checkpoints resolve a former adapter default through the current target");

        var memoryReplay=CoreEffectInstance.start(definition);
        memoryReplay.restore(original.checkpoint());
        var memoryReplayFrame=memoryReplay.newParticleFrameBuffer(); memoryReplay.snapshotParticlesInto(memoryReplayFrame);
        assertEquals(originalParticles.count,memoryReplayFrame.count);
        for(int i=0;i<originalParticles.count;i++) {
            assertEquals(originalParticles.flipbookFrame[i],memoryReplayFrame.flipbookFrame[i]);
            assertEquals(originalParticles.flipbookNextFrame[i],memoryReplayFrame.flipbookNextFrame[i]);
            assertEquals(originalParticles.flipbookBlend[i],memoryReplayFrame.flipbookBlend[i],1e-12);
        }

        var restored=CoreEffectInstance.start(definition);
        restored.restoreCheckpointJson(json);
        assertEquals(-123456789L,restored.particleRandomSeed());
        assertEquals(original.status(),restored.status());
        assertEquals(original.snapshot().effectTimeSeconds(),restored.snapshot().effectTimeSeconds(),1e-12);
        assertEquals(original.pendingParticleEventCount(),restored.pendingParticleEventCount());
        assertEquals(1,restored.pendingSignalCount());
        assertEquals(json,restored.exportCheckpointJson());

        // Fix-2 contract: schema 1..9 checkpoints predate the executionRevision
        // identity (pre-repair physics law) and must be REJECTED with the named
        // diagnostic — the historical v1..v4 migration assertions are replaced
        // by this gate; restart is the supported path for old-law checkpoints.
        for (int legacySchema : new int[]{1, 2, 3, 4, 9}) {
            var legacyJson=JsonParser.parseString(json).getAsJsonObject();
            legacyJson.addProperty("schemaVersion",legacySchema);
            legacyJson.remove("executionRevision");
            var migrated=CoreEffectInstance.start(definition);
            var legacyError=assertThrows(CoreException.class,()->migrated.restoreCheckpointJson(legacyJson.toString()),
                    "schema "+legacySchema+" checkpoint (old execution law) must be rejected");
            assertEquals("CORE_CHECKPOINT_REVISION",legacyError.code());
        }
        original.resume(); restored.resume();
        original.advance(0.75); restored.advance(0.75);
        original.snapshotParticlesInto(originalParticles);
        var restoredParticles=restored.newParticleFrameBuffer(); restored.snapshotParticlesInto(restoredParticles);
        assertEquals(originalParticles.count,restoredParticles.count);
        for(int i=0;i<originalParticles.count;i++) {
            assertEquals(originalParticles.spawnIndices[i],restoredParticles.spawnIndices[i]);
            assertEquals(originalParticles.x[i],restoredParticles.x[i],1e-12);
            assertEquals(originalParticles.y[i],restoredParticles.y[i],1e-12);
            assertEquals(originalParticles.z[i],restoredParticles.z[i],1e-12);
            assertEquals(originalParticles.age[i],restoredParticles.age[i],1e-12);
            assertEquals(originalParticles.rotationRadians[i],restoredParticles.rotationRadians[i],1e-12);
            assertEquals(originalParticles.flipbookFrame[i],restoredParticles.flipbookFrame[i]);
            assertEquals(originalParticles.flipbookNextFrame[i],restoredParticles.flipbookNextFrame[i]);
            assertEquals(originalParticles.flipbookBlend[i],restoredParticles.flipbookBlend[i],1e-12);
        }
        original.drainParticleEventsInto(originalEvents);
        var restoredEvents=restored.newParticleEventBuffer(); restored.drainParticleEventsInto(restoredEvents);
        assertEquals(originalEvents.count,restoredEvents.count);
        for(int i=0;i<originalEvents.count;i++) {
            assertEquals(originalEvents.types[i],restoredEvents.types[i]);
            assertEquals(originalEvents.spawnIndices[i],restoredEvents.spawnIndices[i]);
            assertEquals(originalEvents.effectTimes[i],restoredEvents.effectTimes[i],1e-12);
            assertEquals(originalEvents.subEmitterIds[i],restoredEvents.subEmitterIds[i]);
        }

        var foreign=CoreEffectInstance.start(VdfLoader.load(vdf(2,2,8,"DROP_OLDEST","POINT")));
        double before=foreign.snapshot().effectTimeSeconds();
        var mismatch=assertThrows(CoreException.class,()->foreign.restoreCheckpointJson(json));
        assertEquals("CORE_CHECKPOINT_DEFINITION",mismatch.code());
        assertEquals(before,foreign.snapshot().effectTimeSeconds(),1e-12);
        var corrupt=JsonParser.parseString(json).getAsJsonObject(); corrupt.getAsJsonObject("state").remove("particleX0");
        double beforeCorrupt=restored.snapshot().effectTimeSeconds();
        var malformed=assertThrows(CoreException.class,()->restored.restoreCheckpointJson(corrupt.toString()));
        assertEquals("CORE_CHECKPOINT_SCHEMA",malformed.code());
        assertEquals(beforeCorrupt,restored.snapshot().effectTimeSeconds(),1e-12);
        var invalidSpin=JsonParser.parseString(json).getAsJsonObject();
        invalidSpin.getAsJsonObject("state").getAsJsonArray("particleAngularVelocities").set(0,new com.google.gson.JsonPrimitive(1_000_000.0));
        var spinError=assertThrows(CoreException.class,()->restored.restoreCheckpointJson(invalidSpin.toString()));
        assertEquals("CORE_CHECKPOINT_STATE",spinError.code());
        assertEquals(beforeCorrupt,restored.snapshot().effectTimeSeconds(),1e-12);
        var invalidFlipbook=JsonParser.parseString(json).getAsJsonObject();
        invalidFlipbook.getAsJsonObject("state").getAsJsonArray("particleFlipbookOffsets").set(0,new com.google.gson.JsonPrimitive(255));
        var flipbookError=assertThrows(CoreException.class,()->restored.restoreCheckpointJson(invalidFlipbook.toString()));
        assertEquals("CORE_CHECKPOINT_STATE",flipbookError.code());
        assertEquals(beforeCorrupt,restored.snapshot().effectTimeSeconds(),1e-12);
    }
}
