package dev.archetype.vfx.core.v2.benchmark;

import dev.archetype.vfx.core.v2.collision.ContinuousCapsuleResult;
import dev.archetype.vfx.core.v2.collision.ContinuousCapsuleWorkspace;
import dev.archetype.vfx.core.v2.collision.QueryStatus;
import org.junit.jupiter.api.Test;
import java.util.HashSet;
import static dev.archetype.vfx.core.v2.benchmark.IndependentIntervalOracle.*;
import static org.junit.jupiter.api.Assertions.*;

class CcdBenchmarkRegressionTest {
    @Test
    void transientContactInLastTimeToleranceIsNeverReportedSeparated() {
        double center = 1 - 2e-8;
        var c = pointCase(-1000 * center, 1000 * (1 - center), 0, 0, 1e-6, 0);
        var o = solve(c);
        assertNotEquals(OracleStatus.SEPARATED, o.status);
        assertTrue(o.toiLower <= center - 1e-9 + 1e-12);
        assertTrue(o.toiUpper >= center - 1e-9 - 1e-12);
        var q = new ContinuousCapsuleResult();
        CcdMilestone1BaselineTest.query(c, new ContinuousCapsuleWorkspace(), q);
        assertEquals(QueryStatus.CONTACT, q.status);
        assertEquals(center - 1e-9, q.toi, 1e-7);
    }

    @Test
    void tinyNonzeroMotionIsNotClassifiedAsStaticSeparation() {
        var c=pointCase(1e-6+2e-14,1e-6-2e-14,0,0,1e-6,1);
        var o=solve(c);
        assertNotEquals(OracleStatus.SEPARATED,o.status);
        assertTrue(o.toiLower<=.5+1e-7 && o.toiUpper>=.5-1e-7);
    }

    @Test
    void smallTrianglesDoNotExpandByAnAbsoluteAreaEpsilon() {
        for (double side : new double[]{1e-5, 1e-4, 1e-3}) {
            for (boolean reverse : new boolean[]{false, true}) {
                double bx = reverse ? 0 : side, by = reverse ? side : 0;
                double cx = reverse ? side : 0, cy = reverse ? 0 : side;
                double d = pointTriangleDistance(side / 2, -side / 2, 0,
                        0, 0, 0, bx, by, 0, cx, cy, 0);
                assertEquals(side / 2, d, side * 1e-12);
                var out = new OracleResult();
                new IndependentIntervalOracle().solve(
                        side/2, -side/2, 0, side/2, -side/2, 0,
                        side/2, -side/2, 0, side/2, -side/2, 0, side/10,
                        0,0,0, bx,by,0, cx,cy,0, 0,0,0, bx,by,0, cx,cy,0, out);
                assertEquals(OracleStatus.SEPARATED, out.status);
            }
        }
    }

    @Test
    void classifierRejectsBothEarlyAndLateContactAndAcceptsBracket() {
        var o = contact(.5, .500000000001);
        var q = new ContinuousCapsuleResult(); q.status = QueryStatus.CONTACT;
        var s = new CcdMilestone1BaselineTest.GroupStats("regression");
        q.toi = 0; CcdMilestone1BaselineTest.classify(s,q,o);
        q.toi = .6; CcdMilestone1BaselineTest.classify(s,q,o);
        q.toi = .5000000000005; CcdMilestone1BaselineTest.classify(s,q,o);
        assertEquals(2,s.falseContactTypeB);
        assertEquals(1,s.earlyContact); assertEquals(1,s.lateContact);
        assertEquals(1,s.correctContact); assertEquals(3,s.rawContact);
    }

    @Test
    void rawUnresolvedCountIncludesUnknownOracleAndValidatesKnownFirstContact() {
        var o = new OracleResult(); o.status = OracleStatus.ORACLE_UNRESOLVED;
        var q = new ContinuousCapsuleResult(); q.status = QueryStatus.UNRESOLVED;
        q.tIntervalMin = .4; q.tIntervalMax = .7;
        var s = new CcdMilestone1BaselineTest.GroupStats("regression");
        CcdMilestone1BaselineTest.classify(s,q,o);
        assertEquals(1,s.queryUnresolved); assertEquals(1,s.oracleInconclusive);
        assertEquals(0,s.judgedUnresolved);
        o = contact(.5,.500000000001);
        CcdMilestone1BaselineTest.classify(s,q,o);
        q.tIntervalMin = .6;
        CcdMilestone1BaselineTest.classify(s,q,o);
        assertEquals(3,s.queryUnresolved); assertEquals(2,s.judgedUnresolved);
        assertEquals(1,s.invalidUnresolved);
        assertEquals(1,s.matrix[OracleStatus.ORACLE_UNRESOLVED.ordinal()][QueryStatus.UNRESOLVED.ordinal()]);
    }

