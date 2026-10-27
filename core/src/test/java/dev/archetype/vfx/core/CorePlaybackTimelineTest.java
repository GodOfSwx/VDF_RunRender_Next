package dev.archetype.vfx.core;

import com.google.gson.JsonParser;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CorePlaybackTimelineTest {
    private static Model.Definition definition() {
        return VdfLoader.load("""
                {"vdf_version":1,"id":"timeline","paths":[],
                 "parameters":{"speed":{"default":1,"min":0,"max":10,"mutability":"RUNTIME"}},
                 "geometries":[{"id":"g","kind":"BILLBOARD","width":1,"height":1}],
                 "materials":[{"id":"m","color":[1,1,1,1],"blend":"ALPHA","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"c","role":"CORE","geometry":"g","material":"m",
                   "activation_seconds":0,"drivers":[],
                   "emission":{"burst_count":1,"element_lifetime_seconds":10}}],
                 "composition":{"initial_phase":"main","phases":[{"id":"main","components":["c"],
                   "completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """);
    }

    @Test void zeroAdvanceProcessesAndReplaysImmediateTransitions() {
        var doc=JsonParser.parseString(definition().toVdfJson()).getAsJsonObject();
        var composition=doc.getAsJsonObject("composition");
        composition.addProperty("initial_phase","pre");
        composition.getAsJsonArray("phases").add(JsonParser.parseString("""
                {"id":"pre","components":[],"completion":{"kind":"ALL_COMPONENTS"}}
                """));
        composition.getAsJsonArray("transitions").add(JsonParser.parseString("""
                {"id":"begin","from":"pre","to":"main","trigger":{"kind":"PHASE_COMPLETE"}}
                """));
        var timeline=new CorePlaybackTimeline(CoreEffectInstance.start(VdfLoader.load(doc.toString())),32);
        timeline.advance(0);
        assertEquals("main",timeline.instance().snapshot().phaseId());
        timeline.advance(.5);
        assertEquals("main",timeline.seekTo(0).phaseId());
        assertEquals(0,timeline.instance().effectTimeSeconds());
    }

    @Test void seekBeforeInputBoundaryDoesNotApplyFutureParameters() {
        for(int interval:new int[]{1,32}) {
            var timeline=new CorePlaybackTimeline(CoreEffectInstance.start(definition()),interval);
            timeline.advance(.5);
            timeline.updateParameters(Map.of("speed",3.0));
            timeline.advance(.5);
            double target=.5-5e-11;
            timeline.seekTo(target);
            assertEquals(1,timeline.instance().parameter("speed",0));
            assertEquals(target,timeline.cursorSeconds());
            timeline.seekTo(.5);
            assertEquals(3,timeline.instance().parameter("speed",0));
        }
    }

    @Test void seekBeforePauseBoundaryDoesNotPauseEarly() {
        var timeline=new CorePlaybackTimeline(CoreEffectInstance.start(definition()),1);
        timeline.advance(.5);
        timeline.pause();
        timeline.advance(.5);
        timeline.seekTo(.5-5e-11);
        assertEquals(Model.EffectStatus.RUNNING,timeline.instance().status());
        timeline.seekTo(.5);
        assertEquals(Model.EffectStatus.PAUSED,timeline.instance().status());
    }

    @Test void editJustBeforeEndTruncatesFutureJournalAndCheckpoints() {
        var timeline=new CorePlaybackTimeline(CoreEffectInstance.start(definition()),1);
        timeline.advance(.5);
        timeline.updateParameters(Map.of("speed",3.0));
        double target=.5-5e-11;
        timeline.seekTo(target);
        timeline.updateParameters(Map.of("speed",4.0));
        assertEquals(target,timeline.durationSeconds());
        assertEquals(2,timeline.recordedInputCount());
        assertEquals("ADVANCE",timeline.inputJournal().getFirst().type());
        assertEquals(target,timeline.inputJournal().getFirst().endSeconds());
        assertEquals(Map.of("speed",4.0),timeline.inputJournal().getLast().parameters());
        timeline.seekTo(0);
        timeline.seekTo(target);
        assertEquals(4,timeline.instance().parameter("speed",0));
    }

    @Test void lifecycleInputsReplayCreatedPausedAndTerminalStates() {
        for(int interval:new int[]{1,32})for(boolean cancel:new boolean[]{false,true}) {
            var timeline=new CorePlaybackTimeline(CoreEffectInstance.create(definition()),interval);
            timeline.advance(.25);timeline.start();timeline.advance(.25);timeline.pause();
            timeline.advance(.25);timeline.resume();timeline.advance(.25);
            if(cancel)timeline.cancel();else timeline.stop();
            var expected=timeline.instance().snapshot();
            assertEquals(Model.EffectStatus.CREATED,timeline.seekTo(.1).status());
            assertEquals(Model.EffectStatus.RUNNING,timeline.seekTo(.25).status());
            assertEquals(Model.EffectStatus.PAUSED,timeline.seekTo(.6).status());
            assertEquals(expected,timeline.seekTo(1));
            assertEquals(cancel?"CANCEL":"STOP",timeline.inputJournal().getLast().type());
            int before=timeline.recordedInputCount();
            assertThrows(CoreException.class,()->timeline.advance(.1));
            assertEquals(before,timeline.recordedInputCount());assertEquals(1,timeline.durationSeconds());
            timeline.seekTo(.8);timeline.advance(.1);
            assertEquals(Model.EffectStatus.RUNNING,timeline.instance().status());
            assertEquals(.9,timeline.durationSeconds(),1e-12);
            assertEquals(timeline.instance().snapshot(),timeline.seekTo(.9));
        }
    }

    @Test void seekIntoMatchesSnapshotsAndValidatesOutputBeforeChangingState() {
        var doc=JsonParser.parseString(definition().toVdfJson()).getAsJsonObject();
        var second=doc.getAsJsonArray("components").get(0).getAsJsonObject().deepCopy();
        second.addProperty("id","second");doc.getAsJsonArray("components").add(second);
        doc.getAsJsonObject("composition").getAsJsonArray("phases").get(0).getAsJsonObject()
                .getAsJsonArray("components").add("second");
        var timeline=new CorePlaybackTimeline(CoreEffectInstance.start(VdfLoader.load(doc.toString())),2);
        timeline.advance(.25);timeline.updateParameters(Map.of("speed",3.0));timeline.advance(.75);
        var expected=timeline.seekTo(.5);var frame=timeline.instance().newFrameBuffer();
        timeline.seekTo(0);timeline.seekToInto(.5,frame);
        assertEquals(expected.status(),frame.status);assertEquals(expected.effectTimeSeconds(),frame.effectTime);
        assertEquals(expected.components().size(),frame.count);
        assertEquals(expected.components().getFirst().worldPosition().x(),frame.x[0]);
        var before=timeline.instance().snapshot();double cursor=timeline.cursorSeconds();
        assertThrows(NullPointerException.class,()->timeline.seekToInto(0,null));
        var error=assertThrows(CoreException.class,()->timeline.seekToInto(0,new CoreEffectInstance.FrameBuffer(1)));
        assertEquals("CORE_BUFFER_SIZE",error.code());
        for(double target:new double[]{-1,2,Double.NaN,Double.POSITIVE_INFINITY})
            assertThrows(IllegalArgumentException.class,()->timeline.seekToInto(target,frame));
        assertEquals(cursor,timeline.cursorSeconds());assertEquals(before,timeline.instance().snapshot());
    }

    @Test void sameTimeInputsKeepTheirOrderAndEvictedCheckpointsRemainSeekable() {
        var timeline=new CorePlaybackTimeline(CoreEffectInstance.start(definition()),1);
        for(int index=0;index<100;index++) {
            timeline.advance(.01);
            timeline.updateParameters(Map.of("speed",(double)(index%10)));
        }
        assertTrue(timeline.checkpointCount()<100);
        var expected=timeline.instance().snapshot();
        timeline.seekTo(0);assertEquals(1,timeline.instance().parameter("speed",0));
        timeline.seekTo(.2-1e-8);assertEquals(8,timeline.instance().parameter("speed",0));
        timeline.seekTo(timeline.durationSeconds());assertEquals(9,timeline.instance().parameter("speed",0));
        assertEquals(expected,timeline.instance().snapshot());
    }
}
