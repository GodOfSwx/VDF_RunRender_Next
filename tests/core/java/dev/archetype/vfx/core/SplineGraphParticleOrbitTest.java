package dev.archetype.vfx.core;

import org.junit.jupiter.api.Test;
import java.util.*;
import java.lang.management.ManagementFactory;
import static org.junit.jupiter.api.Assertions.*;

class SplineGraphParticleOrbitTest {
    private static final Model.Vec3 Z=new Model.Vec3(0,0,1),X=new Model.Vec3(1,0,0);
    private static SplineGraphParticleFlow.Orbit orbit(double radius,double omega,double phase,double turns){
        return new SplineGraphParticleFlow.Orbit(radius,omega,phase,0,turns,.2,Z,X);
    }
    private static double[] line(double x,double y,double z,double dx,double dy,double dz){return new double[]{x,y,z,x+dx/3,y+dy/3,z+dz/3,x+2*dx/3,y+2*dy/3,z+2*dz/3,x+dx,y+dy,z+dz};}
    private static SplineGraphParticleFlow flow(SplineGraphParticleFlow.Orbit orbit,int count,double speed,boolean tree){
        var topology=new SplineGraphTopology("r",tree?List.of(new SplineGraphTopology.Edge("a","r","j"),new SplineGraphTopology.Edge("b","j","end")):List.of(new SplineGraphTopology.Edge("a","r","end")));
        var f=new SplineGraphParticleFlow(topology,tree?Map.of("a",1.,"b",1.):Map.of("a",1.),count,24,speed,orbit);
        double[] a=line(0,0,0,0,0,1);f.prepare(0,a,a,true);
        if(tree){double[] b=line(0,0,1,1,0,0);f.prepare(1,b,b,true);}return f;
    }
    private static int step(SplineGraphParticleFlow f,double dt){f.begin(dt);f.retain(1,0);f.recycle();return f.advance(1,0,17,0);}
    @Test void straightHelixMatchesAnalyticalPhaseAndVelocity(){
        var f=flow(orbit(.3,180,30,.5),1,1,false);int slot=step(f,.5);double[] out=new double[6];
        for(double alpha:new double[]{0,.2,.5,1}){
            assertTrue(f.sample(slot,alpha,out));double d=.5*alpha,angle=Math.toRadians(30+180*d)+2*Math.PI*.5*d;
            assertEquals(.3*Math.cos(angle),out[0],1e-12);assertEquals(.3*Math.sin(angle),out[1],1e-12);assertEquals(d,out[2],1e-12);
            assertEquals(-.3*Math.sin(angle)*2*Math.PI,out[3],1e-9);assertEquals(.3*Math.cos(angle)*2*Math.PI,out[4],1e-9);assertEquals(1,out[5],1e-9);
        }
    }
    @Test void sharpJunctionFunnelsToZeroWithoutPhaseReset(){
        var f=flow(orbit(.3,180,0,.25),1,2,true);int slot=step(f,.75);double[] before=new double[6],after=new double[6];
        double junction=2./3;f.sample(slot,junction-1e-7,before);f.sample(slot,junction+1e-7,after);
        for(int a=0;a<3;a++)assertEquals(before[a],after[a],4e-7);
        f.sample(slot,junction,after);assertArrayEquals(new double[]{0,0,1},Arrays.copyOf(after,3),1e-12);
        f.sample(slot,1,after);double angle=Math.toRadians(180*.75)+2*Math.PI*.25*1.5;
        assertEquals(.5,after[0],1e-12);assertEquals(.3*Math.sin(angle),after[1],1e-12);assertEquals(1-.3*Math.cos(angle),after[2],1e-12);
    }
    @Test void zeroRadiusPreservesCenterlineExactly(){
        var a=flow(SplineGraphParticleFlow.Orbit.NONE,1,2,true);var b=flow(orbit(0,720,90,4),1,2,true);double[] x=new double[6],y=new double[6];
        for(int k=0;k<9;k++){int s=step(a,.08),t=step(b,.08);for(double alpha:new double[]{0,.13,.5,1}){assertEquals(a.sample(s,alpha,x),b.sample(t,alpha,y));assertArrayEquals(x,y,0);}}
    }
    @Test void referenceAxesMakeOrbitCovariantUnderCoordinatePermutationAndTranslation(){
        var baseline=flow(orbit(.3,-210,60,-.5),1,1,false);int slot=step(baseline,.5);double[] expected=new double[6],actual=new double[6];
        for(int permutation=0;permutation<3;permutation++){
            double[] direction=new double[3],right=new double[3];direction[(2+permutation)%3]=1;right[permutation]=1;
            var config=new SplineGraphParticleFlow.Orbit(.3,-210,60,0,-.5,.2,new Model.Vec3(direction[0],direction[1],direction[2]),new Model.Vec3(right[0],right[1],right[2]));
            var f=flow(config,1,1,false);double[] p=new double[12];for(int k=0;k<4;k++)for(int a=0;a<3;a++)p[k*3+a]=500000+direction[a]*k/3.;f.prepare(0,p,p,true);int other=step(f,.5);
            // The existing visual velocity uses finite differences of large coordinates. Bound its cancellation error by ulp/epsilon.
            double velocityTolerance=4*Math.ulp(500000.)/1e-5;
            for(double alpha:new double[]{0,.25,.5,1}){baseline.sample(slot,alpha,expected);f.sample(other,alpha,actual);for(int a=0;a<3;a++){assertEquals(expected[a],actual[(a+permutation)%3]-500000,2e-10);assertEquals(expected[3+a],actual[3+(a+permutation)%3],velocityTolerance);}}
        }
    }
    @Test void verticalAntipodalAndShortEdgesStayFiniteRegardlessOfRenderOrder(){
        var f=flow(orbit(.3,360,0,1),1,1,false);double[] out=new double[6],again=new double[6];
        for(double[] p:new double[][]{line(0,0,0,0,0,-1),line(0,0,0,0,1,0),line(0,0,0,.0001,0,0)}){
            f.prepare(0,p,p,true);int slot=step(f,0);f.sample(slot,.7,out);f.sample(slot,.2,again);f.sample(slot,.7,again);assertArrayEquals(out,again,0);for(double v:out)assertTrue(Double.isFinite(v));
        }
    }
    @Test void birthClockAndSlotReuseDoNotLeakPhase(){
        var f=flow(orbit(.3,360,0,0),1,1,false);f.begin(1);f.recycle();int slot=f.advance(8,3,7,.75);double[] out=new double[6];
        assertFalse(f.visible(slot,.7));f.sample(slot,.875,out);assertEquals(.3/Math.sqrt(2),out[0],1e-12);assertEquals(.3/Math.sqrt(2),out[1],1e-12);assertEquals(.125,out[2],1e-12);
        f.begin(0);f.recycle();slot=f.advance(9,3,7,1);assertTrue(f.sample(slot,1,out));assertEquals(.3,out[0],1e-12);assertEquals(0,out[1],1e-12);
    }
    @Test void unavailableChildWaitsWithoutWindingDebtAndCheckpointRestoresPartialTick(){
        var config=orbit(.3,0,30,.25);var f=flow(config,1,2,true);double[] b=line(0,0,1,1,0,0);f.prepare(1,b,b,false);
        int slot=step(f,.8);step(f,4);f.prepare(1,b,b,true);step(f,.25);double[] expected=new double[6],actual=new double[6];
        f.sample(slot,1,actual);assertEquals(.3*Math.sin(Math.toRadians(30)+2*Math.PI*.25*1.5),actual[1],1e-12);
        f.sample(slot,.4,expected);var saved=f.checkpoint();step(f,.1);f.restore(saved);f.sample(slot,.4,actual);assertArrayEquals(expected,actual,0);
        var clone=flow(config,1,2,true);clone.restore(saved);clone.sample(slot,.4,actual);assertArrayEquals(expected,actual,0);
        assertThrows(IllegalArgumentException.class,()->flow(orbit(.2,0,30,.25),1,2,true).restore(saved));
    }
    @Test void collapsedInterpolatedEdgeIsRejectedAndCacheRecovers(){
        var f=flow(orbit(.3,0,0,0),1,1,false);double[] old=line(0,0,0,0,0,1),now=line(0,0,0,0,0,-1);f.prepare(0,old,now,true);int slot=step(f,.1);double[] out=new double[6];
        assertFalse(f.sample(slot,.5,out));assertFalse(f.visible(slot,.5));assertTrue(f.sample(slot,.25,out));assertTrue(f.sample(slot,.75,out));for(double v:out)assertTrue(Double.isFinite(v));
    }
    @Test void rootCanRotateThroughAntipodeWithoutReseedingItsRoll(){
        var config=orbit(.3,0,0,0);var f=flow(config,1,1,false);int slot=step(f,0);double[] out=new double[6],expected=new double[6];
        SplineGraphParticleFlow.State saved=null;
        for(int degrees=1;degrees<=360;degrees++){
            double old=Math.toRadians(degrees-1),now=Math.toRadians(degrees);
            double[] before=line(0,0,0,Math.sin(old),0,Math.cos(old)),after=line(0,0,0,Math.sin(now),0,Math.cos(now));
            f.prepare(0,before,after,true);step(f,0);assertTrue(f.sample(slot,1,out));
            assertEquals(.3*Math.cos(now),out[0],2e-12);assertEquals(0,out[1],2e-12);assertEquals(-.3*Math.sin(now),out[2],2e-12);
            if(degrees==180){saved=f.checkpoint();f.sample(slot,.5,expected);}
        }
        f.restore(saved);f.sample(slot,.5,out);assertArrayEquals(expected,out,0);
        var restored=flow(config,1,1,false);restored.restore(saved);restored.sample(slot,.5,out);assertArrayEquals(expected,out,0);
    }
    @Test void configRejectsNonFiniteAndNonOrthonormalInputs(){
        assertThrows(IllegalArgumentException.class,()->orbit(Double.NaN,0,0,0));assertThrows(IllegalArgumentException.class,()->orbit(-1,0,0,0));
        assertThrows(CoreException.class,()->orbit(1,Double.NaN,0,0));assertThrows(CoreException.class,()->orbit(1,0,0,65));
        assertThrows(IllegalArgumentException.class,()->new SplineGraphParticleFlow.Orbit(1,0,0,0,0,0,Z,X));
        assertThrows(IllegalArgumentException.class,()->new SplineGraphParticleFlow.Orbit(1,0,0,0,0,.2,Z,Z));
    }
    @Test void warmedPreparationRoutingAndRmfSamplingAllocateZeroBytes(){
        var bean=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();org.junit.jupiter.api.Assumptions.assumeTrue(bean.isThreadAllocatedMemorySupported(),
                "Thread allocation counters are unavailable on this JVM");bean.setThreadAllocatedMemoryEnabled(true);
        var f=flow(orbit(.3,360,0,.25),128,.01,true);double[] p=line(0,0,0,0,0,1),out=new double[6];
        for(int k=0;k<600;k++)exercise(f,p,out);
        long thread=Thread.currentThread().threadId(),before=bean.getThreadAllocatedBytes(thread);
        for(int k=0;k<100;k++)exercise(f,p,out);
        assertEquals(0,bean.getThreadAllocatedBytes(thread)-before,"Includes warmed prepare, routing, RMF and three render alphas; excludes adapter binding/checkpoints");
    }
    private static void exercise(SplineGraphParticleFlow f,double[] p,double[] out){
        f.prepare(0,p,p,true);f.begin(.001);for(int i=0;i<128;i++)f.retain(i,0);f.recycle();for(int i=0;i<128;i++)f.advance(i,0,i,0);
        for(int a=0;a<3;a++)for(int i=0;i<128;i++)f.sample(f.find(i,0),.25+a*.25,out);
    }
}
