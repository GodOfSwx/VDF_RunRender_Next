package dev.archetype.vfx.core;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RiftAerodynamicsRegressionTest {
    private static SpatialRiftSolver rift(int count) {
        var s = new SpatialRiftSolver(Math.max(2, count));
        double[] p = new double[count * 3];
        for (int i = 0; i < count; i++) p[i * 3] = -2.0 + 4.0 * i / (count - 1);
        s.configure(p, count, 0, 1, 0, .5, .2, .6, 1, 3, 50, 10, 80);
        return s;
    }

    private static double opening(SpatialRiftSolver s, double t) {
        s.setTime(t); return s.currentOpeningRatio();
    }

    @Test void openingAndItsVelocityMatchOnBothSidesOfEveryPhaseBoundary() {
        var s = rift(3);
        double h = 1e-7;
        for (double t : new double[]{0, .2, .6, 1}) {
            double left = opening(s, t - h), at = opening(s, t), right = opening(s, t + h);
            assertEquals(left, at, 1e-7, "left value at " + t);
            assertEquals(right, at, 1e-7, "right value at " + t);
            double dl = (left - opening(s, t - 2 * h)) / h;
            double dr = (opening(s, t + 2 * h) - right) / h;
            assertEquals(dl, dr, 3e-4, "velocity at " + t);
        }
        for (int i = 0; i <= 2000; i++) {
            assertTrue(opening(s, i / 2000.0) >= 0);
        }
    }

    @Test void zeroHoldDurationIsSupportedButInstantaneousCollapseIsRejected() {
        var s = new SpatialRiftSolver(3);
        double[] p = {-2, 0, 0, 0, 0, 0, 2, 0, 0};
        s.configure(p, 3, 0, 1, 0, .5, .2, .2, 1, 3, 50, 10, 80);
        assertEquals(opening(s, .2 - 1e-6), opening(s, .2 + 1e-6), 1e-8);
        assertThrows(IllegalArgumentException.class, () -> s.configure(p, 3, 0, 1, 0, .5, .2, .6, .6, 3, 50, 10, 80));
    }

    @Test void twoPointCutsGainInteriorAreaAndTrianglesAgreeWithNormals() {
        var s = rift(2);
        s.setTime(.4);
        assertEquals(3, s.sampleCount());
        float[] p = s.meshPositions(), n = s.meshNormals();
        int[] indices = s.meshIndices();
        double totalArea = 0;
        for (int i = 0; i < s.activeIndexCount(); i += 3) {
            int a = indices[i] * 3, b = indices[i + 1] * 3, c = indices[i + 2] * 3;
            double ux = p[b] - p[a], uy = p[b + 1] - p[a + 1], uz = p[b + 2] - p[a + 2];
            double vx = p[c] - p[a], vy = p[c + 1] - p[a + 1], vz = p[c + 2] - p[a + 2];
            double nx = uy * vz - uz * vy, ny = uz * vx - ux * vz, nz = ux * vy - uy * vx;
            double area = Math.hypot(Math.hypot(nx, ny), nz);
            totalArea += area;
            if (area > 1e-8) for (int v : new int[]{a, b, c}) {
                assertTrue(nx * n[v] + ny * n[v + 1] + nz * n[v + 2] > 0, "winding must face stored normal");
            }
        }
        assertTrue(totalArea > .5);
    }

    @Test void distortionDoesNotDevelopHolesWhenTheSameStraightCutIsResampled() {
        var sparse = rift(3); var dense = rift(17);
        sparse.setTime(.4); dense.setTime(.4);
        double[] a = new double[3], b = new double[3];
        for (int i = 1; i < 40; i++) {
            double x = -2 + .1 * i;
            sparse.sampleDistortion(x, .2, .05, a);
            dense.sampleDistortion(x, .2, .05, b);
            assertArrayEquals(a, b, 1e-12);
            assertTrue(Math.hypot(Math.hypot(a[0], a[1]), a[2]) > 0);
        }
    }

    @Test void riftFieldRotatesAndTranslatesWithItsAuthoredCurve() {
        var a = rift(3); a.setTime(.4);
        var b = new SpatialRiftSolver(3);
        b.configure(new double[]{1e6,1e6-2,1e6, 1e6,1e6,1e6, 1e6,1e6+2,1e6},3,0,0,1,.5,.2,.6,1,3,50,10,80);
        b.setTime(.4);
        double[] x = new double[3], y = new double[3];
        a.sampleAcceleration(.3,.7,.2,x);
        b.sampleAcceleration(1e6+.2,1e6+.3,1e6+.7,y);
        assertArrayEquals(new double[]{x[2],x[0],x[1]},y,1e-7);
    }

    @Test void densityAndFullGradientAgreeAcrossRegimesAndSupportBoundaries() {
        var s = new AerodynamicShockwaveSolver();
        s.configureShockwave(.2, 2, .05, .3);
        double[] g = new double[3], optical = new double[3];
        for (double mach : new double[]{0,.3,.9,.999999,1.000001,1.1,1.2,2,5}) {
            s.update(0,0,0,0,0,343*mach);
            for (double q : new double[]{-.3,-.2,-.01,0,.01,.15,.3,6,21,24.9,25,26}) {
                double r = q > 1 && mach >= 1.2 ? s.coneRadiusAt(q)+.1 : .15;
                s.sampleDensityGradient(r,.07,-q,g);
                s.sampleOpticalDistortion(r,.07,-q,optical);
                double[] p = {r,.07,-q};
                for (int axis=0;axis<3;axis++) {
                    double h=1e-5;
                    p[axis]+=h; double plus=s.sampleDensity(p[0],p[1],p[2]);
                    p[axis]-=2*h; double minus=s.sampleDensity(p[0],p[1],p[2]); p[axis]+=h;
                    double numeric=(plus-minus)/(2*h);
                    assertEquals(numeric,g[axis],2e-5*(1+Math.abs(numeric)),"M="+mach+" q="+q+" axis="+axis);
                    assertEquals(2.26e-4*g[axis],optical[axis],1e-12);
                }
            }
        }
    }

    @Test void sonicTransitionDoesNotPopAtMachOne() {
        var s = new AerodynamicShockwaveSolver();
        s.update(0,0,0,0,0,343*(1-1e-6));
        double a = s.sampleDensity(.1,0,-1);
        s.update(0,0,0,0,0,343*(1+1e-6));
        assertEquals(a,s.sampleDensity(.1,0,-1),2e-6);
    }

    @Test void densityGradientRotatesAndSurvivesLargeWorldTranslations() {
        var a = new AerodynamicShockwaveSolver(); var b = new AerodynamicShockwaveSolver();
        a.update(0,0,0,0,0,686);
        b.update(1e6,1e6,1e6,686,0,0);
        double r=a.coneRadiusAt(6)+.1;
        double[] x=new double[3], y=new double[3];
        a.sampleDensityGradient(r,.07,-6,x);
        b.sampleDensityGradient(1e6-6,1e6+r,1e6+.07,y);
        assertArrayEquals(new double[]{x[2],x[0],x[1]},y,1e-7);
        assertEquals(a.sampleDensity(r,.07,-6),b.sampleDensity(1e6-6,1e6+r,1e6+.07),1e-8);
    }

    @Test void verticalCutWithParallelBladeSeedUsesFiniteOrthonormalFallback() {
        var s = new SpatialRiftSolver(2);
        s.configure(new double[]{0,-2,0,0,2,0},2,0,1,0,.5,.2,.6,1,3,50,10,80);
        s.setTime(.4);
        float[] p=s.meshPositions(),n=s.meshNormals();
        double dx=p[6]-p[9],dy=p[7]-p[10],dz=p[8]-p[11];
        assertTrue(Math.hypot(Math.hypot(dx,dy),dz)>.5);
        assertEquals(0,dy,0);
        assertEquals(0,dx*n[6]+dy*n[7]+dz*n[8],1e-6);
        assertEquals(0,n[7],1e-6);
        assertEquals(1,Math.hypot(Math.hypot(n[6],n[7]),n[8]),1e-6);
    }

    @Test void completeWakeRemainsSolenoidalWithEntrainmentAndTightSpeedLimit() {
        var s = new AerodynamicShockwaveSolver();
        double[] plus = new double[3], minus = new double[3];
        for (double limit : new double[]{150,1}) {
            s.configureProjectile(.05,limit);
            for (double[] direction : new double[][]{{0,0,1},{0,1,0},{1,0,0},{.6,0,.8}}) {
                s.update(0,0,0,500*direction[0],500*direction[1],500*direction[2]);
                for (double q : new double[]{.001,.4,5,12,24.99}) {
                    // Orthogonal offset to the flight axis, avoiding any coordinate-specific case.
                    double[] p = { -q*direction[0]+.8*direction[2], -q*direction[1]+.1*direction[2], -q*direction[2]-.8*direction[0] };
                    double div=0,h=1e-5;
                    for (int axis=0;axis<3;axis++) {
                        p[axis]+=h; s.sampleAirVelocity(p[0],p[1],p[2],1,plus);
                        p[axis]-=2*h; s.sampleAirVelocity(p[0],p[1],p[2],1,minus); p[axis]+=h;
                        div+=(plus[axis]-minus[axis])/(2*h);
                    }
                    assertEquals(0,div,2e-5,"limit="+limit+" q="+q);
                    s.sampleAirVelocity(p[0],p[1],p[2],1,plus);
                    assertTrue(Math.hypot(Math.hypot(plus[0],plus[1]),plus[2])<=limit+1e-10);
                }
            }
        }
    }

    @Test void wakeClosesSmoothlyAndReturnsExactlyZeroOutsideEveryBoundary() {
        var s = new AerodynamicShockwaveSolver(); s.update(0,0,0,0,0,500);
        double[] v = new double[3];
        for (double z : new double[]{0,-25,-25.1,1}) {
            s.sampleAirVelocity(.8,.5,z,1,v); assertArrayEquals(new double[3],v,0);
        }
        for (double q : new double[]{1e-7,25-1e-7}) {
            s.sampleAirVelocity(.8,.5,-q,1,v);
            assertTrue(Math.hypot(Math.hypot(v[0],v[1]),v[2])<1e-10);
        }
        s.sampleAirVelocity(2.5-1e-7,0,-5,1,v);
        assertTrue(Math.hypot(Math.hypot(v[0],v[1]),v[2])<1e-10);
    }

    @Test void dragCoefficientHasItsPresetPeakAndMediumChangesRefreshMachState() {
        var s = new AerodynamicShockwaveSolver();
        s.update(0,0,0,411.6,0,0); double peak=s.dragCoefficient();
        s.update(0,0,0,343,0,0); assertTrue(s.dragCoefficient()<peak);
        s.update(0,0,0,343*1.4,0,0); assertTrue(s.dragCoefficient()<peak);
        s.configureMedium(686,1.225,2.26e-4); assertEquals(.7,s.machNumber(),1e-12);
    }

    @Test void invalidInputsCannotPoisonSolverState() {
        var a = new AerodynamicShockwaveSolver();
        assertThrows(IllegalArgumentException.class,()->a.configureMedium(Double.NaN,1.225,2.26e-4));
        assertThrows(IllegalArgumentException.class,()->a.configureWake(20,3,.1,.3,Double.POSITIVE_INFINITY));
        assertThrows(IllegalArgumentException.class,()->a.update(0,0,0,Double.NaN,0,0));
        var r = rift(3);
        assertThrows(IllegalArgumentException.class,()->r.setTime(Double.NaN));
        assertThrows(IllegalArgumentException.class,()->r.configure(new double[9],3,0,1,0,.5,.2,.6,1,3,50,10,80));
        assertEquals(0,new SpatialRiftSolver(2).activeIndexCount());
    }
}
