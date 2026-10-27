package dev.archetype.vfx.core.v2.collision;

import java.math.BigDecimal;
import java.util.Random;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ProjectedCapsuleBoundTest {
    private static BigDecimal exact(double x) { return new BigDecimal(x); }

    @Test
    void adjacentValuesMatchJdkBitForBitAcrossExponentsSubnormalsAndSpecialValues() {
        for(long bits:new long[]{0,Long.MIN_VALUE,1,Long.MIN_VALUE|1,
                0x000fffffffffffffL,0x0010000000000000L,0x7fefffffffffffffL,
                0x7ff0000000000000L,0xfff0000000000000L,0x7ff8000000001234L,
                0xfff8000000001234L,0x7ff0000000000001L,0xfff0000000000001L}) {
            assertAdjacent(bits);
        }
        var random=new Random(810713);
        for(int i=0;i<100000;i++)assertAdjacent(random.nextLong());
        for(int exponent=1;exponent<2047;exponent++) {
            long boundary=((long)exponent)<<52;
            for(int offset=-2;offset<=2;offset++) {
                assertAdjacent(boundary+offset);
                assertAdjacent((boundary+offset)|Long.MIN_VALUE);
            }
        }
    }

    private static void assertAdjacent(long bits) {
        double value=Double.longBitsToDouble(bits);
        assertEquals(Double.doubleToRawLongBits(Math.nextDown(value)),
                Double.doubleToRawLongBits(ProjectedCapsuleBound.down(value)));
        assertEquals(Double.doubleToRawLongBits(Math.nextUp(value)),
                Double.doubleToRawLongBits(ProjectedCapsuleBound.up(value)));
    }

    @Test
    void cancellingProjectionsEncloseExactBinaryDotProducts() {
        for(double x:new double[]{1e6,1e12,1e16}) for(double sign:new double[]{-1,1}) {
            double y=-.75*x-Math.ulp(.75*x);
            BigDecimal value=exact(x).multiply(exact(.6)).add(exact(y).multiply(exact(.8))).multiply(exact(sign));
            double lo=ProjectedCapsuleBound.dotLower(x,y,0,.6*sign,.8*sign,0);
            double hi=ProjectedCapsuleBound.dotUpper(x,y,0,.6*sign,.8*sign,0);
            assertTrue(exact(lo).compareTo(value)<=0,"Lower bound excludes exact dot product");
            assertTrue(exact(hi).compareTo(value)>=0,"Upper bound excludes exact dot product");
        }
    }

    @Test
    void nonUnitNormalsUseAnOutwardRadiusProjection() {
        for(double[] n:new double[][]{{.6,.8,0},{3,4,0},{1e-6,-2e-6,3e-6}}) {
            double upper=ProjectedCapsuleBound.radiusUpper(.1,n[0],n[1],n[2]);
            BigDecimal normSq=exact(n[0]).pow(2).add(exact(n[1]).pow(2)).add(exact(n[2]).pow(2));
            assertTrue(exact(upper).pow(2).compareTo(exact(.1).pow(2).multiply(normSq))>=0);
        }
    }

    @Test
    void affineCertificateDoesNotCrossRootWhenLargeProductsCancel() {
        double x=1e12,y0=-.75*x+1,y1=-.75*x-1;
        double r=ProjectedCapsuleBound.radiusUpper(.5,.6,.8,0);
        double end=ProjectedCapsuleBound.pairEnd(0,1,r,.6,.8,0,
                x,y0,0,x,y1,0,0,0,0,0,0,0);
        assertTrue(end>0 && end<1);
        BigDecimal start=exact(x).multiply(exact(.6)).add(exact(y0).multiply(exact(.8)));
        BigDecimal speed=exact(y1).subtract(exact(y0)).multiply(exact(.8));
        BigDecimal atEnd=start.add(exact(end).multiply(speed));
        assertTrue(atEnd.compareTo(exact(r))>0,"Certificate crossed exact affine root");
    }

    @Test
    void bothCapsuleEndpointsAndEveryTriangleVertexConstrainTheInterval() {
        for(int cap=0;cap<2;cap++) for(int vertex=0;vertex<3;vertex++) {
            double[] p0={0,0,2,0,0,2},p1=p0.clone();
            double[] q0=new double[9],q1=new double[9];
            // Every combination has the same known gap initially. The selected
            // endpoint/vertex pair reaches radius at 1/4 while the rest stay apart.
            p1[cap*3+2]=1;
            q1[vertex*3+2]=3;
            double end=ProjectedCapsuleBound.separatedUntil(0,1,1,0,0,1,
                    p0[0],p0[1],p0[2],p0[3],p0[4],p0[5],p1[0],p1[1],p1[2],p1[3],p1[4],p1[5],
                    q0[0],q0[1],q0[2],q0[3],q0[4],q0[5],q0[6],q0[7],q0[8],
                    q1[0],q1[1],q1[2],q1[3],q1[4],q1[5],q1[6],q1[7],q1[8]);
            assertTrue(end>0 && end<=.25,"Missed pair: endpoint="+cap+", vertex="+vertex);
        }
    }

    @Test
    void separatedEndpointsCertifyTheWholeAffineIntervalDespiteCancellation() {
        for (double x : new double[]{1e6, 1e12}) {
            double y0 = -.75*x + 2, y1 = -.75*x + 1.5;
            double radius = ProjectedCapsuleBound.radiusUpper(.5,.6,.8,0);
            double end = ProjectedCapsuleBound.pairEnd(0,1,radius,.6,.8,0,
                    x,y0,0,x,y1,0,0,0,0,0,0,0);
            assertEquals(1, end);
            BigDecimal start = exact(x).multiply(exact(.6)).add(exact(y0).multiply(exact(.8)));
            BigDecimal finish = exact(x).multiply(exact(.6)).add(exact(y1).multiply(exact(.8)));
            assertTrue(start.min(finish).compareTo(exact(radius)) > 0,
                    "Every affine interpolation must retain a positive exact gap");
        }
    }

    @Test
    void invalidDirectionCannotCertifyAnAdvancement() {
        double end=ProjectedCapsuleBound.separatedUntil(0,1,1,1,0,0,
                -2,0,2,2,0,2,-2,0,0,2,0,0,
                0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0);
        assertEquals(0,end);
    }

    @Test
    void subintervalCertificatesStayBelowExactAffineProjections() {
        var random = new Random(7351);
        int advances = 0;
        for (int i = 0; i < 1024; i++) {
            double translation = i % 3 == 0 ? 1e12 : i % 3 == 1 ? 1e6 : 0;
            double[] n = {.6, .8, 0};
            double[] p0 = {translation + random.nextDouble()*4, -translation + random.nextDouble()*4, 0};
            double[] p1 = {p0[0] + random.nextDouble()*2-1, p0[1] + random.nextDouble()*2-1, 0};
            double[] q0 = {p0[0] - .6*(.1+random.nextDouble()*3), p0[1] - .8*(.1+random.nextDouble()*3), 0};
            double[] q1 = {q0[0] + random.nextDouble()*3-1, q0[1] + random.nextDouble()*3-1, 0};
            for (int j = 0; j < i % 3; j++) {
                rotate(n); rotate(p0); rotate(p1); rotate(q0); rotate(q1);
            }
            double t = random.nextDouble()*.8, limit = t + (1-t)*random.nextDouble();
            double r = ProjectedCapsuleBound.radiusUpper(.08,n[0],n[1],n[2]);
            double end = ProjectedCapsuleBound.pairEnd(t,limit,r,n[0],n[1],n[2],
                    p0[0],p0[1],p0[2],p1[0],p1[1],p1[2],
                    q0[0],q0[1],q0[2],q1[0],q1[1],q1[2]);
            assertTrue(end >= t && end <= limit);
            if (end > t) {
                advances++;
                BigDecimal g0 = projection(p0,q0,n), g1 = projection(p1,q1,n);
                for (double at : new double[]{t,end}) {
                    BigDecimal gap = g0.multiply(BigDecimal.ONE.subtract(exact(at))).add(g1.multiply(exact(at)));
                    assertTrue(gap.compareTo(exact(r)) > 0, "False separation at case " + i);
                }
            }
        }
        assertTrue(advances > 256, "Corpus must exercise successful certificates");
    }

    private static BigDecimal projection(double[] p,double[] q,double[] n) {
        BigDecimal result = BigDecimal.ZERO;
        for (int j=0;j<3;j++) result=result.add(exact(p[j]).subtract(exact(q[j])).multiply(exact(n[j])));
        return result;
    }

    @Test
    void supportIntervalsEncloseEveryExactEndpointPair() {
        var random=new Random(2827);int successes=0;
        for(int i=0;i<1024;i++) {
            double offset=i%3==0?1e12:i%3==1?1e6:0;
            double[] n={.6,.8,0};double[][] p=new double[8][3];
            for(int time=0;time<2;time++) for(int vertex=0;vertex<4;vertex++) {
                int at=time*4+vertex;
                p[at]=new double[]{offset+random.nextDouble()*.2,-offset+random.nextDouble()*.2,random.nextDouble()};
                if(vertex<2){p[at][0]+=.6*.5;p[at][1]+=.8*.5;}
                if(i%2==0 && time==1 && vertex==0){p[at][0]-=.6;p[at][1]-=.8;}
            }
            for(int j=0;j<i%3;j++){rotate(n);for(double[] v:p)rotate(v);}
            boolean separated=ProjectedCapsuleBound.segmentsSeparatedWhole(.08,n[0],n[1],n[2],
                    p[0][0],p[0][1],p[0][2],p[1][0],p[1][1],p[1][2],
                    p[4][0],p[4][1],p[4][2],p[5][0],p[5][1],p[5][2],
                    p[2][0],p[2][1],p[2][2],p[3][0],p[3][1],p[3][2],
                    p[6][0],p[6][1],p[6][2],p[7][0],p[7][1],p[7][2]);
            if(separated) {
                successes++;
                BigDecimal r=exact(ProjectedCapsuleBound.radiusUpper(.08,n[0],n[1],n[2]));
                for(int time=0;time<2;time++)for(int a=0;a<2;a++)for(int b=2;b<4;b++)
                    assertTrue(projection(p[time*4+a],p[time*4+b],n).compareTo(r)>0,"False support separation at "+i);
            } else if(i%2==0) {
                assertTrue(projection(p[4],p[6],n).signum()<0,"Corpus must cross the cached plane");
            }
        }
        assertTrue(successes>400,"Exercise successful support certificates as well as crossings");
    }

    private static void rotate(double[] v) {
        double x=v[0];v[0]=v[1];v[1]=v[2];v[2]=x;
    }

    @Test
    void boxCertificatesEncloseExactDistanceAtCornersAndLargeTranslations() {
        var random=new Random(4711);
        int separated=0;
        for(int i=0;i<1024;i++) {
            double offset=i%3==0?1e12:i%3==1?1e6:0;
            double[] p=new double[6],q=new double[6];
            for(int axis=0;axis<3;axis++) {
                p[axis]=offset+random.nextDouble();p[axis+3]=p[axis]+random.nextDouble()*.2;
                q[axis]=p[axis+3]+random.nextDouble()*.2-.05;q[axis+3]=q[axis]+random.nextDouble()*.2;
            }
            double radius=i%2==0?.08:.2;
            if(ProjectedCapsuleBound.boxesSeparated(radius,p[0],p[1],p[2],p[3],p[4],p[5],q[0],q[1],q[2],q[3],q[4],q[5])) {
                separated++;
                BigDecimal squared=BigDecimal.ZERO;
                for(int axis=0;axis<3;axis++) {
                    BigDecimal gap=exact(q[axis]).subtract(exact(p[axis+3]))
                            .max(exact(p[axis]).subtract(exact(q[axis+3]))).max(BigDecimal.ZERO);
                    squared=squared.add(gap.pow(2));
                }
                assertTrue(squared.compareTo(exact(radius).pow(2))>0,"False box separation at case "+i);
            }
        }
        assertTrue(separated>256);
        assertFalse(ProjectedCapsuleBound.boxesSeparated(.1,0,0,0,0,0,0,.1,0,0,.1,0,0),"Touching boxes are not separated");
        assertTrue(ProjectedCapsuleBound.boxesSeparated(1,1e200,0,0,1e200,0,0,-1e200,0,0,-1e200,0,0),"Saturated lower bound still proves a very large finite gap");
        assertFalse(ProjectedCapsuleBound.boxesSeparated(1e200,0,0,0,0,0,0,1e200,0,0,1e200,0,0),"Overflowing radius must not certify separation");
    }

    @Test
    void diagonalSweptBoxFilterKeepsContactsAndCrossings() {
        var workspace=new ContinuousCapsuleWorkspace();var result=new ContinuousCapsuleResult();
        long before=workspace.pathBoxDistance;
        ContinuousCapsuleQuery.queryContinuous(.06,.06,-.001,.06,.06,.001,.06,.06,-.001,.06,.06,.001,.08,
                0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,workspace,result);
        assertEquals(QueryStatus.SEPARATED,result.status);assertTrue(result.reusableSeparation);
        assertEquals(before+1,workspace.pathBoxDistance,"Extended capsule corner must use the box certificate");
        assertEquals(0,result.iterations,"Corner gap should be proven before distance evaluation");
        ContinuousCapsuleQuery.queryContinuous(.04,.04,0,.04,.04,0,.04,.04,0,.04,.04,0,.08,
                0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,workspace,result);
        assertEquals(QueryStatus.CONTACT,result.status);
        ContinuousCapsuleQuery.queryContinuous(.2,.2,0,.2,.2,0,-.2,-.2,0,-.2,-.2,0,.08,
                0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,workspace,result);
        assertEquals(QueryStatus.CONTACT,result.status,"Disjoint endpoint positions still cross during the sweep");
    }
}
