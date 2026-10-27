package dev.archetype.vfx.core;
import java.util.*;
import java.nio.file.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class AdvancedPathsTest {
    @Test void repeatedMovingSamplesPreservePositionDerivativeClockAndCheckpoint() throws Exception {
        Path file=Path.of("examples/parameterized_path.vdf.json");if(!Files.exists(file))file=Path.of("core/examples/parameterized_path.vdf.json");var effect=CoreEffectInstance.start(VdfLoader.load(Files.readString(file)));double[] old=new double[3],next=new double[3];
        for(int k=0;k<12;k++){
            effect.advance(.05);var frame=effect.newFrameBuffer();effect.snapshotInto(frame);double time=effect.effectTimeSeconds(),progress=frame.progress[0];var path=effect.resolvedComponentPath("bolt");var pos=path.evaluate(progress);path.derivativeInto(progress,old);
            assertTrue(effect.updateMovingTarget("bolt",new Model.Vec3(6+time,2+Math.sin(time),3),new Model.Vec3(1,Math.cos(time),0),time,.1));var changed=effect.resolvedComponentPath("bolt");assertEquals(pos,changed.evaluate(progress));changed.derivativeInto(progress,next);assertArrayEquals(old,next,1e-10);assertEquals(time,effect.effectTimeSeconds());
            assertFalse(effect.updateMovingTarget("bolt",Model.Vec3.ZERO,Model.Vec3.ZERO,time-.01,0));
        }
        var checkpoint=effect.checkpoint();effect.advance(.2);var expected=effect.snapshot();effect.restore(checkpoint);effect.advance(.2);assertEquals(expected,effect.snapshot());
    }
    @Test void weightedRoutingIsDeterministicPersistentAndSwapSafe() {
        var zero=Model.Vec3.ZERO;var junction=new Model.Vec3(0,0,1);
        var paths=Map.of("root",new Model.Path("root","LINEAR",Model.Space.LOCAL,zero,junction,List.of()),"left",new Model.Path("left","LINEAR",Model.Space.LOCAL,junction,new Model.Vec3(-2,0,3),List.of()),"right",new Model.Path("right","LINEAR",Model.Space.LOCAL,junction,new Model.Vec3(2,0,3),List.of()));
        var spec=new SplineFlowSpec("root",2,2,4,0,20,16,List.of(new SplineBranch("root","left",1),new SplineBranch("root","right",3)));var field=new BranchingSplineField(spec,paths);var pool=new GpuParticleBuffer(1024);double[] a=new double[3];int left=0;
        for(int i=0;i<1000;i++){pool.spawn(0,0,1,0,0,0,2,1,1,1,1,1,i);field.accelerationInto(pool,i,a);if(field.routeId(pool,i).equals("left"))left++;assertEquals(1,pool.flowBranchCount[i]);field.accelerationInto(pool,i,a);assertEquals(1,pool.flowBranchCount[i]);}
        assertTrue(left>200&&left<300,"1:3 probabilities");var state=BufferCheckpoint.capture(pool);String chosen=field.routeId(pool,999);pool.remove(0);assertEquals(chosen,field.routeId(pool,0));state.restoreInto(pool);assertEquals(1000,pool.aliveCount);
        field.setTransform(10,20,30,0,0,1,0,1,0,-1,0,0);pool.clear();pool.spawn(11,20,30,0,0,0,2,1,1,1,1,1,42);field.accelerationInto(pool,0,a);assertEquals(1,pool.flowBranchCount[0]);assertTrue(Double.isFinite(a[0]+a[1]+a[2]));
        assertThrows(CoreException.class,()->new BranchingSplineField(new SplineFlowSpec("root",2,2,4,0,20,16,List.of(new SplineBranch("left","root",1))),paths));
    }
    @Test void movingTargetsAreJournaledForCoreRewind()throws Exception{
        Path file=Path.of("examples/parameterized_path.vdf.json");if(!Files.exists(file))file=Path.of("core/examples/parameterized_path.vdf.json");var effect=CoreEffectInstance.start(VdfLoader.load(Files.readString(file)));var timeline=new CorePlaybackTimeline(effect,3);
        for(int k=0;k<8;k++){timeline.advance(.05);assertTrue(timeline.updateMovingTarget("bolt",new Model.Vec3(6,k*.2,3),new Model.Vec3(0,4,0),.1));}
        var expected=effect.snapshot();timeline.seekTo(.15);timeline.seekTo(.4);assertEquals(expected,effect.snapshot());assertEquals(8,timeline.inputJournal().stream().filter(e->e.type().equals("MOVING_TARGET")).count());
    }
    @Test void ribbonCheckpointIncludesSpacingDebtAndRingCursor(){var spec=new Model.RibbonGeometry(8,.1,2,Model.RibbonFacing.CAMERA,Model.ScalarCurve.constant(1),Model.ColorGradient.constant(1,1,1,1),true);var ribbon=new RibbonPointBuffer(spec);ribbon.appendPoint(0,0,0);ribbon.appendPoint(.07f,0,0);var c=ribbon.checkpoint();ribbon.appendPoint(.18f,0,0);var expected=ribbon.px.clone();int head=ribbon.headIndex();ribbon.clear();ribbon.restore(c);ribbon.appendPoint(.18f,0,0);assertArrayEquals(expected,ribbon.px);assertEquals(head,ribbon.headIndex());}
}
