package dev.archetype.vfx.core;

import org.junit.jupiter.api.Test;
import java.util.Arrays;
import java.lang.management.ManagementFactory;
import static org.junit.jupiter.api.Assertions.*;

class SplineRouteControlsTest {
    @Test void retainsEveryWaypointWithFixedBudget() {
        double[] r={0,0,0,2,1,0,3,-1,4,5,0,6},p=new double[36];
        SplineRouteControls.write(r,0,4,p,0,12);
        for(int i=0;i<4;i++) {
            boolean found=false;
            for(int j=0;j<12;j++)if(Arrays.equals(Arrays.copyOfRange(r,i*3,i*3+3),Arrays.copyOfRange(p,j*3,j*3+3)))found=true;
            assertTrue(found);
        }
        SplineControlPoints.validate(p,0,12);
    }
    @Test void sameBudgetWorksAfterRemovingWaypoint() {
        double[] p=new double[36];SplineRouteControls.write(new double[]{0,0,0,6,0,0},0,2,p,0,12);
        for(int j=0;j<12;j++){assertEquals(6.*j/11,p[j*3],1e-12);assertEquals(0,p[j*3+1]);}
    }
    @Test void knotBudgetTracksChordLengthWhileKeepingEveryWaypoint() {
        double[] p=new double[36];
        SplineRouteControls.write(new double[]{0,0,0,1,0,0,11,0,0},0,3,p,0,12);
        assertEquals(0,p[0]);
        assertEquals(.5,p[3],1e-12);
        assertEquals(1,p[6],0);
        assertEquals(1+10./9,p[9],1e-12);
        assertEquals(11,p[33],0);

        double[] reversed=new double[36];
        SplineRouteControls.write(new double[]{0,0,0,10,0,0,11,0,0},0,3,reversed,0,12);
        assertEquals(10,reversed[27],0);
        assertEquals(10+0.5,reversed[30],1e-12);
    }
    @Test void knotBudgetTracksCurvedCatmullLengthInsteadOfOnlyWaypointChords() {
        double[] route={0,0,0,1,0,0,1,100,0},knots=new double[72];
        SplineRouteControls.write(route,0,3,knots,0,24);
        int middleWaypoint=-1;
        for(int i=0;i<24;i++)if(knots[i*3]==1&&knots[i*3+1]==0&&knots[i*3+2]==0)middleWaypoint=i;
        assertTrue(middleWaypoint>=2,
                "the short chord bends substantially, so its Catmull-Rom arc must receive extra samples");
        assertTrue(middleWaypoint<8,"the longer adjacent span must retain most of the fixed knot budget");
        assertEquals(1,knots[middleWaypoint*3],0);
        assertEquals(0,knots[middleWaypoint*3+1],0);
        assertEquals(0,knots[middleWaypoint*3+2],0);
    }
    @Test void sharedCatmullCurvePassesKnotsAndKeepsTangentAtJoints() {
        double[] p=new double[36];SplineRouteControls.write(new double[]{0,0,0,2,1,2,-1,2,4,1,0,6},0,4,p,0,12);
        double epsilon=1e-7;
        for(int knot=1;knot<11;knot++)for(int a=0;a<3;a++) {
            double t=knot/11.,value=SplineCurve.coordinate(p,12,t,a);
            assertEquals(p[knot*3+a],value,1e-12);
            double left=(value-SplineCurve.coordinate(p,12,t-epsilon,a))/epsilon;
            double right=(SplineCurve.coordinate(p,12,t+epsilon,a)-value)/epsilon;
            assertEquals(left,right,2e-4);
        }
    }
    @Test void permutationAndLargeWorldTranslation() {
        double[] r={0,1,2,3,4,6,7,8,9},s=new double[9],p=new double[36],q=new double[36];
        for(int i=0;i<3;i++)for(int a=0;a<3;a++)s[i*3+a]=1e6+r[i*3+(a+2)%3];
        SplineRouteControls.write(r,0,3,p,0,12);SplineRouteControls.write(s,0,3,q,0,12);
        for(int i=0;i<12;i++)for(int a=0;a<3;a++)assertEquals(p[i*3+(a+2)%3],q[i*3+a]-1e6,1e-9);
    }
    @Test void invalidRouteLeavesOutputUntouched() {
        double[] p=new double[36];Arrays.fill(p,42);
        for(double[] r:new double[][]{{0,0,0,0,0,0},{0,0,0,Double.NaN,1,2},{0,0,0,1,0,0,0,0,0},{-Double.MAX_VALUE,0,0,Double.MAX_VALUE,0,0}}) {
            assertThrows(IllegalArgumentException.class,()->SplineRouteControls.write(r,0,r.length/3,p,0,12));
            for(double v:p)assertEquals(42,v);
        }
    }
    @Test void offsetsAndMaximumBudget() {
        double[] r=new double[75],p=new double[75];for(int j=0;j<24;j++)r[1+j*3]=j;
        SplineRouteControls.write(r,1,24,p,2,24);
        for(int j=0;j<24;j++)assertEquals(j,p[2+j*3]);
        assertThrows(IllegalArgumentException.class,()->SplineRouteControls.write(r,1,24,p,0,23));
        assertThrows(IllegalArgumentException.class,()->SplineRouteControls.write(r,1,24,r,0,24));
    }
    @Test void warmedKernelAllocatesZeroBytes() {
        var bean=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
        org.junit.jupiter.api.Assumptions.assumeTrue(bean.isThreadAllocatedMemorySupported(),
                "Thread allocation counters are unavailable on this JVM");bean.setThreadAllocatedMemoryEnabled(true);
        double[] r={0,0,0,2,1,0,4,0,6},p=new double[36];
        for(int n=0;n<20000;n++)SplineRouteControls.write(r,0,3,p,0,12);
        long id=Thread.currentThread().threadId(),before=bean.getThreadAllocatedBytes(id);
        for(int n=0;n<1000;n++)SplineRouteControls.write(r,0,3,p,0,12);
        assertEquals(0,bean.getThreadAllocatedBytes(id)-before);
    }
}
