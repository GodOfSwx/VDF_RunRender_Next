package dev.archetype.vfx.core.v2.benchmark;

import dev.archetype.vfx.core.v2.collision.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CertifiedPrefixRegressionTest {
    @Test void directImpactMeetsItsDistanceWorkBudgetAndIndependentToiBracket() {
        var c=CcdBenchmarkCorpus.generateStandardCorpus().get(17);
        var w=new ContinuousCapsuleWorkspace();w.trackEvaluations=true;
        var q=new ContinuousCapsuleResult();CcdMilestone1BaselineTest.query(c,w,q);
        var oracle=new IndependentIntervalOracle();
        var reference=oracle.solve(c.s0x(),c.s0y(),c.s0z(),c.e0x(),c.e0y(),c.e0z(),
                c.s1x(),c.s1y(),c.s1z(),c.e1x(),c.e1y(),c.e1z(),c.radius(),
                c.a0x(),c.a0y(),c.a0z(),c.b0x(),c.b0y(),c.b0z(),c.c0x(),c.c0y(),c.c0z(),
                c.a1x(),c.a1y(),c.a1z(),c.b1x(),c.b1y(),c.b1z(),c.c1x(),c.c1y(),c.c1z(),
                new IndependentIntervalOracle.OracleResult());
        assertEquals(IndependentIntervalOracle.OracleStatus.CONTACT,reference.status);
        assertEquals(QueryStatus.CONTACT,q.status);
        assertTrue(q.toi>=reference.toiLower-ContinuousCapsuleQuery.TIME_TOLERANCE
                &&q.toi<=reference.toiUpper+ContinuousCapsuleQuery.TIME_TOLERANCE);
        // A deterministic operation budget, independent of host timing. The
        // previous restart from zero performed fourteen distance evaluations.
        assertTrue(w.distanceEvaluations<=10,"Do not repeat the certified prefix's distance work");
    }

    @Test void reusedWorkspaceFindsTheFirstOfTwoContactWindowsAtDifferentScales() {
        var corpus=CcdBenchmarkCorpus.generateStandardCorpus();
        var w=new ContinuousCapsuleWorkspace();var q=new ContinuousCapsuleResult();
        for(int pass=0;pass<3;pass++)for(int i=400;i<410;i++) {
            // Change shape/direction/radius before every multiple-window query.
            CcdMilestone1BaselineTest.query(corpus.get(300+i%100),w,q);
            assertEquals(QueryStatus.SEPARATED,q.status,"A clear near miss cannot create an impact");
            var c=corpus.get(i);var reference=AnalyticalCcdReference.solve(c);
            assertNotNull(reference);assertEquals(IndependentIntervalOracle.OracleStatus.CONTACT,reference.status);
            CcdMilestone1BaselineTest.query(c,w,q);
            assertEquals(QueryStatus.CONTACT,q.status);
            assertTrue(q.toi>=reference.toiLower-ContinuousCapsuleQuery.TIME_TOLERANCE
                    &&q.toi<=reference.toiUpper+ContinuousCapsuleQuery.TIME_TOLERANCE,
                    "Resume must retain the earliest window, not skip to the later crossing");
        }
    }

    @Test void narrowContactWindowsSurviveAxisPermutationAndWorldTranslation() {
        var w=new ContinuousCapsuleWorkspace();var q=new ContinuousCapsuleResult();
        double u=.371234567,crossing=.421234567,radius=.001;
        for(double scale:new double[]{1e6,1e7})for(double origin:new double[]{0,1e6})
                for(int axis=0;axis<3;axis++) {
            double x=scale*u,y=scale*crossing,z=scale*(1+u)*crossing;
            double[][] p={{0,0,0},{scale,0,0},{0,scale,scale},{scale,scale,2*scale},{x,y,z}};
            for(double[] v:p) {
                double vx=v[axis],vy=v[(axis+1)%3],vz=v[(axis+2)%3];
                v[0]=vx+origin;v[1]=vy+origin;v[2]=vz+origin;
            }
            ContinuousCapsuleQuery.queryContinuous(
                    p[0][0],p[0][1],p[0][2],p[1][0],p[1][1],p[1][2],
                    p[2][0],p[2][1],p[2][2],p[3][0],p[3][1],p[3][2],radius,
                    p[4][0],p[4][1],p[4][2],p[4][0],p[4][1],p[4][2],p[4][0],p[4][1],p[4][2],
                    p[4][0],p[4][1],p[4][2],p[4][0],p[4][1],p[4][2],p[4][0],p[4][1],p[4][2],w,q);
            assertEquals(QueryStatus.CONTACT,q.status,"Narrow windows require a verified witness");
            assertEquals(crossing,q.toi,ContinuousCapsuleQuery.TIME_TOLERANCE);
            assertTrue(q.distance<=radius,"Candidate prediction alone cannot establish contact");
            assertTrue(q.tIntervalMax-q.tIntervalMin<=ContinuousCapsuleQuery.TIME_TOLERANCE);
            // Reusing the workspace must not promote the preceding hit to a
            // contact for parallel motion with a clear, fixed normal gap.
            ContinuousCapsuleQuery.queryContinuous(-1,.01,0,-1,.01,0,1,.01,0,1,.01,0,radius,
                    0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,w,q);
            assertEquals(QueryStatus.SEPARATED,q.status);
        }
    }
}
