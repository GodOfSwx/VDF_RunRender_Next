package dev.archetype.vfx.core;

import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SplineSectionSpawnTest {
    static String document(String controls) {
        return SplineSpawnTest.json().replace("\"jitter\":0","\"jitter\":0,"+controls);
    }
    @Test void circularSectionIsPerpendicularAndTangentLaunchHasWorldSpeedAfterScaleRotation() {
        String json=document("\"section\":\"RING\",\"radius\":0.4,\"tangent_speed\":2")
                .replace("\"activation_seconds\":0,","\"activation_seconds\":0,\"scale\":[2,2,3],\"rotation\":[0,1.5707963267948966,0],");
        var instance=CoreEffectInstance.start(VdfLoader.load(json));var frame=instance.newParticleFrameBuffer();instance.snapshotParticlesInto(frame);
        double[] x=Arrays.copyOf(frame.x,frame.count),y=Arrays.copyOf(frame.y,frame.count),z=Arrays.copyOf(frame.z,frame.count);
        for(int i=0;i<frame.count;i++) {
            assertEquals(3*(frame.spawnIndices[i]+.5),frame.x[i],1e-12);
            assertEquals(.8,Math.hypot(frame.y[i],frame.z[i]),1e-12);
        }
        instance.advance(.25);instance.snapshotParticlesInto(frame);
        for(int i=0;i<frame.count;i++){assertEquals(x[i]+.5,frame.x[i],1e-12);assertEquals(y[i],frame.y[i],1e-12);assertEquals(z[i],frame.z[i],1e-12);}
        var collapsed=CoreEffectInstance.start(VdfLoader.load(json.replace("\"scale\":[2,2,3]","\"scale\":[0,0,0]")));
        var fc=collapsed.newParticleFrameBuffer();collapsed.advance(.25);collapsed.snapshotParticlesInto(fc);
        for(int i=0;i<fc.count;i++){assertEquals(.5,fc.x[i],1e-12);assertEquals(0,fc.y[i],0);assertEquals(0,fc.z[i],1e-15);}
        var tiny=CoreEffectInstance.start(VdfLoader.load(json.replace("\"scale\":[2,2,3]","\"scale\":[1e-200,1e-200,1e-200]")));
        var ft=tiny.newParticleFrameBuffer();tiny.advance(.25);tiny.snapshotParticlesInto(ft);
        for(int i=0;i<ft.count;i++)assertEquals(.5,ft.x[i],1e-12);
    }
    @Test void discIsUniformInAreaRatherThanRadiusAndHasAnEmptyInnerBand() {
        var geometry=(Model.SplineMeshGeometry)VdfLoader.load(SplineSpawnTest.json()).geometries().get("curve").spec();
        var sampler=new SplineSpawnSampler(geometry,true);sampler.prepare(geometry,new double[0],new double[3],new double[256]);
        var spec=new Model.SplineSpawnSpec("curve",Model.SplineSpawnSampling.RANDOM,64,1,Model.SplineSpawnSection.DISC,2,1,0);
        var random=new java.util.Random(7351);int[] bins=new int[8],quadrants=new int[4];double[] p=new double[6];
        for(int i=0;i<40000;i++) {
            sampler.sampleInto(spec,.4,random.nextDouble(),random.nextDouble(),p);
            double r2=p[0]*p[0]+p[1]*p[1];assertTrue(r2>=1-1e-12&&r2<=4+1e-12);assertEquals(4,p[2],1e-12);
            bins[Math.min(7,(int)((r2-1)/3*8))]++;quadrants[(p[0]<0?1:0)+(p[1]<0?2:0)]++;
        }
        for(int value:bins)assertTrue(Math.abs(value-5000)<250);for(int value:quadrants)assertTrue(Math.abs(value-10000)<350);
        sampler.sampleInto(spec,0,0,0,p);assertEquals(1,Math.hypot(p[0],p[1]),0);
        sampler.sampleInto(spec,1,0,1,p);assertEquals(2,Math.hypot(p[0],p[1]),0);
    }
    @Test void curvedSectionsHaveOrthonormalFramesAndBirthCacheDoesNotFollowTraversalHistory() {
        var geometry=(Model.SplineMeshGeometry)VdfLoader.load(SplineSpawnTest.json().replace("[[0,0,0],[0,0,10]]","[[0,0,0],[1,2,1],[-1,1,4],[2,0,6]]")).geometries().get("curve").spec();
        var sampler=new SplineSpawnSampler(geometry,true);sampler.prepare(geometry,new double[0],new double[3],new double[256]);
        var ring=new Model.SplineSpawnSpec("curve",Model.SplineSpawnSampling.RANDOM,64,1,Model.SplineSpawnSection.RING,.7,0,3);
        double[] center=new double[3],p=new double[6],q=new double[6],saved=new double[6];
        for(int i=0;i<=100;i++) {
            double t=i/100.;sampler.sampleInto(t,center);sampler.sampleInto(ring,t,.125,.5,p);sampler.sampleInto(ring,t,.375,.5,q);
            double dot=0,normalDot=0,length=0;
            for(int a=0;a<3;a++){dot+=(p[a]-center[a])*p[3+a];length+=p[3+a]*p[3+a];normalDot+=(p[a]-center[a])*(q[a]-center[a]);}
            assertEquals(0,dot,2e-15);assertEquals(1,length,1e-15);assertEquals(0,normalDot,3e-15);
            assertEquals(.7,Math.hypot(Math.hypot(p[0]-center[0],p[1]-center[1]),p[2]-center[2]),1e-15);
        }
        sampler.sampleInto(ring,.3,.2,.4,saved);sampler.sampleInto(ring,.8,.2,.4,p);sampler.sampleInto(ring,.3,.2,.4,p);assertArrayEquals(saved,p,0);
    }
    @Test void dynamicRingReplayAndParameterChangesRebuildFramesDeterministically() {
        String json=document("\"section\":\"DISC\",\"radius\":0.3,\"inner_radius\":0.1,\"tangent_speed\":-1")
                .replace("\"paths\":[],","\"paths\":[],\"parameters\":{\"bend\":{\"default\":1,\"min\":-2,\"max\":2,\"mutability\":\"RUNTIME\"}},")
                .replace("[0,0,10]","[{\"parameter\":\"bend\"},0,{\"add\":[10,{\"time\":\"ELEMENT_AGE\"}]}]")
                .replace("\"burst_count\":10,\"rate_per_second\":0","\"burst_count\":0,\"rate_per_second\":10");
        var a=CoreEffectInstance.start(VdfLoader.load(json));var b=CoreEffectInstance.start(VdfLoader.load(json));a.advance(.5);b.advance(.2);b.advance(.3);
        var fa=a.newParticleFrameBuffer();var fb=b.newParticleFrameBuffer();a.snapshotParticlesInto(fa);b.snapshotParticlesInto(fb);
        assertArrayEquals(Arrays.copyOf(fa.x,fa.count),Arrays.copyOf(fb.x,fb.count),1e-14);
        String checkpoint=a.exportCheckpointJson();a.advance(.5);a.snapshotParticlesInto(fa);double[] expected=Arrays.copyOf(fa.x,fa.count);
        a.restoreCheckpointJson(checkpoint);a.advance(.5);a.snapshotParticlesInto(fb);assertArrayEquals(expected,Arrays.copyOf(fb.x,fb.count),0);
        b.updateParameters(Map.of("bend",-1.));a.restore(b.checkpoint());a.advance(.1);b.advance(.1);a.snapshotParticlesInto(fa);b.snapshotParticlesInto(fb);
        assertArrayEquals(Arrays.copyOf(fa.x,fa.count),Arrays.copyOf(fb.x,fb.count),0);
    }
    @Test void schemaRejectsIgnoredSettingsAndNegotiatesIr26OnlyWhenNeeded() throws Exception {
        var d=VdfLoader.load(document("\"section\":\"RING\",\"radius\":1"));assertEquals(26,JsonParser.parseString(CoreCompiler.toIrJson(d)).getAsJsonObject().get("irVersion").getAsInt());
        var round=VdfLoader.load(d.toVdfJson());assertEquals(d.components().get("c").emission().motion().spline(),round.components().get("c").emission().motion().spline());
        var caps=JsonParser.parseString(Files.readString(Path.of("targets/vdf-runrender-0.5.capabilities.json"))).getAsJsonObject();caps.addProperty("irVersion",25);
        assertTrue(CoreCompiler.analyze(d,CoreCompiler.loadCapabilities(caps.toString())).stream().anyMatch(e->e.feature().equals("ir:v26")));
        assertEquals(25,JsonParser.parseString(CoreCompiler.toIrJson(VdfLoader.load(SplineSpawnTest.json()))).getAsJsonObject().get("irVersion").getAsInt());
        for(String noop:new String[]{"\"section\":\"CENTERLINE\"","\"tangent_speed\":0"}) {
            var explicit=VdfLoader.load(document(noop));
            assertEquals(26,JsonParser.parseString(CoreCompiler.toIrJson(explicit)).getAsJsonObject().get("irVersion").getAsInt());
            assertTrue(CoreCompiler.analyze(explicit,CoreCompiler.loadCapabilities(caps.toString())).stream().anyMatch(e->e.feature().equals("ir:v26")));
        }
        for(String controls:new String[]{"\"radius\":1","\"section\":\"RING\"","\"section\":\"RING\",\"radius\":0", "\"section\":\"RING\",\"radius\":1,\"inner_radius\":0",
                "\"section\":\"DISC\",\"radius\":1,\"inner_radius\":1","\"section\":\"DISC\",\"radius\":1,\"inner_radius\":-0.1","\"tangent_speed\":4097"})
            assertThrows(CoreException.class,()->VdfLoader.load(document(controls)));
        var geometry=(Model.SplineMeshGeometry)d.geometries().get("curve").spec();var sampler=new SplineSpawnSampler(geometry,true);sampler.prepare(geometry,new double[0],new double[3],new double[256]);
        var spec=d.components().get("c").emission().motion().spline();
        assertThrows(IllegalArgumentException.class,()->sampler.sampleInto(spec,.5,Double.NaN,.5,new double[6]));
        assertThrows(IllegalArgumentException.class,()->sampler.sampleInto(spec,.5,.5,-.1,new double[6]));
    }
    @Test void rejectsCuspParameterBeforeCommitAndInvalidatesChangedAuthoredRootSeed() {
        String json=document("\"section\":\"RING\",\"radius\":0.2")
                .replace("\"paths\":[],","\"paths\":[],\"parameters\":{\"end\":{\"default\":2,\"min\":0,\"max\":3,\"mutability\":\"RUNTIME\"}},")
                .replace("[[0,0,0],[0,0,10]]","[[0,0,0],[0,0,1],[0,0,{\"parameter\":\"end\"}]]");
        var instance=CoreEffectInstance.start(VdfLoader.load(json));long version=instance.parameterVersion();
        assertThrows(CoreException.class,()->instance.updateParameters(Map.of("end",0.)));assertEquals(version,instance.parameterVersion());
        instance.advance(.1);var frame=instance.newParticleFrameBuffer();instance.snapshotParticlesInto(frame);assertEquals(10,frame.count);
        var base=(Model.SplineMeshGeometry)VdfLoader.load(SplineSpawnTest.json()).geometries().get("curve").spec();
        var changed=(Model.SplineMeshGeometry)VdfLoader.load(SplineSpawnTest.json().replace("[0,0,10]","[10,0,0]")).geometries().get("curve").spec();
        var sampler=new SplineSpawnSampler(base,true);assertTrue(sampler.accepts(base,true));assertFalse(sampler.accepts(changed,true));
    }
}
