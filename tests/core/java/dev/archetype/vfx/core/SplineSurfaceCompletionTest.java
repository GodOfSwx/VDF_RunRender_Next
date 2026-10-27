package dev.archetype.vfx.core;

import com.google.gson.JsonParser;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static dev.archetype.vfx.core.Model.*;

class SplineSurfaceCompletionTest {
    static String json(){return AnimatedSplineSurfaceTest.json().replace("\"width\":2","\"section_morph\":[{\"time\":0,\"section\":\"DIAMOND\"},{\"time\":0.5,\"section\":\"STAR\"},{\"time\":1,\"section\":\"RIBBON\"}],\"width\":2")
        .replace("\"section\":\"MESH_SURFACE\"","\"section\":\"MESH_SURFACE\",\"surface_distribution\":\"AREA\"");}
    @Test void morphCorrespondenceHasFixedTopologyAtEveryKeyAndRewindsExactly() {
        var d=VdfLoader.load(json());var g=(SplineMeshGeometry)d.geometries().get("curve").spec();var plan=new SplineSectionMorphPlan(g);
        assertEquals(24,plan.sides());double[] out=new double[48],expected=new double[48];plan.sampleInto(0,expected);
        for(double p:new double[]{0,.001,.25,.5,.501,.999,1,0}){plan.sampleInto(p,out);for(double v:out)assertTrue(Double.isFinite(v));}
        assertArrayEquals(expected,out,0);assertThrows(IllegalArgumentException.class,()->plan.sampleInto(Double.NaN,out));
        plan.sampleInto(.5,out);double[] key=out.clone();plan.sampleInto(.5-1e-7,out);assertArrayEquals(key,out,1e-11);
        plan.sampleInto(.5+1e-7,out);assertArrayEquals(key,out,1e-11);
    }
    @Test void areaMatchesIndependentPrismAndWeightsBarycentricBirths() {
        String doc=AnimatedSplineSurfaceTest.json().replace("{\"time\":\"EFFECT_TIME\"}","{\"mul\":[0,{\"time\":\"EFFECT_TIME\"}]}");
        var d=VdfLoader.load(doc);var g=(SplineMeshGeometry)d.geometries().get("curve").spec();var spec=d.components().get("c").emission().motion().spline();
        var sampler=new SplineSpawnSampler(g,true,true);sampler.prepare(g,new double[0],new double[3],new double[256]);
        // Diamond vertices have perpendicular half-extents 1 and 2; perimeter = 4 sqrt(5).
        assertEquals(40*Math.sqrt(5),sampler.surfaceArea(),1e-6);
        double[] out=new double[9],material=new double[2];var random=new Random(87512);double meanZ=0;
        for(int i=0;i<50000;i++){sampler.sampleAreaInto(spec,random.nextDouble(),random.nextDouble(),random.nextDouble(),out,material);meanZ+=out[2];
            assertEquals(1,Math.abs(out[0])/2+Math.abs(out[1]),1e-10);assertTrue(material[0]>=0&&material[0]<=1);}
        assertEquals(5,meanZ/50000,.04);
        for(double unit:new double[]{0,1})sampler.sampleAreaInto(spec,unit,unit,unit,out,material);
        assertThrows(IllegalArgumentException.class,()->sampler.sampleAreaInto(spec,Double.NaN,0,0,out,material));
    }
    @Test void morphAreaAndWavesInvalidateCacheAndMaterialCoordinatesStayFixed() {
        var d=VdfLoader.load(json().replace("\"width\":2","\"wave_amplitude\":0.2,\"wave_frequency\":3,\"wave_speed\":2,\"width\":2"));
        var g=(SplineMeshGeometry)d.geometries().get("curve").spec();var spec=d.components().get("c").emission().motion().spline();
        var sampler=new SplineSpawnSampler(g,true,true);double[] time=new double[3],stack=new double[256],params=new double[0],out=new double[9],before=new double[9],material=new double[2];
        sampler.prepare(g,params,time,stack,0);double area=sampler.surfaceArea();sampler.sampleAreaInto(spec,.13,.3,.7,before,material);
        double f=material[0],angle=material[1];
        time[0]=.7;sampler.prepare(g,params,time,stack,.8);assertNotEquals(area,sampler.surfaceArea());sampler.sampleInto(spec,f,angle,0,out);assertFalse(Arrays.equals(before,out));
        time[0]=0;sampler.prepare(g,params,time,stack,0);sampler.sampleInto(spec,f,angle,0,out);assertArrayEquals(before,out,0);assertEquals(area,sampler.surfaceArea(),0);
    }
    @Test void signedPingPongIncludesMetricSpeedAndDepartingEndpointVelocity() {
        for(boolean metric:new boolean[]{false,true})for(double rate:new double[]{-1,1,4}) {
            String doc=metric?SplineDistanceFollowTest.document(rate*10,"PING_PONG"):SplineFollowTest.document(rate,"PING_PONG");
            var a=CoreEffectInstance.start(VdfLoader.load(doc));a.advance(.75);var f=a.newParticleFrameBuffer();a.snapshotParticlesInto(f);
            var follow=new SplineFollowSpec(rate,SplineFollowEnd.PING_PONG);
            for(int i=0;i<f.count;i++){
                double raw=(f.spawnIndices[i]+.5)/10+rate*.75;
                assertEquals(follow.mapFraction(raw)*10,f.z[i],1e-10);
                assertEquals(rate*follow.branchSign(raw,rate)*10,f.velocityZ[i],2e-7);
            }
        }
        for(double rate:new double[]{-1,1}) {
            var a=CoreEffectInstance.start(VdfLoader.load(SplineFollowTest.document(rate,"PING_PONG")));a.advance(rate>0?.95:.05);var f=a.newParticleFrameBuffer();a.snapshotParticlesInto(f);
            assertEquals(rate>0?10:0,f.z[0],1e-12);assertEquals(rate>0?-10:10,f.velocityZ[0],1e-7);
        }
    }
    @Test void areaMorphFollowCheckpointIsPartitionIndependentAndIr43Negotiates() throws Exception {
        var d=VdfLoader.load(json());assertEquals(43,JsonParser.parseString(CoreCompiler.toIrJson(d)).getAsJsonObject().get("irVersion").getAsInt());
        assertEquals(d.components().get("c").emission().motion().spline(),VdfLoader.load(d.toVdfJson()).components().get("c").emission().motion().spline());
        var caps=JsonParser.parseString(Files.readString(java.nio.file.Path.of("targets/vdf-runrender-0.5.capabilities.json"))).getAsJsonObject();caps.addProperty("irVersion",42);
        assertTrue(CoreCompiler.analyze(d,CoreCompiler.loadCapabilities(caps.toString())).stream().anyMatch(e->e.feature().equals("ir:v43")));
        var a=CoreEffectInstance.start(d);var b=CoreEffectInstance.start(d);a.advance(.6);b.advance(.2);b.advance(.4);var fa=a.newParticleFrameBuffer();var fb=b.newParticleFrameBuffer();a.snapshotParticlesInto(fa);b.snapshotParticlesInto(fb);
        assertArrayEquals(fa.x,fb.x,1e-12);assertArrayEquals(fa.z,fb.z,1e-12);
        var cp=a.checkpoint();a.advance(.2);a.snapshotParticlesInto(fa);a.restore(cp);a.advance(.2);a.snapshotParticlesInto(fb);assertArrayEquals(fa.x,fb.x,0);assertArrayEquals(fa.velocityX,fb.velocityX,0);
    }
    @Test void warmedAreaAndMorphSamplingAllocateZeroHeap() {
        var d=VdfLoader.load(json());var g=(SplineMeshGeometry)d.geometries().get("curve").spec();var spec=d.components().get("c").emission().motion().spline();
        var sampler=new SplineSpawnSampler(g,true,true);double[] time=new double[3],stack=new double[256],params=new double[0],out=new double[9],material=new double[2];
        for(int i=0;i<20000;i++){double p=(i%100)*.01;sampler.prepare(g,params,time,stack,p);sampler.sampleAreaInto(spec,.123,.234,.345,out,material);}
        var bean=(com.sun.management.ThreadMXBean)java.lang.management.ManagementFactory.getThreadMXBean();bean.setThreadAllocatedMemoryEnabled(true);long id=Thread.currentThread().threadId(),start=bean.getThreadAllocatedBytes(id);
        for(int i=0;i<1000;i++){double p=(i%100)*.01;sampler.prepare(g,params,time,stack,p);sampler.sampleAreaInto(spec,.123,.234,.345,out,material);}
        assertEquals(0,bean.getThreadAllocatedBytes(id)-start);
    }
    @Test void zeroAreaFacesAreSkippedAndFullyCollapsedSurfaceRejects() {
        String profile="[{\"time\":0,\"value\":0},{\"time\":0.5,\"value\":0},{\"time\":1,\"value\":1}]";
        String doc=AnimatedSplineSurfaceTest.json().replace("\"width\":2","\"width_profile\":"+profile+",\"depth_profile\":"+profile+",\"width\":2");
        var d=VdfLoader.load(doc);var g=(SplineMeshGeometry)d.geometries().get("curve").spec();var spec=d.components().get("c").emission().motion().spline();
        var sampler=new SplineSpawnSampler(g,true,true);sampler.prepare(g,new double[0],new double[3],new double[256]);
        double[] out=new double[9],material=new double[2];sampler.sampleAreaInto(spec,0,.4,.6,out,material);
        assertTrue(material[0]>=.5,"Zero-area leading faces have no probability mass");
        var collapsed=VdfLoader.load(doc.replace("\"value\":1","\"value\":0"));
        var cg=(SplineMeshGeometry)collapsed.geometries().get("curve").spec();var cs=new SplineSpawnSampler(cg,true,true);
        cs.prepare(cg,new double[0],new double[3],new double[256]);assertThrows(IllegalArgumentException.class,cs::surfaceArea);
    }
}
