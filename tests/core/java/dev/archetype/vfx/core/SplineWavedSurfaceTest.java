package dev.archetype.vfx.core;

import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SplineWavedSurfaceTest {
    static String json() {return AnimatedSplineSurfaceTest.json().replace("\"width\":2","\"wave_amplitude\":0.2,\"wave_frequency\":3,\"wave_speed\":-2,\"width\":2");}
    @Test void timeOnlyWaveChangesCacheAndRewindIsExact() {
        String doc=json().replace("{\"time\":\"EFFECT_TIME\"}","{\"mul\":[0,{\"time\":\"EFFECT_TIME\"}]}");
        var d=VdfLoader.load(doc);var g=(Model.SplineMeshGeometry)d.geometries().get("curve").spec();var spec=d.components().get("c").emission().motion().spline();
        var sampler=new SplineSpawnSampler(g,true,true);double[] time=new double[3],params=new double[0],stack=new double[256],out=new double[9],before=new double[9];
        sampler.prepare(g,params,time,stack);sampler.sampleInto(spec,.35,.13,0,before);
        time[0]=.7;sampler.prepare(g,params,time,stack);sampler.sampleInto(spec,.35,.13,0,out);assertFalse(Arrays.equals(before,out));
        time[0]=0;sampler.prepare(g,params,time,stack);sampler.sampleInto(spec,.35,.13,0,out);assertArrayEquals(before,out,0);
    }
    @Test void endpointFadeAndZeroAmplitudeHaveNoDisplacement() {
        assertEquals(0,SplineShaderWave.displacement(.2f,0,.25f,32,1,64,100,.1f),0);
        assertEquals(0,SplineShaderWave.displacement(.8f,1,.25f,32,1,-64,100,.1f),0);
        for(float v:new float[]{0,.1f,.5f,1})assertEquals(0,SplineShaderWave.displacement(.3f,v,0,32,1,64,100,0),0);
        float[] out=new float[3];SplineShaderWave.positionInto(1,2,3,0,0,0,.2f,out,0);assertArrayEquals(new float[]{1,2.2f,3},out,0);
    }
    @Test void ir42NegotiationPreservesOlderSurfaceVersions() throws Exception {
        var d=VdfLoader.load(json());assertEquals(42,JsonParser.parseString(CoreCompiler.toIrJson(d)).getAsJsonObject().get("irVersion").getAsInt());
        assertEquals(d.components().get("c").emission().motion().spline(),VdfLoader.load(d.toVdfJson()).components().get("c").emission().motion().spline());
        var caps=JsonParser.parseString(Files.readString(Path.of("targets/vdf-runrender-0.5.capabilities.json"))).getAsJsonObject();caps.addProperty("irVersion",41);
        assertTrue(CoreCompiler.analyze(d,CoreCompiler.loadCapabilities(caps.toString())).stream().anyMatch(e->e.feature().equals("ir:v42")));
        assertEquals(41,JsonParser.parseString(CoreCompiler.toIrJson(VdfLoader.load(AnimatedSplineSurfaceTest.json()))).getAsJsonObject().get("irVersion").getAsInt());
        assertEquals(40,JsonParser.parseString(CoreCompiler.toIrJson(VdfLoader.load(SplineMeshSurfaceSpawnTest.json()))).getAsJsonObject().get("irVersion").getAsInt());
    }
    @Test void dynamicWaveControlsAreValidatedAndCanReturnToLastValidSample() {
        String doc=json().replace("\"wave_amplitude\":0.2","\"wave_amplitude\":{\"parameter\":\"amplitude\"}")
                .replace("\"paths\":[],","\"paths\":[],\"parameters\":{\"amplitude\":{\"default\":0.2,\"min\":0,\"max\":1,\"mutability\":\"RUNTIME\"}},");
        var d=VdfLoader.load(doc);var g=(Model.SplineMeshGeometry)d.geometries().get("curve").spec();var spec=d.components().get("c").emission().motion().spline();
        var sampler=new SplineSpawnSampler(g,true,true);double[] time=new double[3],params={.2},stack=new double[256],out=new double[9],before=new double[9];
        sampler.prepare(g,params,time,stack);sampler.sampleInto(spec,.35,.13,0,before);
        params[0]=.5;assertThrows(IllegalArgumentException.class,()->sampler.prepare(g,params,time,stack));
        params[0]=.2;sampler.prepare(g,params,time,stack);sampler.sampleInto(spec,.35,.13,0,out);assertArrayEquals(before,out,0);
        time[0]=Double.MAX_VALUE;assertThrows(IllegalArgumentException.class,()->sampler.prepare(g,params,time,stack));
        time[0]=0;sampler.prepare(g,params,time,stack);sampler.sampleInto(spec,.35,.13,0,out);assertArrayEquals(before,out,0);
        params[0]=0;sampler.prepare(g,params,time,stack);sampler.sampleInto(spec,.35,.13,0,out);assertFalse(Arrays.equals(before,out));
    }
    @Test void angularDerivativeUsesWavedTrianglesAndCheckpointReplaysExactly() {
        var d=VdfLoader.load(json());var g=(Model.SplineMeshGeometry)d.geometries().get("curve").spec();var spec=d.components().get("c").emission().motion().spline();
        var sampler=new SplineSpawnSampler(g,true,true);sampler.prepare(g,new double[0],new double[]{.3,0,0},new double[256]);
        double[] out=new double[9],a=new double[9],b=new double[9];
        sampler.sampleInto(spec,.35,.13,0,2*Math.PI,out);sampler.sampleInto(spec,.35,.13-1e-6,0,a);sampler.sampleInto(spec,.35,.13+1e-6,0,b);
        for(int axis=0;axis<3;axis++)assertEquals((b[axis]-a[axis])/2e-6,out[axis+6],2e-6);
        var instance=CoreEffectInstance.start(d);instance.advance(.3);var saved=instance.checkpoint();var f=instance.newParticleFrameBuffer();
        instance.advance(.2);instance.snapshotParticlesInto(f);double[] x=f.x.clone(),vx=f.velocityX.clone();
        instance.restore(saved);instance.advance(.2);instance.snapshotParticlesInto(f);assertArrayEquals(x,f.x,0);assertArrayEquals(vx,f.velocityX,0);
    }
    @Test void fullWavedFollowIsWarmedZeroHeapAndWithinScopedBudget() {
        var instance=CoreEffectInstance.start(VdfLoader.load(json()));instance.advance(.5);var f=instance.newParticleFrameBuffer();instance.snapshotParticlesInto(f);
        double[] out=new double[6];long[] elapsed=new long[1000];
        for(int i=0;i<20000;i++)instance.sampleSplineFollowState("c",f.spawnIndices[i%10],f.phaseVisits[i%10],.45+(i%100)*.0005,out);
        var bean=(com.sun.management.ThreadMXBean)java.lang.management.ManagementFactory.getThreadMXBean();bean.setThreadAllocatedMemoryEnabled(true);
        long id=Thread.currentThread().threadId(),start=bean.getThreadAllocatedBytes(id);
        for(int i=0;i<1000;i++){long t=System.nanoTime();instance.sampleSplineFollowState("c",f.spawnIndices[i%10],f.phaseVisits[i%10],.45+(i%100)*.0005,out);elapsed[i]=System.nanoTime()-t;}
        assertEquals(0,bean.getThreadAllocatedBytes(id)-start);Arrays.sort(elapsed);assertTrue(elapsed[949]<16_000_000);
        assertEquals(.5,instance.snapshot().effectTimeSeconds(),0);System.out.printf("Waved surface follow: one particle p95 %.4f ms, 0 B warmed heap%n",elapsed[949]/1e6);
    }
}
