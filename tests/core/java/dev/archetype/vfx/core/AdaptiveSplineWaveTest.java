package dev.archetype.vfx.core;

import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AdaptiveSplineWaveTest {
    static String document(String points,String frequency,Double step,int budget) {
        var root=JsonParser.parseString(AdaptiveSplineSamplingTest.document(points,.01,2,budget)).getAsJsonObject();
        var g=root.getAsJsonArray("geometries").get(0).getAsJsonObject();
        g.addProperty("wave_amplitude",.18);g.add("wave_frequency",JsonParser.parseString(frequency));
        if(step!=null)g.getAsJsonObject("adaptive_sampling").addProperty("max_wave_step_degrees",step);
        return root.toString();
    }
    private static double[] knots(String json){return SplineSampling.parameters(AdaptiveSplineSamplingTest.geometry(json));}
    private static void bound(Model.SplineMeshGeometry g,double frequency,double limit) {
        var frames=SplineFrameBuffer.forGeometry(g);float previous=0;
        assertEquals(0,frames.longitudinalUv[0],0);assertEquals(1,frames.longitudinalUv[frames.ringCount()-1],0);
        for(int i=1;i<frames.ringCount();i++) {
            float v=(float)frames.longitudinalUv[i];
            assertTrue(v>=previous);assertTrue(360*frequency*(v-previous)<=limit,"Exported float phase step exceeded at ring "+i);
            previous=v;
        }
        var sampler=new SplineSpawnSampler(g,true);sampler.prepare(g,null,null,null);
        assertEquals(frames.sampledLength(),sampler.sampledLength(),0);
    }
    @Test void straightSparseGridAliasesFourWavesButRefinementPreservesThem() {
        String points="[[0,0,0],[0,0,5]]";
        double[] old=knots(document(points,"4",null,32));assertArrayEquals(new double[]{0,.5,1},old,0);
        for(double t:old)assertEquals(0,Math.sin(2*Math.PI*4*t),1e-14);
        var g=AdaptiveSplineSamplingTest.geometry(document(points,"4",45.,128));double[] fine=SplineSampling.parameters(g);
        assertTrue(fine.length>32);assertTrue(fine.length<=129);bound(g,4,45);
        for(double t:old)assertTrue(Arrays.stream(fine).anyMatch(x->x==t));
        assertTrue(Arrays.stream(SplineFrameBuffer.forGeometry(g).longitudinalUv).anyMatch(v->Math.abs(Math.sin(2*Math.PI*4*v))>.95));
    }
    @Test void phaseUsesMetricDistanceOnUnevenCurvesAcrossAxesAndLargeTranslations() {
        String points="[[0,0,0],[0,0,0.1],[4,1,2],[4,1,8]]";
        for(int permutation=0;permutation<3;permutation++) {
            var root=JsonParser.parseString(document(points,"4",45.,256)).getAsJsonObject();
            for(var p:root.getAsJsonArray("geometries").get(0).getAsJsonObject().getAsJsonArray("control_points")) {
                var a=p.getAsJsonArray();double[] v={a.get(0).getAsDouble(),a.get(1).getAsDouble(),a.get(2).getAsDouble()};
                for(int axis=0;axis<3;axis++)a.set(axis,new com.google.gson.JsonPrimitive(v[(axis+permutation)%3]+20));
            }
            var g=AdaptiveSplineSamplingTest.geometry(root.toString());bound(g,4,45);
            AdaptiveSplineSamplingTest.denseOracle(g,SplineSampling.parameters(g),.01);
            // Authored points are local and restricted to +/-100. Test the raw
            // planner separately at world-size magnitudes without loosening that contract.
            var translated=g.controlPoints().stream().map(p->new Model.Vec3(p.x()+1e6,p.y()+1e6,p.z()+1e6)).toList();
            assertArrayEquals(SplineSampling.parameters(g),SplineSampling.parameters(translated,g.adaptiveSampling(),g.widthProfile(),g.depthProfile(),0,4),0);
        }
    }
    @Test void dynamicFrequencyReservesWorstCaseAndNeverRetessellatesAtTimeZero() {
        var g=AdaptiveSplineSamplingTest.geometry(document("[[0,0,0],[0,0,5]]","{\"mul\":[32,{\"sin\":{\"time\":\"EFFECT_TIME\"}}]}",90.,256));
        assertNotNull(g.waveFrequencyProgram());assertEquals(0,g.waveFrequency(),0);
        bound(g,32,90);assertTrue(SplineSampling.parameters(g).length>128);
        var r=JsonParser.parseString(document("[[0,0,0],[0,0,5]]","4",45.,128)).getAsJsonObject();
        r.getAsJsonArray("geometries").get(0).getAsJsonObject().add("wave_amplitude",JsonParser.parseString("{\"mul\":[0.18,{\"sin\":{\"time\":\"EFFECT_TIME\"}}]}"));
        var dynamic=AdaptiveSplineSamplingTest.geometry(r.toString());assertEquals(0,dynamic.waveAmplitude(),0);bound(dynamic,4,45);
        assertTrue(SplineSampling.parameters(dynamic).length>32);
    }
    @Test void disabledOrWaveFreeDefinitionsKeepOldGridAndConstructors() {
        var root=JsonParser.parseString(document("[[0,0,0],[0,0,5]]","32",45.,256)).getAsJsonObject();
        root.getAsJsonArray("geometries").get(0).getAsJsonObject().addProperty("wave_amplitude",0);
        assertArrayEquals(new double[]{0,.5,1},knots(root.toString()),0);
        assertArrayEquals(new double[]{0,.5,1},knots(document("[[0,0,0],[0,0,5]]","0",45.,256)),0);
        assertEquals(0,new Model.AdaptiveSplineSampling(.01,2,32).maxWaveStepDegrees(),0);
        assertEquals(0,new Model.AdaptiveSplineSampling(.01,2,32,30).maxWaveStepDegrees(),0);
    }
    @Test void refinementKeepsProfileKeysTwistAndCurveErrorBound() {
        var root=JsonParser.parseString(document("[[0,1,0],[0,0,0],[1,0,0],[1,-1,0]]","4",45.,256)).getAsJsonObject();
        var j=root.getAsJsonArray("geometries").get(0).getAsJsonObject();
        j.addProperty("twist_degrees",720);j.getAsJsonObject("adaptive_sampling").addProperty("max_twist_step_degrees",30);
        j.add("width_profile",JsonParser.parseString("[{\"time\":0,\"value\":1},{\"time\":0.3,\"value\":3},{\"time\":1,\"value\":1}]"));
        var g=AdaptiveSplineSamplingTest.geometry(root.toString());double[] t=SplineSampling.parameters(g);
        assertEquals(1,Arrays.stream(t).filter(v->v==.3).count());bound(g,4,45);AdaptiveSplineSamplingTest.denseOracle(g,t,.01);
        for(int i=1;i<t.length;i++)assertTrue(720*(t[i]-t[i-1])<=30+1e-10);
        for(int span=0;span<3;span++){double a=span/3.,b=(span+1)/3.;assertTrue(Arrays.stream(t).filter(v->v>a&&v<=b).count()<=256);}
    }
    @Test void invalidOrInsufficientBudgetsRejectWithoutDroppingWaves() {
        for(double step:new double[]{0,4.99,90.01})assertThrows(CoreException.class,()->knots(document("[[0,0,0],[0,0,5]]","4",step,32)));
        for(double step:new double[]{Double.NaN,Double.POSITIVE_INFINITY})assertThrows(CoreException.class,()->new Model.AdaptiveSplineSampling(.01,2,256,0,step));
        assertThrows(CoreException.class,()->new Model.AdaptiveSplineSampling(.01,2,64));
        assertThrows(CoreException.class,()->new Model.AdaptiveSplineSampling(.01,2,512,0,45));
        assertThrows(CoreException.class,()->new Model.AdaptiveSplineSampling(.01,2,63,0,45));
        assertThrows(CoreException.class,()->knots(document("[[0,0,0],[0,0,5]]","4",45.,16)));
        assertThrows(CoreException.class,()->knots(document("[[0,0,0],[0,0,5]]","32",45.,256)));
    }
    @Test void newContractRequiresIr37AndOldContractRemainsIr33() throws Exception {
        var d=VdfLoader.load(document("[[0,0,0],[0,0,5]]","4",45.,128));
        assertEquals(37,JsonParser.parseString(CoreCompiler.toIrJson(d)).getAsJsonObject().get("irVersion").getAsInt());
        assertEquals(33,JsonParser.parseString(CoreCompiler.toIrJson(VdfLoader.load(document("[[0,0,0],[0,0,5]]","4",null,32)))).getAsJsonObject().get("irVersion").getAsInt());
        var caps=JsonParser.parseString(Files.readString(Path.of("targets/vdf-runrender-0.5.capabilities.json"))).getAsJsonObject();caps.addProperty("irVersion",36);
        assertTrue(CoreCompiler.analyze(d,CoreCompiler.loadCapabilities(caps.toString())).stream().anyMatch(e->e.feature().equals("ir:v37")));
        assertEquals(d.geometries().get("curve").spec(),VdfLoader.load(d.toVdfJson()).geometries().get("curve").spec());
    }
}
