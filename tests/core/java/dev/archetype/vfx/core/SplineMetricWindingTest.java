package dev.archetype.vfx.core;

import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SplineMetricWindingTest {
    static String document(double rate,double density,String end) {
        return SplineFilamentTest.document(rate,0,0,0,end).replace("\"turns_along_spline\":0.0","\"turns_along_spline\":0.0,\"turns_per_unit\":"+density);
    }
    @Test void staticMetricHelixUsesDistanceAndFullSignedRateRange() {
        for(double rate:new double[]{.2,-.2,64})for(double density:new double[]{.6,-.6,64,-64}) {
            double age=rate==64?.003:.1;
            var a=CoreEffectInstance.start(VdfLoader.load(document(rate,density,"LOOP")));a.advance(age);var f=a.newParticleFrameBuffer();a.snapshotParticlesInto(f);
            for(int i=0;i<f.count;i++) {
                double raw=(i+.5)/10+rate*age,frac=raw-Math.floor(raw),theta=2*Math.PI*density*frac*10,omega=2*Math.PI*density*10*rate;
                double x=-.35*Math.sin(theta),y=.35*Math.cos(theta);
                assertEquals(x,f.x[i],3e-13);assertEquals(y,f.y[i],3e-13);assertEquals(frac*10,f.z[i],1e-12);
                assertEquals(-omega*y,f.velocityX[i],3e-8);assertEquals(omega*x,f.velocityY[i],3e-8);assertEquals(rate*10,f.velocityZ[i],3e-8);
            }
        }
    }
    @Test void changingLengthPreservesMetricPitchAndIncludesStretchInAngularVelocity() {
        for(double rate:new double[]{.2,-.2,0}) {
            String json=document(rate,.7,"CLAMP").replace("[0,0,10]","[0,0,{\"add\":[10,{\"mul\":[2,{\"time\":\"EFFECT_TIME\"}]}]}]");
            var a=CoreEffectInstance.start(VdfLoader.load(json));a.advance(.3);var f=a.newParticleFrameBuffer();a.snapshotParticlesInto(f);
            for(int i=0;i<f.count;i++) {
                double raw=(i+.5)/10+rate*.3,frac=Math.clamp(raw,0,1),v=raw<=0||raw>=1?0:rate,length=10.6;
                double theta=2*Math.PI*.7*frac*length,omega=2*Math.PI*.7*(length*v+frac*2);
                double x=-.35*Math.sin(theta),y=.35*Math.cos(theta);
                assertEquals(x,f.x[i],2e-14);assertEquals(y,f.y[i],2e-14);assertEquals(frac*length,f.z[i],1e-12);
                assertEquals(-omega*y,f.velocityX[i],2e-9);assertEquals(omega*x,f.velocityY[i],2e-9);assertEquals(length*v+2*frac,f.velocityZ[i],5e-8);
            }
        }
    }
    @Test void clampedGrowingEndpointKeepsMetricPhaseOfItsCurrentLocalDistance() {
        String json=document(1,.4,"CLAMP").replace("[0,0,10]","[0,0,{\"add\":[10,{\"mul\":[2,{\"time\":\"EFFECT_TIME\"}]}]}]");
        var a=CoreEffectInstance.start(VdfLoader.load(json));a.advance(1);var f=a.newParticleFrameBuffer();a.snapshotParticlesInto(f);
        for(int i=0;i<f.count;i++) {
            assertEquals(12,f.z[i],0);assertEquals(2,f.velocityZ[i],2e-8);
            assertEquals(-2*Math.PI*.8*f.y[i],f.velocityX[i],2e-9);assertEquals(2*Math.PI*.8*f.x[i],f.velocityY[i],2e-9);
        }
    }
    @Test void reverseSeamDerivativeUsesMetricAngleAtDepartingEnd() {
        var a=CoreEffectInstance.start(VdfLoader.load(document(-2,.025,"LOOP")));a.advance(.025);var f=a.newParticleFrameBuffer();a.snapshotParticlesInto(f);
        assertEquals(0,f.z[0],0);assertEquals(0,f.x[0],0);assertEquals(.35,f.y[0],0);
        assertEquals(0,f.velocityX[0],1e-12);assertEquals(.35*Math.PI,f.velocityY[0],1e-12);assertEquals(-20,f.velocityZ[0],2e-8);
    }
    @Test void normalizedAndMetricTwistAndOrbitAddWithoutChangingRadiusProfile() {
        String json=SplineRadiusProfileTest.profile(document(.2,.6,"CLAMP"),SplineRadiusProfileTest.CONE)
                .replace("\"turns_along_spline\":0.0","\"turns_along_spline\":2.0").replace("\"orbit_degrees_per_second\":0.0","\"orbit_degrees_per_second\":180");
        var a=CoreEffectInstance.start(VdfLoader.load(json));a.advance(.1);var f=a.newParticleFrameBuffer();a.snapshotParticlesInto(f);
        for(int i=0;i<f.count;i++) {
            double frac=(i+.5)/10+.02,r=.35*frac,dr=.35*.2,theta=2*Math.PI*(8*frac+.05),omega=2*Math.PI*(8*.2+.5);
            double x=-r*Math.sin(theta),y=r*Math.cos(theta);
            assertEquals(x,f.x[i],2e-14);assertEquals(y,f.y[i],2e-14);
            assertEquals(-dr*Math.sin(theta)-omega*y,f.velocityX[i],1e-9);assertEquals(dr*Math.cos(theta)+omega*x,f.velocityY[i],1e-9);
        }
    }
    @Test void dynamicLengthParameterAndCheckpointNeverReuseAStaleMetricPhase() {
        String json=document(.2,.6,"LOOP").replace("\"paths\":[],","\"paths\":[],\"parameters\":{\"length\":{\"default\":10,\"min\":5,\"max\":20,\"mutability\":\"RUNTIME\"}},")
                .replace("[0,0,10]","[0,0,{\"parameter\":\"length\"}]");
        var a=CoreEffectInstance.start(VdfLoader.load(json));a.advance(.3);var f=a.newParticleFrameBuffer();a.snapshotParticlesInto(f);
        double[] x=f.x.clone(),v=f.velocityY.clone();var saved=a.checkpoint();String serialized=a.exportCheckpointJson();
        a.updateParameters(Map.of("length",20.));a.snapshotParticlesInto(f);assertNotEquals(x[0],f.x[0]);
        a.restore(saved);a.snapshotParticlesInto(f);assertArrayEquals(x,f.x,0);assertArrayEquals(v,f.velocityY,0);
        a.updateParameters(Map.of("length",15.));a.restoreCheckpointJson(serialized);a.snapshotParticlesInto(f);assertArrayEquals(x,f.x,0);assertArrayEquals(v,f.velocityY,0);
        assertEquals(10,JsonParser.parseString(serialized).getAsJsonObject().get("schemaVersion").getAsInt());
    }
    @Test void curvedMetricFlowMatchesSmallTimeDifferencesAndPartitionReplay() {
        String json=document(.2,.6,"CLAMP").replace("[[0,0,0],[0,0,10]]","[[0,0,0],[{\"sin\":{\"time\":\"EFFECT_TIME\"}},1,3],[-1,0,10]]");
        var a=CoreEffectInstance.start(VdfLoader.load(json));var b=CoreEffectInstance.start(VdfLoader.load(json));a.advance(.3);b.advance(.1);b.advance(.2);
        var f=a.newParticleFrameBuffer();var g=b.newParticleFrameBuffer();a.snapshotParticlesInto(f);b.snapshotParticlesInto(g);assertArrayEquals(f.x,g.x,2e-14);assertArrayEquals(f.velocityY,g.velocityY,2e-9);
        double[] p=new double[6],q=new double[6];double h=1e-6;
        for(int i=0;i<f.count;i++) {
            assertTrue(a.sampleSplineFollowState("c",f.spawnIndices[i],f.phaseVisits[i],.3-2*h,p));assertTrue(a.sampleSplineFollowState("c",f.spawnIndices[i],f.phaseVisits[i],.3,q));
            for(int axis=0;axis<3;axis++)assertEquals((q[axis]-p[axis])/(2*h),q[axis+3],4e-4);
        }
    }
    @Test void omittedAndZeroMetricDensityRetainExistingPositionsAndVelocityExactly() {
        String old=SplineFilamentTest.document(.2,-360,90,3,"LOOP"),zero=old.replace("\"turns_along_spline\":3.0","\"turns_along_spline\":3.0,\"turns_per_unit\":0");
        var a=CoreEffectInstance.start(VdfLoader.load(old));var b=CoreEffectInstance.start(VdfLoader.load(zero));a.advance(.3);b.advance(.3);
        var f=a.newParticleFrameBuffer();var g=b.newParticleFrameBuffer();a.snapshotParticlesInto(f);b.snapshotParticlesInto(g);assertArrayEquals(f.x,g.x,0);assertArrayEquals(f.velocityY,g.velocityY,0);
        assertEquals(new Model.SplineFollowSpec(.2,Model.SplineFollowEnd.LOOP,-360,0,90,3),new Model.SplineFollowSpec(.2,Model.SplineFollowEnd.LOOP,-360,0,90,3,0));
    }
    @Test void strictMetricControlAndMinimumIr31EvenForExplicitZero() throws Exception {
        String json=document(.2,.6,"LOOP");var d=VdfLoader.load(json);
        assertEquals(d.components().get("c").emission().motion().spline(),VdfLoader.load(d.toVdfJson()).components().get("c").emission().motion().spline());
        assertEquals(31,JsonParser.parseString(CoreCompiler.toIrJson(d)).getAsJsonObject().get("irVersion").getAsInt());
        var caps=JsonParser.parseString(Files.readString(Path.of("targets/vdf-runrender-0.5.capabilities.json"))).getAsJsonObject();caps.addProperty("irVersion",30);
        assertTrue(CoreCompiler.analyze(d,CoreCompiler.loadCapabilities(caps.toString())).stream().anyMatch(e->e.feature().equals("ir:v31")));
        assertEquals(31,JsonParser.parseString(CoreCompiler.toIrJson(VdfLoader.load(document(.2,0,"LOOP")))).getAsJsonObject().get("irVersion").getAsInt());
        for(String bad:new String[]{"64.01","-64.01","null","{\"time\":\"EFFECT_TIME\"}"})assertThrows(CoreException.class,()->VdfLoader.load(json.replace("\"turns_per_unit\":0.6","\"turns_per_unit\":"+bad)));
        String center=SplineFollowTest.document(.2,"CLAMP").replace("\"end_mode\":\"CLAMP\"","\"end_mode\":\"CLAMP\",\"turns_per_unit\":0");assertThrows(CoreException.class,()->VdfLoader.load(center));
        assertThrows(CoreException.class,()->new Model.SplineFollowSpec(0,Model.SplineFollowEnd.LOOP,0,0,360,0,Double.NaN));
    }
}