    @Test
    void multipleWindowsHaveDistinctGeometryAndExactFirstContactBrackets() {
        var cases = CcdBenchmarkCorpus.generateStandardCorpus().stream()
                .filter(c -> c.groupName().equals(CcdBenchmarkCorpus.GROUP_MULTIPLE_WINDOWS)).toList();
        assertEquals(100,cases.size());
        var geometries = new HashSet<String>();
        for (var c : cases) {
            geometries.add(c.radius()+":"+c.e0y()+":"+c.s0z()+":"+c.s1z());
            var o = AnalyticalCcdReference.solve(c);
            assertNotNull(o,c.description()); assertEquals(OracleStatus.CONTACT,o.status);
            assertTrue(o.toiUpper-o.toiLower <= 1.01e-12);
            double phase = -c.e0y()/(c.e1y()-c.e0y());
            assertTrue(o.toiUpper < phase);
            assertTrue(distanceToOrigin(c,(phase+.6)/2)>c.radius(),
                    "Two windows need a separated interval between them: "+c.description());
            assertTrue(distanceToOrigin(c,.6)<c.radius(),
                    "Second window must contain t=0.6: "+c.description());
            // Before the root: outside; after: inside. These independent feature
            // distances cross-check the exact polynomial at a wider numerical margin.
            double before = o.toiLower - 1e-7, after = o.toiUpper + 1e-7;
            assertTrue(distanceToOrigin(c,before) > c.radius(),c.description());
            assertTrue(distanceToOrigin(c,after) < c.radius(),c.description());
        }
        assertEquals(100,geometries.size());
        for (int i=0;i<10;i++) {
            var c=cases.get(i);
            assertEquals(Math.pow(.1,i%5),c.radius());
            assertEquals(i<5 ? .41 : .43, -c.e0y()/c.radius(),1e-15);
            assertEquals(1e-5,(c.s0z()-c.s1z())/c.radius(),1e-15);
        }
    }

    @Test
    void nearMissesHaveSmallClearanceAndOverlappingSweptAabbs() {
        int count=0;
        for (var c : CcdBenchmarkCorpus.generateStandardCorpus()) {
            if (!c.groupName().equals(CcdBenchmarkCorpus.GROUP_NEAR_MISS)) continue;
            count++;
            var o=AnalyticalCcdReference.solve(c);
            assertNotNull(o); assertEquals(OracleStatus.SEPARATED,o.status);
            double dx=c.s1x()-c.s0x(), dy=c.s1y()-c.s0y();
            double t=-(c.s0x()*dx+c.s0y()*dy)/(dx*dx+dy*dy);
            assertTrue(t>0 && t<1);
            double clearance=Math.hypot(c.s0x()+t*dx,c.s0y()+t*dy)-c.radius();
            assertTrue(clearance>=1e-5-1e-14 && clearance<=.00501+1e-14);
            assertTrue(Math.max(c.s0x(),c.s1x())+c.radius()>=0);
            assertTrue(Math.min(c.s0x(),c.s1x())-c.radius()<=2);
            assertTrue(Math.max(c.s0y(),c.s1y())+c.radius()>=0);
            assertTrue(Math.min(c.s0y(),c.s1y())-c.radius()<=2);
            assertEquals(0,c.s0z()); assertEquals(0,c.s1z());
            var w=new ContinuousCapsuleWorkspace(); w.trackEvaluations=true;
            CcdMilestone1BaselineTest.query(c,w,new ContinuousCapsuleResult());
            assertTrue(w.distanceEvaluations>0,"Near miss must reach narrow phase");
        }
        assertEquals(100,count);
    }

    private static double distanceToOrigin(CcdBenchmarkCorpus.CcdTestCase c,double t) {
        double sx=c.s0x()+t*(c.s1x()-c.s0x()), z=c.s0z()+t*(c.s1z()-c.s0z());
        double ex=c.e0x()+t*(c.e1x()-c.e0x()), ey=c.e0y()+t*(c.e1y()-c.e0y());
        return segmentSegmentDistance(sx,0,z,ex,ey,z,0,0,0,0,0,0);
    }

    private static OracleResult contact(double lo,double hi) {
        var out=new OracleResult(); out.status=OracleStatus.CONTACT;
        out.toiLower=lo; out.toiUpper=hi; out.earliestToi=hi;
        return out;
    }

    private static CcdBenchmarkCorpus.CcdTestCase pointCase(double x0,double x1,double y,double z,double r,int id) {
        return new CcdBenchmarkCorpus.CcdTestCase("regression",id,
                x0,y,z,x0,y,z,x1,y,z,x1,y,z,r,
                0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,"transient end contact");
    }

    private static OracleResult solve(CcdBenchmarkCorpus.CcdTestCase c) {
        return new IndependentIntervalOracle().solve(c.s0x(),c.s0y(),c.s0z(),c.e0x(),c.e0y(),c.e0z(),
                c.s1x(),c.s1y(),c.s1z(),c.e1x(),c.e1y(),c.e1z(),c.radius(),
                c.a0x(),c.a0y(),c.a0z(),c.b0x(),c.b0y(),c.b0z(),c.c0x(),c.c0y(),c.c0z(),
                c.a1x(),c.a1y(),c.a1z(),c.b1x(),c.b1y(),c.b1z(),c.c1x(),c.c1y(),c.c1z(),new OracleResult());
    }
}
