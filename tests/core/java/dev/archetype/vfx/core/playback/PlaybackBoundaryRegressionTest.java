package dev.archetype.vfx.core.playback;

import dev.archetype.vfx.core.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.lang.management.ManagementFactory;
import java.util.Arrays;
import java.util.Random;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PlaybackBoundaryRegressionTest {
    private static JsonObject document(double activation,double duration,double length) {
        return JsonParser.parseString("""
                {"vdf_version":1,"id":"playback_boundary","paths":[{"id":"p","kind":"LINEAR","space":"WORLD","start":[0,0,0],"end":[%s,0,0]}],
                 "geometries":[{"id":"g","kind":"BILLBOARD","width":1,"height":1}],
                 "materials":[{"id":"m","color":[1,1,1,1],"blend":"ADDITIVE","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"c","role":"CORE","geometry":"g","material":"m","path":"p","activation_seconds":%s,"drivers":[],
                   "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":%s,
                     "motion":{"spawn_shape":"POINT","dimensions":[0,0,0],"velocity":[0,0,0],"velocity_variation":[0,0,0],"acceleration":[0,0,0],"drag":0},
                     "particle_simulation":{"capacity":16,"particle_lifetime_seconds":2,"inherit_emitter_velocity":true}}}],
                 "composition":{"initial_phase":"main","phases":[{"id":"main","components":["c"],"completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """.formatted(length,activation,duration)).getAsJsonObject();
    }
    private static JsonObject component(JsonObject doc) { return doc.getAsJsonArray("components").get(0).getAsJsonObject(); }
    private static JsonObject emission(JsonObject doc) { return component(doc).getAsJsonObject("emission"); }
    private static PlaybackEngine start(JsonObject doc) { return PlaybackEngine.start(VdfLoader.load(doc.toString())); }
    private static CoreParticlePlayback playback(PlaybackEngine effect) {
        return effect.particles;
    }
    private static void assertVelocity(PlaybackEngine effect,double phase,double clock,double expected) throws Exception {
        double[] result=new double[3];playback(effect).componentVelocityAt(effect.definition().components().get("c"),phase,clock,result);
        assertEquals(expected,result[0],1e-8);assertEquals(0,result[1],1e-10);assertEquals(0,result[2],1e-10);
    }
    private static double dot(double[] a,double[] b) { return a[0]*b[0]+a[1]*b[1]+a[2]*b[2]; }
    private static void assertFrame(double[] f,double[] r,double[] u) {
        assertEquals(1,dot(r,r),1e-12);assertEquals(1,dot(u,u),1e-12);
        assertEquals(0,dot(r,u),1e-12);assertEquals(0,dot(r,f),1e-12);assertEquals(0,dot(u,f),1e-12);
        assertArrayEquals(f,new double[]{r[1]*u[2]-r[2]*u[1],r[2]*u[0]-r[0]*u[2],r[0]*u[1]-r[1]*u[0]},1e-12);
    }

    @Test void emitterRetainsFiveUnitsPerSecondAtInteriorNearEndAndEndpoint() throws Exception {
        var effect=start(document(0,2,10));effect.advance(.7);
        for(double phase:new double[]{0,1,1.99995,2})assertVelocity(effect,phase,phase,5);
        var state=effect.state;
        assertEquals(.7,state.phaseState.phaseTime,0);assertEquals(.7,effect.effectTimeSeconds(),0);
        var frame=effect.newFrameBuffer();effect.snapshotInto(frame);assertEquals(3.5,frame.x[0],1e-10);
        assertVelocity(effect,2.01,2.01,0);
    }

    @Test void veryShortActiveIntervalsUseTheirAvailableWindowIncludingAtActivation() throws Exception {
        var effect=start(document(.001,.00001,.00005));
        for(double phase:new double[]{.001,.001005,.00101})assertVelocity(effect,phase,phase,5);
    }

    @Test void endWindowMovesEffectTimeTogetherWithPhaseTimeAndPreservesAttachmentMotion() throws Exception {
        var doc=document(1,2,10);doc.getAsJsonArray("paths").get(0).getAsJsonObject().addProperty("space","LOCAL");
        CoreEffectInstance.BufferedSpaceResolver moving=(space,p,x,y,z,time)->{p[0]+=x+2*time;p[1]+=y;p[2]+=z;};
        var effect=PlaybackEngine.start(VdfLoader.load(doc.toString()),Model.Vec3.ZERO,moving);
        for(double phase:new double[]{1,2,2.99995,3})assertVelocity(effect,phase,phase+4,7);
        assertVelocity(effect,3.01,7.01,2);
        var instant=document(0,0,10);instant.getAsJsonArray("paths").get(0).getAsJsonObject().addProperty("space","LOCAL");
        var instantEffect=PlaybackEngine.start(VdfLoader.load(instant.toString()),Model.Vec3.ZERO,moving);
        assertVelocity(instantEffect,0,0,2);
        var frame=instantEffect.newParticleFrameBuffer();instantEffect.snapshotParticlesInto(frame);assertEquals(2,frame.velocityX[0],1e-8);
    }

    @Test void inheritedEndpointParticleVelocitySurvivesTickPartitionAndCheckpointReplay() {
        for(String space:new String[]{"WORLD","LOCAL"}) {
            var doc=document(0,2,10);emission(doc).addProperty("burst_count",0);emission(doc).addProperty("rate_per_second",2);
            emission(doc).getAsJsonObject("particle_simulation").addProperty("simulation_space",space);
            var whole=start(doc);var split=start(doc);whole.advance(2);split.advance(.99995);split.advance(1.00005);
            var x=whole.newParticleFrameBuffer();var y=split.newParticleFrameBuffer();whole.snapshotParticlesInto(x);split.snapshotParticlesInto(y);
            assertEquals(4,x.count);assertEquals(x.count,y.count);assertEquals(5,x.velocityX[3],1e-8);
            assertArrayEquals(Arrays.copyOf(x.x,4),Arrays.copyOf(y.x,4),1e-8);
            assertArrayEquals(Arrays.copyOf(x.velocityX,4),Arrays.copyOf(y.velocityX,4),1e-8);
            var restored=start(doc);restored.restoreCheckpointJson(whole.exportCheckpointJson());
            whole.advance(.05);restored.advance(.05);whole.snapshotParticlesInto(x);restored.snapshotParticlesInto(y);
            assertArrayEquals(Arrays.copyOf(x.x,x.count),Arrays.copyOf(y.x,y.count),0);
        }
    }

    @Test void velocityRangeFailureStillRestoresTheLiveClocks() throws Exception {
        var doc=document(0,.1,1000);emission(doc).addProperty("burst_count",0);
        var effect=start(doc);effect.advance(.02);var particles=playback(effect);double[] result=new double[3];
        var error=assertThrows(CoreException.class,()->particles.componentVelocityAt(effect.definition().components().get("c"),.099995,.099995,result));
        assertTrue(error.getMessage().contains("CORE_PARTICLE_INHERITANCE"));
        assertEquals(.02,effect.effectTimeSeconds(),0);assertEquals(.02,(effect.state).phaseState.phaseTime,0);
    }

    @Test void basisIsContinuousAcrossFormerThresholdForBothHemispheresAndEveryAzimuth() {
        double[] a=new double[3],b=new double[3],ra=new double[3],rb=new double[3],ua=new double[3],ub=new double[3];
        for(int sign:new int[]{-1,1})for(int i=0;i<64;i++) {
            double angle=i*Math.PI/32;
            for(int j=0;j<2;j++) {
                double y=sign*(.95+(j==0?-1e-8:1e-8)),radius=Math.sqrt(1-y*y);var f=j==0?a:b;
                f[0]=radius*Math.cos(angle);f[1]=y;f[2]=radius*Math.sin(angle);
            }
            CorePlaybackMath.basisFromForward(a,ra,ua);CorePlaybackMath.basisFromForward(b,rb,ub);
            assertTrue(dot(ra,rb)>1-1e-12);assertTrue(dot(ua,ub)>1-1e-12);assertFrame(a,ra,ua);assertFrame(b,rb,ub);
        }
    }

    @Test void basisRemainsOrthonormalAtPolesNearPolesAndAcrossTheSphere() {
        double[] f=new double[3],r=new double[3],u=new double[3];var random=new Random(81);
        for(int i=0;i<2000;i++) {
            f[0]=random.nextDouble()*2-1;f[1]=random.nextDouble()*2-1;f[2]=random.nextDouble()*2-1;
            CorePlaybackMath.normalizeForward(f);CorePlaybackMath.basisFromForward(f,r,u);assertFrame(f,r,u);
        }
        for(int sign:new int[]{-1,1})for(double x:new double[]{0,1e-14,1e-10,1e-5}) {
            f[0]=x;f[1]=sign*Math.sqrt(1-x*x);f[2]=0;
            CorePlaybackMath.basisFromForward(f,r,u);assertFrame(f,r,u);
        }
        for(int sign:new int[]{-1,1}) {
            f[0]=0;f[1]=sign;f[2]=0;CorePlaybackMath.basisFromForward(f,r,u);
            assertArrayEquals(new double[]{0,0,sign},r,0);assertArrayEquals(new double[]{1,0,0},u,0);
        }
    }

    @Test void horizontalFramesKeepWorldUpAndPackedTransformsMatchSeparateArrays() {
        double[] f=new double[3],r=new double[3],u=new double[3],packed=new double[9];
        for(int i=0;i<128;i++) {
            double angle=i*Math.PI/64;f[0]=Math.cos(angle);f[1]=0;f[2]=Math.sin(angle);
            CorePlaybackMath.basisFromForward(f,r,u);
            assertArrayEquals(new double[]{Math.sin(angle),0,-Math.cos(angle)},r,1e-12);
            assertArrayEquals(new double[]{0,1,0},u,1e-12);
            System.arraycopy(f,0,packed,6,3);CorePlaybackMath.basisFromForward(packed,6,packed,0,packed,3);
            assertArrayEquals(r,Arrays.copyOfRange(packed,0,3),0);assertArrayEquals(u,Arrays.copyOfRange(packed,3,6),0);
        }
    }

    private static JsonObject curvedDocument(String orientation) {
        var doc=document(0,2,10);emission(doc).addProperty("burst_count",0);
        component(doc).addProperty("orientation",orientation);
        doc.add("paths",JsonParser.parseString("""
                [{"id":"p","kind":"CUBIC_BEZIER","space":"WORLD","frame_mode":"RMF",
                  "segments":[{"p0":[0,0,0],"p1":[0,0,1],"p2":[0,1,1],"p3":[0,2,1]}]}]
                """));return doc;
    }

    @Test void pathTangentSnapshotsDoNotRollWhileTheCurveTiltsThroughTheThreshold() {
        var effect=start(curvedDocument("PATH_TANGENT"));var frame=effect.newFrameBuffer();
        for(int i=0;i<1800;i++) {
            effect.advance(.001);effect.snapshotInto(frame);
            assertEquals(1,frame.rightX[0],1e-12);assertEquals(0,frame.rightY[0],1e-12);assertEquals(0,frame.rightZ[0],1e-12);
        }
        var restored=start(curvedDocument("PATH_TANGENT"));restored.restoreCheckpointJson(effect.exportCheckpointJson());
        effect.advance(.1);restored.advance(.03);restored.advance(.07);var other=restored.newFrameBuffer();
        effect.snapshotInto(frame);restored.snapshotInto(other);
        assertEquals(frame.rightX[0],other.rightX[0],0);assertEquals(frame.upY[0],other.upY[0],1e-12);
    }

    @Test void pathFrameKeepsTheAuthoredRotationMinimizingFrame() {
        var effect=start(curvedDocument("PATH_FRAME"));effect.advance(1.5);var frame=effect.newFrameBuffer();effect.snapshotInto(frame);
        double[] r=new double[3],u=new double[3],f=new double[3];effect.resolvedPath("p").frameInto(.75,r,u,f);
        assertArrayEquals(r,new double[]{frame.rightX[0],frame.rightY[0],frame.rightZ[0]},1e-12);
        assertArrayEquals(u,new double[]{frame.upX[0],frame.upY[0],frame.upZ[0]},1e-12);
        assertArrayEquals(f,new double[]{frame.forwardX[0],frame.forwardY[0],frame.forwardZ[0]},1e-12);
    }

    @Test void surfaceNormalSnapshotsUseContinuousWorldUpAtTheFormerThreshold() {
        var doc=document(0,2,10);emission(doc).addProperty("burst_count",0);component(doc).addProperty("orientation","SURFACE_NORMAL");
        doc.getAsJsonObject("composition").getAsJsonArray("transitions").add(JsonParser.parseString("{\"id\":\"aim\",\"from\":\"main\",\"to\":\"main\",\"trigger\":{\"kind\":\"SIGNAL\",\"signal\":\"aim\"}}"));
        var a=start(doc);var b=start(doc);double ya=.95-1e-8,yb=.95+1e-8;
        a.signal("aim",new CoreEffectInstance.SignalPayload(null,new Model.Vec3(0,ya,Math.sqrt(1-ya*ya)),null,null));
        b.signal("aim",new CoreEffectInstance.SignalPayload(null,new Model.Vec3(0,yb,Math.sqrt(1-yb*yb)),null,null));
        var x=a.newFrameBuffer();var y=b.newFrameBuffer();a.snapshotInto(x);b.snapshotInto(y);
        assertEquals(1,x.rightX[0],1e-12);assertEquals(1,y.rightX[0],1e-12);assertEquals(x.upY[0],y.upY[0],1e-7);
    }

    @Test void warmedEmitterVelocityAndBasisRemainAllocationFree() throws Exception {
        var bean=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();org.junit.jupiter.api.Assumptions.assumeTrue(bean.isThreadAllocatedMemorySupported(),
                "Thread allocation counters are unavailable on this JVM");
        bean.setThreadAllocatedMemoryEnabled(true);var effect=start(document(0,2,10));var particles=playback(effect);var c=effect.definition().components().get("c");
        double[] velocity=new double[3],f={0,.96,.28},r=new double[3],u=new double[3];long thread=Thread.currentThread().threadId();
        int quiet=0;for(int batch=0;batch<20&&quiet<3;batch++) {
            long before=bean.getThreadAllocatedBytes(thread);
            for(int i=0;i<10000;i++){particles.componentVelocityAt(c,1.99995,1.99995,velocity);CorePlaybackMath.basisFromForward(f,r,u);}
            quiet=bean.getThreadAllocatedBytes(thread)==before?quiet+1:0;
        }
        assertEquals(3,quiet,"Emitter endpoint sampling and world-up basis must reach zero-allocation steady state");
        assertEquals(5,velocity[0],1e-8);assertFrame(f,r,u);
    }
}
