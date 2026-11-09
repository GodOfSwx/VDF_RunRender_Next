package dev.archetype.vfx.core;

import org.junit.jupiter.api.Test;
import java.util.*;
import java.lang.management.ManagementFactory;
import static org.junit.jupiter.api.Assertions.*;

class SplineGraphParticleMotionTest {
    private static SplineGraphParticleFlow flow(boolean tree){
        var topology=new SplineGraphTopology("r",tree?List.of(new SplineGraphTopology.Edge("a","r","j"),new SplineGraphTopology.Edge("b","j","end")):List.of(new SplineGraphTopology.Edge("a","r","end")));
        var orbit=new SplineGraphParticleFlow.Orbit(.3,180,0,0,0,.2,new Model.Vec3(0,0,1),new Model.Vec3(1,0,0));
        var f=new SplineGraphParticleFlow(topology,tree?Map.of("a",1.,"b",1.):Map.of("a",1.),128,24,1,orbit);
        double[] a={0,0,0,0,0,1./3,0,0,2./3,0,0,1};f.prepare(0,a,a,true);
        if(tree){double[] b={0,0,1,1./3,0,1,2./3,0,1,1,0,1};f.prepare(1,b,b,true);}return f;
    }
    private static int step(SplineGraphParticleFlow f,double dt,double speed,double spin){f.begin(dt,speed,spin);f.retain(7,0);f.recycle();return f.advance(7,0,17,0);}
    @Test void changingControlsIntegratesSpinAndHoldsTranslationWithoutJump(){
        var f=flow(false);double[] p=new double[6],before=new double[6];int slot=step(f,.25,1,180);f.sample(slot,1,before);
        step(f,.25,0,-360);f.sample(slot,0,p);for(int a=0;a<3;a++)assertEquals(before[a],p[a],1e-12);
        for(double alpha:new double[]{0,.2,.5,1}){
            f.sample(slot,alpha,p);double angle=2*Math.PI*(.125-.25*alpha);
            assertEquals(.3*Math.cos(angle),p[0],1e-12);assertEquals(.3*Math.sin(angle),p[1],1e-12);assertEquals(.25,p[2],1e-12);
            assertEquals(.3*Math.sin(angle)*2*Math.PI,p[3],1e-9);assertEquals(-.3*Math.cos(angle)*2*Math.PI,p[4],1e-9);assertEquals(0,p[5],1e-12);
        }
        step(f,.1,2,0);f.sample(slot,1,p);assertEquals(.45,p[2],1e-12);assertEquals(.875,f.spinTurns(slot,1),1e-12);
    }
    @Test void legacyToControlledAndBackPreservesPhaseAtBoundary(){
        var f=flow(false);f.begin(.25);f.recycle();int slot=f.advance(7,0,17,0);double[] before=new double[6],after=new double[6];f.sample(slot,1,before);
        step(f,.1,0,720);f.sample(slot,0,after);for(int a=0;a<3;a++)assertEquals(before[a],after[a],1e-12);
        f.sample(slot,1,before);f.begin(.1);f.retain(7,0);f.recycle();f.advance(7,0,17,0);f.sample(slot,0,after);for(int a=0;a<3;a++)assertEquals(before[a],after[a],1e-12);
        assertEquals(.375,f.spinTurns(slot,1),1e-12);
    }
    @Test void speedZeroAtJunctionHasNoDivisionByZeroOrCatchUpDebt(){
        var f=flow(true);int slot=step(f,1,1,0);assertEquals(1,f.edge(slot));assertEquals(0,f.fraction(slot),0);
        step(f,10,0,720);assertEquals(0,f.fraction(slot),0);double[] p=new double[6];for(double alpha:new double[]{0,.5,1}){f.sample(slot,alpha,p);for(double v:p)assertTrue(Double.isFinite(v));assertArrayEquals(new double[]{0,0,1},Arrays.copyOf(p,3),1e-12);}
        step(f,.1,1,0);assertEquals(.1,f.fraction(slot),1e-12);
    }
    @Test void midTickBirthWrapSignedSpinAndSlotReuseAreDeterministic(){
        var f=flow(false);f.begin(1,0,-720);f.recycle();int slot=f.advanceAt(5,9,12,.75,0,.5);
        assertFalse(f.visible(slot,.7));assertEquals(.75,f.spinTurns(slot,.875),1e-12);assertEquals(.5,f.spinTurns(slot,1),1e-12);
        f.begin(0,0,23040);f.recycle();slot=f.advanceAt(6,9,12,1,0,.5);assertEquals(0,f.spinTurns(slot,1),0);
    }
    @Test void checkpointRestoresIntegratedPhaseAndTickControlsExactly(){
        var f=flow(true);int slot=step(f,.4,2,720);double[] expected=new double[6],actual=new double[6];f.sample(slot,.6,expected);double spin=f.spinTurns(slot,.6);var saved=f.checkpoint();
        step(f,.7,0,-1440);f.restore(saved);f.sample(slot,.6,actual);assertArrayEquals(expected,actual,0);assertEquals(spin,f.spinTurns(slot,.6),0);
        var clone=flow(true);clone.restore(saved);clone.sample(slot,.6,actual);assertArrayEquals(expected,actual,0);
    }
    @Test void invalidControlsLeaveStateUntouched(){
        var f=flow(false);int slot=step(f,.1,1,180);double[] expected=new double[6],actual=new double[6];f.sample(slot,.5,expected);
        for(double[] c:new double[][]{{-.1,1,0},{.1,-1,0},{.1,4097,0},{.1,1,23041},{.1,Double.NaN,0},{.1,1,Double.POSITIVE_INFINITY}})assertThrows(IllegalArgumentException.class,()->f.begin(c[0],c[1],c[2]));
        f.sample(slot,.5,actual);assertArrayEquals(expected,actual,0);
    }
    @Test void framePartitionPreservesIntegratedSpinAndDistanceOnStaticCurve(){
        var a=flow(false);var b=flow(false);int slot=step(a,.4,1,-510);for(int k=0;k<4;k++)step(b,.1,1,-510);
        double[] x=new double[6],y=new double[6];a.sample(slot,1,x);b.sample(slot,1,y);assertArrayEquals(x,y,1e-9);assertEquals(a.spinTurns(slot,1),b.spinTurns(slot,1),1e-12);
    }
    @Test void warmedControlledRoutingAndSpinSamplingAllocateZeroBytes(){
        var bean=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();org.junit.jupiter.api.Assumptions.assumeTrue(bean.isThreadAllocatedMemorySupported(),
                "Thread allocation counters are unavailable on this JVM");bean.setThreadAllocatedMemoryEnabled(true);
        var f=flow(false);double[] out=new double[6];for(int k=0;k<600;k++)exercise(f,k,out);
        long thread=Thread.currentThread().threadId(),before=bean.getThreadAllocatedBytes(thread);for(int k=0;k<100;k++)exercise(f,k,out);
        assertEquals(0,bean.getThreadAllocatedBytes(thread)-before,"Controlled begin, 128 cursors and three render samples, excludes checkpoints/binding");
    }
    private static void exercise(SplineGraphParticleFlow f,int k,double[] out){f.begin(.01,0,k%2==0?180:-720);for(int id=0;id<128;id++)f.retain(id,0);f.recycle();for(int id=0;id<128;id++){int slot=f.advanceAt(id,0,id,0,0,.5);for(int s=0;s<3;s++)f.sample(slot,s*.5,out);}}
}
