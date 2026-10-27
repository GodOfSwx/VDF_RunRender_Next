package dev.archetype.vfx.core;

import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AdaptiveSplineTwistTest {
    static String document(String twist, Double step, int budget) {
        var root=JsonParser.parseString(AdaptiveSplineSamplingTest.document("[[0,0,0],[0,0,5]]",.01,2,budget)).getAsJsonObject();
        var g=root.getAsJsonArray("geometries").get(0).getAsJsonObject();
        g.add("twist_degrees",JsonParser.parseString(twist));
        if(step!=null)g.getAsJsonObject("adaptive_sampling").addProperty("max_twist_step_degrees",step);
        return root.toString();
    }
    private static double[] knots(String json){return SplineSampling.parameters(AdaptiveSplineSamplingTest.geometry(json));}
    private static void angularBound(double[] t,double twist,double limit){
        assertEquals(0,t[0],0);assertEquals(1,t[t.length-1],0);
        for(int i=1;i<t.length;i++){
            assertTrue(t[i]>t[i-1]);assertTrue(Math.abs(twist)*(t[i]-t[i-1])<=limit+1e-10);
        }
    }
    @Test void missingTwoFullTurnsNowHasIntermediateOrientations(){
        double[] old=knots(document("720",null,32)),now=knots(document("720",30.,32));
        assertArrayEquals(new double[]{0,.5,1},old,0);
        for(double t:old)assertEquals(1,Math.cos(Math.toRadians(720*t)),1e-15,"Old rings alias two complete turns");
        assertEquals(25,now.length);angularBound(now,720,30);
        assertTrue(Arrays.stream(now).anyMatch(t->Math.abs(Math.sin(Math.toRadians(720*t)))>.9));
        assertArrayEquals(now,knots(document("-720",30.,32)),0);
    }
    @Test void stationaryTwistRetainsCheapGridAndOldConstructorDisablesControl(){
        assertArrayEquals(new double[]{0,.5,1},knots(document("0",30.,32)),0);
        assertEquals(0,new Model.AdaptiveSplineSampling(.01,2,32).maxTwistStepDegrees(),0);
        angularBound(knots(document("137",30.,32)),137,30);
    }
    @Test void dynamicProgramUsesFixedWorstCaseTopologyAcrossTime(){
        String json=document("{\"mul\":[720,{\"sin\":{\"time\":\"EFFECT_TIME\"}}]}",30.,32);
        var d=VdfLoader.load(json);var g=(Model.SplineMeshGeometry)d.geometries().get("curve").spec();
        assertNotNull(g.twistProgram());assertEquals(0,g.twistDegrees(),0);
        double[] fixed=SplineSampling.parameters(g);assertEquals(25,fixed.length);
        for(double twist:new double[]{-720,-719.9,-1,0,1,360,720})angularBound(fixed,twist,30);
        assertEquals(fixed.length,SplineFrameBuffer.forGeometry(g).ringCount());
        assertEquals(g,VdfLoader.load(d.toVdfJson()).geometries().get("curve").spec());
    }
    @Test void profileKeysAndIndependentCurveErrorSurviveTwistSeeding(){
        var r=JsonParser.parseString(document("720",30.,32)).getAsJsonObject();var j=r.getAsJsonArray("geometries").get(0).getAsJsonObject();
        j.add("control_points",JsonParser.parseString("[[0,1,0],[0,0,0],[1,0,0],[1,-1,0]]"));
        j.add("width_profile",JsonParser.parseString("[{\"time\":0,\"value\":1},{\"time\":0.3,\"value\":3},{\"time\":1,\"value\":1}]"));
        j.add("depth_profile",JsonParser.parseString("[{\"time\":0,\"value\":1},{\"time\":0.65,\"value\":2},{\"time\":1,\"value\":1}]"));
        var g=AdaptiveSplineSamplingTest.geometry(r.toString());double[] t=SplineSampling.parameters(g);
        for(double key:new double[]{.3,.65})assertEquals(1,Arrays.stream(t).filter(v->v==key).count());
        angularBound(t,720,30);AdaptiveSplineSamplingTest.denseOracle(g,t,.01);
        for(int span=0;span<3;span++){double a=span/3.,b=(span+1)/3.;assertTrue(Arrays.stream(t).filter(v->v>a&&v<=b).count()<=32);}
    }
    @Test void invalidOrInsufficientControlsRejectInsteadOfSilentlyDroppingTurns(){
        for(double step:new double[]{0,4.99,90.01})assertThrows(CoreException.class,()->VdfLoader.load(document("720",step,32)));
        assertThrows(CoreException.class,()->new Model.AdaptiveSplineSampling(.01,2,32,Double.NaN));
        assertThrows(CoreException.class,()->VdfLoader.load(document("720",5.,32)));
        assertThrows(CoreException.class,()->VdfLoader.load(document("720",30.,16)));
        assertThrows(CoreException.class,()->VdfLoader.load(document("{\"time\":\"EFFECT_TIME\"}",30.,16)));
        assertThrows(CoreException.class,()->new Model.AdaptiveSplineSampling(.01,2,32,Double.POSITIVE_INFINITY));
    }
    @Test void optionalFeatureNegotiatesIr35WithoutUpgradingOldDefinitions() throws Exception {
        var d=VdfLoader.load(document("720",30.,32));
        assertEquals(35,JsonParser.parseString(CoreCompiler.toIrJson(d)).getAsJsonObject().get("irVersion").getAsInt());
        assertEquals(33,JsonParser.parseString(CoreCompiler.toIrJson(VdfLoader.load(document("720",null,32)))).getAsJsonObject().get("irVersion").getAsInt());
        var caps=JsonParser.parseString(Files.readString(Path.of("targets/vdf-runrender-0.5.capabilities.json"))).getAsJsonObject();caps.addProperty("irVersion",34);
        assertTrue(CoreCompiler.analyze(d,CoreCompiler.loadCapabilities(caps.toString())).stream().anyMatch(e->e.feature().equals("ir:v35")));
        assertEquals(d.geometries().get("curve").spec(),VdfLoader.load(d.toVdfJson()).geometries().get("curve").spec());
    }
}
