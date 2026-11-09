package dev.archetype.vfx.core;

import org.junit.jupiter.api.Test;
import java.lang.management.ManagementFactory;

import static org.junit.jupiter.api.Assertions.*;

class AerodynamicShockwaveSolverTest {

    @Test
    void machNumberAndConeAngleProgressAccurately() {
        var solver = new AerodynamicShockwaveSolver();
        solver.configureMedium(343.0, 1.225, 2.26e-4);

        // 1. Subsonic: M = 0.5 (v = 171.5 m/s)
        solver.update(0, 0, 0, 0, 0, 171.5);
        assertEquals(0.5, solver.machNumber(), 1e-4);
        assertFalse(solver.isSupersonic());
        assertFalse(solver.isHypersonic());
        assertEquals(0.0, solver.coneRadiusAt(10.0), 0.0);

        // 2. Transonic boundary: M = 1.0 (v = 343.0 m/s)
        solver.update(0, 0, 0, 0, 0, 343.0);
        assertEquals(1.0, solver.machNumber(), 1e-4);
        assertFalse(Double.isNaN(solver.machAngle()));

        // 3. Supersonic: M = 2.0 (v = 686.0 m/s) -> mu = asin(0.5) = 30 degrees = pi / 6
        solver.update(0, 0, 0, 0, 0, 686.0);
        assertEquals(2.0, solver.machNumber(), 1e-4);
        assertTrue(solver.isSupersonic());
        assertFalse(solver.isHypersonic());
        assertEquals(Math.PI / 6.0, solver.machAngle(), 1e-4, "Mach angle at M=2 must be 30 deg");

        // Cone radius at q = 10 m behind: R = 10 * tan(30 deg) = 10 / sqrt(3) ~ 5.7735 m
        double expectedRadius = 10.0 / Math.sqrt(3.0);
        assertEquals(expectedRadius, solver.coneRadiusAt(10.0), 1e-4);

        // 4. Hypersonic: M = 5.0 (v = 1715.0 m/s)
        solver.update(0, 0, 0, 0, 0, 1715.0);
        assertEquals(5.0, solver.machNumber(), 1e-4);
        assertTrue(solver.isHypersonic());
        assertEquals(Math.asin(0.2), solver.machAngle(), 1e-4);
    }

    @Test
    void machConeOrientationExpandsBehindProjectileWithPositiveCoordinateSign() {
        var solver = new AerodynamicShockwaveSolver();
        solver.configureMedium(343.0, 1.225, 2.26e-4);
        // Projectile at (0, 0, 50) flying in +Z direction at M = 2 (vel = (0, 0, 686))
        solver.update(0, 0, 50.0, 0, 0, 686.0);

        // 1. Far ahead at (0, 0, 80) -> unperturbed ambient density
        double rhoAhead = solver.sampleDensity(0, 0, 80.0);
        assertEquals(1.225, rhoAhead, 1e-4, "Air far ahead of projectile must remain at ambient density");

        // 2. Behind projectile at q = 10 m (z = 40.0):
        // Cone radius at q = 10 is R = 10 / sqrt(3) ~ 5.7735 m
        double rCone = solver.coneRadiusAt(10.0);

        // Point exactly on the cone surface at (rCone, 0, 40)
        double rhoOnCone = solver.sampleDensity(rCone, 0, 40.0);
        assertTrue(rhoOnCone > 1.225 + 0.5, "Density on the Mach cone shell must show strong shock compression");

        // Point far outside the cone at (rCone + 10, 0, 40) -> ambient density
        double rhoFarOutside = solver.sampleDensity(rCone + 10.0, 0, 40.0);
        assertEquals(1.225, rhoFarOutside, 1e-3);
    }

