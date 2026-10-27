package dev.archetype.vfx.core;

import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SplineOrbitTest {
    static String document(double progress,double spin,double phase,String end) {
        return SplineFollowTest.document(progress,end).replace("\"jitter\":0","\"jitter\":0,\"section\":\"RING\",\"radius\":0.35")
                .replace("\"end_mode\":\""+end+"\"","\"end_mode\":\""+end+"\",\"orbit_degrees_per_second\":"+spin+",\"orbit_phase_degrees\":"+phase);
    }
    @Test void positiveAndNegativeOrbitMatchAnalyticCircleAndVelocity() {
        var base=CoreEffectInstance.start(VdfLoader.load(document(.2,0,0,"CLAMP")));var birth=base.newParticleFrameBuffer();base.snapshotParticlesInto(birth);
        for(double spin:new double[]{360,-360,23040,-23040}) {
            var a=CoreEffectInstance.start(VdfLoader.load(document(.2,spin,90,"CLAMP")));a.advance(.25);var f=a.newParticleFrameBuffer();a.snapshotParticlesInto(f);
            double angle=Math.toRadians(90+spin*.25),c=Math.cos(angle),s=Math.sin(angle),w=Math.toRadians(spin);
            for(int i=0;i<f.count;i++) {
                double x=c*birth.x[i]-s*birth.y[i],y=s*birth.x[i]+c*birth.y[i];
                assertEquals(x,f.x[i],2e-14);assertEquals(y,f.y[i],2e-14);assertEquals(birth.z[i]+.5,f.z[i],1e-12);
                assertEquals(-w*y,f.velocityX[i],1e-10);assertEquals(w*x,f.velocityY[i],1e-10);assertEquals(f.z[i]>=10?0:2,f.velocityZ[i],2e-8);
                assertEquals(.35,Math.hypot(f.x[i],f.y[i]),1e-15);
            }
        }
    }
    @Test void angularVelocityTransformsWithNonuniformScaleAndComponentRotation() {
        String json=document(0,720,45,"CLAMP");var local=CoreEffectInstance.start(VdfLoader.load(json));local.advance(.2);
        var lf=local.newParticleFrameBuffer();local.snapshotParticlesInto(lf);
        var a=CoreEffectInstance.start(VdfLoader.load(json.replace("\"activation_seconds\":0,","\"activation_seconds\":0,\"scale\":[2,3,4],\"rotation\":[0,1.5707963267948966,0],")));
        a.advance(.2);var f=a.newParticleFrameBuffer();a.snapshotParticlesInto(f);
        for(int i=0;i<f.count;i++) {
            assertEquals(4*lf.z[i],f.x[i],1e-12);assertEquals(3*lf.y[i],f.y[i],1e-12);assertEquals(-2*lf.x[i],f.z[i],1e-12);
            assertEquals(0,f.velocityX[i],3e-10);assertEquals(3*lf.velocityY[i],f.velocityY[i],3e-10);assertEquals(-2*lf.velocityX[i],f.velocityZ[i],3e-10);
        }
    }
    @Test void clampStopsProgressButOrbitKeepsTurningAndZeroScaleStaysFinite() {
        var a=CoreEffectInstance.start(VdfLoader.load(document(1,360,0,"CLAMP")));a.advance(1);var f=a.newParticleFrameBuffer();a.snapshotParticlesInto(f);
        for(int i=0;i<f.count;i++) {
            assertEquals(10,f.z[i],0);assertEquals(0,f.velocityZ[i],0);
            assertEquals(-2*Math.PI*f.y[i],f.velocityX[i],1e-12);assertEquals(2*Math.PI*f.x[i],f.velocityY[i],1e-12);
        }
        var collapsed=CoreEffectInstance.start(VdfLoader.load(document(1,23040,0,"LOOP").replace("\"activation_seconds\":0,","\"activation_seconds\":0,\"scale\":[0,0,0],")));
        collapsed.advance(.05);collapsed.snapshotParticlesInto(f);
        for(int i=0;i<f.count;i++)assertEquals(0,Math.abs(f.x[i])+Math.abs(f.y[i])+Math.abs(f.z[i])+Math.abs(f.velocityX[i])+Math.abs(f.velocityY[i])+Math.abs(f.velocityZ[i]),0);
    }
    @Test void dynamicDiscOrbitPartitionAndBothCheckpointFormsReplayExactly() {
        String json=document(.4,-720,30,"LOOP").replace("\"RING\"","\"DISC\"").replace("\"radius\":0.35","\"radius\":0.35,\"inner_radius\":0.1")
                .replace("[[0,0,0],[0,0,10]]","[[0,0,0],[{\"sin\":{\"time\":\"EFFECT_TIME\"}},1,3],[0,0,10]]");
        var a=CoreEffectInstance.start(VdfLoader.load(json));var b=CoreEffectInstance.start(VdfLoader.load(json));
        a.advance(.5);b.advance(.2);b.advance(.3);var fa=a.newParticleFrameBuffer();var fb=b.newParticleFrameBuffer();a.snapshotParticlesInto(fa);b.snapshotParticlesInto(fb);
        assertArrayEquals(fa.x,fb.x,0);assertArrayEquals(fa.velocityY,fb.velocityY,0);
        var saved=a.checkpoint();String checkpoint=a.exportCheckpointJson();a.advance(.5);a.snapshotParticlesInto(fa);
        a.restore(saved);a.advance(.5);a.snapshotParticlesInto(fb);assertArrayEquals(fa.x,fb.x,0);assertArrayEquals(fa.velocityY,fb.velocityY,0);
        a.restoreCheckpointJson(checkpoint);a.advance(.5);a.snapshotParticlesInto(fb);assertArrayEquals(fa.x,fb.x,0);assertArrayEquals(fa.velocityY,fb.velocityY,0);
        assertEquals(10,JsonParser.parseString(checkpoint).getAsJsonObject().get("schemaVersion").getAsInt());
    }
    @Test void phaseOnlyRotatesBirthsWhileOmittedSettingsRetainPriorMotion() {
        var original=CoreEffectInstance.start(VdfLoader.load(SplineFollowTest.document(.2,"CLAMP").replace("\"jitter\":0","\"jitter\":0,\"section\":\"RING\",\"radius\":0.35")));
        var explicit=CoreEffectInstance.start(VdfLoader.load(document(.2,0,0,"CLAMP")));original.advance(.25);explicit.advance(.25);
        var f=original.newParticleFrameBuffer();var g=explicit.newParticleFrameBuffer();original.snapshotParticlesInto(f);explicit.snapshotParticlesInto(g);
        assertArrayEquals(f.x,g.x,0);assertArrayEquals(f.velocityY,g.velocityY,0);
        var phased=CoreEffectInstance.start(VdfLoader.load(document(.2,0,90,"CLAMP")));phased.advance(.25);phased.snapshotParticlesInto(g);
        for(int i=0;i<g.count;i++){assertEquals(-f.y[i],g.x[i],1e-15);assertEquals(f.x[i],g.y[i],1e-15);assertEquals(0,g.velocityX[i],0);}
        assertEquals(new Model.SplineFollowSpec(.2,Model.SplineFollowEnd.CLAMP),new Model.SplineFollowSpec(.2,Model.SplineFollowEnd.CLAMP,0,0));
    }
    @Test void strictOrbitSettingsAndMinimumIr28() throws Exception {
        String json=document(.2,360,45,"LOOP");var d=VdfLoader.load(json);
        assertEquals(d.components().get("c").emission().motion().spline(),VdfLoader.load(d.toVdfJson()).components().get("c").emission().motion().spline());
        assertEquals(28,JsonParser.parseString(CoreCompiler.toIrJson(d)).getAsJsonObject().get("irVersion").getAsInt());
        var caps=JsonParser.parseString(Files.readString(Path.of("targets/vdf-runrender-0.5.capabilities.json"))).getAsJsonObject();caps.addProperty("irVersion",27);
        assertTrue(CoreCompiler.analyze(d,CoreCompiler.loadCapabilities(caps.toString())).stream().anyMatch(e->e.feature().equals("ir:v28")));
        var zero=VdfLoader.load(document(.2,0,0,"LOOP"));assertEquals(28,JsonParser.parseString(CoreCompiler.toIrJson(zero)).getAsJsonObject().get("irVersion").getAsInt());
        assertEquals(27,JsonParser.parseString(CoreCompiler.toIrJson(VdfLoader.load(SplineFollowTest.document(.2,"LOOP")))).getAsJsonObject().get("irVersion").getAsInt());
        for(String broken:new String[]{json.replace("\"orbit_degrees_per_second\":360.0","\"orbit_degrees_per_second\":23041"),
                json.replace("\"orbit_phase_degrees\":45.0","\"orbit_phase_degrees\":360001"),
                json.replace("\"section\":\"RING\",\"radius\":0.35,",""),
                json.replace("\"orbit_degrees_per_second\":360.0","\"orbit_degrees_per_second\":{\"time\":\"EFFECT_TIME\"}"),
                json.replace("\"orbit_phase_degrees\":45.0","\"orbit_phase_degrees\":null")})assertThrows(CoreException.class,()->VdfLoader.load(broken));
        assertThrows(CoreException.class,()->new Model.SplineFollowSpec(0,Model.SplineFollowEnd.CLAMP,Double.NaN,0));
    }
    @Test void curvedAngularDerivativeIsTangentialAndHasKnownSpeed() {
        var d=VdfLoader.load(document(0,360,0,"LOOP").replace("[[0,0,0],[0,0,10]]","[[0,0,0],[1,2,3],[-1,0,6]]"));
        var spec=d.components().get("c").emission().motion().spline();
        var geometry=(Model.SplineMeshGeometry)d.geometries().get("curve").spec();
        var sampler=new SplineSpawnSampler(geometry,true);sampler.prepare(geometry,new double[0],new double[3],new double[256]);
        double[] p=new double[9],center=new double[3];double w=2*Math.PI;
        for(int i=0;i<=100;i++) {
            double f=i/100.;sampler.sampleInto(f,center);sampler.sampleInto(spec,f,.31,.5,w,p);
            double dotT=0,dotR=0,speed=0;
            for(int a=0;a<3;a++){dotT+=p[3+a]*p[6+a];dotR+=(p[a]-center[a])*p[6+a];speed+=p[6+a]*p[6+a];}
            assertEquals(0,dotT,3e-15);assertEquals(0,dotR,3e-15);assertEquals(.35*w,Math.sqrt(speed),2e-15);
        }
        assertThrows(IllegalArgumentException.class,()->sampler.sampleInto(spec,.5,.2,.3,w,new double[6]));
        assertThrows(IllegalArgumentException.class,()->sampler.sampleInto(spec,.5,.2,.3,Double.NaN,p));
        assertThrows(IllegalArgumentException.class,()->sampler.sampleInto(spec,.5,.2,.3,Double.MAX_VALUE,p));
    }
    @Test void phaseChangeDoesNotRestartParticleSpin() {
        var root=JsonParser.parseString(document(0,360,0,"CLAMP")).getAsJsonObject();
        var hold=root.getAsJsonArray("components").get(0).getAsJsonObject().deepCopy();hold.addProperty("id","hold");
        hold.getAsJsonObject("emission").remove("motion");hold.getAsJsonObject("emission").remove("particle_simulation");root.getAsJsonArray("components").add(hold);
        var composition=root.getAsJsonObject("composition");composition.add("phases",JsonParser.parseString("""
            [{"id":"main","components":["c"],"completion":{"kind":"ALL_COMPONENTS"}},
             {"id":"after","components":["hold"],"completion":{"kind":"ALL_COMPONENTS"}}]
            """));
        composition.add("transitions",JsonParser.parseString("""
            [{"id":"move","from":"main","to":"after","trigger":{"kind":"SIGNAL","signal":"move"}}]
            """));
        var a=CoreEffectInstance.start(VdfLoader.load(root.toString()));var f=a.newParticleFrameBuffer();a.snapshotParticlesInto(f);
        double[] x=f.x.clone(),y=f.y.clone();a.advance(.25);
        a.signal("move",new CoreEffectInstance.SignalPayload(new Model.Vec3(10,0,0),null,null,null));a.advance(.25);a.snapshotParticlesInto(f);
        for(int i=0;i<f.count;i++){assertEquals(10-x[i],f.x[i],2e-14);assertEquals(-y[i],f.y[i],2e-14);assertEquals(-2*Math.PI*x[i],f.velocityY[i],2e-13);}
    }
}
