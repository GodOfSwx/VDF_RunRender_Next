package dev.archetype.vfx.core;

import java.util.Arrays;
import java.lang.management.ManagementFactory;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SplineBeamControlsTest {
    @Test void straightBeamRetainsEndpointsAndSpacing() {
        double[] p=new double[14];
        SplineBeamControls.write(1,2,3,7,8,9,0,0,0,p,1);
        assertArrayEquals(new double[]{1,2,3,3,4,5,5,6,7,7,8,9},Arrays.copyOfRange(p,1,13),1e-12);
        assertEquals(0,p[0]); assertEquals(0,p[13]);
    }
    @Test void axialBendDoesNotChangeStraightBeam() {
        double[] p=new double[12];
        SplineBeamControls.write(0,0,0,0,0,6,0,0,50,p,0);
        assertArrayEquals(new double[]{0,0,0,0,0,2,0,0,4,0,0,6},p,0);
    }
    @Test void perpendicularBendChangesOnlyInteriorKnots() {
        double[] p=new double[12];
        SplineBeamControls.write(0,0,0,0,0,6,1,2,0,p,0);
        assertArrayEquals(new double[]{0,0,0,1,2,2,1,2,4,0,0,6},p,0);
    }
    @Test void permutationAndLargeTranslationPreserveTheCurve() {
        double[] p=new double[12],q=new double[12];
        SplineBeamControls.write(1,2,3,7,-4,9,2,3,-1,p,0);
        SplineBeamControls.write(1e6+3,1e6+1,1e6+2,1e6+9,1e6+7,1e6-4,-1,2,3,q,0);
        for(int i=0;i<4;i++)for(int a=0;a<3;a++)
            assertEquals(p[i*3+(a+2)%3],q[i*3+a]-1e6,1e-9);
    }
    @Test void invalidInputsLeaveOutputUntouched() {
        double[] p=new double[12]; Arrays.fill(p,42);
        for(double distance:new double[]{0,1e-6,Double.NaN,Double.POSITIVE_INFINITY}) {
            assertThrows(IllegalArgumentException.class,()->SplineBeamControls.write(0,0,0,0,0,distance,1,0,0,p,0));
            for(double x:p)assertEquals(42,x);
        }
        assertThrows(IllegalArgumentException.class,()->SplineBeamControls.write(0,0,0,0,0,2,Double.NaN,0,0,p,0));
        assertThrows(IllegalArgumentException.class,()->SplineBeamControls.write(0,0,0,0,0,2,0,0,0,p,1));
    }
    @Test void callerOwnedKernelAllocatesNoHeapAfterWarmup() {
        var bean=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
        org.junit.jupiter.api.Assumptions.assumeTrue(bean.isThreadAllocatedMemorySupported(),
                "Thread allocation counters are unavailable on this JVM");
        bean.setThreadAllocatedMemoryEnabled(true);double[] p=new double[12];
        for(int i=0;i<20000;i++)SplineBeamControls.write(0,0,0,3,4,5,1,i*.00001,0,p,0);
        long id=Thread.currentThread().threadId(),before=bean.getThreadAllocatedBytes(id);
        for(int i=0;i<1000;i++)SplineBeamControls.write(0,0,0,3,4,5,1,i*.00001,0,p,0);
        assertEquals(0,bean.getThreadAllocatedBytes(id)-before);
    }
}