    @Test
    void schlierenDistortionGradientInvertsAcrossShockThickness() {
        var solver = new AerodynamicShockwaveSolver();
        solver.configureMedium(343.0, 1.225, 2.26e-4);
        solver.configureShockwave(0.2, 2.0, 0.05, 0.2);
        // Projectile at (0, 0, 0) flying in +Z at M = 2
        solver.update(0, 0, 0, 0, 0, 686.0);

        double q = 6.0;
        double z = -q; // 6 m behind projectile
        double rCone = solver.coneRadiusAt(q);

        double[] outOutside = new double[3];
        double[] outInside = new double[3];

        // Query just outside the cone surface (r = rCone + 0.1)
        solver.sampleOpticalDistortion(rCone + 0.1, 0, z, outOutside);

        // Query just inside the cone surface (r = rCone - 0.1)
        solver.sampleOpticalDistortion(rCone - 0.1, 0, z, outInside);

        // The radial X component must flip signs across the center of the shock shell
        assertTrue(outOutside[0] < 0.0, "Optical gradient outside the shock shell must point inward towards density peak");
        assertTrue(outInside[0] > 0.0, "Optical gradient inside the shock shell must point outward towards density peak");
    }

    @Test
    void turbulentWakeFieldIsAnalyticallyDivergenceFree() {
        var solver = new AerodynamicShockwaveSolver();
        solver.configureMedium(343.0, 1.225, 2.26e-4);
        solver.configureWake(20.0, 3.0, 0.05, 0.0, 10.0); // pure turbulent vorticity
        solver.update(0, 0, 0, 0, 0, 500.0);

        // Test numerical divergence div(u) = du_x/dx + du_y/dy + du_z/dz at sample points inside the wake
        double testX = 0.8, testY = -0.5, testZ = -5.0; // q = 5.0, rPerp ~ 0.94 < 3.0
        double h = 1e-4;

        double[] uPlusX = new double[3], uMinusX = new double[3];
        double[] uPlusY = new double[3], uMinusY = new double[3];
        double[] uPlusZ = new double[3], uMinusZ = new double[3];

        solver.sampleAirVelocity(testX + h, testY, testZ, 1.0, uPlusX);
        solver.sampleAirVelocity(testX - h, testY, testZ, 1.0, uMinusX);
        double duX_dx = (uPlusX[0] - uMinusX[0]) / (2.0 * h);

        solver.sampleAirVelocity(testX, testY + h, testZ, 1.0, uPlusY);
        solver.sampleAirVelocity(testX, testY - h, testZ, 1.0, uMinusY);
        double duY_dy = (uPlusY[1] - uMinusY[1]) / (2.0 * h);

        solver.sampleAirVelocity(testX, testY, testZ + h, 1.0, uPlusZ);
        solver.sampleAirVelocity(testX, testY, testZ - h, 1.0, uMinusZ);
        double duZ_dz = (uPlusZ[2] - uMinusZ[2]) / (2.0 * h);

        double divergence = duX_dx + duY_dy + duZ_dz;
        assertEquals(0.0, divergence, 5e-3, "Vorticity wake field must be divergence-free (div(u) = 0)");
    }

    @Test
    void transonicDragCurveExhibitsExpectedPeakAndOpposesVelocity() {
        var solver = new AerodynamicShockwaveSolver();
        solver.configureMedium(343.0, 1.225, 2.26e-4);
        solver.configureProjectile(0.1, 200.0);

        double[] drag = new double[3];

        // 1. Subsonic: M = 0.5 (v = 171.5 along +X)
        solver.update(0, 0, 0, 171.5, 0, 0);
        solver.computeAerodynamicDrag(drag);
        assertTrue(drag[0] < 0.0, "Drag must oppose positive X velocity");
        assertEquals(0.0, drag[1], 1e-9);
        assertEquals(0.0, drag[2], 1e-9);
        double subDragMag = Math.abs(drag[0]);

        // 2. Transonic: M = 1.2 (v = 411.6 along +X)
        solver.update(0, 0, 0, 411.6, 0, 0);
        solver.computeAerodynamicDrag(drag);
        double transDragMag = Math.abs(drag[0]);

        assertTrue(transDragMag > subDragMag * 3.0, "Transonic drag rise must produce high resistance");
    }

