package dev.archetype.vfx.core;

import dev.archetype.vfx.core.Model.Vec3;
import org.junit.jupiter.api.Test;
import java.nio.file.Files;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.*;

class MovingTargetPredictionTest {
    private CoreEffectInstance instance() throws Exception {
        Path file=Path.of("examples/parameterized_path.vdf.json");
        if(!Files.exists(file))file=Path.of("core/examples/parameterized_path.vdf.json");
        return CoreEffectInstance.start(VdfLoader.load(Files.readString(file)));
    }

    @Test void leadCapPreservesPositionDerivativeClockAndCoordinateAxes() throws Exception {
        for(Vec3 velocity:new Vec3[]{new Vec3(30,40,0),new Vec3(0,30,40),new Vec3(40,0,30)}) {
            for(double offset:new double[]{0,1_000_000}) {
                var effect=instance();effect.advance(.25);
                var path=effect.resolvedComponentPath("bolt");
                var position=path.evaluate(.25);double[] before=new double[3],after=new double[3];
                path.derivativeInto(.25,before);
                var target=new Vec3(offset+8,offset+2,offset+3);
                assertTrue(effect.updateMovingTarget("bolt",target,velocity,.25,10,2));
                var changed=effect.resolvedComponentPath("bolt");
                assertEquals(position,changed.evaluate(.25));changed.derivativeInto(.25,after);
                assertArrayEquals(before,after,1e-10);
                assertEquals(target.add(velocity.scale(.04)),changed.evaluate(1));
                assertEquals(.25,effect.effectTimeSeconds());
            }
        }
    }

    @Test void zeroCapAndStationaryTargetProduceNoLead() throws Exception {
        var target=new Vec3(8,2,3);
        for(Vec3 velocity:new Vec3[]{Vec3.ZERO,new Vec3(30,40,0)}) {
            var effect=instance();effect.advance(.25);
            assertTrue(effect.updateMovingTarget("bolt",target,velocity,.25,10,0));
            assertEquals(target,effect.resolvedComponentPath("bolt").evaluate(1));
        }
        var effect=instance();effect.advance(.25);
        assertTrue(effect.updateMovingTarget("bolt",target,new Vec3(0,4,0),.25,10));
        assertEquals(target.add(new Vec3(0,3,0)),effect.resolvedComponentPath("bolt").evaluate(1));
    }

    @Test void invalidAndStaleSamplesLeaveCheckpointUnchanged() throws Exception {
        var effect=instance();effect.advance(.25);String checkpoint=effect.exportCheckpointJson();
        for(double cap:new double[]{-1,Double.NEGATIVE_INFINITY,Double.NaN})
            assertThrows(CoreException.class,()->effect.updateMovingTarget("bolt",Vec3.ZERO,Vec3.ZERO,.25,.1,cap));
        assertThrows(CoreException.class,()->effect.updateMovingTarget("bolt",Vec3.ZERO,Vec3.ZERO,.5,.1,2));
        assertFalse(effect.updateMovingTarget("bolt",Vec3.ZERO,Vec3.ZERO,.1,.1,2));
        assertEquals(checkpoint,effect.exportCheckpointJson());
    }

    @Test void boundedLeadReplaysAcrossFullAndDeltaCheckpointsAndBranches() throws Exception {
        for(var mode:CorePlaybackTimeline.StorageMode.values()) {
            var effect=instance();var timeline=new CorePlaybackTimeline(effect,3,mode);
            for(int k=0;k<8;k++) {
                timeline.advance(.05);
                assertTrue(timeline.updateMovingTarget("bolt",new Vec3(6,k*.2,3),new Vec3(0,40,0),.5,.75));
            }
            String checkpoint=effect.exportCheckpointJson();
            timeline.seekTo(.15);timeline.seekTo(.4);
            assertEquals(checkpoint,effect.exportCheckpointJson());
            timeline.seekTo(.2);
            assertTrue(timeline.updateMovingTarget("bolt",new Vec3(-6,0,0),new Vec3(40,0,0),.5,.25));
            var endpoint=effect.resolvedComponentPath("bolt").evaluate(1);
            assertEquals(new Vec3(-5.75,0,0),endpoint);
            timeline.advance(.05);var expected=effect.snapshot();
            timeline.seekTo(.1);timeline.seekTo(.25);
            assertEquals(expected,effect.snapshot());
        }
    }
}
