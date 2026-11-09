package dev.archetype.vfx.core;
import org.junit.jupiter.api.Test;
import java.util.*;
import java.lang.management.ManagementFactory;
import static org.junit.jupiter.api.Assertions.*;

class SplineGraphParticleFlowTest {
    private static SplineGraphTopology tree(){return new SplineGraphTopology("root",List.of(new SplineGraphTopology.Edge("trunk","root","j"),new SplineGraphTopology.Edge("a","j","a"),new SplineGraphTopology.Edge("b","j","b")));}
    private static double[] line(double x,double y,double z,double dx,double dy,double dz){return new double[]{x,y,z,x+dx/3,y+dy/3,z+dz/3,x+dx*2/3,y+dy*2/3,z+dz*2/3,x+dx,y+dy,z+dz};}
    private static SplineGraphParticleFlow flow(int capacity,double speed){var f=new SplineGraphParticleFlow(tree(),Map.of("trunk",1.,"a",1.,"b",1.),capacity,24,speed);prepare(f,true,true);return f;}
    private static void prepare(SplineGraphParticleFlow f,boolean a,boolean b){double[][] p={line(0,0,0,0,0,1),line(0,0,1,1,0,0),line(0,0,1,-1,0,0)};for(int e=0;e<3;e++)f.prepare(e,p[e],p[e],e==0||e==1&&a||e==2&&b);}
    private static void step(SplineGraphParticleFlow f,long id,double dt){f.begin(dt);f.retain(id,0);f.recycle();f.advance(id,0,id,0);}
    @Test void sampledDistanceAndJunctionRender(){
        var f=flow(4,2);prepare(f,true,false);step(f,1,.75);int slot=f.find(1,0);assertEquals(1,f.edge(slot));assertEquals(.5,f.fraction(slot),1e-12);
        double[] out=new double[6];assertTrue(f.sample(slot,.5,out));assertEquals(.75,out[2],1e-12);assertEquals(0,out[0],0);
        f.sample(slot,.8,out);assertEquals(.2,out[0],1e-12);assertEquals(1,out[2],1e-12);assertTrue(f.visible(slot,.8));
        step(f,1,.3);assertEquals(-2,f.edge(slot));assertFalse(f.visible(slot,1));assertTrue(f.visible(slot,.5));
    }
    @Test void missingBranchesWaitWithoutTravelDebtAndResume(){
        var f=flow(2,2);prepare(f,false,false);step(f,7,.8);int slot=f.find(7,0);assertEquals(0,f.edge(slot));assertEquals(1,f.fraction(slot),0);
        step(f,7,.8);assertEquals(1,f.fraction(slot),0);prepare(f,true,false);step(f,7,.1);assertEquals(1,f.edge(slot));assertEquals(.2,f.fraction(slot),1e-12);
        prepare(f,false,false);step(f,7,.5);assertEquals(.2,f.fraction(slot),1e-12);assertFalse(f.visible(slot,1));prepare(f,true,false);step(f,7,.1);assertEquals(.4,f.fraction(slot),1e-12);
    }
    @Test void weightedRoutingDeterminismAndRestore(){
        var f=flow(256,2);f.begin(.75);f.recycle();int a=0,b=0;
        for(int i=0;i<256;i++){int s=f.advance(i,0,i*31L,0);if(f.edge(s)==1)a++;else if(f.edge(s)==2)b++;}
        assertTrue(a>80&&b>80);var saved=f.checkpoint();double[] expected=new double[6],actual=new double[6];f.sample(f.find(42,0),.7,expected);
        for(int i=0;i<4;i++){f.begin(.1);for(int k=0;k<256;k++)f.retain(k,0);f.recycle();for(int k=0;k<256;k++)f.advance(k,0,k,0);}
        f.restore(saved);f.sample(f.find(42,0),.7,actual);assertArrayEquals(expected,actual,0);
        var other=flow(256,2);other.restore(saved);other.sample(other.find(42,0),.7,actual);assertArrayEquals(expected,actual,0);
    }
    @Test void birthVisibilitySlotRecyclingAndIdentityIsolation(){
        var f=flow(1,1);f.begin(.1);f.recycle();int slot=f.advance(5,3,2,.8);assertFalse(f.visible(slot,.7));assertTrue(f.visible(slot,1));assertEquals(-1,f.find(5,4));
        for(int n=0;n<1000;n++){f.begin(.1);f.recycle();f.advance(n+6,3,n,0);assertEquals(-1,f.find(n+5,3));assertEquals(1,f.aliveCount());}
    }
    @Test void hiddenOrDisconnectedChildrenCannotBeSelected(){
        var f=flow(2,2);double[] wrong=line(0,0,3,1,0,0);f.prepare(1,wrong,wrong,true);prepare(f,false,true);f.prepare(1,wrong,wrong,true);step(f,9,.75);
        assertEquals(2,f.edge(f.find(9,0)));
        assertThrows(IllegalArgumentException.class,()->new SplineGraphParticleFlow(tree(),Map.of("trunk",0.,"a",1.,"b",1.),1,24,1));
        assertThrows(IllegalArgumentException.class,()->f.begin(Double.NaN));assertThrows(IllegalArgumentException.class,()->f.prepare(0,new double[12],new double[12],true));
        assertThrows(IllegalArgumentException.class,()->f.restore(flow(3,2).checkpoint()));
    }
    @Test void movingCurveStaysAttachedAtPartialTick(){
        var f=flow(1,1);double[] old=line(0,0,0,0,0,1),now=line(2,0,0,0,0,2);f.prepare(0,old,now,true);step(f,1,.5);double[] out=new double[6];f.sample(f.find(1,0),.5,out);
        assertEquals(1,out[0],1e-12);assertEquals(.1875,out[2],1e-12);for(double v:out)assertTrue(Double.isFinite(v));
    }
    @Test void steadyStateKernelAllocatesNoHeap(){
        var bean=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();org.junit.jupiter.api.Assumptions.assumeTrue(bean.isThreadAllocatedMemorySupported(),
                "Thread allocation counters are unavailable on this JVM");bean.setThreadAllocatedMemoryEnabled(true);
        var f=flow(128,.01);double[] out=new double[6];
        for(int n=0;n<500;n++){f.begin(.001);for(int i=0;i<128;i++)f.retain(i,0);f.recycle();for(int i=0;i<128;i++){int s=f.advance(i,0,i,0);f.sample(s,.5,out);}}
        long thread=Thread.currentThread().threadId(),before=bean.getThreadAllocatedBytes(thread);
        for(int n=0;n<100;n++){f.begin(.001);for(int i=0;i<128;i++)f.retain(i,0);f.recycle();for(int i=0;i<128;i++){int s=f.advance(i,0,i,0);f.sample(s,.5,out);}}
        long bytes=bean.getThreadAllocatedBytes(thread)-before;assertEquals(0,bytes,"Warmed routing+render sampling only; excludes adapter/checkpoints");
    }
    @Test void fastTraversalRendersEveryIntermediateEdgeAndIsCoordinateInvariant(){
        var topology=new SplineGraphTopology("r",List.of(new SplineGraphTopology.Edge("one","r","a"),new SplineGraphTopology.Edge("two","a","b"),new SplineGraphTopology.Edge("three","b","c")));
        for(int permutation=0;permutation<3;permutation++){
            var f=new SplineGraphParticleFlow(topology,Map.of("one",1.,"two",1.,"three",1.),1,24,8);
            for(int e=0;e<3;e++){double[] p=new double[12];for(int k=0;k<4;k++){p[k*3+permutation]=e+k/3.;p[k*3+(permutation+1)%3]=3;}f.prepare(e,p,p,true);}
            step(f,11,.5);int slot=f.find(11,0);assertEquals(-2,f.edge(slot));double[] out=new double[6];
            for(double alpha:new double[]{.1,.3,.6}){assertTrue(f.visible(slot,alpha));f.sample(slot,alpha,out);assertEquals(alpha*4,out[permutation],1e-12);assertEquals(3,out[(permutation+1)%3],0);assertEquals(0,out[(permutation+2)%3],0);}
            // Sample just after arrival; accumulated polyline length has rounding at the exact endpoint time.
            assertFalse(f.visible(slot,.750001));assertFalse(f.visible(slot,1));
        }
    }
    @Test void zeroWeightNeverChosenAndMissingRootDoesNotTeleport(){
        var f=new SplineGraphParticleFlow(tree(),Map.of("trunk",1.,"a",0.,"b",1.),32,24,2);prepare(f,true,true);
        f.disable(0);f.begin(.75);f.recycle();for(int i=0;i<32;i++){int s=f.advance(i,0,i,0);assertEquals(-1,f.edge(s));assertFalse(f.visible(s,1));}
        prepare(f,true,true);f.begin(.75);for(int i=0;i<32;i++)f.retain(i,0);f.recycle();for(int i=0;i<32;i++){int s=f.advance(i,0,i,0);assertEquals(2,f.edge(s));assertEquals(.5,f.fraction(s),1e-12);}
    }
    @Test void zeroTimeAndLongTickStayFinite(){
        var f=flow(1,1);step(f,1,0);int slot=f.find(1,0);assertEquals(0,f.fraction(slot),0);double[] out=new double[6];f.sample(slot,.5,out);for(double v:out)assertTrue(Double.isFinite(v));
        step(f,1,3);assertEquals(-2,f.edge(slot));assertFalse(f.visible(slot,1));
    }
}
