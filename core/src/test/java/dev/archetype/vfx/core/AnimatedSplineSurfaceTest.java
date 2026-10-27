package dev.archetype.vfx.core;

import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static dev.archetype.vfx.core.Model.*;

class AnimatedSplineSurfaceTest {
    static String json() {
        return SplineSpawnTest.json().replace("\"subdivisions\":8", "\"subdivisions\":16,\"section\":\"DIAMOND\",\"width\":2,\"depth\":4")
                .replace("[[0,0,0],[0,0,10]]", "[[{\"time\":\"EFFECT_TIME\"},0,0],[{\"time\":\"EFFECT_TIME\"},0,10]]")
                .replace("\"jitter\":0", "\"jitter\":0,\"section\":\"MESH_SURFACE\",\"follow\":{\"cycles_per_second\":0,\"end_mode\":\"CLAMP\"}");
    }
    private static SplineMeshGeometry geometry(Definition d) {return (SplineMeshGeometry)d.geometries().get("curve").spec();}
    @Test void movedCurveInvalidatesSurfaceEvenWithConstantDimensionsAndRestoresExactly() {
        var d=VdfLoader.load(json());var g=geometry(d);var spec=d.components().get("c").emission().motion().spline();
        var sampler=new SplineSpawnSampler(g,true,true);double[] time=new double[3],out=new double[9],before=new double[9],stack=new double[256],params=new double[0];
        sampler.prepare(g,params,time,stack);sampler.sampleInto(spec,.35,.13,0,before);
        for(double clock:new double[]{.3,1.5,.2,0}) {
            time[0]=clock;sampler.prepare(g,params,time,stack);sampler.sampleInto(spec,.35,.13,0,out);
            assertEquals(before[0]+clock,out[0],1e-12);assertEquals(before[1],out[1],0);assertEquals(3.5,out[2],1e-12);
        }
        assertArrayEquals(before,out,0);
    }
    @Test void stationaryPointProgramsStillReevaluateDimensionsAtDifferentClocks() {
        String doc=json().replace("{\"time\":\"EFFECT_TIME\"}","{\"mul\":[0,{\"time\":\"EFFECT_TIME\"}]}")
                .replace("\"width\":2","\"width\":{\"add\":[2,{\"time\":\"EFFECT_TIME\"}]}");
        var d=VdfLoader.load(doc);var g=geometry(d);var s=new SplineSpawnSampler(g,true,true);var spec=d.components().get("c").emission().motion().spline();
        double[] params=new double[0],time=new double[3],stack=new double[256],out=new double[9];
        for(double clock:new double[]{0,1,2,0}) {
            time[0]=clock;s.prepare(g,params,time,stack);s.sampleInto(spec,.5,.25,0,out);assertEquals((2+clock)*.5,out[1],1e-12);
        }
    }
    @Test void parameterAndGeometryOwnerIsolationCannotReuseAnotherCurvesSurface() {
        String doc=json().replace("{\"time\":\"EFFECT_TIME\"}","{\"parameter\":\"x\"}")
                .replace("\"paths\":[],","\"paths\":[],\"parameters\":{\"x\":{\"default\":0,\"min\":-10,\"max\":10,\"mutability\":\"RUNTIME\"}},");
        var d=VdfLoader.load(doc);var g=geometry(d);var a=new SplineSpawnSampler(g,true,true);var b=new SplineSpawnSampler(g,true,true);var spec=d.components().get("c").emission().motion().spline();
        double[] params={0},time=new double[3],stack=new double[256],out=new double[9];
        a.prepare(g,params,time,stack);b.prepare(g,params,time,stack);
        params[0]=5;a.prepare(g,params,time,stack);a.sampleInto(spec,.5,0,0,out);assertEquals(7,out[0],1e-12);
        b.sampleInto(spec,.5,0,0,out);assertEquals(2,out[0],1e-12);
        params[0]=0;a.prepare(g,params,time,stack);a.sampleInto(spec,.5,0,0,out);assertEquals(2,out[0],1e-12);
        assertFalse(a.accepts(geometry(VdfLoader.load(doc)),true,true));
    }
    @Test void velocityFractionalFollowAndCheckpointUseMovingSurfaceClocks() {
        var a=CoreEffectInstance.start(VdfLoader.load(json()));a.advance(.5);var f=a.newParticleFrameBuffer();a.snapshotParticlesInto(f);
        double[] out=new double[6];
        for(int i=0;i<f.count;i++) {
            assertTrue(a.sampleSplineFollowState("c",f.spawnIndices[i],f.phaseVisits[i],.475,out));
            assertEquals(f.x[i]-.025,out[0],1e-11);assertEquals(1,out[3],1e-8);assertEquals(0,out[4],1e-8);assertEquals(0,out[5],1e-8);
        }
        var saved=a.checkpoint();a.advance(.3);a.snapshotParticlesInto(f);double[] x=f.x.clone(),vx=f.velocityX.clone();
        a.restore(saved);a.advance(.3);a.snapshotParticlesInto(f);assertArrayEquals(x,f.x,0);assertArrayEquals(vx,f.velocityX,0);
        assertEquals(.8,a.snapshot().effectTimeSeconds(),1e-12);
    }
    @Test void invalidCurveIsRejectedAndCanRecoverLastValidInputs() {
        String doc=json().replace("[{\"time\":\"EFFECT_TIME\"},0,10]","[{\"time\":\"EFFECT_TIME\"},0,{\"parameter\":\"length\"}]")
                .replace("\"paths\":[],","\"paths\":[],\"parameters\":{\"length\":{\"default\":10,\"min\":0,\"max\":20,\"mutability\":\"RUNTIME\"}},");
        var d=VdfLoader.load(doc);var g=geometry(d);var s=new SplineSpawnSampler(g,true,true);var spec=d.components().get("c").emission().motion().spline();
        double[] params={10},time=new double[3],stack=new double[256],out=new double[9],expected=new double[9];
        s.prepare(g,params,time,stack);s.sampleInto(spec,.5,.13,0,expected);
        params[0]=0;assertThrows(CoreException.class,()->s.prepare(g,params,time,stack));
        params[0]=10;s.prepare(g,params,time,stack);s.sampleInto(spec,.5,.13,0,out);assertArrayEquals(expected,out,0);
        var instance=CoreEffectInstance.start(d);long version=instance.parameterVersion();
        assertThrows(CoreException.class,()->instance.updateParameters(Map.of("length",0.)));assertEquals(version,instance.parameterVersion());
    }
    @Test void ir41NegotiationDoesNotRaiseExistingStaticSurfaceVersion() throws Exception {
        var d=VdfLoader.load(json());assertEquals(41,JsonParser.parseString(CoreCompiler.toIrJson(d)).getAsJsonObject().get("irVersion").getAsInt());
        assertEquals(d.components().get("c").emission().motion().spline(),VdfLoader.load(d.toVdfJson()).components().get("c").emission().motion().spline());
        var caps=JsonParser.parseString(Files.readString(Path.of("targets/vdf-runrender-0.5.capabilities.json"))).getAsJsonObject();caps.addProperty("irVersion",40);
        assertTrue(CoreCompiler.analyze(d,CoreCompiler.loadCapabilities(caps.toString())).stream().anyMatch(e->e.feature().equals("ir:v41")));
        assertEquals(40,JsonParser.parseString(CoreCompiler.toIrJson(VdfLoader.load(SplineMeshSurfaceSpawnTest.json()))).getAsJsonObject().get("irVersion").getAsInt());
    }
    @Test void animatedSurfaceSamplingAndFullFollowRemainZeroHeapAfterWarmup() {
        var instance=CoreEffectInstance.start(VdfLoader.load(json()));instance.advance(.5);var f=instance.newParticleFrameBuffer();instance.snapshotParticlesInto(f);
        double[] out=new double[6];long[] elapsed=new long[1000];
        for(int i=0;i<20000;i++)instance.sampleSplineFollowState("c",f.spawnIndices[i%10],f.phaseVisits[i%10],.45+(i%100)*.0005,out);
        var bean=(com.sun.management.ThreadMXBean)java.lang.management.ManagementFactory.getThreadMXBean();bean.setThreadAllocatedMemoryEnabled(true);
        long thread=Thread.currentThread().threadId(),start=bean.getThreadAllocatedBytes(thread);
        for(int i=0;i<1000;i++) {
            long before=System.nanoTime();instance.sampleSplineFollowState("c",f.spawnIndices[i%10],f.phaseVisits[i%10],.45+(i%100)*.0005,out);elapsed[i]=System.nanoTime()-before;
        }
        assertEquals(0,bean.getThreadAllocatedBytes(thread)-start);Arrays.sort(elapsed);assertTrue(elapsed[949]<16_000_000);
        System.out.println("Animated surface follow (one particle, warmed): p95="+elapsed[949]/1e6+" ms; 0 B allocation");
    }
}
