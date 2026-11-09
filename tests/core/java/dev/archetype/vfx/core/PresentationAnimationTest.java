package dev.archetype.vfx.core;

import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.lang.management.ManagementFactory;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static dev.archetype.vfx.core.PresentationChannels.*;
import static org.junit.jupiter.api.Assertions.*;

class PresentationAnimationTest {
    public static final String JSON="""
        {"vdf_version":1,"id":"presentation_animation","paths":[],
         "parameters":{"gain":{"default":1,"min":-10,"max":10,"mutability":"RUNTIME"}},
         "geometries":[{"id":"g","kind":"SPLINE_MESH","control_points":[[0,0,0],[0,0,2]],
           "wave_amplitude":{"mul":[0.1,{"parameter":"gain"}]},
           "wave_frequency":{"add":[2,{"time":"ELEMENT_AGE"}]},"wave_speed":0,
           "wave_phase":{"mul":[{"time":"EFFECT_TIME"},{"time":"EFFECT_TIME"}]}}],
         "materials":[{"id":"m","color":[1,1,1,1],"blend":"ALPHA","lighting":"FULLBRIGHT",
           "surface":{"uv":{"scale":[{"parameter":"gain"},2],
             "offset":[{"time":"PHASE_TIME"},0],"rotation":{"mul":[30,{"time":"ELEMENT_AGE"}]}},
             "flow":{"strength":{"parameter":"gain"},"direction":[1,0],"speed":0,
               "phase":{"mul":[-2,{"time":"EFFECT_TIME"}]}}}}],
         "components":[{"id":"c","role":"CORE","geometry":"g","material":"m","activation_seconds":0,
           "drivers":[],"emission":{"burst_count":1,"element_lifetime_seconds":5}}],
         "composition":{"initial_phase":"main","phases":[{"id":"main","components":["c"],
           "completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
        """;
    private static CoreEffectInstance instance() { return CoreEffectInstance.start(VdfLoader.load(JSON)); }
    @Test void valuesReachBufferedAndImmutableSnapshots() {
        var instance=instance();instance.advance(.5);
        var frame=new CoreEffectInstance.FrameBuffer(1);instance.snapshotInto(frame);
        assertArrayEquals(new double[]{1,2,.5,0,15,1,-1,.1,2.5,.25,.25,.25,0},frame.presentation,1e-12);
        var immutable=instance.snapshot().components().getFirst().properties().presentation();
        for(int i=0;i<COUNT;i++)assertEquals(frame.presentation[i],immutable.get(i),0);
        frame.presentation[0]=99;assertEquals(1,immutable.get(0),0);
        instance.updateParameters(Map.of("gain",2.));instance.snapshotInto(frame);
        assertEquals(2,frame.presentation[UV_SCALE_X],0);
        assertEquals(2,frame.presentation[FLOW_STRENGTH],0);
        assertEquals(.2,frame.presentation[WAVE_AMPLITUDE],0);
    }
    @Test void nonlinearPartialTickUsesExactClockAndDoesNotAdvanceState() {
        var instance=instance();var previous=new CoreEffectInstance.FrameBuffer(1);var current=new CoreEffectInstance.FrameBuffer(1);
        instance.snapshotInto(previous);instance.advance(.05);instance.snapshotInto(current);
        var interpolator=new CoreFrameInterpolator(1);interpolator.prepare(previous,current);
        var sample=new CoreFrameInterpolator.ComponentSample();interpolator.sampleInto(0,.5,sample);
        assertEquals(.00125,sample.presentation[WAVE_PHASE],1e-12); // linear endpoint blend
        assertTrue(instance.refinePresentationControls(previous,current,0,sample));
        assertEquals(.000625,sample.presentation[WAVE_PHASE],1e-12); // t=.025, squared
        assertEquals(-.05,sample.presentation[FLOW_PHASE],1e-12);
        instance.snapshotInto(current);assertEquals(.05,current.effectTime,0);
        assertEquals(.0025,current.presentation[WAVE_PHASE],1e-12);
    }
    @Test void invalidParameterUpdateRollsBackAllChannels() {
        var instance=instance();instance.advance(.25);var frame=new CoreEffectInstance.FrameBuffer(1);instance.snapshotInto(frame);
        double[] before=frame.presentation.clone();long version=frame.parameterVersion;
        assertThrows(CoreException.class,()->instance.updateParameters(Map.of("gain",-1.)));
        instance.snapshotInto(frame);assertEquals(version,frame.parameterVersion);assertArrayEquals(before,frame.presentation,0);
        assertThrows(CoreException.class,()->instance.updateParameters(Map.of("gain",3.))); // amplitude .3
        instance.snapshotInto(frame);assertArrayEquals(before,frame.presentation,0);
    }
    @Test void checkpointAndJsonCheckpointReproduceAllValues() {
        var instance=instance();instance.advance(.3);instance.updateParameters(Map.of("gain",2.));
        var checkpoint=instance.checkpoint();String json=instance.exportCheckpointJson();
        var frame=new CoreEffectInstance.FrameBuffer(1);instance.snapshotInto(frame);double[] before=frame.presentation.clone();
        instance.advance(.4);instance.restore(checkpoint);instance.snapshotInto(frame);assertArrayEquals(before,frame.presentation,0);
        instance.advance(.2);instance.restoreCheckpointJson(json);instance.snapshotInto(frame);assertArrayEquals(before,frame.presentation,0);
    }
    @Test void parameterVersionBoundaryDoesNotEvaluateNewParametersInOldFrame() {
        var instance=instance();var previous=new CoreEffectInstance.FrameBuffer(1);var current=new CoreEffectInstance.FrameBuffer(1);
        instance.snapshotInto(previous);instance.updateParameters(Map.of("gain",2.));instance.snapshotInto(current);
        var interpolator=new CoreFrameInterpolator(1);interpolator.prepare(previous,current);
        var sample=new CoreFrameInterpolator.ComponentSample();interpolator.sampleInto(0,.5,sample);
        assertFalse(instance.refinePresentationControls(previous,current,0,sample));
        assertEquals(1.5,sample.presentation[FLOW_STRENGTH],0);
    }
    @Test void newProgramsRequireIr21AndTemporalSupport() throws Exception {
        var definition=VdfLoader.load(JSON);
        assertEquals(21,JsonParser.parseString(CoreCompiler.toIrJson(definition)).getAsJsonObject().get("irVersion").getAsInt());
        var target=JsonParser.parseString(Files.readString(Path.of("targets/vdf-runrender-0.5.capabilities.json"))).getAsJsonObject();
        assertTrue(CoreCompiler.analyze(definition,CoreCompiler.loadCapabilities(target.toString())).stream().noneMatch(e->e.status().equals("UNSUPPORTED")));
        target.addProperty("irVersion",20);
        assertTrue(CoreCompiler.analyze(definition,CoreCompiler.loadCapabilities(target.toString())).stream().anyMatch(e->e.feature().equals("ir:v21")));
        target.addProperty("irVersion",21);target.addProperty("temporalExpressions",false);
        assertTrue(CoreCompiler.analyze(definition,CoreCompiler.loadCapabilities(target.toString())).stream().anyMatch(e->e.feature().equals("expression:presentation")));
        var reload=VdfLoader.load(definition.toVdfJson());assertEquals(21,JsonParser.parseString(CoreCompiler.toIrJson(reload)).getAsJsonObject().get("irVersion").getAsInt());
    }
    @Test void invalidDefaultsAndUnsupportedDynamicRateAreRejected() {
        assertThrows(CoreException.class,()->VdfLoader.load(JSON.replace("\"wave_speed\":0","\"wave_speed\":{\"time\":\"EFFECT_TIME\"}")));
        assertThrows(CoreException.class,()->VdfLoader.load(JSON.replace("\"wave_speed\":0","\"wave_speed\":0,\"wave_phase\":1000001")));
        assertThrows(CoreException.class,()->VdfLoader.load(JSON.replace("\"scale\":[{\"parameter\":\"gain\"},2]","\"scale\":[1]")));
    }
    @Test void legacyNumericUvAndStaticSplineKeepTheirWireVersion() {
        var document=JsonParser.parseString(JSON).getAsJsonObject();
        var geometry=document.getAsJsonArray("geometries").get(0).getAsJsonObject();
        geometry.addProperty("wave_amplitude",.1);geometry.addProperty("wave_frequency",2);geometry.remove("wave_phase");
        var surface=document.getAsJsonArray("materials").get(0).getAsJsonObject().getAsJsonObject("surface");
        surface.add("uv",JsonParser.parseString("{\"scale\":[10000001,-2],\"offset\":[0,0],\"rotation\":30}"));
        surface.add("flow",JsonParser.parseString("{\"strength\":1,\"direction\":[1,0],\"speed\":-2}"));
        var definition=VdfLoader.load(document.toString());
        assertNotEquals(21,JsonParser.parseString(CoreCompiler.toIrJson(definition)).getAsJsonObject().get("irVersion").getAsInt());
        var frame=new CoreEffectInstance.FrameBuffer(1);CoreEffectInstance.start(definition).snapshotInto(frame);
        assertEquals(10000001,frame.presentation[UV_SCALE_X],0);assertEquals(-2,frame.presentation[UV_SCALE_Y],0);
        assertEquals(0,frame.presentation[FLOW_PHASE],0);assertEquals(0,frame.presentation[WAVE_PHASE],0);
    }
    @Test void zeroAndNegativeUvExpressionsAreAllowed() {
        String json=JSON.replace("\"scale\":[{\"parameter\":\"gain\"},2]",
                "\"scale\":[{\"mul\":[-1,{\"parameter\":\"gain\"}]},{\"mul\":[0,{\"time\":\"ELEMENT_AGE\"}]}]");
        var instance=CoreEffectInstance.start(VdfLoader.load(json));instance.updateParameters(Map.of("gain",2.));
        var frame=new CoreEffectInstance.FrameBuffer(1);instance.snapshotInto(frame);
        assertEquals(-2,frame.presentation[UV_SCALE_X],0);assertEquals(0,frame.presentation[UV_SCALE_Y],0);
    }
    @Test void expressionDomainFailureDoesNotCommitParameterUpdate() {
        String json=JSON.replace("\"offset\":[{\"time\":\"PHASE_TIME\"},0]",
                "\"offset\":[{\"div\":[1,{\"parameter\":\"gain\"}]},0]");
        var instance=CoreEffectInstance.start(VdfLoader.load(json));
        var frame=new CoreEffectInstance.FrameBuffer(1);instance.snapshotInto(frame);double[] before=frame.presentation.clone();
        assertThrows(CoreException.class,()->instance.updateParameters(Map.of("gain",0.)));
        instance.snapshotInto(frame);assertArrayEquals(before,frame.presentation,0);
    }
    @Test void bufferedPresentationSamplingAllocatesZeroInSteadyState() {
        var bean=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
        org.junit.jupiter.api.Assumptions.assumeTrue(bean.isThreadAllocatedMemorySupported(),
                "Thread allocation counters are unavailable on this JVM");
        bean.setThreadAllocatedMemoryEnabled(true);
        var instance=instance();var frame=new CoreEffectInstance.FrameBuffer(1);instance.snapshotInto(frame);
        var interpolator=new CoreFrameInterpolator(1);interpolator.prepare(frame,frame);var sample=new CoreFrameInterpolator.ComponentSample();
        for(int i=0;i<20000;i++){instance.snapshotInto(frame);interpolator.sampleInto(0,.5,sample);instance.refinePresentationControls(frame,frame,0,sample);}
        long thread=Thread.currentThread().threadId(),start=bean.getThreadAllocatedBytes(thread);
        for(int i=0;i<1000;i++){instance.snapshotInto(frame);interpolator.sampleInto(0,.5,sample);instance.refinePresentationControls(frame,frame,0,sample);}
        assertEquals(0,bean.getThreadAllocatedBytes(thread)-start);
    }
}

