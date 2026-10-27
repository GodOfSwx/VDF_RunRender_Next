package dev.archetype.vfx.core;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SplineSamplerCacheTest {
    private static Model.SplineMeshGeometry geometry(String coordinate) {
        String json=SplineSpawnTest.json().replace("\"paths\":[],",
                "\"paths\":[],\"parameters\":{\"len\":{\"default\":10,\"min\":1,\"max\":20,\"mutability\":\"RUNTIME\"}},")
                .replace("[0,0,10]","[0,0,"+coordinate+"]");
        return (Model.SplineMeshGeometry)VdfLoader.load(json).geometries().get("curve").spec();
    }
    private static final String LENGTH="{\"add\":[{\"parameter\":\"len\"},{\"add\":[{\"time\":\"EFFECT_TIME\"},{\"add\":[{\"time\":\"PHASE_TIME\"},{\"time\":\"ELEMENT_AGE\"}]}]}]}";
    private static void compareFresh(SplineSpawnSampler cached,Model.SplineMeshGeometry g,double[] params,double[] time) {
        double[] stack=new double[256],actual=new double[9],expected=new double[9];
        cached.prepare(g,params,time,stack);
        var fresh=new SplineSpawnSampler(g,true);fresh.prepare(g,params,time,stack);
        var section=new Model.SplineSpawnSpec("curve",Model.SplineSpawnSampling.STRATIFIED,10,0,Model.SplineSpawnSection.RING,.4,0,0);
        assertEquals(fresh.sampledLength(),cached.sampledLength(),0);
        for(double f:new double[]{0,.1,.5,.9,1}) {
            cached.sampleInto(section,f,.3,.25,actual);fresh.sampleInto(section,f,.3,.25,expected);
            assertArrayEquals(expected,actual,0);
        }
    }
    @Test void inPlaceInputsAndBackwardClocksMatchFreshTablesExactly() {
        var g=geometry(LENGTH);var sampler=new SplineSpawnSampler(g,true);
        double[] params={10},time={0,0,0};
        compareFresh(sampler,g,params,time);
        // Same values in different arrays remain the same mathematical input.
        compareFresh(sampler,g,params.clone(),time.clone());
        for(int clock=0;clock<3;clock++) {
            time[clock]=2;compareFresh(sampler,g,params,time);
            time[clock]=0;compareFresh(sampler,g,params,time);
        }
        params[0]=18;compareFresh(sampler,g,params,time);
        params[0]=10;compareFresh(sampler,g,params,time);
        sampler.sampleInto(1,new double[3]);assertEquals(10,sampler.sampledLength(),0);
    }
    @Test void replacementProgramsWithSameSeedAndClocksCannotReuseInputs() {
        var first=geometry("{\"add\":[{\"parameter\":\"len\"},{\"time\":\"EFFECT_TIME\"}]}");
        var changed=geometry("{\"add\":[{\"parameter\":\"len\"},{\"mul\":[2,{\"time\":\"EFFECT_TIME\"}]}]}");
        assertEquals(first.controlPoints(),changed.controlPoints());
        var sampler=new SplineSpawnSampler(first,true);double[] params={10},time={1,0,0};
        compareFresh(sampler,first,params,time);assertEquals(11,sampler.sampledLength(),0);
        compareFresh(sampler,changed,params,time);assertEquals(12,sampler.sampledLength(),0);
        compareFresh(sampler,first,params,time);assertEquals(11,sampler.sampledLength(),0);
    }
    @Test void failedPreparationNeverPublishesInvalidInputCache() {
        var g=geometry("{\"parameter\":\"len\"}");var sampler=new SplineSpawnSampler(g,true);
        double[] params={10},time={0,0,0},stack=new double[256];compareFresh(sampler,g,params,time);
        for(double bad:new double[]{0,Double.NaN,101}) {
            params[0]=bad;
            assertThrows(CoreException.class,()->sampler.prepare(g,params,time,stack));
            assertThrows(CoreException.class,()->sampler.prepare(g,params,time,stack));
            params[0]=10;compareFresh(sampler,g,params,time);
        }
    }
    @Test void staticReplacementAndNullParameterTimeOnlyInputsRemainValid() {
        var first=geometry("10");var changed=geometry("15");var sampler=new SplineSpawnSampler(first,true);
        compareFresh(sampler,first,null,null);compareFresh(sampler,changed,null,null);
        assertEquals(15,sampler.sampledLength(),0);
        var timed=geometry("{\"add\":[10,{\"time\":\"EFFECT_TIME\"}]}");
        double[] time={1,0,0};compareFresh(sampler,timed,null,time);
        time[0]=2;compareFresh(sampler,timed,null,time);assertEquals(12,sampler.sampledLength(),0);
        time[0]=1;compareFresh(sampler,timed,null,time);assertEquals(11,sampler.sampledLength(),0);
    }
}
