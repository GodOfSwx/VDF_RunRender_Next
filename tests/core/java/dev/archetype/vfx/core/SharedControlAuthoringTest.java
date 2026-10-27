package dev.archetype.vfx.core;

import dev.archetype.vfx.core.authoring.AuthoringPipeline;

import com.google.gson.*;
import org.junit.jupiter.api.Test;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

/** Authoring aliases must preserve runtime clocks, parameter binding and consumer restrictions. */
class SharedControlAuthoringTest {
    private static final String JSON = """
        {"vdf_version":1,"id":"shared_controls","paths":[],
         "parameters":{"intensity":{"default":1,"min":0.1,"max":3,"mutability":"RUNTIME"}},
         "controls":{"pulse":{"mul":[{"control":"base"},{"parameter":"intensity"}]},
           "base":{"add":[0.6,{"mul":[0.2,{"sin":{"time":"EFFECT_TIME"}}]}]},
           "offset":{"vec3":[{"control":"pulse"},0,0]}},
         "geometries":[{"id":"g","kind":"BILLBOARD","width":{"control":"pulse"},"height":1}],
         "materials":[{"id":"m","color":[1,1,1,{"control":"base"}],"blend":"ADDITIVE","lighting":"FULLBRIGHT",
           "surface":{"emission":{"control":"pulse"}}}],
         "components":[{"id":"a","role":"CORE","geometry":"g","material":"m","offset":{"control":"offset"},
           "activation_seconds":0,"emission":{"burst_count":1,"element_lifetime_seconds":5},"drivers":[]},
           {"id":"b","role":"SECONDARY","geometry":"g","material":"m","activation_seconds":1,
             "emission":{"burst_count":1,"element_lifetime_seconds":5},"drivers":[]}],
         "composition":{"initial_phase":"main","phases":[{"id":"main","components":["a","b"],
           "completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
        """;
    private static JsonObject document() { return JsonParser.parseString(JSON).getAsJsonObject(); }
    private static JsonObject withControls(String declarations) {
        var d=document(); d.add("controls",JsonParser.parseString(declarations)); return d;
    }
    private static CoreException rejects(JsonObject d) {
        return assertThrows(CoreException.class,()->VdfLoader.load(d.toString()));
    }
    private static void checkFrame(CoreEffectInstance instance,double t,double intensity) {
        var f=instance.newFrameBuffer(); instance.snapshotInto(f);
        double base=.6+.2*Math.sin(t);
        assertEquals(2,f.count);
        for(int i=0;i<f.count;i++) {
            assertEquals(base*intensity,f.geomParam0[i],1e-12);
            assertEquals(base*intensity,f.emission[i],1e-12);
            assertEquals(base,f.opacity[i],1e-12);
        }
        assertEquals(base*intensity,f.x[0],1e-12);
    }
    @Test void forwardScalarAndVectorReferencesShareEffectClockAcrossActivations() {
        var instance=CoreEffectInstance.start(VdfLoader.load(JSON));
        instance.advance(1.5); checkFrame(instance,1.5,1);
    }
    @Test void runtimeUpdatesAreAtomicAndCheckpointRestoresAllConsumers() {
        var definition=VdfLoader.load(JSON);var instance=CoreEffectInstance.start(definition);
        instance.advance(1.5);instance.updateParameters(Map.of("intensity",2.0));
        assertSame(definition,instance.definition());checkFrame(instance,1.5,2);
        var checkpoint=instance.checkpoint();instance.advance(.25);instance.updateParameters(Map.of("intensity",.5));
        instance.restore(checkpoint);checkFrame(instance,1.5,2);
        assertThrows(CoreException.class,()->instance.updateParameters(Map.of("unknown",1.0)));
        checkFrame(instance,1.5,2);
    }
    @Test void authoredRoundtripPreservesControlsButExecutableHasOnlyExpressions() {
        var d=VdfLoader.load(JSON);
        assertTrue(JsonParser.parseString(d.toVdfJson()).getAsJsonObject().has("controls"));
        assertFalse(d.executableJson().contains("\"control\""));
        assertFalse(d.executableJson().contains("\"controls\""));
        var roundtrip=CoreEffectInstance.start(VdfLoader.load(d.toVdfJson()));
        roundtrip.advance(1.5);checkFrame(roundtrip,1.5,1);
        // Alias authoring must negotiate exactly the IR needed by its expanded expressions.
        var expanded=JsonParser.parseString(d.executableJson()).getAsJsonObject();
        expanded.add("parameters",document().get("parameters"));
        assertEquals(JsonParser.parseString(CoreCompiler.toIrJson(VdfLoader.load(expanded.toString()))).getAsJsonObject().get("irVersion"),
                     JsonParser.parseString(CoreCompiler.toIrJson(d)).getAsJsonObject().get("irVersion"));
    }
    @Test void structuralBindingExpandsOriginalTemplateAndRetainsRuntimeValues() {
        var d=document();d.getAsJsonObject("parameters").add("facets",JsonParser.parseString(
            "{\"default\":8,\"min\":4,\"max\":32,\"mutability\":\"STRUCTURAL\"}"));
        d.getAsJsonObject("controls").add("facetCount",JsonParser.parseString("{\"parameter\":\"facets\"}"));
        var g=d.getAsJsonArray("geometries").get(0).getAsJsonObject();
        g.addProperty("kind","SPHERE");g.remove("height");g.remove("width");
        g.add("radius",JsonParser.parseString("{\"control\":\"pulse\"}"));
        g.add("facets",JsonParser.parseString("{\"control\":\"facetCount\"}"));
        var instance=CoreEffectInstance.start(VdfLoader.load(d.toString()));
        instance.advance(1.5);instance.updateParameters(Map.of("intensity",2.0));
        assertEquals("CORE_PARAMETER_REBUILD_REQUIRED",assertThrows(CoreException.class,
            ()->instance.updateParameters(Map.of("facets",12.0))).code());
        var bound=VdfLoader.bind(VdfLoader.bind(VdfLoader.load(d.toString()),Map.of("intensity",2.0)),Map.of("facets",12.0));
        assertEquals(12,((Model.SphereGeometry)bound.geometries().get("g").spec()).facets());
        var rebuilt=CoreEffectInstance.start(bound);rebuilt.advance(1.5);checkFrame(rebuilt,1.5,2);
    }
    @Test void aliasesDoNotBypassClockOrConsumerTypeRestrictions() {
        var d=document();d.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("emission")
            .add("rate_per_second",JsonParser.parseString("{\"control\":\"pulse\"}"));
        assertEquals("CORE_EXPR_TIME_NOT_ALLOWED",rejects(d).code());
        d=document();d.getAsJsonArray("geometries").get(0).getAsJsonObject()
            .add("width",JsonParser.parseString("{\"control\":\"offset\"}"));
        assertNotNull(rejects(d).code());
    }
    @Test void invalidUnusedDeclarationsAreRejectedAlongWithMissingAndCyclicReferences() {
        assertEquals("CORE_CONTROL_CYCLE",rejects(withControls("{\"pulse\":{\"control\":\"pulse\"}} ")).code());
        assertEquals("CORE_CONTROL_CYCLE",rejects(withControls("{\"pulse\":{\"control\":\"b\"},\"b\":{\"control\":\"pulse\"}} ")).code());
        assertEquals("CORE_CONTROL_REFERENCE",rejects(withControls("{\"pulse\":{\"control\":\"missing\"}} ")).code());
        var d=document();d.getAsJsonObject("controls").add("unused",JsonParser.parseString("{\"sqrt\":-1}"));
        assertEquals("CORE_CONTROL_EXPRESSION",rejects(d).code());
    }
    @Test void strictSyntaxAndCountLimits() {
        for(String bad:new String[]{"null","[]","3"}) {
            var d=document();d.add("controls",JsonParser.parseString(bad));
            assertEquals("CORE_CONTROL_SYNTAX",rejects(d).code());
        }
        for(String bad:new String[]{"null","{\"control\":4}","{\"control\":\"base\",\"extra\":1}"}) {
            var d=document();d.getAsJsonObject("controls").add("bad",JsonParser.parseString(bad));
            assertEquals("CORE_CONTROL_SYNTAX",rejects(d).code());
        }
        var d=document();for(int i=0;i<65;i++)d.getAsJsonObject("controls").addProperty("c"+i,1);
        assertEquals("CORE_CONTROL_LIMIT",rejects(d).code());
        d=document();d.getAsJsonObject("controls").addProperty("bad name",1);
        assertEquals("CORE_CONTROL_SYNTAX",rejects(d).code());
    }
    @Test void longAliasChainsAndExponentialExpansionStayBounded() {
        var d=document();var controls=new JsonObject();
        for(int i=0;i<33;i++)controls.add("c"+i,JsonParser.parseString("{\"control\":\"c"+(i+1)+"\"}"));
        controls.addProperty("c33",1);d.add("controls",controls);
        assertEquals("CORE_CONTROL_LIMIT",rejects(d).code());
        // Dynamic terms cannot be folded to hide an exponentially duplicated expression.
        controls=new JsonObject();controls.add("c0",JsonParser.parseString("{\"time\":\"EFFECT_TIME\"}"));
        for(int i=1;i<15;i++)controls.add("c"+i,JsonParser.parseString(
            "{\"add\":[{\"control\":\"c"+(i-1)+"\"},{\"control\":\"c"+(i-1)+"\"}]}"));
        d.add("controls",controls);var failure=rejects(d);
        assertTrue(failure.code().equals("CORE_CONTROL_LIMIT")||failure.code().equals("CORE_CONTROL_EXPRESSION"));
    }
    @Test void loweringOwnsExpandedNodesAndPreservesLegacyFastPath() {
        var d=document();String original=d.toString();
        var layout=ParameterLayout.of(Map.of("intensity",new Model.ParameterSpec(1,.1,3)),null,Map.of("intensity",1.0));
        var lowered=AuthoringPipeline.lowerControls(d,layout);
        assertEquals(original,d.toString());
        lowered.getAsJsonArray("geometries").get(0).getAsJsonObject().addProperty("width",99);
        assertEquals(original,d.toString());
        d.remove("controls");assertSame(d,AuthoringPipeline.lowerControls(d,layout));
    }
    @Test void coherentPresetHasAnalyticPulseAcrossGeometryTextureAndParticles() throws Exception {
        var definition=VdfLoader.load(java.nio.file.Files.readString(java.nio.file.Path.of("examples/coherent_energy_stream.vdf.json")));
        CoreEffectInstance.BufferedSpaceResolver resolver=(space,point,ax,ay,az,t)->{point[0]+=ax;point[1]+=ay;point[2]+=az;};
        var instance=CoreEffectInstance.start(definition,Model.Vec3.ZERO,resolver);
        var frame=instance.newFrameBuffer();var particles=instance.newParticleFrameBuffer();
        for(int i=1;i<=160;i++) {
            instance.advance(.05);instance.snapshotInto(frame);instance.snapshotParticlesInto(particles);
            double t=frame.effectTime,pulse=.5+.5*Math.sin(2*Math.PI*.8*t);
            for(int c=0;c<frame.count;c++) {
                assertEquals(.35+.45*pulse,frame.emission[c],1e-11);
                if(frame.ids[c].equals("stream")) {
                    assertEquals(.32*(.75+.25*pulse),frame.presentation[c*PresentationChannels.COUNT+PresentationChannels.SPLINE_WIDTH],1e-11);
                    assertEquals(.6*t,frame.presentation[c*PresentationChannels.COUNT+PresentationChannels.UV_OFFSET_X],1e-11);
                }
                if(frame.ids[c].equals("focus"))assertEquals(.48+.08*pulse,frame.geomParam0[c],1e-11);
            }
            for(int p=0;p<particles.count;p++) {
                assertTrue(Double.isFinite(particles.x[p])&&Double.isFinite(particles.y[p])&&Double.isFinite(particles.z[p]));
                assertTrue(particles.count<=128);
            }
        }
        instance.advance(2);assertEquals(Model.EffectStatus.COMPLETED,instance.status());
    }
    @Test void renderClockRefinementKeepsAppearanceAndGeometryExactlySynchronized() {
        var instance=CoreEffectInstance.start(VdfLoader.load(JSON));
        var before=instance.newFrameBuffer();var after=instance.newFrameBuffer();
        instance.advance(1.4);instance.snapshotInto(before);instance.advance(.2);instance.snapshotInto(after);
        var interpolation=new CoreFrameInterpolator(2);interpolation.prepare(before,after);
        var sample=new CoreFrameInterpolator.ComponentSample();
        for(int row=0;row<2;row++) {
            interpolation.sampleInto(row,.5,sample);
            assertTrue(instance.refinePresentationControls(before,after,row,sample));
            double expected=.6+.2*Math.sin(1.5);
            assertEquals(expected,sample.emission,1e-12);
            assertEquals(expected,sample.opacity,1e-12);
            assertEquals(expected,sample.geomParam0,1e-12);
        }
        var snapshot=instance.snapshot();
        assertEquals(1.6,snapshot.effectTimeSeconds(),1e-12);
    }
    @Test void keyframeDriversKeepPriorityOverSharedTemporalMaterialExpressions() {
        var d=document();d.getAsJsonArray("components").get(0).getAsJsonObject().add("drivers",JsonParser.parseString("""
            [{"property":"material.emission","scalar_keys":[{"time":0,"value":0.15}]},
             {"property":"material.opacity","scalar_keys":[{"time":0,"value":0.25}]}]
            """));
        var instance=CoreEffectInstance.start(VdfLoader.load(d.toString()));
        var before=instance.newFrameBuffer();var after=instance.newFrameBuffer();
        instance.advance(1.4);instance.snapshotInto(before);instance.advance(.2);instance.snapshotInto(after);
        var interpolation=new CoreFrameInterpolator(2);interpolation.prepare(before,after);
        var sample=new CoreFrameInterpolator.ComponentSample();interpolation.sampleInto(0,.5,sample);
        instance.refinePresentationControls(before,after,0,sample);
        assertEquals(.15,sample.emission,0);assertEquals(.25,sample.opacity,0);
        assertEquals(.6+.2*Math.sin(1.5),sample.geomParam0,1e-12);
    }
    @Test void namedElementAgeRemainsLocalToEachConsumer() {
        var d=document();d.getAsJsonObject("controls").add("base",JsonParser.parseString(
            "{\"add\":[0.6,{\"mul\":[0.2,{\"sin\":{\"time\":\"ELEMENT_AGE\"}}]}]}"));
        var instance=CoreEffectInstance.start(VdfLoader.load(d.toString()));
        var before=instance.newFrameBuffer();var after=instance.newFrameBuffer();
        instance.advance(1.4);instance.snapshotInto(before);instance.advance(.2);instance.snapshotInto(after);
        var interpolation=new CoreFrameInterpolator(2);interpolation.prepare(before,after);
        var sample=new CoreFrameInterpolator.ComponentSample();
        for(int row=0;row<2;row++) {
            interpolation.sampleInto(row,.5,sample);instance.refinePresentationControls(before,after,row,sample);
            assertEquals(.6+.2*Math.sin(row==0?1.5:.5),sample.emission,1e-12);
        }
    }
    @Test void renderRefinementRejectsInvalidInteriorAndRestoresSimulationClock() {
        var d=document();d.getAsJsonObject("controls").add("base",JsonParser.parseString(
            "{\"add\":[0.5,{\"mul\":[0.6,{\"sin\":{\"time\":\"EFFECT_TIME\"}}]}]}"));
        var instance=CoreEffectInstance.start(VdfLoader.load(d.toString()));
        var before=instance.newFrameBuffer();var after=instance.newFrameBuffer();
        instance.snapshotInto(before);instance.advance(Math.PI);instance.snapshotInto(after);
        var interpolation=new CoreFrameInterpolator(2);interpolation.prepare(before,after);
        var sample=new CoreFrameInterpolator.ComponentSample();interpolation.sampleInto(0,.5,sample);
        assertEquals("CORE_RANGE",assertThrows(CoreException.class,
            ()->instance.refinePresentationControls(before,after,0,sample)).code());
        assertEquals(Math.PI,instance.snapshot().effectTimeSeconds(),1e-12);
        assertEquals(.5,instance.snapshot().components().getFirst().properties().opacity(),1e-12);
    }
    @Test void repeatedConsumerExpansionIsBoundedBeforeCompilingTheDocument() {
        var d=document();var references=new JsonArray();
        for(int i=0;i<30000;i++)references.add(JsonParser.parseString("{\"control\":\"pulse\"}"));
        d.add("extra",references);
        assertEquals("CORE_CONTROL_LIMIT",rejects(d).code());
    }
    @Test void steadyRenderSamplingDoesNotAllocateOrAdvancePlayback() {
        var instance=CoreEffectInstance.start(VdfLoader.load(JSON));
        var before=instance.newFrameBuffer();var after=instance.newFrameBuffer();
        instance.advance(1.4);instance.snapshotInto(before);instance.advance(.2);instance.snapshotInto(after);
        var interpolation=new CoreFrameInterpolator(2);interpolation.prepare(before,after);
        var sample=new CoreFrameInterpolator.ComponentSample();
        for(int i=0;i<20000;i++) {
            interpolation.sampleInto(0,.5,sample);instance.refinePresentationControls(before,after,0,sample);
        }
        var bean=(com.sun.management.ThreadMXBean)java.lang.management.ManagementFactory.getThreadMXBean();
        assertTrue(bean.isThreadAllocatedMemorySupported());bean.setThreadAllocatedMemoryEnabled(true);
        long thread=Thread.currentThread().threadId(),start=bean.getThreadAllocatedBytes(thread);
        for(int i=0;i<1000;i++) {
            interpolation.sampleInto(0,.5,sample);instance.refinePresentationControls(before,after,0,sample);
        }
        assertEquals(0,bean.getThreadAllocatedBytes(thread)-start);
        assertEquals(1.6,instance.snapshot().effectTimeSeconds(),1e-12);
    }
}
