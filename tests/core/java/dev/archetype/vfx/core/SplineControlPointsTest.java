package dev.archetype.vfx.core;

import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.lang.management.ManagementFactory;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SplineControlPointsTest {
    static String json() {
        return PresentationAnimationTest.JSON.replace("[[0,0,0],[0,0,2]]",
                "[[0,0,0],[{\"mul\":[{\"parameter\":\"gain\"},{\"mul\":[{\"time\":\"ELEMENT_AGE\"},{\"time\":\"ELEMENT_AGE\"}]}]},0,2]]");
    }
    @Test void nonlinearPointsUseRenderClockWithoutAdvancingCore() {
        var instance=CoreEffectInstance.start(VdfLoader.load(json()));var a=new CoreEffectInstance.FrameBuffer(1);var b=new CoreEffectInstance.FrameBuffer(1);
        instance.snapshotInto(a);instance.advance(.05);instance.snapshotInto(b);
        assertEquals(2,b.splineControlPointCounts[0]);assertEquals(.0025,b.splineControlPoints[3],1e-12);
        var interp=new CoreFrameInterpolator(1);interp.prepare(a,b);var sample=new CoreFrameInterpolator.ComponentSample();interp.sampleInto(0,.5,sample);
        assertEquals(.00125,sample.splineControlPoints[3],1e-12);
        assertTrue(instance.refinePresentationControls(a,b,0,sample));assertEquals(.000625,sample.splineControlPoints[3],1e-12);
        assertEquals(.05,instance.effectTimeSeconds(),0);
        var immutable=instance.snapshot().components().getFirst().properties().splineControlPoints();
        assertEquals(2,immutable.count());assertEquals(.0025,immutable.get(1).x(),1e-12);
        b.splineControlPoints[3]=99;assertEquals(.0025,immutable.get(1).x(),1e-12);
    }
    @Test void parameterBoundaryUsesSnapshotsAndCheckpointRestoresPoints() {
        var instance=CoreEffectInstance.start(VdfLoader.load(json()));var definition=instance.definition();instance.advance(.2);
        var a=new CoreEffectInstance.FrameBuffer(1);var b=new CoreEffectInstance.FrameBuffer(1);instance.snapshotInto(a);
        String saved=instance.exportCheckpointJson();var immutable=instance.snapshot();instance.updateParameters(Map.of("gain",2.));instance.snapshotInto(b);
        assertSame(definition,instance.definition());var interp=new CoreFrameInterpolator(1);interp.prepare(a,b);
        var sample=new CoreFrameInterpolator.ComponentSample();interp.sampleInto(0,.5,sample);
        assertFalse(instance.refinePresentationControls(a,b,0,sample));assertEquals(.06,sample.splineControlPoints[3],1e-12);
        var bufferSaved=BufferCheckpoint.capture(a);a.splineControlPoints[3]=99;bufferSaved.restoreInto(a);assertEquals(.04,a.splineControlPoints[3],1e-12);
        instance.restoreCheckpointJson(saved);instance.snapshotInto(b);assertEquals(.04,b.splineControlPoints[3],1e-12);
        assertEquals(immutable,instance.snapshot());assertEquals(immutable.hashCode(),instance.snapshot().hashCode());
    }
    @Test void controlProgramsRequireIr23AndRoundTrip() throws Exception {
        var definition=VdfLoader.load(json());assertEquals(23,JsonParser.parseString(CoreCompiler.toIrJson(definition)).getAsJsonObject().get("irVersion").getAsInt());
        var caps=JsonParser.parseString(Files.readString(Path.of("targets/vdf-runrender-0.5.capabilities.json"))).getAsJsonObject();caps.addProperty("irVersion",22);
        assertTrue(CoreCompiler.analyze(definition,CoreCompiler.loadCapabilities(caps.toString())).stream().anyMatch(e->e.feature().equals("ir:v23")));
        var instance=CoreEffectInstance.start(VdfLoader.load(definition.toVdfJson()));instance.advance(.3);
        var frame=new CoreEffectInstance.FrameBuffer(1);instance.snapshotInto(frame);assertEquals(.09,frame.splineControlPoints[3],1e-12);
        var numeric=VdfLoader.load(PresentationAnimationTest.JSON);
        assertFalse(((Model.SplineMeshGeometry)numeric.geometries().get("g").spec()).hasDynamicControlPoints());
        var numericInstance=CoreEffectInstance.start(numeric);var compact=numericInstance.newFrameBuffer();numericInstance.snapshotInto(compact);
        assertEquals(0,compact.splineControlPoints.length);assertEquals(0,compact.splineControlPointCounts[0]);
        assertEquals(21,JsonParser.parseString(CoreCompiler.toIrJson(numeric)).getAsJsonObject().get("irVersion").getAsInt());
    }
    @Test void invalidCoordinateOrCollapsedPointsRejectParametersAtomically() {
        for(String points:new String[]{"[[0,0,0],[{\"mul\":[50,{\"parameter\":\"gain\"}]},0,2]]",
                "[[0,0,0],[0,0,{\"mul\":[2,{\"parameter\":\"gain\"}]}]]"}) {
            String document=PresentationAnimationTest.JSON.replace("[[0,0,0],[0,0,2]]",points)
                    .replace("\"wave_amplitude\":{\"mul\":[0.1,{\"parameter\":\"gain\"}]}","\"wave_amplitude\":0.1");
            var instance=CoreEffectInstance.start(VdfLoader.load(document));var frame=new CoreEffectInstance.FrameBuffer(1);instance.snapshotInto(frame);
            double[] expected=frame.splineControlPoints.clone();long version=frame.parameterVersion;
            assertThrows(CoreException.class,()->instance.updateParameters(Map.of("gain",points.contains("50")?3.:0.)));
            instance.snapshotInto(frame);assertEquals(version,frame.parameterVersion);assertArrayEquals(expected,frame.splineControlPoints,0);
        }
        assertThrows(CoreException.class,()->SplineControlPoints.validate(new double[]{0,0,0,Double.NaN,0,2},0,2));
    }
    @Test void bufferedControlSamplingAllocatesZeroAfterWarmup() {
        var bean=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();org.junit.jupiter.api.Assumptions.assumeTrue(bean.isThreadAllocatedMemorySupported(),
                "Thread allocation counters are unavailable on this JVM");
        bean.setThreadAllocatedMemoryEnabled(true);var instance=CoreEffectInstance.start(VdfLoader.load(json()));
        var frame=new CoreEffectInstance.FrameBuffer(1);instance.snapshotInto(frame);var interp=new CoreFrameInterpolator(1);interp.prepare(frame,frame);
        var sample=new CoreFrameInterpolator.ComponentSample();
        for(int i=0;i<20000;i++){instance.snapshotInto(frame);interp.sampleInto(0,.5,sample);instance.refinePresentationControls(frame,frame,0,sample);}
        long thread=Thread.currentThread().threadId(),start=bean.getThreadAllocatedBytes(thread);
        for(int i=0;i<1000;i++){instance.snapshotInto(frame);interp.sampleInto(0,.5,sample);instance.refinePresentationControls(frame,frame,0,sample);}
        assertEquals(0,bean.getThreadAllocatedBytes(thread)-start);
    }
}
