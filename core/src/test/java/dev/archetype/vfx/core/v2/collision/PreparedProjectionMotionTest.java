package dev.archetype.vfx.core.v2.collision;

import java.util.Random;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PreparedProjectionMotionTest {
    private static void prepare(ProjectedCapsuleBound.PreparedMotion motion,double[][] p) {
        motion.prepare(p[0][0],p[0][1],p[0][2],p[1][0],p[1][1],p[1][2],
                p[5][0],p[5][1],p[5][2],p[6][0],p[6][1],p[6][2],
                p[2][0],p[2][1],p[2][2],p[3][0],p[3][1],p[3][2],p[4][0],p[4][1],p[4][2],
                p[7][0],p[7][1],p[7][2],p[8][0],p[8][1],p[8][2],p[9][0],p[9][1],p[9][2]);
    }

    private static double reference(double[][] p,double t,double end,double r,double[] n) {
        return ProjectedCapsuleBound.separatedUntil(t,end,r,n[0],n[1],n[2],
                p[0][0],p[0][1],p[0][2],p[1][0],p[1][1],p[1][2],
                p[5][0],p[5][1],p[5][2],p[6][0],p[6][1],p[6][2],
                p[2][0],p[2][1],p[2][2],p[3][0],p[3][1],p[3][2],p[4][0],p[4][1],p[4][2],
                p[7][0],p[7][1],p[7][2],p[8][0],p[8][1],p[8][2],p[9][0],p[9][1],p[9][2]);
    }

    @Test void queryLocalEnclosuresMatchTheUncachedCertificateBitForBit() {
        var random=new Random(98351);
        var motion=new ProjectedCapsuleBound.PreparedMotion();
        int advances=0;
        for(int i=0;i<1024;i++) {
            double offset=switch(i%4) {case 0 -> 0;case 1 -> 1e6;case 2 -> 1e12;default -> 1e300;};
            double scale=Math.max(1,16*Math.ulp(offset));
            double[][] p=new double[10][3];
            for(int v=0;v<10;v++) for(int axis=0;axis<3;axis++)
                p[v][axis]=offset+scale*(random.nextDouble()*2+(v%5<2?5:0));
            if(i%3==0) {p[1]=p[0].clone();p[6]=p[5].clone();}
            if(i%3==1) {p[4]=p[2].clone();p[9]=p[7].clone();}
            if(i%5==0) {p[3]=p[2].clone();p[8]=p[7].clone();}
            prepare(motion,p);
            for(double[] n:new double[][]{{.6,.8,0},{-.8,0,.6},{3,-4,2},{0,-0.0,1},{0,0,0}}) {
                for(double t:new double[]{0,.2,.999999}) {
                    double r=.08*scale;
                    double actual=motion.separatedUntil(t,1,r,n[0],n[1],n[2]);
                    double expected=reference(p,t,1,r,n);
                    assertEquals(Double.doubleToRawLongBits(expected),Double.doubleToRawLongBits(actual),
                            "Different rounding or stale shape/direction at case "+i);
                    if(actual>t) advances++;
                }
            }
        }
        assertTrue(advances>1000,"Exercise actual advancement, not only zero-prefix rejection");
    }

    private static ContinuousCapsuleResult query(ContinuousCapsuleWorkspace w,double x0,double x1,double z0,double z1) {
        return ContinuousCapsuleQuery.queryContinuous(x0,0,z0,x0,0,z0,x1,0,z1,x1,0,z1,.1,
                -1,-1,0,1,-1,0,0,1,0,-1,-1,0,1,-1,0,0,1,0,w,new ContinuousCapsuleResult());
    }

    @Test void anIdenticalDirectionNeverReusesASeparationResultAfterRadiusChanges() {
        var motion=new ProjectedCapsuleBound.PreparedMotion();
        double[][] p=new double[10][3];
        p[0][2]=p[1][2]=p[5][2]=p[6][2]=.5;
        prepare(motion,p);
        assertEquals(1,motion.separatedUntil(0,1,.1,0,0,1),0);
        assertEquals(0,motion.separatedUntil(0,1,.6,0,0,1),0,"Larger radius must invalidate separation, despite identical coefficients");
        assertEquals(1,motion.separatedUntil(0,1,.1,0,0,1),0);
        p[5][2]=p[6][2]=-.5;
        prepare(motion,p);
        double end=motion.separatedUntil(0,1,.1,0,0,1);
        assertTrue(end>0 && end<.4,"Changed trajectory must be certified again even with identical direction");
        assertEquals(reference(p,0,1,.1,new double[]{0,0,1}),end,0);
    }

    @Test void reusedWorkspaceRepreparesTrajectoriesAndRetainsHeadOnAndParallelResults() {
        var reused=new ContinuousCapsuleWorkspace();
        for(int pass=0;pass<4;pass++) {
            var sliding=query(reused,-3,3,.7,.7);
            assertEquals(QueryStatus.SEPARATED,sliding.status,"Parallel sliding at a clear gap must not contact");
            var hit=query(reused,0,0,1,-1);
            assertEquals(QueryStatus.CONTACT,hit.status);
            assertEquals(.45,hit.toi,ContinuousCapsuleQuery.TIME_TOLERANCE);
            var fresh=query(new ContinuousCapsuleWorkspace(),0,0,1,-1);
            assertEquals(fresh.toi,hit.toi,0);
            assertEquals(fresh.witnessTriangleZ,hit.witnessTriangleZ,0);
        }
    }

    @Test void zeroAxesIgnoreOverflowedDifferencesAndDirectionChangesAreRecertified() {
        var motion=new ProjectedCapsuleBound.PreparedMotion();
        for(int axis=0;axis<3;axis++) {
            double[][] p=new double[10][3];
            int unused=(axis+1)%3;
            for(int v=0;v<10;v++) {
                // Differences overflow on an axis orthogonal to the projection.
                // Multiplying that infinity by zero must still contribute zero.
                p[v][unused]=(v%5<2?1:-1)*1e308;
                p[v][axis]=v%5<2?.5:0;
            }
            prepare(motion,p);
            double[] n=new double[3];n[axis]=1;n[unused]=-0.0;
            assertEquals(1,motion.separatedUntil(0,1,.1,n[0],n[1],n[2]),0);
            n[axis]=-1;n[unused]=0.0;
            assertEquals(0,motion.separatedUntil(0,1,.1,n[0],n[1],n[2]),0);
            n[axis]=1;
            assertEquals(.75,motion.separatedUntil(.25,.75,.1,n[0],n[1],n[2]),0);
            // A later crossing and radius change must not inherit the old result.
            p[5][axis]=p[6][axis]=-.5;
            prepare(motion,p);
            for(double t:new double[]{0,.2,.4}) {
                for(double radius:new double[]{.1,.6}) {
                    assertEquals(reference(p,t,1,radius,n),
                            motion.separatedUntil(t,1,radius,n[0],n[1],n[2]),0);
                }
            }
        }
    }

    @Test void preparedMotionMatchesFreshCertificatesAcrossMixedRadiiIntervalsAndOneUlpTurns() {
        var random=new Random(41839);var motion=new ProjectedCapsuleBound.PreparedMotion();
        for(int query=0;query<256;query++) {
            double offset=query%2==0?0:1e6;double[][] points=new double[10][3];
            for(int v=0;v<10;v++)for(int a=0;a<3;a++)points[v][a]=offset+random.nextDouble()*4;
            prepare(motion,points);
            double[] direction={.6,-.8,0};
            for(int step=0;step<32;step++) {
                if(step==8)direction[0]=Math.nextUp(direction[0]);
                if(step==16)direction[1]=-direction[1];
                if(step==24)direction[2]=-0.0;
                double t=step%4==0?0:random.nextDouble()*.9,limit=t+(1-t)*random.nextDouble();
                double radius=step%3==0?.05:.9;
                assertEquals(Double.doubleToRawLongBits(reference(points,t,limit,radius,direction)),
                        Double.doubleToRawLongBits(motion.separatedUntil(t,limit,radius,direction[0],direction[1],direction[2])),
                        "Prepared motion must recompute each time/radius-dependent conclusion");
            }
        }
    }

    @Test void preparedMotionAndTrajectoryReprepareAllocateNothingAfterWarmup() {
        var bean=(com.sun.management.ThreadMXBean)java.lang.management.ManagementFactory.getThreadMXBean();
        org.junit.jupiter.api.Assumptions.assumeTrue(bean.isThreadAllocatedMemorySupported());
        bean.setThreadAllocatedMemoryEnabled(true);
        var motion=new ProjectedCapsuleBound.PreparedMotion();double[][] p=new double[10][3];
        for(int v=0;v<10;v++)p[v][2]=v%5<2?.5:0;
        for(int i=0;i<20000;i++){prepare(motion,p);motion.separatedUntil(.2,.9,.1,0,0,1);motion.separatedUntil(.3,.7,.6,0,0,1);}
        long thread=Thread.currentThread().threadId(),before=bean.getThreadAllocatedBytes(thread);double sum=0;
        for(int i=0;i<10000;i++){prepare(motion,p);sum+=motion.separatedUntil(.2,.9,.1,0,0,1);sum+=motion.separatedUntil(.3,.7,.6,0,0,1);}
        long bytes=bean.getThreadAllocatedBytes(thread)-before;
        assertTrue(sum>0);assertEquals(0,bytes,"Prepared projections must retain zero-allocation steady state");
    }
}
