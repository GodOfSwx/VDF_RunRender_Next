package dev.archetype.vfx.core;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AdaptiveSplinePlanIsolationTest {
    private static String document(){return AdaptiveSplineWaveTest.document("[[0,0,0],[0,0,5]]","4",45.,256);}
    private static Model.SplineMeshGeometry changed(String field,String value) {
        var root=JsonParser.parseString(document()).getAsJsonObject();var g=root.getAsJsonArray("geometries").get(0).getAsJsonObject();
        g.add(field,JsonParser.parseString(value));return AdaptiveSplineSamplingTest.geometry(root.toString());
    }
    @Test void samplerCannotReuseAPlanForAnotherFrequencyOrAmplitudeContract() {
        var g=AdaptiveSplineSamplingTest.geometry(document());var sampler=new SplineSpawnSampler(g,true);
        sampler.prepare(g,null,null,null);double length=sampler.sampledLength();
        var higher=changed("wave_frequency","8");assertNotEquals(SplineSampling.parameters(g).length,SplineSampling.parameters(higher).length);
        assertFalse(sampler.accepts(higher));assertThrows(IllegalArgumentException.class,()->sampler.prepare(higher,null,null,null));
        sampler.prepare(g,null,null,null);assertEquals(length,sampler.sampledLength(),0);
        var none=changed("wave_amplitude","0");var emptySampler=new SplineSpawnSampler(none,true);
        assertFalse(emptySampler.accepts(g));
        assertTrue(sampler.accepts(changed("width","0.75")),"Dimensions alone do not change the adaptive plan");
    }
    @Test void samplerCannotDropProfileKeysOrReuseASmallerTwistPlan() {
        var g=AdaptiveSplineSamplingTest.geometry(document());var sampler=new SplineSpawnSampler(g);
        var profile=changed("width_profile","[{\"time\":0,\"value\":1},{\"time\":0.37,\"value\":2},{\"time\":1,\"value\":1}]");
        assertFalse(sampler.accepts(profile));assertThrows(IllegalArgumentException.class,()->sampler.prepare(profile,null,null,null));
        var root=JsonParser.parseString(document()).getAsJsonObject();var j=root.getAsJsonArray("geometries").get(0).getAsJsonObject();
        j.getAsJsonObject("adaptive_sampling").addProperty("max_twist_step_degrees",30);j.addProperty("twist_degrees",0);
        var zero=AdaptiveSplineSamplingTest.geometry(root.toString());j.addProperty("twist_degrees",720);
        var twisted=AdaptiveSplineSamplingTest.geometry(root.toString());
        assertFalse(new SplineSpawnSampler(zero,true).accepts(twisted));
    }
    @Test void adaptiveFrameRejectsChangedPointsBeforeMutatingPublishedState() {
        var g=AdaptiveSplineSamplingTest.geometry(document());var frames=SplineFrameBuffer.forGeometry(g);
        double[] before=new double[12],after=new double[12];frames.copyFrameInto(1,before,0);double length=frames.sampledLength();
        assertThrows(IllegalArgumentException.class,()->frames.update(new double[]{0,0,0,0,1,5},2));
        assertThrows(IllegalArgumentException.class,()->frames.update(new double[]{0,0,0,0,0,2,0,0,5},3));
        frames.copyFrameInto(1,after,0);assertArrayEquals(before,after,0);assertEquals(length,frames.sampledLength(),0);
        frames.update(new double[]{0,0,0,0,0,5},2);frames.copyFrameInto(1,after,0);assertArrayEquals(before,after,0);
    }
    @Test void uniformFramesContinueAcceptingMovingControlPoints() {
        var root=JsonParser.parseString(document()).getAsJsonObject();var j=root.getAsJsonArray("geometries").get(0).getAsJsonObject();
        j.remove("adaptive_sampling");j.addProperty("subdivisions",8);
        var g=AdaptiveSplineSamplingTest.geometry(root.toString());var frames=SplineFrameBuffer.forGeometry(g);
        frames.update(new double[]{0,0,0,0,0,4},2);assertEquals(4,frames.sampledLength(),0);
        frames.update(new double[]{0,0,0,0,1,5},2);assertTrue(frames.sampledLength()>5);
    }
}