    @Test
    void negativeTestOutsideWakeReceivesZeroAirVelocity() {
        var solver = new AerodynamicShockwaveSolver();
        solver.configureMedium(343.0, 1.225, 2.26e-4);
        solver.configureWake(15.0, 2.0, 0.1, 0.3, 5.0);
        solver.update(0, 0, 0, 0, 0, 600.0);

        double[] vel = new double[3];

        // 1. Far ahead (z = +10, q = -10)
        solver.sampleAirVelocity(0, 0, 10.0, 0.5, vel);
        assertEquals(0.0, vel[0], 0.0);
        assertEquals(0.0, vel[1], 0.0);
        assertEquals(0.0, vel[2], 0.0);

        // 2. Outside radial wake (r = 10.0, wakeRadius = 2.0)
        solver.sampleAirVelocity(10.0, 0, -5.0, 0.5, vel);
        assertEquals(0.0, vel[0], 0.0);
        assertEquals(0.0, vel[1], 0.0);
        assertEquals(0.0, vel[2], 0.0);

        // 3. Past max wake length (z = -30.0, maxWakeLength = 15.0)
        solver.sampleAirVelocity(0, 0, -30.0, 0.5, vel);
        assertEquals(0.0, vel[0], 0.0);
        assertEquals(0.0, vel[1], 0.0);
        assertEquals(0.0, vel[2], 0.0);
    }

    @Test
    void steadyStateExecutionAllocatesZeroHeapBytes() {
        var solver = new AerodynamicShockwaveSolver();
        solver.configureMedium(343.0, 1.225, 2.26e-4);
        solver.update(0, 0, 0, 0, 0, 700.0);

        double[] distOut = new double[3];
        double[] velOut = new double[3];
        double[] dragOut = new double[3];

        // Warmup
        for (int i = 0; i < 20_000; i++) {
            solver.update(0, 0, (i % 100) * 0.05, 0, 0, 700.0);
            solver.sampleDensity(1.0, 1.0, -2.0);
            solver.sampleOpticalDistortion(1.0, 1.0, -2.0, distOut);
            solver.sampleAirVelocity(0.5, 0.5, -3.0, i * 0.01, velOut);
            solver.computeAerodynamicDrag(dragOut);
        }

        java.lang.management.ThreadMXBean baseBean = ManagementFactory.getThreadMXBean();
        // SKIPPED, not passed, when the JVM cannot report per-thread allocation: a silent return
        // would be read as "zero bytes allocated" when nothing was measured.
        org.junit.jupiter.api.Assumptions.assumeTrue(
                baseBean instanceof com.sun.management.ThreadMXBean,
                "Thread allocation counters are unavailable on this JVM");
        var mxBean = (com.sun.management.ThreadMXBean) baseBean;
        org.junit.jupiter.api.Assumptions.assumeTrue(mxBean.isThreadAllocatedMemorySupported(),
                "Thread allocation counters are unavailable on this JVM");
        if (!mxBean.isThreadAllocatedMemoryEnabled()) mxBean.setThreadAllocatedMemoryEnabled(true);

        long id = Thread.currentThread().threadId();
        mxBean.getThreadAllocatedBytes(id); // Initialize the measurement path before its baseline.
        long bytesBefore = mxBean.getThreadAllocatedBytes(id);
        for (int i = 0; i < 100; i++) {
            solver.update(0, 0, i * 0.05, 0, 0, 700.0);
            double rho = solver.sampleDensity(1.5, 0.8, -3.5);
            solver.sampleOpticalDistortion(1.5, 0.8, -3.5, distOut);
            solver.sampleAirVelocity(0.8, -0.4, -4.0, i * 0.005, velOut);
            solver.computeAerodynamicDrag(dragOut);
        }
        long bytesAfter = mxBean.getThreadAllocatedBytes(id);

        assertEquals(0L, bytesAfter - bytesBefore, "Steady-state aerodynamic sampling must allocate 0 heap bytes");
    }
}
