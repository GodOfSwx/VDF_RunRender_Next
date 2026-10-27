package dev.archetype.vfx.core;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CoreCollisionSamplingTest {
    private static CoreEffectInstance effect() {
        return CoreEffectInstance.start(VdfLoader.load("""
            {"vdf_version":1,"id":"collision_sampling","paths":[{"id":"flight","kind":"LINEAR",
             "space":"WORLD","start":[0,0,0],"end":[0,0,10]}],
             "geometries":[{"id":"g","kind":"BILLBOARD","width":1,"height":1}],
             "materials":[{"id":"m","color":[1,1,1,1],"blend":"ALPHA","lighting":"FULLBRIGHT"}],
             "components":[
               {"id":"head","role":"CORE","geometry":"g","material":"m","path":"flight",
                "emission":{"burst_count":1,"element_lifetime_seconds":1},"drivers":[]},
               {"id":"flash","role":"CORE","geometry":"g","material":"m",
                "emission":{"burst_count":1,"element_lifetime_seconds":1},"drivers":[]}],
             "composition":{"initial_phase":"flight","phases":[
               {"id":"flight","components":["head"],"completion":{"kind":"ALL_COMPONENTS"}},
               {"id":"impact","components":["flash"],"completion":{"kind":"ALL_COMPONENTS"}}],
              "transitions":[
               {"id":"hit","from":"flight","to":"impact","trigger":{"kind":"SIGNAL","signal":"impact"},
                "anchor":{"component":"head","pose":"CURRENT"}},
               {"id":"arrive","from":"flight","to":"impact","trigger":{"kind":"PHASE_COMPLETE"},
                "anchor":{"component":"head","pose":"TERMINAL"}}]}}
            """));
    }
    @Test void projectedEndpointDoesNotCommitClocksEventsOrTransitions() {
        var e=effect();var out=e.newFrameBuffer();var events=e.newParticleEventBuffer();
        e.advance(.25);String saved=e.exportCheckpointJson();int pending=e.pendingParticleEventCount();
        e.sampleCurrentPhaseInto(1,out);
        assertEquals("flight",out.phaseId);assertEquals(10,out.z[0],1e-12);
        assertEquals(Model.ComponentStatus.COMPLETED,out.states[0]);
        assertEquals(saved,e.exportCheckpointJson());assertEquals(pending,e.pendingParticleEventCount());
        e.snapshotInto(out);assertEquals(2.5,out.z[0],1e-12);assertEquals(.25,e.effectTimeSeconds());
        e.drainParticleEventsInto(events);
    }
    @Test void factualSignalWinsAtExactAutomaticBoundaryAndRemainderAdvancesOnce() {
        var e=effect();var out=e.newFrameBuffer();
        e.advanceAndSignalInto(1,"impact",CoreEffectInstance.SignalPayload.at(new Model.Vec3(0,0,9.8)),out);
        assertEquals("impact",out.phaseId);assertEquals(9.8,out.anchorZ,1e-12);
        assertEquals(1,out.transitionCount);assertEquals("hit",e.snapshot().transitionsTaken().getFirst());
        assertEquals(0,out.phaseTime,0);e.advance(.1);e.snapshotInto(out);
        assertEquals(1.1,out.effectTime,1e-12);assertEquals(.1,out.phaseTime,1e-12);
    }
    @Test void splitAndWholeSignalCommitsHaveEqualAuthoritativeState() {
        var a=effect();var b=effect();var out=a.newFrameBuffer();
        var hit=CoreEffectInstance.SignalPayload.at(new Model.Vec3(0,0,9.8));
        a.advanceAndSignalInto(1,"impact",hit,out);
        b.advance(.4);b.advanceAndSignalInto(.6,"impact",hit,out);
        assertEquals(a.exportCheckpointJson(),b.exportCheckpointJson());
    }
    @Test void invalidProjectionAndSignalCannotAdvanceOrPoisonTheInstance() {
        var e=effect();var out=e.newFrameBuffer();String saved=e.exportCheckpointJson();
        assertThrows(CoreException.class,()->e.sampleCurrentPhaseInto(1.1,out));
        assertThrows(CoreException.class,()->e.sampleCurrentPhaseInto(Double.NaN,out));
        assertThrows(CoreException.class,()->e.advanceAndSignalInto(1.1,"impact",null,out));
        assertThrows(CoreException.class,()->e.advanceAndSignalInto(.1,"unknown",null,out));
        assertEquals(saved,e.exportCheckpointJson());
    }
    @Test void ordinaryAdvanceStillTakesAutomaticTransitionAtTheBoundary() {
        var e=effect();e.advance(1);assertEquals("arrive",e.snapshot().transitionsTaken().getFirst());
        assertEquals(10,e.anchor().z(),1e-12);
    }
}
