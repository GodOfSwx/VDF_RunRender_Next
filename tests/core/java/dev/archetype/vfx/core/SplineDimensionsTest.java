package dev.archetype.vfx.core;

import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static dev.archetype.vfx.core.PresentationChannels.*;
import static org.junit.jupiter.api.Assertions.*;

class SplineDimensionsTest {
    private static String json() {
        return PresentationAnimationTest.JSON.replace("\"wave_speed\":0",
                "\"wave_speed\":0,\"width\":{\"add\":[0.25,{\"mul\":[{\"time\":\"ELEMENT_AGE\"},{\"time\":\"ELEMENT_AGE\"}]}]},"
                +"\"depth\":{\"mul\":[0.5,{\"parameter\":\"gain\"}]},\"twist_degrees\":{\"mul\":[360,{\"time\":\"EFFECT_TIME\"}]}");
    }
    @Test void dimensionsUseExactFractionalClock() {
        var instance=CoreEffectInstance.start(VdfLoader.load(json()));
        var before=new CoreEffectInstance.FrameBuffer(1);var after=new CoreEffectInstance.FrameBuffer(1);
        instance.snapshotInto(before);instance.advance(.05);instance.snapshotInto(after);
        var interpolator=new CoreFrameInterpolator(1);interpolator.prepare(before,after);
        var sample=new CoreFrameInterpolator.ComponentSample();interpolator.sampleInto(0,.5,sample);
        assertTrue(instance.refinePresentationControls(before,after,0,sample));
        assertEquals(.250625,sample.presentation[SPLINE_WIDTH],1e-12);
        assertEquals(.5,sample.presentation[SPLINE_DEPTH],0);
        assertEquals(9,sample.presentation[SPLINE_TWIST],1e-12);
        instance.snapshotInto(after);assertEquals(18,after.presentation[SPLINE_TWIST],1e-12);
    }
    @Test void omittedDepthInheritsWidthExpression() {
        String document=json().replace("\"depth\":{\"mul\":[0.5,{\"parameter\":\"gain\"}]},","");
        var instance=CoreEffectInstance.start(VdfLoader.load(document));instance.advance(.5);
        var frame=new CoreEffectInstance.FrameBuffer(1);instance.snapshotInto(frame);
        assertEquals(.5,frame.presentation[SPLINE_WIDTH],0);
        assertEquals(frame.presentation[SPLINE_WIDTH],frame.presentation[SPLINE_DEPTH],0);
        var explicit=CoreEffectInstance.start(VdfLoader.load(document.replace("\"wave_speed\":0","\"wave_speed\":0,\"depth\":0.1")));
        explicit.advance(.5);explicit.snapshotInto(frame);assertEquals(.1,frame.presentation[SPLINE_DEPTH],0);
    }
    @Test void dimensionalProgramsRequireIr22AndSurviveJsonRoundTrip() throws Exception {
        var definition=VdfLoader.load(json());
        assertEquals(22,JsonParser.parseString(CoreCompiler.toIrJson(definition)).getAsJsonObject().get("irVersion").getAsInt());
        var target=JsonParser.parseString(Files.readString(Path.of("targets/vdf-runrender-0.5.capabilities.json"))).getAsJsonObject();
        target.addProperty("irVersion",21);
        assertTrue(CoreCompiler.analyze(definition,CoreCompiler.loadCapabilities(target.toString())).stream().anyMatch(e->e.feature().equals("ir:v22")));
        var reload=VdfLoader.load(definition.toVdfJson());
        var instance=CoreEffectInstance.start(reload);instance.advance(.3);
        var frame=new CoreEffectInstance.FrameBuffer(1);instance.snapshotInto(frame);
        assertEquals(.34,frame.presentation[SPLINE_WIDTH],1e-12);
        assertEquals(108,frame.presentation[SPLINE_TWIST],1e-12);
    }
    @Test void checkpointRestoresDimensionsAndMaterialStateTogether() {
        var instance=CoreEffectInstance.start(VdfLoader.load(json()));var definition=instance.definition();instance.advance(.2);
        String saved=instance.exportCheckpointJson();var frame=new CoreEffectInstance.FrameBuffer(1);instance.snapshotInto(frame);
        double[] expected=frame.presentation.clone();instance.updateParameters(Map.of("gain",2.));instance.advance(.3);
        assertSame(definition,instance.definition(),"Nested runtime parameters must not rebuild the definition");
        instance.restoreCheckpointJson(saved);instance.snapshotInto(frame);assertArrayEquals(expected,frame.presentation,0);
    }
    @Test void invalidDepthUpdateRollsBackEveryPresentationChannel() {
        var instance=CoreEffectInstance.start(VdfLoader.load(json()));var frame=new CoreEffectInstance.FrameBuffer(1);instance.snapshotInto(frame);
        double[] expected=frame.presentation.clone();long version=frame.parameterVersion;
        assertThrows(CoreException.class,()->instance.updateParameters(Map.of("gain",0.)));
        instance.snapshotInto(frame);assertEquals(version,frame.parameterVersion);assertArrayEquals(expected,frame.presentation,0);
    }
    @Test void fullTurnsAndDimensionalLimitsAreExplicit() {
        for(double degrees:new double[]{-720,-360,0,360,720}) {
            String document=json().replace("\"twist_degrees\":{\"mul\":[360,{\"time\":\"EFFECT_TIME\"}]}","\"twist_degrees\":"+degrees);
            var frame=new CoreEffectInstance.FrameBuffer(1);CoreEffectInstance.start(VdfLoader.load(document)).snapshotInto(frame);
            assertEquals(degrees,frame.presentation[SPLINE_TWIST],0);
        }
        for(String value:new String[]{"0","-1","101"})assertThrows(CoreException.class,()->VdfLoader.load(json().replace(
                "\"depth\":{\"mul\":[0.5,{\"parameter\":\"gain\"}]}","\"depth\":"+value)));
        assertThrows(CoreException.class,()->VdfLoader.load(json().replace("\"twist_degrees\":{\"mul\":[360,{\"time\":\"EFFECT_TIME\"}]}","\"twist_degrees\":721")));
    }
    @Test void templateOwnsItsInputsAndRejectsInvalidScratch() {
        double[] frames={0,0,0,1,0,0,0,1,0,0,0,1, 0,0,2,1,0,0,0,1,0,0,0,1};
        double[] sections={.5,0,-.25,.5,-.25,-.5, .5,0,-.25,.5,-.25,-.5};
        int[] nodes={0,1,4,3,1,2,5,4,2,0,3,5};float[] uv=new float[24];
        var template=new SplineMeshTemplate(2,3,frames,sections,nodes,uv);
        java.util.Arrays.fill(frames,0);java.util.Arrays.fill(sections,0);java.util.Arrays.fill(nodes,0);java.util.Arrays.fill(uv,99);
        double[] p=new double[template.nodeCount()*3],n=new double[p.length];float[] out=new float[template.vertexCount()*8];
        template.deformInto(2,4,360,p,n,out);
        assertEquals(1,out[0],0);assertEquals(0,out[1],0);assertEquals(0,out[6],0);
        assertThrows(IllegalArgumentException.class,()->template.deformInto(2,4,0,p,p,out));
        assertThrows(IllegalArgumentException.class,()->template.deformInto(Double.NaN,4,0,p,n,out));
        assertThrows(IllegalArgumentException.class,()->template.deformInto(2,4,721,p,n,out));
        assertThrows(IllegalArgumentException.class,()->new SplineMeshTemplate(2,3,frames,sections,nodes,uv));
    }
}
