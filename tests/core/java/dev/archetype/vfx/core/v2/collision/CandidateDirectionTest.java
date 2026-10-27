package dev.archetype.vfx.core.v2.collision;

import java.lang.management.ManagementFactory;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CandidateDirectionTest {
    @Test void finiteNormalizationRemainsUsableAtOrdinaryAndExtremeScales() {
        for(double magnitude:new double[]{1e-8,1,1e100,1e150,1e300}) {
            double x=magnitude,y=-.5*magnitude,z=.25*magnitude;
            double length=CandidateDirection.length(x,y,z);
            assertTrue(Double.isFinite(length));assertTrue(length>0);
            double nx=x/length,ny=y/length,nz=z/length;
            assertEquals(1,Math.sqrt(nx*nx+ny*ny+nz*nz),1e-15);
            assertEquals(-.5,ny/nx,1e-15);assertEquals(.25,nz/nx,1e-15);
        }
    }

    @Test void thresholdAndNonfiniteCasesKeepTheOldRobustNormalization() {
        for(double[] p:new double[][]{{0,0,0},{-0.0,0,0},{8e-13,8e-13,0},{1e-12,-1e-12,1e-12},
                {1e-300,0,0},{1e300,1e300,0},{Double.NaN,1,0},{Double.POSITIVE_INFINITY,1,0},{Double.NaN,Double.POSITIVE_INFINITY,0}}) {
            assertEquals(Double.doubleToRawLongBits(Math.hypot(Math.hypot(p[0],p[1]),p[2])),
                    Double.doubleToRawLongBits(CandidateDirection.length(p[0],p[1],p[2])));
        }
        assertTrue(CandidateDirection.length(8e-13,8e-13,0)>1e-12);
    }

    private static double[] transform(double x,double y,double z,int axis,double offset) {
        double[] p=new double[3];p[axis]=x+offset;p[(axis+1)%3]=y+offset;p[(axis+2)%3]=z+offset;return p;
    }

    private static boolean hint(double[] normal,double[] s,double[] end,double[] a,double[] b,double[] c) {
        double length=CandidateDirection.length(normal[0],normal[1],normal[2]);
        return ContinuousCapsuleQuery.trySeparateAlong(normal[0]/length,normal[1]/length,normal[2]/length,
                s[0],s[1],s[2],s[0],s[1],s[2],end[0],end[1],end[2],end[0],end[1],end[2],.125,
                a[0],a[1],a[2],b[0],b[1],b[2],c[0],c[1],c[2],a[0],a[1],a[2],b[0],b[1],b[2],c[0],c[1],c[2],
                new ContinuousCapsuleResult());
    }

    @Test void changedNormalizationStillRequiresACompleteSeparatingCertificate() {
        for(int axis=0;axis<3;axis++) for(double offset:new double[]{0,1e6}) {
            double[] a=transform(0,0,0,axis,offset),b=transform(2,0,0,axis,offset),c=transform(0,2,0,axis,offset);
            assertTrue(hint(transform(1,2,4,axis,0),transform(.5,.5,10,axis,offset),transform(1,.5,10,axis,offset),a,b,c));
            assertTrue(hint(transform(0,0,3,axis,0),transform(-3,.5,.7,axis,offset),transform(3,.5,.7,axis,offset),a,b,c));
            for(double[] n:new double[][]{{1,2,4},{0,0,3},{0,0,-3}})
                assertFalse(hint(transform(n[0],n[1],n[2],axis,0),transform(.5,.5,1,axis,offset),transform(.5,.5,-1,axis,offset),a,b,c));
        }
    }

    @Test void candidateLengthsAllocateNothingAfterWarmup() {
        var bean=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();bean.setThreadAllocatedMemoryEnabled(true);
        double checksum=0;
        for(int i=0;i<20_000;i++) checksum+=CandidateDirection.length(i+1,2,3);
        long thread=Thread.currentThread().threadId(),before=bean.getThreadAllocatedBytes(thread);
        for(int i=0;i<5_000;i++) checksum+=CandidateDirection.length(i+1,2,3);
        long bytes=bean.getThreadAllocatedBytes(thread)-before;
        assertEquals(0,bytes);assertTrue(checksum>0);
    }
}
