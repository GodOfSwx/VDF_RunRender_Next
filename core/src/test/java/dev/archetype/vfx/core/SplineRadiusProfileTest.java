package dev.archetype.vfx.core;

import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SplineRadiusProfileTest {
    static final String CONE="[{\"time\":0,\"value\":0},{\"time\":1,\"value\":1}]";
    static String profile(String json,String keys) {return json.replace("\"radius\":0.35","\"radius\":0.35,\"radius_profile\":"+keys);}
    @Test void freeBirthsUseProfileAtSampledDistanceAndRetainTangentLaunch() {
        String base=SplineSectionSpawnTest.document("\"section\":\"RING\",\"radius\":0.35,\"tangent_speed\":2");
        var a=CoreEffectInstance.start(VdfLoader.load(profile(base,CONE)));var f=a.newParticleFrameBuffer();a.snapshotParticlesInto(f);
        double[] x=f.x.clone(),y=f.y.clone();
        for(int i=0;i<f.count;i++)assertEquals(.35*(f.spawnIndices[i]+.5)/10,Math.hypot(f.x[i],f.y[i]),1e-15);
        a.advance(.1);a.snapshotParticlesInto(f);
        for(int i=0;i<f.count;i++){assertEquals(x[i],f.x[i],0);assertEquals(y[i],f.y[i],0);assertEquals((f.spawnIndices[i]+.5)+.2,f.z[i],1e-12);assertEquals(2,f.velocityZ[i],1e-15);}
    }
    @Test void discAreaCoordinateAndEmptyInnerBandScaleTogetherIncludingZeroTip() {
        var d=VdfLoader.load(profile(SplineSectionSpawnTest.document("\"section\":\"DISC\",\"radius\":0.35,\"inner_radius\":0.1"),CONE));
        var spec=d.components().get("c").emission().motion().spline();var geom=(Model.SplineMeshGeometry)d.geometries().get("curve").spec();
        var sampler=new SplineSpawnSampler(geom,true);sampler.prepare(geom,new double[0],new double[3],new double[256]);
        var random=new Random(7351);double[] p=new double[6];int[] bins=new int[8];double f=.4;
        for(int i=0;i<40000;i++) {
            double radialUnit=random.nextDouble();sampler.sampleInto(spec,f,random.nextDouble(),radialUnit,p);
            double r2=(p[0]*p[0]+p[1]*p[1])/(f*f),unit=(r2-.01)/(.35*.35-.01);
            assertEquals(radialUnit,unit,2e-15);assertTrue(r2>=.01-1e-15&&r2<=.35*.35+1e-15);
            bins[Math.min(7,(int)(unit*8))]++;
        }
        for(int bin:bins)assertTrue(Math.abs(bin-5000)<250);
        sampler.sampleInto(spec,0,.2,.8,23040*Math.PI/180,new double[9]);
        double[] tip=new double[9];sampler.sampleInto(spec,0,.2,.8,23040*Math.PI/180,tip);
        assertEquals(0,Math.abs(tip[0])+Math.abs(tip[1])+Math.abs(tip[2])+Math.abs(tip[6])+Math.abs(tip[7])+Math.abs(tip[8]),0);
        assertEquals(1,tip[5],1e-15);
    }
    @Test void followedConicalHelixHasRadialAngularAndLongitudinalVelocity() {
        for(double progress:new double[]{.2,-.2}) {
            var a=CoreEffectInstance.start(VdfLoader.load(profile(SplineFilamentTest.document(progress,180,0,2,"CLAMP"),CONE)));a.advance(.3);
            var f=a.newParticleFrameBuffer();a.snapshotParticlesInto(f);
            for(int i=0;i<f.count;i++) {
                double raw=(f.spawnIndices[i]+.5)/10+progress*.3,frac=Math.clamp(raw,0,1),rate=raw<=0||raw>=1?0:progress;
                double theta=2*Math.PI*(2*frac+.5*.3),r=.35*frac,dr=.35*rate,omega=2*Math.PI*(2*rate+.5);
                double x=-r*Math.sin(theta),y=r*Math.cos(theta);
                assertEquals(x,f.x[i],1e-14);assertEquals(y,f.y[i],1e-14);assertEquals(frac*10,f.z[i],1e-12);
                assertEquals(-dr*Math.sin(theta)-omega*y,f.velocityX[i],3e-10);
                assertEquals(dr*Math.cos(theta)+omega*x,f.velocityY[i],3e-10);assertEquals(rate*10,f.velocityZ[i],3e-8);
            }
        }
    }
    @Test void birthDerivativeUsesCurrentRadiusAtMaximumSpinRatherThanStencilAverage() {
        var a=CoreEffectInstance.start(VdfLoader.load(profile(SplineFilamentTest.document(.2,23040,0,2,"LOOP"),CONE)));
        var f=a.newParticleFrameBuffer();a.snapshotParticlesInto(f);double omega=2*Math.PI*(64+.4),dr=.35*.2;
        for(int i=0;i<f.count;i++) {
            double frac=(i+.5)/10,theta=2*Math.PI*2*frac,r=.35*frac;
            double x=-r*Math.sin(theta),y=r*Math.cos(theta);
            assertEquals(-dr*Math.sin(theta)-omega*y,f.velocityX[i],2e-10);
            assertEquals(dr*Math.cos(theta)+omega*x,f.velocityY[i],2e-10);
        }
    }
    @Test void constantOneProfileIsBitExactAndImmutableWithBoundedMultipliers() {
        String base=SplineFilamentTest.document(.2,-360,90,3,"LOOP");var a=CoreEffectInstance.start(VdfLoader.load(base));
        var b=CoreEffectInstance.start(VdfLoader.load(profile(base,CONE.replace("\"value\":0","\"value\":1"))));
        a.advance(.3);b.advance(.3);var f=a.newParticleFrameBuffer();var g=b.newParticleFrameBuffer();a.snapshotParticlesInto(f);b.snapshotParticlesInto(g);
        assertArrayEquals(f.x,g.x,0);assertArrayEquals(f.velocityY,g.velocityY,0);
        var keys=new ArrayList<>(List.of(new Model.ScalarKey(0,0),new Model.ScalarKey(1,1)));
        var spec=new Model.SplineSpawnSpec("curve",Model.SplineSpawnSampling.RANDOM,1,0,Model.SplineSpawnSection.RING,.35,0,0,null,keys);
        keys.clear();assertEquals(.4,spec.radiusScaleAt(.4),0);assertThrows(UnsupportedOperationException.class,()->spec.radiusProfile().clear());
    }
    @Test void reboundProfileAndCheckpointDoNotReuseStaleScaleAndInvalidUpdateRollsBack() {
        String json=profile(SplineFilamentTest.document(.2,180,0,2,"CLAMP"),CONE.replace("\"value\":1","\"value\":{\"parameter\":\"gain\"}"))
                .replace("\"paths\":[],","\"paths\":[],\"parameters\":{\"gain\":{\"default\":0.5,\"min\":0,\"max\":2,\"mutability\":\"RUNTIME\"}},");
        var a=CoreEffectInstance.start(VdfLoader.load(json));a.advance(.3);var f=a.newParticleFrameBuffer();a.snapshotParticlesInto(f);
        var saved=a.checkpoint();double[] x=f.x.clone(),y=f.y.clone();a.updateParameters(Map.of("gain",.8));a.snapshotParticlesInto(f);
        for(int i=0;i<f.count;i++){assertEquals(1.6*x[i],f.x[i],2e-15);assertEquals(1.6*y[i],f.y[i],2e-15);}
        long version=a.parameterVersion();assertThrows(CoreException.class,()->a.updateParameters(Map.of("gain",1.1)));assertEquals(version,a.parameterVersion());
        a.snapshotParticlesInto(f);assertEquals(1.6*x[0],f.x[0],2e-15);
        // Static binding changes the executable definition; restore keeps its existing fingerprint guard.
        assertThrows(CoreException.class,()->a.restore(saved));a.updateParameters(Map.of("gain",.5));
        a.restore(saved);a.snapshotParticlesInto(f);assertArrayEquals(x,f.x,0);assertArrayEquals(y,f.y,0);
    }
    @Test void changingSourceReplayAndPartitionsPreserveProfileCoordinates() {
        String json=profile(SplineFilamentTest.document(.4,-720,20,3,"LOOP"),"[{\"time\":0,\"value\":0},{\"time\":0.5,\"value\":1},{\"time\":1,\"value\":0}]")
                .replace("[[0,0,0],[0,0,10]]","[[0,0,0],[{\"sin\":{\"time\":\"EFFECT_TIME\"}},1,3],[0,0,10]]");
        var a=CoreEffectInstance.start(VdfLoader.load(json));var b=CoreEffectInstance.start(VdfLoader.load(json));
        a.advance(.5);b.advance(.2);b.advance(.3);var f=a.newParticleFrameBuffer();var g=b.newParticleFrameBuffer();a.snapshotParticlesInto(f);b.snapshotParticlesInto(g);
        assertArrayEquals(f.x,g.x,0);assertArrayEquals(f.velocityY,g.velocityY,0);
        var saved=a.checkpoint();String checkpoint=a.exportCheckpointJson();a.advance(.5);a.snapshotParticlesInto(f);
        a.restore(saved);a.advance(.5);a.snapshotParticlesInto(g);assertArrayEquals(f.x,g.x,0);assertArrayEquals(f.velocityY,g.velocityY,0);
        a.restoreCheckpointJson(checkpoint);a.advance(.5);a.snapshotParticlesInto(g);assertArrayEquals(f.x,g.x,0);assertArrayEquals(f.velocityY,g.velocityY,0);
        assertEquals(10,JsonParser.parseString(checkpoint).getAsJsonObject().get("schemaVersion").getAsInt());
    }
    @Test void reverseLoopTipUsesDepartingProfileBranchWithoutTeleportVelocity() {
        var a=CoreEffectInstance.start(VdfLoader.load(profile(SplineFilamentTest.document(-2,0,0,0,"LOOP"),CONE)));a.advance(.025);
        var f=a.newParticleFrameBuffer();a.snapshotParticlesInto(f);
        assertEquals(0,Math.abs(f.x[0])+Math.abs(f.y[0])+Math.abs(f.z[0]),0);
        assertEquals(0,f.velocityX[0],0);assertEquals(-.7,f.velocityY[0],2e-12);assertEquals(-20,f.velocityZ[0],2e-8);
    }
    @Test void profiledCurvedDynamicVelocityMatchesIndependentPositionDifferences() {
        String json=profile(SplineFilamentTest.document(.2,180,0,2,"CLAMP"),CONE)
                .replace("[[0,0,0],[0,0,10]]","[[0,0,0],[{\"sin\":{\"time\":\"EFFECT_TIME\"}},1,3],[-1,0,10]]");
        var a=CoreEffectInstance.start(VdfLoader.load(json));a.advance(.3);var f=a.newParticleFrameBuffer();a.snapshotParticlesInto(f);
        double[] p=new double[6],q=new double[6];double h=1e-6;
        for(int i=0;i<f.count;i++) {
            assertTrue(a.sampleSplineFollowState("c",f.spawnIndices[i],f.phaseVisits[i],.3-2*h,p));
            assertTrue(a.sampleSplineFollowState("c",f.spawnIndices[i],f.phaseVisits[i],.3,q));
            for(int axis=0;axis<3;axis++)assertEquals((q[axis]-p[axis])/(2*h),q[3+axis],2e-4);
        }
    }
    @Test void strictProfileSchemaAndIr30Negotiation() throws Exception {
        String base=SplineFilamentTest.document(.2,360,0,3,"LOOP"),json=profile(base,CONE);var d=VdfLoader.load(json);
        assertEquals(d.components().get("c").emission().motion().spline(),VdfLoader.load(d.toVdfJson()).components().get("c").emission().motion().spline());
        assertEquals(30,JsonParser.parseString(CoreCompiler.toIrJson(d)).getAsJsonObject().get("irVersion").getAsInt());
        var caps=JsonParser.parseString(Files.readString(Path.of("targets/vdf-runrender-0.5.capabilities.json"))).getAsJsonObject();caps.addProperty("irVersion",29);
        assertTrue(CoreCompiler.analyze(d,CoreCompiler.loadCapabilities(caps.toString())).stream().anyMatch(e->e.feature().equals("ir:v30")));
        assertEquals(29,JsonParser.parseString(CoreCompiler.toIrJson(VdfLoader.load(base))).getAsJsonObject().get("irVersion").getAsInt());
        assertEquals(30,JsonParser.parseString(CoreCompiler.toIrJson(VdfLoader.load(profile(base,CONE.replace("\"value\":0","\"value\":1"))))).getAsJsonObject().get("irVersion").getAsInt());
        for(String keys:new String[]{"[]","null","[{\"time\":0,\"value\":1}]",CONE.replace("\"time\":0","\"time\":0.1"),
                CONE.replace("\"time\":1","\"time\":0"),CONE.replace("\"time\":1","\"time\":1.1"),CONE.replace("\"value\":1","\"value\":1.1"),
                CONE.replace("\"value\":0","\"value\":-0.1"),CONE.replace("\"value\":1","\"value\":{\"time\":\"EFFECT_TIME\"}")})
            assertThrows(CoreException.class,()->VdfLoader.load(profile(base,keys)));
        String center=SplineFollowTest.document(.2,"CLAMP").replace("\"jitter\":0","\"jitter\":0,\"radius_profile\":"+CONE);
        assertThrows(CoreException.class,()->VdfLoader.load(center));
        assertThrows(CoreException.class,()->new Model.SplineSpawnSpec("curve",Model.SplineSpawnSampling.RANDOM,1,0,Model.SplineSpawnSection.CENTERLINE,0,0,0,null,List.of(new Model.ScalarKey(0,1),new Model.ScalarKey(1,1))));
        var excessive=new ArrayList<Model.ScalarKey>();for(int i=0;i<65;i++)excessive.add(new Model.ScalarKey(i/64.,1));
        assertThrows(CoreException.class,()->new Model.SplineSpawnSpec("curve",Model.SplineSpawnSampling.RANDOM,1,0,Model.SplineSpawnSection.RING,.35,0,0,null,excessive));
    }
}
