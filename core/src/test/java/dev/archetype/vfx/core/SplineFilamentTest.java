package dev.archetype.vfx.core;

import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SplineFilamentTest {
    static String document(double progress,double spin,double spread,double turns,String end) {
        return SplineOrbitTest.document(progress,spin,0,end).replace("\"orbit_phase_degrees\":0.0",
                "\"orbit_phase_degrees\":0.0,\"angle_spread_degrees\":"+spread+",\"turns_along_spline\":"+turns);
    }
    @Test void zeroSpreadFormsAnAnalyticHelixIncludingCombinedVelocity() {
        for(double progress:new double[]{.2,-.2,64})for(double turns:new double[]{3,-3,64,-64}) {
            double spin=progress==64?23040:-180,age=progress==64?.003:.1;
            var a=CoreEffectInstance.start(VdfLoader.load(document(progress,spin,0,turns,"LOOP")));a.advance(age);
            var f=a.newParticleFrameBuffer();a.snapshotParticlesInto(f);
            for(int i=0;i<f.count;i++) {
                double raw=(f.spawnIndices[i]+.5)/10+progress*age,frac=raw-Math.floor(raw);
                double angle=2*Math.PI*(turns*frac+spin*age/360),omega=2*Math.PI*(turns*progress+spin/360);
                // Authored straight +Z frame uses N=+Y and B=-X.
                double x=-.35*Math.sin(angle),y=.35*Math.cos(angle);
                assertEquals(x,f.x[i],6e-14);assertEquals(y,f.y[i],6e-14);assertEquals(10*frac,f.z[i],1e-12);
                assertEquals(-omega*y,f.velocityX[i],3e-9);assertEquals(omega*x,f.velocityY[i],3e-9);assertEquals(10*progress,f.velocityZ[i],3e-8);
            }
        }
    }
    @Test void clampStopsSpatialWindingButPreservesIndependentOrbit() {
        var a=CoreEffectInstance.start(VdfLoader.load(document(1,360,0,3,"CLAMP")));a.advance(1);
        var f=a.newParticleFrameBuffer();a.snapshotParticlesInto(f);
        for(int i=0;i<f.count;i++) {
            assertEquals(0,f.x[i],2e-15);assertEquals(.35,f.y[i],1e-15);assertEquals(10,f.z[i],0);
            assertEquals(-.35*2*Math.PI,f.velocityX[i],2e-14);assertEquals(0,f.velocityY[i],2e-14);assertEquals(0,f.velocityZ[i],0);
        }
    }
    @Test void temporalSpinCanCancelSpatialTravelRotationExactly() {
        var a=CoreEffectInstance.start(VdfLoader.load(document(.25,-180,0,2,"CLAMP")));a.advance(.1);
        var f=a.newParticleFrameBuffer();a.snapshotParticlesInto(f);
        for(int i=0;i<f.count;i++){assertEquals(0,f.velocityX[i],0);assertEquals(0,f.velocityY[i],0);assertEquals(2.5,f.velocityZ[i],2e-8);}
    }
    @Test void reverseNonintegerLoopUsesDepartingBranchDerivativeAtSeam() {
        var a=CoreEffectInstance.start(VdfLoader.load(document(-2,0,0,.25,"LOOP")));a.advance(.025);
        var f=a.newParticleFrameBuffer();a.snapshotParticlesInto(f);
        assertEquals(0,f.z[0],0);assertEquals(0,f.x[0],0);assertEquals(.35,f.y[0],1e-15);
        // Position uses f=0; reverse travel departs from f=1, whose angle is pi/2.
        assertEquals(0,f.velocityX[0],1e-12);assertEquals(.35*Math.PI,f.velocityY[0],1e-12);assertEquals(-20,f.velocityZ[0],2e-8);
    }
    @Test void partialSpreadCompressesSeededBirthAnglesAndDefaultsAreBitExact() {
        String old=SplineOrbitTest.document(.2,-360,0,"LOOP");
        var a=CoreEffectInstance.start(VdfLoader.load(old));var b=CoreEffectInstance.start(VdfLoader.load(document(.2,-360,360,0,"LOOP")));
        a.advance(.3);b.advance(.3);var fa=a.newParticleFrameBuffer();var fb=b.newParticleFrameBuffer();a.snapshotParticlesInto(fa);b.snapshotParticlesInto(fb);
        assertArrayEquals(fa.x,fb.x,0);assertArrayEquals(fa.velocityY,fb.velocityY,0);
        var births=CoreEffectInstance.start(VdfLoader.load(SplineOrbitTest.document(0,0,0,"CLAMP")));
        births.snapshotParticlesInto(fa);var narrow=CoreEffectInstance.start(VdfLoader.load(document(0,0,90,0,"CLAMP")));narrow.snapshotParticlesInto(fb);
        for(int i=0;i<fa.count;i++) {
            double theta=Math.atan2(-fa.x[i],fa.y[i]);if(theta<0)theta+=2*Math.PI;
            assertEquals(-.35*Math.sin(theta/4),fb.x[i],2e-15);assertEquals(.35*Math.cos(theta/4),fb.y[i],2e-15);
            assertTrue(fb.x[i]<=0&&fb.y[i]>=0);
        }
    }
    @Test void dynamicDiscCheckpointAndPartitionPreserveMaterialCoordinates() {
        String json=document(.4,-720,20,3,"LOOP").replace("\"RING\"","\"DISC\"").replace("\"radius\":0.35","\"radius\":0.35,\"inner_radius\":0.1")
                .replace("[[0,0,0],[0,0,10]]","[[0,0,0],[{\"sin\":{\"time\":\"EFFECT_TIME\"}},1,3],[0,0,10]]");
        var a=CoreEffectInstance.start(VdfLoader.load(json));var b=CoreEffectInstance.start(VdfLoader.load(json));
        a.advance(.5);b.advance(.2);b.advance(.3);var fa=a.newParticleFrameBuffer();var fb=b.newParticleFrameBuffer();a.snapshotParticlesInto(fa);b.snapshotParticlesInto(fb);
        assertArrayEquals(fa.x,fb.x,0);assertArrayEquals(fa.velocityY,fb.velocityY,0);
        var saved=a.checkpoint();String checkpoint=a.exportCheckpointJson();a.advance(.5);a.snapshotParticlesInto(fa);
        a.restore(saved);a.advance(.5);a.snapshotParticlesInto(fb);assertArrayEquals(fa.x,fb.x,0);assertArrayEquals(fa.velocityY,fb.velocityY,0);
        a.restoreCheckpointJson(checkpoint);a.advance(.5);a.snapshotParticlesInto(fb);assertArrayEquals(fa.x,fb.x,0);assertArrayEquals(fa.velocityY,fb.velocityY,0);
        assertEquals(10,JsonParser.parseString(checkpoint).getAsJsonObject().get("schemaVersion").getAsInt());
    }
    @Test void curvedDynamicVelocityAgreesWithIndependentSmallTimeDifference() {
        String json=document(.2,180,0,2,"CLAMP").replace("[[0,0,0],[0,0,10]]","[[0,0,0],[{\"sin\":{\"time\":\"EFFECT_TIME\"}},1,3],[-1,0,10]]");
        var a=CoreEffectInstance.start(VdfLoader.load(json));a.advance(.3);var f=a.newParticleFrameBuffer();a.snapshotParticlesInto(f);
        double[] p=new double[6],q=new double[6];double h=1e-6;
        for(int i=0;i<f.count;i++) {
            assertTrue(a.sampleSplineFollowState("c",f.spawnIndices[i],f.phaseVisits[i],.3-2*h,p));
            assertTrue(a.sampleSplineFollowState("c",f.spawnIndices[i],f.phaseVisits[i],.3,q));
            for(int axis=0;axis<3;axis++)assertEquals((q[axis]-p[axis])/(2*h),q[3+axis],2e-4);
        }
    }
    @Test void strictFilamentControlsRequireIr29IncludingExplicitDefaults() throws Exception {
        String json=document(.2,360,0,3,"LOOP");var d=VdfLoader.load(json);
        assertEquals(d.components().get("c").emission().motion().spline(),VdfLoader.load(d.toVdfJson()).components().get("c").emission().motion().spline());
        assertEquals(29,JsonParser.parseString(CoreCompiler.toIrJson(d)).getAsJsonObject().get("irVersion").getAsInt());
        var caps=JsonParser.parseString(Files.readString(Path.of("targets/vdf-runrender-0.5.capabilities.json"))).getAsJsonObject();caps.addProperty("irVersion",28);
        assertTrue(CoreCompiler.analyze(d,CoreCompiler.loadCapabilities(caps.toString())).stream().anyMatch(e->e.feature().equals("ir:v29")));
        assertEquals(29,JsonParser.parseString(CoreCompiler.toIrJson(VdfLoader.load(document(.2,0,360,0,"LOOP")))).getAsJsonObject().get("irVersion").getAsInt());
        for(String broken:new String[]{json.replace("\"angle_spread_degrees\":0.0","\"angle_spread_degrees\":-1"),
                json.replace("\"angle_spread_degrees\":0.0","\"angle_spread_degrees\":361"),
                json.replace("\"turns_along_spline\":3.0","\"turns_along_spline\":64.01"),
                json.replace("\"turns_along_spline\":3.0","\"turns_along_spline\":{\"time\":\"EFFECT_TIME\"}"),
                json.replace("\"angle_spread_degrees\":0.0","\"angle_spread_degrees\":null"),
                json.replace("\"section\":\"RING\",\"radius\":0.35,","")})assertThrows(CoreException.class,()->VdfLoader.load(broken));
        assertThrows(CoreException.class,()->new Model.SplineFollowSpec(0,Model.SplineFollowEnd.CLAMP,0,0,Double.NaN,0));
        assertThrows(CoreException.class,()->new Model.SplineSpawnSpec("curve",Model.SplineSpawnSampling.RANDOM,1,0,Model.SplineSpawnSection.CENTERLINE,0,0,0,new Model.SplineFollowSpec(0,Model.SplineFollowEnd.CLAMP,0,0,0,0)));
    }
}
