package dev.archetype.vfx.core;

import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SplineDistanceFollowTest {
    static String document(double speed,String end) {
        return SplineFollowTest.document(0,end).replace("\"cycles_per_second\":0.0","\"units_per_second\":"+speed);
    }
    @Test void signedLocalSpeedIsIndependentOfStaticLength() {
        for(double length:new double[]{2,10,40})for(double speed:new double[]{-2,0,2,4096}) {
            double t=speed==4096?.00001:.03;
            var a=CoreEffectInstance.start(VdfLoader.load(document(speed,"LOOP").replace("[0,0,10]","[0,0,"+length+"]")));
            a.advance(t);var f=a.newParticleFrameBuffer();a.snapshotParticlesInto(f);
            for(int i=0;i<f.count;i++) {
                double raw=(f.spawnIndices[i]+.5)/10+speed*t/length;
                assertEquals((raw-Math.floor(raw))*length,f.z[i],1e-11);
                assertEquals(speed,f.velocityZ[i],3e-7);
                assertEquals(0,f.velocityX[i],0);assertEquals(0,f.velocityY[i],0);
            }
        }
    }
    @Test void deformationIsAddedToMetricSlipAndReplayIsPartitionIndependent() {
        for(double speed:new double[]{-2,0,2}) {
            String json=document(speed,"CLAMP").replace("[0,0,10]","[0,0,{\"add\":[10,{\"mul\":[2,{\"time\":\"EFFECT_TIME\"}]}]}]");
            var a=CoreEffectInstance.start(VdfLoader.load(json));var b=CoreEffectInstance.start(VdfLoader.load(json));
            a.advance(.3);b.advance(.1);b.advance(.2);var f=a.newParticleFrameBuffer();var g=b.newParticleFrameBuffer();a.snapshotParticlesInto(f);b.snapshotParticlesInto(g);
            for(int i=0;i<f.count;i++) {
                double initial=(f.spawnIndices[i]+.5)/10;
                double distance=initial*10.6+speed*.3;
                assertEquals(Math.clamp(distance,0,10.6),f.z[i],1e-12);
                assertEquals(distance<=0?0:distance>=10.6?2:initial*2+speed,f.velocityZ[i],3e-8);
            }
            assertArrayEquals(f.z,g.z,1e-12);assertArrayEquals(f.velocityZ,g.velocityZ,3e-8);
            var cp=a.checkpoint();String serialized=a.exportCheckpointJson();a.advance(.2);a.snapshotParticlesInto(f);
            a.restore(cp);a.advance(.2);a.snapshotParticlesInto(g);assertArrayEquals(f.z,g.z,0);assertArrayEquals(f.velocityZ,g.velocityZ,0);
            a.restoreCheckpointJson(serialized);a.advance(.2);a.snapshotParticlesInto(g);assertArrayEquals(f.z,g.z,0);
        }
    }
    @Test void clampFollowsGrowingEndpointAndReverseSeamExcludesTeleport() {
        String json=document(20,"CLAMP").replace("[0,0,10]","[0,0,{\"add\":[10,{\"mul\":[2,{\"time\":\"EFFECT_TIME\"}]}]}]");
        var a=CoreEffectInstance.start(VdfLoader.load(json));a.advance(1);var f=a.newParticleFrameBuffer();a.snapshotParticlesInto(f);
        for(int i=0;i<f.count;i++){assertEquals(12,f.z[i],0);assertEquals(2,f.velocityZ[i],3e-8);}
        var b=CoreEffectInstance.start(VdfLoader.load(document(-20,"LOOP")));b.advance(.025);b.snapshotParticlesInto(f);
        assertEquals(0,f.z[0],0);assertEquals(-20,f.velocityZ[0],3e-8);
    }
    @Test void metricWindingAndTaperIncludeDynamicSlipChainRule() {
        String json=SplineRadiusProfileTest.profile(SplineMetricWindingTest.document(0,.6,"CLAMP"),SplineRadiusProfileTest.CONE)
                .replace("\"cycles_per_second\":0.0","\"units_per_second\":2").replace("[0,0,10]","[0,0,{\"add\":[10,{\"mul\":[2,{\"time\":\"EFFECT_TIME\"}]}]}]");
        var a=CoreEffectInstance.start(VdfLoader.load(json));a.advance(.3);var f=a.newParticleFrameBuffer();a.snapshotParticlesInto(f);
        for(int i=0;i<f.count;i++) {
            double initial=(f.spawnIndices[i]+.5)/10,rawDistance=initial*10.6+.6,s=Math.min(rawDistance,10.6),rate=rawDistance>=10.6?2:initial*2+2,frac=s/10.6,theta=2*Math.PI*.6*s;
            double r=.35*frac,dr=rawDistance>=10.6?0:.35*(2/10.6- .6*2/(10.6*10.6)),omega=2*Math.PI*.6*rate;
            assertEquals(-r*Math.sin(theta),f.x[i],2e-13);assertEquals(r*Math.cos(theta),f.y[i],2e-13);
            assertEquals(-dr*Math.sin(theta)-omega*f.y[i],f.velocityX[i],2e-7);
            assertEquals(dr*Math.cos(theta)+omega*f.x[i],f.velocityY[i],2e-7);
        }
    }
    @Test void strictExclusiveUnitsAndIr32IncludingZero() throws Exception {
        for(double speed:new double[]{0,2}) {
            var d=VdfLoader.load(document(speed,"LOOP"));assertEquals(32,JsonParser.parseString(CoreCompiler.toIrJson(d)).getAsJsonObject().get("irVersion").getAsInt());
            assertEquals(d.components().get("c").emission().motion().spline(),VdfLoader.load(d.toVdfJson()).components().get("c").emission().motion().spline());
            var caps=JsonParser.parseString(Files.readString(Path.of("targets/vdf-runrender-0.5.capabilities.json"))).getAsJsonObject();caps.addProperty("irVersion",31);
            assertTrue(CoreCompiler.analyze(d,CoreCompiler.loadCapabilities(caps.toString())).stream().anyMatch(e->e.feature().equals("ir:v32")));
        }
        for(String bad:new String[]{"4096.1","-4096.1","null","{\"time\":\"EFFECT_TIME\"}"})assertThrows(CoreException.class,()->VdfLoader.load(document(2,"LOOP").replace("\"units_per_second\":2.0","\"units_per_second\":"+bad)));
        assertThrows(CoreException.class,()->VdfLoader.load(document(2,"LOOP").replace("\"units_per_second\":2.0","\"units_per_second\":2,\"cycles_per_second\":0")));
        assertThrows(CoreException.class,()->VdfLoader.load(document(2,"LOOP").replace("\"units_per_second\":2.0,","")));
        assertThrows(CoreException.class,()->new Model.SplineFollowSpec(1,Model.SplineFollowEnd.LOOP,0,0,360,0,0,2.));
    }
    @Test void curvedDynamicFlowMatchesIndependentTimeDifferencesAndParameterRestore() {
        String json=document(2,"CLAMP").replace("[[0,0,0],[0,0,10]]","[[0,0,0],[{\"sin\":{\"time\":\"EFFECT_TIME\"}},1,4],[-1,0,{\"parameter\":\"length\"}]]")
                .replace("\"paths\":[],","\"paths\":[],\"parameters\":{\"length\":{\"default\":10,\"min\":5,\"max\":20,\"mutability\":\"RUNTIME\"}},");
        var a=CoreEffectInstance.start(VdfLoader.load(json));a.advance(.3);var f=a.newParticleFrameBuffer();a.snapshotParticlesInto(f);
        double[] p=new double[6],q=new double[6];double h=1e-6;
        for(int i=0;i<f.count;i++) {
            assertTrue(a.sampleSplineFollowState("c",f.spawnIndices[i],f.phaseVisits[i],.3-2*h,p));
            assertTrue(a.sampleSplineFollowState("c",f.spawnIndices[i],f.phaseVisits[i],.3,q));
            for(int axis=0;axis<3;axis++)assertEquals((q[axis]-p[axis])/(2*h),q[axis+3],5e-4);
        }
        var saved=a.checkpoint();double[] z=f.z.clone(),vx=f.velocityX.clone();
        a.updateParameters(java.util.Map.of("length",20.));a.snapshotParticlesInto(f);assertNotEquals(z[0],f.z[0]);
        a.restore(saved);a.snapshotParticlesInto(f);assertArrayEquals(z,f.z,0);assertArrayEquals(vx,f.velocityX,0);
    }
}
