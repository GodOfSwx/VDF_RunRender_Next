package dev.archetype.vfx.core.v2.benchmark;

import dev.archetype.vfx.core.v2.collision.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

public class VerifiedDirectionalStepProbe {
    @Test
    void nearParallelKernelKeepsInteriorClosestPair() {
        var out=new ContinuousCapsuleResult();
        double d=SegmentTriangleDistance.computeDistance(-1000,0,2e-6,1000,0,2e-6,
                -1000,-1e-5,0,1000,1e-5,0,1000,1e-5,0,out,new double[32]);
        assertEquals(2e-6,d,1e-15);
        assertEquals(.5,out.capsuleU,1e-12);
    }

    @Test
    void publicQueryPreservesNearParallelFirstContactAcrossScaleAndTranslation() {
        var ws=new ContinuousCapsuleWorkspace(); var out=new ContinuousCapsuleResult();
        for(double scale:new double[]{.001,.01,1,1000}) for(double offset:new double[]{0,1e6}) {
            for(boolean reversed:new boolean[]{false,true}) {
                double length=1000*scale, angle=1e-5*scale;
                double left=offset-length, right=offset+length;
                double s=reversed ? right : left, e=reversed ? left : right;
                ContinuousCapsuleQuery.queryContinuous(s,offset,2e-6,e,offset,2e-6,
                        s,offset,0,e,offset,0,1e-6,
                        left,offset-angle,0,right,offset+angle,0,right,offset+angle,0,
                        left,offset-angle,0,right,offset+angle,0,right,offset+angle,0,ws,out);
                assertFirstContact(out,.5,"scale="+scale+", offset="+offset+", reversed="+reversed);
            }
        }
    }

    @Test
    void nearParallelStaticSeparationIsCertified() {
        var out=new ContinuousCapsuleResult();
        ContinuousCapsuleQuery.queryContinuous(-1000,0,2e-6,1000,0,2e-6,
                -1000,0,2e-6,1000,0,2e-6,1e-6,
                -1000,-1e-5,0,1000,1e-5,0,1000,1e-5,0,
                -1000,-1e-5,0,1000,1e-5,0,1000,1e-5,0,new ContinuousCapsuleWorkspace(),out);
        assertEquals(QueryStatus.SEPARATED,out.status);
    }

    @Test
    void movingVertexCMustLimitPublicQueryAdvancement() {
        var out=new ContinuousCapsuleResult();
        ContinuousCapsuleQuery.queryContinuous(0,0,2,0,0,2,0,0,2,0,0,2,1,
                0,0,0,0,0,0,0,0,0, 0,0,0,0,0,0,0,0,4,
                new ContinuousCapsuleWorkspace(),out);
        assertFirstContact(out,.25,"moving C");
    }

    @Test
    void tinyNonzeroMotionCannotBeTreatedAsStaticSeparation() {
        var out=new ContinuousCapsuleResult();
        double x0=1e-6+2e-14,x1=1e-6-2e-14;
        ContinuousCapsuleQuery.queryContinuous(x0,0,0,x0,0,0,x1,0,0,x1,0,0,1e-6,
                0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,new ContinuousCapsuleWorkspace(),out);
        assertFirstContact(out,.5,"tiny nonzero velocity");
    }

    private static void assertFirstContact(ContinuousCapsuleResult out,double expected,String context) {
        assertNotEquals(QueryStatus.SEPARATED,out.status,context);
        if(out.status==QueryStatus.CONTACT) assertEquals(expected,out.toi,ContinuousCapsuleQuery.TIME_TOLERANCE,context);
        else {
            assertTrue(out.tIntervalMin<=expected,context);
            assertTrue(out.tIntervalMax>=expected,context);
        }
    }
}