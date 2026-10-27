package dev.archetype.vfx.core;

import com.google.gson.JsonParser;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CheckpointDeltaTest {
    @Test void archiveIsLosslessForLengthChangesUnicodeAndBoundedKeyframes() {
        var random=new java.util.Random(1);char[] chars=new char[8192];
        for(int i=0;i<chars.length;i++)chars[i]=(char)(' '+random.nextInt(90));
        var previous=CheckpointArchive.pack(new String(chars),null);
        for(int i=0;i<25;i++) {
            chars[i]=(char)('a'+i%26);String text=new String(chars)+" tiếng Việt "+i;
            var packet=CheckpointArchive.pack(text,previous);assertEquals(text,CheckpointArchive.unpack(packet));
            assertTrue(packet.depth<=7);if(i==1)assertNotNull(packet.base,"Mostly unchanged state should use a delta");
            previous=packet;
        }
        var shortPacket=CheckpointArchive.pack("short",previous);assertEquals("short",CheckpointArchive.unpack(shortPacket));
    }
    @Test void corruptCompressedStateIsRejectedBeforeInstanceRestore() {
        var packet=CheckpointArchive.pack("complete state".repeat(200),null);
        byte[] truncated=java.util.Arrays.copyOf(packet.payload,packet.payload.length-2);
        var broken=new CheckpointArchive.Packet(null,truncated,packet.length,packet.checksum);
        assertThrows(IllegalArgumentException.class,()->CheckpointArchive.unpack(broken));
        var wrongCrc=new CheckpointArchive.Packet(null,packet.payload,packet.length,packet.checksum+1);
        assertThrows(IllegalArgumentException.class,()->CheckpointArchive.unpack(wrongCrc));
        var invalid=new CheckpointArchive.Packet(null,new byte[]{1,2,3},packet.length,packet.checksum);
        assertThrows(IllegalArgumentException.class,()->CheckpointArchive.unpack(invalid));
    }
    private static void sameState(CorePlaybackTimeline a,CorePlaybackTimeline b) {
        assertEquals(JsonParser.parseString(a.instance().exportCheckpointJson()),JsonParser.parseString(b.instance().exportCheckpointJson()));
    }
    @Test void compressedTimelineMatchesFullStateThroughSeekParametersLifecycleAndBranching() {
        var definition=AdvancedAlgorithmsTest.definition("","{\"id\":\"g\",\"kind\":\"BILLBOARD\",\"width\":1,\"height\":1}");
        var a=new CorePlaybackTimeline(CoreEffectInstance.create(definition),1);
        var b=new CorePlaybackTimeline(CoreEffectInstance.create(definition),1,CorePlaybackTimeline.StorageMode.DELTA);
        assertEquals(CorePlaybackTimeline.StorageMode.FULL,a.storageMode());assertEquals(CorePlaybackTimeline.StorageMode.DELTA,b.storageMode());
        a.start();b.start();
        for(int i=0;i<90;i++) {
            a.advance(.02);b.advance(.02);
            if(i==12){a.pause();b.pause();}if(i==15){a.resume();b.resume();}
            if(i%11==0){a.updateParameters(Map.of("x",i/10.0));b.updateParameters(Map.of("x",i/10.0));}
        }
        assertTrue(b.checkpointCount()<=64);assertTrue(b.storedCheckpointBytes()<b.uncompressedCheckpointBytes());
        for(double t:new double[]{1.7,.5,0,1.1,1.8}){a.seekTo(t);b.seekTo(t);sameState(a,b);}
        a.seekTo(.7);b.seekTo(.7);a.updateParameters(Map.of("x",12.0));b.updateParameters(Map.of("x",12.0));
        a.setParticleRandomSeed(-17);b.setParticleRandomSeed(-17);a.advance(.3);b.advance(.3);
        a.signal("unused");b.signal("unused");a.pause();b.pause();a.resume();b.resume();
        a.stop();b.stop();sameState(a,b);
        for(double t:new double[]{0,.69,.7,.9,1}){a.seekTo(t);b.seekTo(t);sameState(a,b);}
        a.cancel();b.cancel();sameState(a,b);
    }
    @Test void particlesTrailsRngAndEventsSurviveDeltaRestoreAndPartialAdvance() throws Exception {
        var definition=VdfLoader.load(Files.readString(Path.of("examples/particle_trails.vdf.json")));
        var a=new CorePlaybackTimeline(CoreEffectInstance.start(definition),2);
        var b=new CorePlaybackTimeline(CoreEffectInstance.start(definition),2,CorePlaybackTimeline.StorageMode.DELTA);
        for(int i=1;i<=80;i++){a.advance(.025);b.advance(.025);if(i==20){a.setParticleRandomSeed(33);b.setParticleRandomSeed(33);}}
        for(double t:new double[]{1.923,.031,0,1.5,2,.48}) {
            a.seekTo(t);b.seekTo(t);sameState(a,b);
            var pa=a.instance().newParticleFrameBuffer();var pb=b.instance().newParticleFrameBuffer();
            a.instance().snapshotParticlesInto(pa);b.instance().snapshotParticlesInto(pb);
            assertEquals(pa.count,pb.count);assertArrayEquals(pa.spawnIndices,pb.spawnIndices);assertArrayEquals(pa.x,pb.x);
            var ta=a.instance().newParticleTrailBuffer();var tb=b.instance().newParticleTrailBuffer();
            a.instance().snapshotParticleTrailsInto(ta);b.instance().snapshotParticleTrailsInto(tb);
            assertEquals(ta.pointCount,tb.pointCount);assertArrayEquals(ta.x,tb.x);assertArrayEquals(ta.pointTimes,tb.pointTimes);
        }
        System.out.println("Delta trail checkpoint payload: "+b.storedCheckpointBytes()+" / "+b.uncompressedCheckpointBytes()+" bytes (compressed / logical JSON)");
    }
    @Test void collisionResponsesPendingEventsAndRetargetedPathsReplayExactly() throws Exception {
        var doc=JsonParser.parseString(Files.readString(Path.of("examples/particle_trails.vdf.json"))).getAsJsonObject();
        var component=doc.getAsJsonArray("components").get(0).getAsJsonObject();var emission=component.getAsJsonObject("emission");
        emission.addProperty("burst_count",1);emission.addProperty("rate_per_second",0);
        var motion=emission.getAsJsonObject("motion");motion.addProperty("spawn_shape","POINT");
        motion.add("dimensions",JsonParser.parseString("[0,0,0]"));motion.add("velocity",JsonParser.parseString("[1,0,0]"));
        motion.add("velocity_variation",JsonParser.parseString("[0,0,0]"));motion.add("acceleration",JsonParser.parseString("[0,0,0]"));motion.addProperty("drag",0);
        emission.getAsJsonObject("particle_simulation").add("collision_response",JsonParser.parseString("{\"mode\":\"BOUNCE\",\"restitution\":1,\"friction\":0}"));
        var definition=VdfLoader.load(doc.toString());var ia=CoreEffectInstance.start(definition);var ib=CoreEffectInstance.start(definition);
        ia.newParticleEventBuffer();ib.newParticleEventBuffer();
        var a=new CorePlaybackTimeline(ia,1);var b=new CorePlaybackTimeline(ib,1,CorePlaybackTimeline.StorageMode.DELTA);
        a.advance(.5);b.advance(.5);long visit=ia.phaseVisit();
        a.reportParticleCollisionAt("spark_emitter",0,visit,.25,new Model.Vec3(.25,0,0),new Model.Vec3(-1,0,0));
        b.reportParticleCollisionAt("spark_emitter",0,visit,.25,new Model.Vec3(.25,0,0),new Model.Vec3(-1,0,0));
        a.advance(.4);b.advance(.4);sameState(a,b);
        for(double t:new double[]{0,.5,.7,.9}){a.seekTo(t);b.seekTo(t);sameState(a,b);}
        var eventsA=ia.newParticleEventBuffer();var eventsB=ib.newParticleEventBuffer();
        ia.drainParticleEventsInto(eventsA);ib.drainParticleEventsInto(eventsB);
        assertTrue(eventsA.count>0);assertEquals(eventsA.count,eventsB.count);assertArrayEquals(eventsA.types,eventsB.types);assertArrayEquals(eventsA.x,eventsB.x);

        definition=VdfLoader.load(Files.readString(Path.of("examples/parameterized_path.vdf.json")));
        a=new CorePlaybackTimeline(CoreEffectInstance.start(definition),1);b=new CorePlaybackTimeline(CoreEffectInstance.start(definition),1,CorePlaybackTimeline.StorageMode.DELTA);
        a.advance(.5);b.advance(.5);a.updatePathTarget("bolt",new Model.Vec3(10,1,0));b.updatePathTarget("bolt",new Model.Vec3(10,1,0));
        a.advance(.5);b.advance(.5);
        for(double t:new double[]{0,.5,.8,1}){a.seekTo(t);b.seekTo(t);sameState(a,b);assertEquals(a.instance().snapshot(),b.instance().snapshot());}
    }
}
