package dev.archetype.vfx.core.v2.benchmark;

import dev.archetype.vfx.core.v2.collision.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RoundedSampleReuseRegressionTest {
    @Test void resumeReusesItsWitnessWithoutRepeatingTheDistanceSample() {
        var c=CcdBenchmarkCorpus.generateStandardCorpus().getFirst();
        var w=new ContinuousCapsuleWorkspace();w.trackEvaluations=true;
        var result=new ContinuousCapsuleResult();
        CcdMilestone1BaselineTest.query(c,w,result);
        var expected=new IndependentIntervalOracle().solve(
                c.s0x(),c.s0y(),c.s0z(),c.e0x(),c.e0y(),c.e0z(),
                c.s1x(),c.s1y(),c.s1z(),c.e1x(),c.e1y(),c.e1z(),c.radius(),
                c.a0x(),c.a0y(),c.a0z(),c.b0x(),c.b0y(),c.b0z(),c.c0x(),c.c0y(),c.c0z(),
                c.a1x(),c.a1y(),c.a1z(),c.b1x(),c.b1y(),c.b1z(),c.c1x(),c.c1y(),c.c1z(),
                new IndependentIntervalOracle.OracleResult());
        assertEquals(IndependentIntervalOracle.OracleStatus.CONTACT,expected.status);
        assertEquals(QueryStatus.CONTACT,result.status);
        assertTrue(result.toi>=expected.toiLower-ContinuousCapsuleQuery.TIME_TOLERANCE
                &&result.toi<=expected.toiUpper+ContinuousCapsuleQuery.TIME_TOLERANCE);
        assertTrue(w.distanceEvaluations<=5,"The old transition evaluated the same rounded sample twice (6 evaluations)");
    }

    @Test void pointNormalFallbackAndPositiveDistanceSurvivePermutationAndTranslation() {
        var result=new ContinuousCapsuleResult();var scratch=new double[32];
        for(double origin:new double[]{0,1e6})for(int axis=0;axis<3;axis++)for(double height:new double[]{0,.25}) {
            double[][] p={{.25,.25,height},{0,0,0},{1,0,0},{0,1,0}};
            for(var v:p) {
                double x=v[axis]+origin,y=v[(axis+1)%3]+origin,z=v[(axis+2)%3]+origin;
                v[0]=x;v[1]=y;v[2]=z;
            }
            double d=SegmentTriangleDistance.computeDistance(p[0][0],p[0][1],p[0][2],p[0][0],p[0][1],p[0][2],
                    p[1][0],p[1][1],p[1][2],p[2][0],p[2][1],p[2][2],p[3][0],p[3][1],p[3][2],result,scratch);
            assertEquals(height,d,0);
            assertEquals(.5,result.triW0,0);assertEquals(.25,result.triW1,0);assertEquals(.25,result.triW2,0);
            assertEquals(1,axis==0?result.normalZ:axis==1?result.normalY:result.normalX,0);
        }
    }
}
