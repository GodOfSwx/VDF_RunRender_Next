package dev.archetype.vfx.core;

import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SplineSpawnTest {
    static String json() {
        return """
            {"vdf_version":1,"id":"spline_spawn","paths":[],
             "geometries":[{"id":"curve","kind":"SPLINE_MESH","control_points":[[0,0,0],[0,0,10]],"subdivisions":8},
               {"id":"glyph","kind":"BILLBOARD","width":0.05,"height":0.05}],
             "materials":[{"id":"m","color":[1,1,1,1],"blend":"ADDITIVE","lighting":"FULLBRIGHT"}],
             "components":[{"id":"c","role":"CORE","geometry":"glyph","material":"m","activation_seconds":0,
               "emission":{"burst_count":10,"rate_per_second":0,"element_lifetime_seconds":3,
                 "motion":{"spawn_shape":"SPLINE","spline":{"geometry":"curve","sampling":"STRATIFIED","strata":10,"jitter":0},"seed":42},
                 "particle_simulation":{"capacity":32,"particle_lifetime_seconds":4,"simulation_space":"WORLD"}},"drivers":[]}],
             "composition":{"initial_phase":"main","phases":[{"id":"main","components":["c"],"completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
            """;
    }
    @Test void stratifiedBirthsAreEvenDespiteNonlinearSplineParameterAndFollowScaleRotation() {
        var instance=CoreEffectInstance.start(VdfLoader.load(json().replace("\"activation_seconds\":0,",
                "\"activation_seconds\":0,\"scale\":[1,1,2],\"rotation\":[0,1.5707963267948966,0],")));
        var frame=instance.newParticleFrameBuffer();instance.snapshotParticlesInto(frame);assertEquals(10,frame.count);
        for(int i=0;i<frame.count;i++) {
            assertEquals(2*(frame.spawnIndices[i]+.5),frame.x[i],1e-12);assertEquals(0,frame.y[i],1e-12);assertEquals(0,frame.z[i],2e-15);
        }
    }
    @Test void dynamicPointsUseEachBirthClockAndReplayIsDeterministicAcrossAdvancePartitions() {
        String document=json().replace("[0,0,10]","[0,0,{\"add\":[10,{\"time\":\"ELEMENT_AGE\"}]}]")
                .replace("\"burst_count\":10,\"rate_per_second\":0","\"burst_count\":0,\"rate_per_second\":10")
                .replace("\"strata\":10","\"strata\":1");
        var a=CoreEffectInstance.start(VdfLoader.load(document));var b=CoreEffectInstance.start(VdfLoader.load(document));
        a.advance(.5);b.advance(.1);b.advance(.15);b.advance(.25);
        var fa=a.newParticleFrameBuffer();var fb=b.newParticleFrameBuffer();a.snapshotParticlesInto(fa);b.snapshotParticlesInto(fb);
        assertEquals(5,fa.count);assertEquals(fa.count,fb.count);
        for(int i=0;i<fa.count;i++) {
            assertEquals(5+.5*(fa.spawnIndices[i]+1)/10,fa.z[i],1e-10);assertEquals(fa.z[i],fb.z[i],1e-10);
        }
        var saved=a.checkpoint();String savedJson=a.exportCheckpointJson();a.advance(.5);a.snapshotParticlesInto(fa);
        double[] expected=java.util.Arrays.copyOf(fa.z,fa.count);
        a.restore(saved);a.advance(.5);a.snapshotParticlesInto(fb);assertArrayEquals(expected,java.util.Arrays.copyOf(fb.z,fb.count),0);
        a.restoreCheckpointJson(savedJson);a.advance(.5);a.snapshotParticlesInto(fb);assertArrayEquals(expected,java.util.Arrays.copyOf(fb.z,fb.count),0);
    }
    @Test void coordinateCacheCannotReuseCheckpointKeysWithDifferentParameters() {
        String document=json().replace("\"paths\":[],","\"paths\":[],\"parameters\":{\"len\":{\"default\":10,\"min\":0,\"max\":20,\"mutability\":\"RUNTIME\"}},")
                .replace("[0,0,10]","[0,0,{\"parameter\":\"len\"}]")
                .replace("\"burst_count\":10,\"rate_per_second\":0","\"burst_count\":0,\"rate_per_second\":10")
                .replace("\"strata\":10","\"strata\":1");
        var d=VdfLoader.load(document);var a=CoreEffectInstance.start(d);var b=CoreEffectInstance.start(d);
        a.updateParameters(Map.of("len",12.));b.updateParameters(Map.of("len",18.));assertEquals(a.parameterVersion(),b.parameterVersion());
        var saved=b.checkpoint();a.advance(.1);var frame=a.newParticleFrameBuffer();a.snapshotParticlesInto(frame);assertEquals(6,frame.z[0],1e-12);
        a.restore(saved);a.advance(.1);a.snapshotParticlesInto(frame);assertEquals(9,frame.z[0],1e-12);
        long version=a.parameterVersion();assertThrows(CoreException.class,()->a.updateParameters(Map.of("len",0.)));
        assertEquals(version,a.parameterVersion());a.advance(.1);a.snapshotParticlesInto(frame);assertEquals(9,frame.z[1],1e-12);
    }
    @Test void overflowPreservesSpawnIndexStrataInsteadOfRefillingDroppedSamples() {
        var instance=CoreEffectInstance.start(VdfLoader.load(json().replace("\"capacity\":32","\"capacity\":4")));
        var frame=instance.newParticleFrameBuffer();instance.snapshotParticlesInto(frame);assertEquals(4,frame.count);
        for(int i=0;i<frame.count;i++)assertEquals(frame.spawnIndices[i]+.5,frame.z[i],1e-12);
        assertEquals(6,frame.droppedCount);
    }
    @Test void requiresIr25AndSerializesMotionWithoutChangingEarlierDefinitions() throws Exception {
        var d=VdfLoader.load(json());assertEquals(d.components().get("c").emission().motion().spline(),
                VdfLoader.load(d.toVdfJson()).components().get("c").emission().motion().spline());
        assertEquals(25,JsonParser.parseString(CoreCompiler.toIrJson(d)).getAsJsonObject().get("irVersion").getAsInt());
        var caps=JsonParser.parseString(Files.readString(Path.of("targets/vdf-runrender-0.5.capabilities.json"))).getAsJsonObject();caps.addProperty("irVersion",24);
        assertTrue(CoreCompiler.analyze(d,CoreCompiler.loadCapabilities(caps.toString())).stream().anyMatch(e->e.feature().equals("ir:v25")));
        assertEquals(21,JsonParser.parseString(CoreCompiler.toIrJson(VdfLoader.load(PresentationAnimationTest.JSON))).getAsJsonObject().get("irVersion").getAsInt());
    }
    @Test void rejectsMissingWrongSourceAndUnsupportedEmissionModes() {
        for(String document:new String[]{json().replace("\"geometry\":\"curve\"","\"geometry\":\"missing\""),
                json().replace("\"geometry\":\"curve\"","\"geometry\":\"glyph\""),
                json().replace("\"spawn_shape\":\"SPLINE\"","\"spawn_shape\":\"POINT\""),
                json().replace("\"spline\":{\"geometry\":\"curve\",\"sampling\":\"STRATIFIED\",\"strata\":10,\"jitter\":0},",""),
                json().replace("\"strata\":10","\"strata\":0"),json().replace("\"jitter\":0","\"jitter\":1.1"),
                json().replace("\"STRATIFIED\"","\"RANDOM\""),json().replace("\"seed\":42","\"seed\":42,\"dimensions\":[0,0,0]")})
            assertThrows(CoreException.class,()->VdfLoader.load(document));
        var unsupported=JsonParser.parseString(json()).getAsJsonObject();
        unsupported.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("emission").remove("particle_simulation");
        assertThrows(CoreException.class,()->VdfLoader.load(unsupported.toString()));
        var motion=VdfLoader.load(json()).components().get("c").emission().motion();
        assertThrows(IllegalArgumentException.class,()->ParticleMotionSampler.sampleInto(motion,new java.util.Random(1),new double[6]));
    }
    @Test void distanceSamplerEndpointsRandomHistogramAndNegativeInputs() {
        var g=(Model.SplineMeshGeometry)VdfLoader.load(json()).geometries().get("curve").spec();var sampler=new SplineSpawnSampler(g);double[] out=new double[3];
        assertThrows(IllegalArgumentException.class,()->sampler.sampleInto(0,out));sampler.prepare(g,new double[0],new double[3],new double[256]);
        sampler.sampleInto(0,out);assertArrayEquals(new double[]{0,0,0},out,0);sampler.sampleInto(1,out);assertArrayEquals(new double[]{0,0,10},out,0);
        int[] bins=new int[10];var random=new java.util.Random(19);for(int i=0;i<20000;i++){sampler.sampleInto(random.nextDouble(),out);bins[Math.min(9,(int)out[2])]++;}
        for(int value:bins)assertTrue(Math.abs(value-2000)<160,"Uniform distance histogram");
        for(double value:new double[]{-.1,1.1,Double.NaN,Double.POSITIVE_INFINITY})assertThrows(IllegalArgumentException.class,()->sampler.sampleInto(value,out));
        var spec=new Model.SplineSpawnSpec("curve",Model.SplineSpawnSampling.STRATIFIED,10,1);
        for(int i=0;i<10;i++){assertEquals(i/10.,spec.sampleFraction(i,0),1e-15);assertEquals((i+1)/10.,spec.sampleFraction(i,1),1e-15);}
        assertThrows(IllegalArgumentException.class,()->spec.sampleFraction(-1,.5));
    }
}
