package dev.archetype.vfx.core;

import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AdaptiveSplineSamplingTest {
    static String document(String points,double error,int min,int max) {
        return SplineDistanceFollowTest.document(2,"CLAMP").replace("[[0,0,0],[0,0,10]]",points)
                .replace("\"subdivisions\":8","\"adaptive_sampling\":{\"max_chord_error\":"+error+",\"min_subdivisions\":"+min+",\"max_subdivisions\":"+max+"}");
    }
    static Model.SplineMeshGeometry geometry(String json) {return (Model.SplineMeshGeometry)VdfLoader.load(json).geometries().get("curve").spec();}
    private static String profiles(String json,String width,String depth){
        var root=JsonParser.parseString(json).getAsJsonObject();var g=root.getAsJsonArray("geometries").get(0).getAsJsonObject();
        g.add("width_profile",JsonParser.parseString(width));g.add("depth_profile",JsonParser.parseString(depth));return root.toString();
    }
    @Test void adaptivePlanRetainsNondyadicWidthAndDepthPeaks(){
        String json=profiles(document("[[0,0,0],[0,0,10]]",.01,2,32),
                "[{\"time\":0,\"value\":0.1},{\"time\":0.3,\"value\":3},{\"time\":1,\"value\":0.1}]",
                "[{\"time\":0,\"value\":1},{\"time\":0.65,\"value\":2},{\"time\":1,\"value\":1}]");
        var g=geometry(json);double[] knots=SplineSampling.parameters(g);
        assertTrue(java.util.Arrays.stream(knots).anyMatch(t->t==.3),"A straight centerline must not drop the authored width peak");
        assertTrue(java.util.Arrays.stream(knots).anyMatch(t->t==.65),"Depth peak needs its own exact ring");
        assertTrue(java.util.Arrays.stream(knots).anyMatch(t->t==.5),"Minimum dyadic sampling remains present");
        assertTrue(knots.length<=33);denseOracle(g,knots,.01);
        assertEquals(knots.length,SplineFrameBuffer.forGeometry(g).ringCount());
    }
    @Test void profileSeedSegmentsStillRespectCenterlineBoundAndDeduplicateKeys(){
        String profile="[{\"time\":0,\"value\":1},{\"time\":0.45,\"value\":2},{\"time\":0.52,\"value\":0.2},{\"time\":1,\"value\":1}]";
        var g=geometry(profiles(document("[[0,1,0],[0,0,0],[1,0,0],[1,-1,0]]",.002,2,32),profile,profile));
        double[] knots=SplineSampling.parameters(g);denseOracle(g,knots,.002);
        for(double key:new double[]{.45,.52})assertEquals(1,java.util.Arrays.stream(knots).filter(t->t==key).count());
        for(int span=0;span<3;span++){
            double start=span/3.,end=(span+1)/3.;
            assertTrue(java.util.Arrays.stream(knots).filter(t->t>start&&t<=end).count()<=32);
        }
    }
    @Test void insufficientProfileBudgetIsRejectedInsteadOfDroppingPeaks(){
        String profile="[{\"time\":0,\"value\":1},{\"time\":0.3,\"value\":2},{\"time\":1,\"value\":1}]";
        assertThrows(CoreException.class,()->geometry(profiles(document("[[0,0,0],[0,0,10]]",.01,2,2),profile,profile)));
    }
    @Test void straightCurveUsesMinimumAndOldUniformPlanRetainsExactKnots() {
        var g=geometry(document("[[0,0,0],[0,0,10]]",.01,2,32));
        assertArrayEquals(new double[]{0,.5,1},SplineSampling.parameters(g),0);
        var legacy=geometry(SplineDistanceFollowTest.document(2,"CLAMP"));double[] knots=SplineSampling.parameters(legacy);
        assertEquals(9,knots.length);for(int i=0;i<knots.length;i++)assertEquals(i/8.,knots[i],0);
        var a=CoreEffectInstance.start(VdfLoader.load(document("[[0,0,0],[0,0,10]]",.01,2,32)));a.advance(.1);var f=a.newParticleFrameBuffer();a.snapshotParticlesInto(f);
        for(int i=0;i<f.count;i++){assertEquals((i+.5)+.2,f.z[i],1e-12);assertEquals(2,f.velocityZ[i],2e-8);}
    }
    @Test void controlHullBoundCoversInflectionMissedByMidpointOnlyTest() {
        String points="[[0,1,0],[0,0,0],[1,0,0],[1,-1,0]]";
        var g=geometry(document(points,.002,2,32));double[] knots=SplineSampling.parameters(g);
        int middle=0;for(double t:knots)if(t>1./3&&t<2./3)middle++;
        assertTrue(middle>1,"Inflected span needs more than midpoint subdivision");denseOracle(g,knots,.002);
    }
    @Test void denseIndependentCurveOracleAcrossAxesAndTranslation() {
        for(int permutation=0;permutation<3;permutation++) {
            var root=JsonParser.parseString(document("[[0,0,0],[0,0,1],[2,1,1],[2,1,3]]",.01,2,32)).getAsJsonObject();
            var points=root.getAsJsonArray("geometries").get(0).getAsJsonObject().getAsJsonArray("control_points");
            for(var p:points){var a=p.getAsJsonArray();double[] v={a.get(0).getAsDouble(),a.get(1).getAsDouble(),a.get(2).getAsDouble()};for(int axis=0;axis<3;axis++)a.set(axis,new com.google.gson.JsonPrimitive(v[(axis+permutation)%3]+20));}
            var g=geometry(root.toString());var knots=SplineSampling.parameters(g);assertTrue(knots.length>7);assertTrue(knots.length<97);denseOracle(g,knots,.01);
        }
    }
    @Test void framesAndSamplerShareTheSameNonuniformCenterlineAndDistance() {
        var g=geometry(document("[[0,0,0],[0,0,1],[2,1,1],[2,1,3]]",.01,2,32));double[] knots=SplineSampling.parameters(g);
        var frames=SplineFrameBuffer.forGeometry(g);var sampler=new SplineSpawnSampler(g,true);sampler.prepare(g,null,null,null);
        assertEquals(knots.length,frames.ringCount());assertEquals(sampler.sampledLength(),frames.sampledLength(),0);
        double[] frame=new double[12],last=new double[12],point=new double[9];double distance=0;
        var section=new Model.SplineSpawnSpec("curve",Model.SplineSpawnSampling.STRATIFIED,10,0,Model.SplineSpawnSection.RING,.2,0,0);
        for(int i=0;i<knots.length;i++) {
            frames.copyFrameInto(i,frame,0);
            if(i>0)distance+=Math.hypot(Math.hypot(frame[0]-last[0],frame[1]-last[1]),frame[2]-last[2]);
            sampler.sampleInto(section,distance/sampler.sampledLength(),0,.5,point);
            for(int a=0;a<3;a++)assertEquals(frame[a]+.2*frame[3+a],point[a],2e-14);
            System.arraycopy(frame,0,last,0,12);
        }
        var different=geometry(document("[[0,0,0],[0,0,1],[2,2,1],[2,1,3]]",.01,2,32));
        assertFalse(sampler.accepts(different));assertThrows(IllegalArgumentException.class,()->sampler.prepare(different,null,null,null));
    }
    @Test void insufficientBudgetAndDynamicControlsAreRejectedAndIr33Negotiates() throws Exception {
        String json=document("[[0,0,0],[0,0,1],[2,1,1],[2,1,3]]",.01,2,32);
        var d=VdfLoader.load(json);assertEquals(33,JsonParser.parseString(CoreCompiler.toIrJson(d)).getAsJsonObject().get("irVersion").getAsInt());
        assertEquals(d.geometries().get("curve").spec(),VdfLoader.load(d.toVdfJson()).geometries().get("curve").spec());
        var caps=JsonParser.parseString(Files.readString(Path.of("targets/vdf-runrender-0.5.capabilities.json"))).getAsJsonObject();caps.addProperty("irVersion",32);
        assertTrue(CoreCompiler.analyze(d,CoreCompiler.loadCapabilities(caps.toString())).stream().anyMatch(e->e.feature().equals("ir:v33")));
        assertThrows(CoreException.class,()->VdfLoader.load(json.replace("\"max_subdivisions\":32","\"max_subdivisions\":2")));
        assertThrows(CoreException.class,()->VdfLoader.load(json.replace("\"adaptive_sampling\":","\"subdivisions\":8,\"adaptive_sampling\":")));
        assertThrows(CoreException.class,()->VdfLoader.load(json.replace("[2,1,3]","[2,1,{\"add\":[3,{\"time\":\"EFFECT_TIME\"}]}]")));
        assertThrows(CoreException.class,()->new Model.AdaptiveSplineSampling(.01,3,32));
        assertThrows(CoreException.class,()->new Model.AdaptiveSplineSampling(Double.NaN,2,32));
    }
    static void denseOracle(Model.SplineMeshGeometry g,double[] knots,double tolerance) {
        double[] a=new double[3],b=new double[3],q=new double[3];
        for(int i=1;i<knots.length;i++) {
            evaluate(g.controlPoints(),knots[i-1],a);evaluate(g.controlPoints(),knots[i],b);
            for(int j=0;j<=100;j++) {
                evaluate(g.controlPoints(),knots[i-1]+(knots[i]-knots[i-1])*j/100,q);
                double dx=b[0]-a[0],dy=b[1]-a[1],dz=b[2]-a[2],norm=dx*dx+dy*dy+dz*dz;
                double u=norm==0?0:Math.clamp(((q[0]-a[0])*dx+(q[1]-a[1])*dy+(q[2]-a[2])*dz)/norm,0,1);
                assertTrue(Math.hypot(Math.hypot(q[0]-a[0]-u*dx,q[1]-a[1]-u*dy),q[2]-a[2]-u*dz)<=tolerance+1e-12);
            }
        }
    }
    static void evaluate(List<Model.Vec3> points,double t,double[] out) {
        int n=points.size(),span=Math.min(n-2,(int)(t*(n-1)));double u=t*(n-1)-span;
        double[] weights={(-u+2*u*u-u*u*u)*.5,1-2.5*u*u+1.5*u*u*u,(u+4*u*u-3*u*u*u)*.5,(-u*u+u*u*u)*.5};
        for(int a=0;a<3;a++){out[a]=0;for(int k=0;k<4;k++){var p=points.get(Math.clamp(span+k-1,0,n-1));out[a]+=weights[k]*(a==0?p.x():a==1?p.y():p.z());}}
    }
}
