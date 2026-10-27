package dev.archetype.vfx.core;

import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static dev.archetype.vfx.core.Model.*;

class SplineMeshSurfaceSpawnTest {
    static String json() {
        return SplineSpawnTest.json().replace("\"subdivisions\":8", """
            "section":"DIAMOND","width":2,"depth":4,
            "adaptive_sampling":{"max_chord_error":0.01,"min_subdivisions":8,"max_subdivisions":32},
            "width_profile":[{"time":0,"value":0},{"time":1,"value":1}],
            "depth_profile":[{"time":0,"value":0},{"time":1,"value":1}]
            """).replace("\"jitter\":0", "\"jitter\":0,\"section\":\"MESH_SURFACE\",\"follow\":{\"cycles_per_second\":0,\"end_mode\":\"CLAMP\"}");
    }
    static SplineMeshGeometry geometry(String json) {return (SplineMeshGeometry)VdfLoader.load(json).geometries().get("curve").spec();}
    static SplineSpawnSpec spec(String json) {return VdfLoader.load(json).components().get("c").emission().motion().spline();}
    // Profile keys use curve parameter t; particle progress uses sampled distance.
    private static double taperAt(SplineMeshGeometry g,double f) {
        double[] knots=SplineSampling.parameters(g),points={0,0,0,0,0,10};
        for(int i=1;i<knots.length;i++) {
            double a=SplineCurve.coordinate(points,2,knots[i-1],2),b=SplineCurve.coordinate(points,2,knots[i],2);
            if(10*f<=b)return knots[i-1]+(knots[i]-knots[i-1])*(10*f-a)/(b-a);
        }
        return 1;
    }
    @Test void samplesActualPolygonEdgesWithTaperAndAnisotropicDimensions() {
        var g=geometry(json());var s=new SplineSpawnSampler(g,true,true);var spec=spec(json());
        s.prepare(g,new double[0],new double[3],new double[256]);double[] out=new double[9];
        for(double f:new double[]{0,.125,.5,1})for(double around:new double[]{0,.1,.25,.625,1}) {
            s.sampleInto(spec,f,around,.4,out);
            assertEquals(10*f,out[2],1e-12);
            assertEquals(taperAt(g,f),Math.abs(out[1])+Math.abs(out[0])*.5,1e-12);
        }
    }
    @Test void angularDerivativeMatchesPiecewisePolygonMotionAndSeam() {
        var g=geometry(json());var s=new SplineSpawnSampler(g,true,true);var spec=spec(json());
        s.prepare(g,new double[0],new double[3],new double[256]);double[] out=new double[9],a=new double[9],b=new double[9];
        for(double sign:new double[]{-1,1}) {
            s.sampleInto(spec,.52,.13,.2,sign*2*Math.PI,out);
            s.sampleInto(spec,.52,.13-sign*1e-6,.2,a);s.sampleInto(spec,.52,.13+sign*1e-6,.2,b);
            for(int axis=0;axis<3;axis++)assertEquals((b[axis]-a[axis])/2e-6,out[6+axis],1e-9);
        }
        s.sampleInto(spec,.5,0,.5,a);s.sampleInto(spec,.5,1,.5,b);assertArrayEquals(a,b,0);
    }
    @Test void temporalDimensionsTwistAndParameterCacheUseCurrentInputs() {
        String doc=json().replace("\"width\":2", "\"width\":{\"add\":[2,{\"time\":\"EFFECT_TIME\"}]}")
                .replace("\"depth\":4", "\"depth\":{\"parameter\":\"d\"},\"twist_degrees\":{\"multiply\":[90,{\"time\":\"EFFECT_TIME\"}]}")
                .replace("\"paths\":[],", "\"paths\":[],\"parameters\":{\"d\":{\"default\":4,\"min\":1,\"max\":8,\"mutability\":\"RUNTIME\"}},");
        var g=geometry(doc);var s=new SplineSpawnSampler(g,true,true);var spec=spec(doc);double[] out=new double[9],time=new double[3],params={4},stack=new double[256];
        s.prepare(g,params,time,stack);s.sampleInto(spec,.5,0,.1,out);assertEquals(1,out[0],1e-12);
        time[0]=1;s.prepare(g,params,time,stack);s.sampleInto(spec,.5,0,.1,out);
        assertEquals(Math.sqrt(.5),out[0],1e-12);assertEquals(Math.sqrt(.5),out[1],1e-12);
        params[0]=8;s.prepare(g,params,time,stack);s.sampleInto(spec,.5,0,.1,out);
        assertEquals(Math.sqrt(2),out[0],1e-12);assertEquals(Math.sqrt(2),out[1],1e-12);
        time[0]=0;params[0]=4;s.prepare(g,params,time,stack);s.sampleInto(spec,.5,0,.1,out);assertEquals(1,out[0],1e-12);
    }
    @Test void roundtripCapabilitiesAndUnsupportedDeformationAreExplicit() throws Exception {
        var d=VdfLoader.load(json());assertEquals(40,JsonParser.parseString(CoreCompiler.toIrJson(d)).getAsJsonObject().get("irVersion").getAsInt());
        assertEquals(d.components().get("c").emission().motion().spline(),VdfLoader.load(d.toVdfJson()).components().get("c").emission().motion().spline());
        var caps=JsonParser.parseString(Files.readString(Path.of("targets/vdf-runrender-0.5.capabilities.json"))).getAsJsonObject();caps.addProperty("irVersion",39);
        assertTrue(CoreCompiler.analyze(d,CoreCompiler.loadCapabilities(caps.toString())).stream().anyMatch(e->e.feature().equals("ir:v40")));
        for(String extra:new String[]{"\"radius\":0", "\"radius_profile\":[{\"time\":0,\"value\":1},{\"time\":1,\"value\":1}]"})
            assertThrows(CoreException.class,()->VdfLoader.load(json().replace("\"section\":\"MESH_SURFACE\"","\"section\":\"MESH_SURFACE\","+extra)));
        assertDoesNotThrow(()->VdfLoader.load(json().replace("\"width\":2","\"section_morph\":[{\"time\":0,\"section\":\"DIAMOND\"},{\"time\":1,\"section\":\"CIRCLE\"}],\"width\":2")));
        assertThrows(CoreException.class,()->VdfLoader.load(json().replace("\"adaptive_sampling\":{\"max_chord_error\":0.01,\"min_subdivisions\":8,\"max_subdivisions\":32},", "")));
    }
    @Test void liveFollowKeepsSurfaceDuringPulseAndCheckpointReplay() {
        String doc=json().replace("\"width\":2","\"width\":{\"add\":[2,{\"time\":\"EFFECT_TIME\"}]}").replace("\"depth\":4","\"depth\":{\"add\":[4,{\"multiply\":[2,{\"time\":\"EFFECT_TIME\"}]}]}");
        var a=CoreEffectInstance.start(VdfLoader.load(doc));var b=CoreEffectInstance.start(VdfLoader.load(doc));
        a.advance(.5);b.advance(.2);b.advance(.3);var fa=a.newParticleFrameBuffer();var fb=b.newParticleFrameBuffer();
        a.snapshotParticlesInto(fa);b.snapshotParticlesInto(fb);assertArrayEquals(fa.x,fb.x,0);assertArrayEquals(fa.y,fb.y,0);
        var g=geometry(doc);
        for(int i=0;i<fa.count;i++)assertEquals(1.25*taperAt(g,fa.z[i]/10),Math.abs(fa.y[i])+Math.abs(fa.x[i])*.5,1e-12);
        var saved=a.checkpoint();a.advance(.1);a.snapshotParticlesInto(fa);a.restore(saved);a.advance(.1);a.snapshotParticlesInto(fb);
        assertArrayEquals(fa.x,fb.x,0);assertArrayEquals(fa.velocityX,fb.velocityX,0);
    }
    @Test void samplingIsOwnerLocalAndZeroAllocationWithChangingTime() {
        String doc=json().replace("\"width\":2","\"width\":{\"add\":[2,{\"time\":\"EFFECT_TIME\"}]}");
        var g=geometry(doc);var a=new SplineSpawnSampler(g,true,true);var b=new SplineSpawnSampler(g,true,true);var spec=spec(doc);
        double[] time=new double[3],stack=new double[256],out=new double[9],other=new double[9],params=new double[0];
        b.prepare(g,params,time,stack);b.sampleInto(spec,.5,.25,0,other);
        for(int i=0;i<20000;i++){time[0]=(i%100)*.01;a.prepare(g,params,time,stack);a.sampleInto(spec,.5,.25,0,out);}
        var bean=(com.sun.management.ThreadMXBean)java.lang.management.ManagementFactory.getThreadMXBean();bean.setThreadAllocatedMemoryEnabled(true);
        long thread=Thread.currentThread().threadId(),start=bean.getThreadAllocatedBytes(thread);
        for(int i=0;i<1000;i++){time[0]=(i%100)*.01;a.prepare(g,params,time,stack);a.sampleInto(spec,.5,.25,0,out);}
        assertEquals(0,bean.getThreadAllocatedBytes(thread)-start);
        b.sampleInto(spec,.5,.25,0,out);assertArrayEquals(other,out,0);
    }
    @Test void fractionalRenderFollowIsReadOnlyAndZeroAllocationWithMeasuredLatency() {
        String doc=json().replace("\"width\":2","\"width\":{\"add\":[2,{\"time\":\"EFFECT_TIME\"}]}")
                .replace("\"cycles_per_second\":0","\"cycles_per_second\":0.3,\"orbit_degrees_per_second\":120");
        var instance=CoreEffectInstance.start(VdfLoader.load(doc));instance.advance(.5);
        var frame=instance.newParticleFrameBuffer();instance.snapshotParticlesInto(frame);double[] out=new double[6];
        assertTrue(instance.sampleSplineFollowState("c",frame.spawnIndices[0],frame.phaseVisits[0],.45,out));
        assertTrue(Double.isFinite(out[0]+out[1]+out[2]+out[3]+out[4]+out[5]));
        long[] elapsed=new long[1000];
        for(int i=0;i<20000;i++)instance.sampleSplineFollowState("c",frame.spawnIndices[i%10],frame.phaseVisits[i%10],.45+(i%100)*.0005,out);
        var bean=(com.sun.management.ThreadMXBean)java.lang.management.ManagementFactory.getThreadMXBean();bean.setThreadAllocatedMemoryEnabled(true);
        long thread=Thread.currentThread().threadId(),start=bean.getThreadAllocatedBytes(thread);
        for(int i=0;i<1000;i++) {
            long before=System.nanoTime();instance.sampleSplineFollowState("c",frame.spawnIndices[i%10],frame.phaseVisits[i%10],.45+(i%100)*.0005,out);
            elapsed[i]=System.nanoTime()-before;
        }
        assertEquals(0,bean.getThreadAllocatedBytes(thread)-start);java.util.Arrays.sort(elapsed);
        System.out.println("Surface fractional follow (one particle, warmed): p95="+elapsed[949]/1e6+" ms; 0 B allocation");
        assertTrue(elapsed[949]<16_000_000);assertEquals(.5,instance.snapshot().effectTimeSeconds(),0);
    }
}
