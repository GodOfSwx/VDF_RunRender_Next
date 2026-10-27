package dev.vdfrunrender.diagnostics;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class VfxProfilerTest {
    @Test void disabledByDefaultAndNeverAccumulatesWhileOff(){
        var p=new VfxProfiler();assertFalse(p.enabled());assertEquals(0,p.start());
        p.beginFrame(9);p.population(40,30);p.component();p.particle();p.ribbon();p.flush();p.finishFrame(123,true);p.record(VfxProfiler.Stage.RENDER,500);
        var s=p.snapshot();assertEquals(0,s.timings().get(VfxProfiler.Stage.RENDER).samples());assertEquals(0,s.frame().vertices());assertEquals(0,s.frame().active());assertFalse(s.frame().failed());
    }
    @Test void boundedWindowEvictsOldOutlierAndCalculatesNearestRankP95(){
        var p=new VfxProfiler();p.setEnabled(true);p.record(VfxProfiler.Stage.SUBMIT,900_000_000);
        for(int i=1;i<=VfxProfiler.WINDOW;i++)p.record(VfxProfiler.Stage.SUBMIT,i*1_000_000L);
        var t=p.snapshot().timings().get(VfxProfiler.Stage.SUBMIT);
        assertEquals(240,t.samples());assertEquals(120.5,t.averageMs());assertEquals(228,t.p95Ms());assertEquals(240,t.maxMs());
        assertEquals(0,p.snapshot().timings().get(VfxProfiler.Stage.LOCAL_TICK).samples());
        assertThrows(IllegalArgumentException.class,()->p.record(VfxProfiler.Stage.SUBMIT,-1));
    }
    @Test void frameCountersResetButRetainedSnapshotsNeverChange(){
        var p=new VfxProfiler();p.setEnabled(true);p.beginFrame(12);p.selection(5,2,3,1,1);p.population(500,25);p.population(100,5);
        p.component();p.particle();p.particle();p.ribbon();p.flush();p.finishFrame(28,false);var first=p.snapshot();
        assertEquals(600,first.frame().liveParticles());assertEquals(30,first.frame().storedRibbonPoints());assertEquals(2,first.frame().submittedParticles());assertEquals(28,first.frame().vertices());
        assertEquals(12,first.frame().selected()+first.frame().distanceCulled()+first.frame().frustumCulled()+first.frame().empty()+first.frame().pending());
        p.beginFrame(0);p.finishFrame(0,false);var empty=p.snapshot();assertEquals(0,empty.frame().submittedParticles());assertEquals(0,empty.frame().vertices());assertEquals(28,first.frame().vertices());
        assertThrows(UnsupportedOperationException.class,()->first.timings().clear());
    }
    @Test void offFreezesResultsAndReenableStartsFreshWhileResetKeepsToggle(){
        var p=new VfxProfiler();p.setEnabled(true);p.record(VfxProfiler.Stage.NETWORK_TICK,2_000_000);p.beginFrame(2);p.finishFrame(80,false);p.setEnabled(false);
        p.beginFrame(8);p.record(VfxProfiler.Stage.NETWORK_TICK,4_000_000);p.finishFrame(900,true);
        assertEquals(80,p.snapshot().frame().vertices());assertEquals(2,p.snapshot().timings().get(VfxProfiler.Stage.NETWORK_TICK).averageMs());
        p.setEnabled(true);assertEquals(0,p.snapshot().frame().vertices());assertEquals(0,p.snapshot().timings().get(VfxProfiler.Stage.NETWORK_TICK).samples());p.reset();assertTrue(p.enabled());
        p.setEnabled(false);p.reset();assertFalse(p.enabled());
    }
    @Test void emptyFailureAndTimingSamplesAreReadableWithoutNaN(){
        var p=new VfxProfiler();assertFalse(p.describe().contains("NaN"));p.setEnabled(true);long start=p.start();p.end(VfxProfiler.Stage.RENDER,start);p.beginFrame(1);p.finishFrame(4,true);
        assertTrue(p.snapshot().timings().get(VfxProfiler.Stage.RENDER).averageMs()>=0);assertEquals(1,p.snapshot().timings().get(VfxProfiler.Stage.RENDER).samples());assertTrue(p.describe().contains("FAILED frame"));
    }
    @Test void latestTelemetryIsAllocationFreePrimitiveAndSequencesSurviveReset(){
        var p=new VfxProfiler();
        assertEquals(0,p.latestNanos(VfxProfiler.Stage.LOCAL_TICK));
        assertEquals(0,p.sampleSequence(VfxProfiler.Stage.LOCAL_TICK));
        assertEquals(0,p.frameSequence());
        p.setEnabled(true);p.record(VfxProfiler.Stage.LOCAL_TICK,1234);
        p.beginFrame(1);p.population(512,0);p.particle();p.finishFrame(4,false);
        assertEquals(1234,p.latestNanos(VfxProfiler.Stage.LOCAL_TICK));
        assertEquals(1,p.sampleSequence(VfxProfiler.Stage.LOCAL_TICK));
        assertEquals(1,p.frameSequence());
        assertEquals(512,p.latestLiveParticles());assertEquals(1,p.latestSubmittedParticles());assertFalse(p.latestFrameFailed());
        p.reset();
        assertEquals(0,p.latestNanos(VfxProfiler.Stage.LOCAL_TICK));
        assertEquals(1,p.sampleSequence(VfxProfiler.Stage.LOCAL_TICK));
        assertEquals(1,p.frameSequence());
        assertEquals(0,p.latestLiveParticles());assertEquals(0,p.latestSubmittedParticles());assertFalse(p.latestFrameFailed());
    }
}
