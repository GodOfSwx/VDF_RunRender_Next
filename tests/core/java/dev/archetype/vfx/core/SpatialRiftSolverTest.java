package dev.archetype.vfx.core;

import org.junit.jupiter.api.Test;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;

import static org.junit.jupiter.api.Assertions.*;

class SpatialRiftSolverTest {

    @Test
    void pointOnRiftAxisProducesZeroAccelerationWithoutSingularity() {
        var solver = new SpatialRiftSolver(32);
        double[] curve = new double[]{
                -5, 0, 0,
                0, 0, 0,
                5, 0, 0
        };
        solver.configure(curve, 3, 0, 1, 0, 0.5, 0.2, 0.6, 1.0, 3.0, 50.0, 10.0, 80.0);
        solver.setTime(0.4); // HOLDING phase: full opening

        double[] out = new double[3];

        // 1. Exactly on the central axis
        solver.sampleAcceleration(0, 0, 0, out);
        assertFalse(Double.isNaN(out[0]));
        assertFalse(Double.isNaN(out[1]));
        assertFalse(Double.isNaN(out[2]));
        assertFalse(Double.isInfinite(out[0]));
        assertFalse(Double.isInfinite(out[1]));
        assertFalse(Double.isInfinite(out[2]));
        assertEquals(0.0, out[0], 1e-9, "Radial suction on-axis must cancel out symmetrically");
        assertEquals(0.0, out[1], 1e-9);
        assertEquals(0.0, out[2], 1e-9);

        // 2. Extremely close to the axis (epsilon scale)
        solver.sampleAcceleration(1e-8, 1e-8, 0, out);
        assertTrue(Double.isFinite(out[0]));
        assertTrue(Double.isFinite(out[1]));
        assertTrue(Double.isFinite(out[2]));
    }

    @Test
    void meshNormalsStayUnitLengthAlongCurvedTrajectory() {
        var solver = new SpatialRiftSolver(64);
        int n = 20;
        double[] curve = new double[n * 3];
        // S-curve in 3D
        for (int i = 0; i < n; i++) {
            double t = (double) i / (n - 1) * Math.PI * 2.0;
            curve[i * 3] = t * 2.0 - Math.PI * 2.0;
            curve[i * 3 + 1] = Math.sin(t) * 2.0;
            curve[i * 3 + 2] = Math.cos(t) * 1.5;
        }

        solver.configure(curve, n, 0, 1, 0, 0.8, 0.3, 0.7, 1.2, 4.0, 40.0, 15.0, 100.0);
        solver.setTime(0.5);

        float[] positions = solver.meshPositions();
        float[] normals = solver.meshNormals();

        assertEquals(n * 2, solver.activeVertexCount());
        assertEquals((n - 1) * 6, solver.activeIndexCount());

        // Verify normal finite bounds
        for (int i = 0; i < n * 2; i++) {
            float nx = normals[i * 3];
            float ny = normals[i * 3 + 1];
            float nz = normals[i * 3 + 2];
            float len = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
            assertEquals(1.0f, len, 1e-4f, "Mesh normal must remain unit length");
        }
    }

    @Test
    void boundaryTaperingGuaranteesZeroWidthAtEndpoints() {
        var solver = new SpatialRiftSolver(16);
        double[] curve = new double[]{
                -3, 1, 0,
                0, 2, 1,
                3, 1, 0
        };
        solver.configure(curve, 3, 0, 1, 0, 1.0, 0.2, 0.8, 1.0, 4.0, 30.0, 0.0, 50.0);
        solver.setTime(0.5); // Peak hold

        float[] pos = solver.meshPositions();

        // Sample 0: Top and Bottom vertices must coincide at curve endpoint
        int top0 = 0 * 3;
        int bot0 = 1 * 3;
        assertEquals(pos[top0], pos[bot0], 1e-5f);
        assertEquals(pos[top0 + 1], pos[bot0 + 1], 1e-5f);
        assertEquals(pos[top0 + 2], pos[bot0 + 2], 1e-5f);

        // Sample 2 (end): Top and Bottom vertices must coincide at curve endpoint
        int top2 = 4 * 3;
        int bot2 = 5 * 3;
        assertEquals(pos[top2], pos[bot2], 1e-5f);
        assertEquals(pos[top2 + 1], pos[bot2 + 1], 1e-5f);
        assertEquals(pos[top2 + 2], pos[bot2 + 2], 1e-5f);

        // Center sample 1: must be separated by 2 * maxWidth
        int top1 = 2 * 3;
        int bot1 = 3 * 3;
        double dx = pos[top1] - pos[bot1];
        double dy = pos[top1 + 1] - pos[bot1 + 1];
        double dz = pos[top1 + 2] - pos[bot1 + 2];
        double width = Math.sqrt(dx * dx + dy * dy + dz * dz);
        assertEquals(2.0, width, 0.05, "Center of rift must open to full width 2 * maxWidth");
    }

    @Test
    void lifecyclePhasesTransitionContinuously() {
        var solver = new SpatialRiftSolver(16);
        double[] curve = new double[]{
                -2, 0, 0,
                0, 0, 0,
                2, 0, 0
        };
        solver.configure(curve, 3, 0, 1, 0, 0.5, 0.2, 0.6, 1.0, 3.0, 50.0, 10.0, 80.0);

        // At t = 0: CLOSED, width = 0
        solver.setTime(0.0);
        assertEquals(SpatialRiftSolver.Phase.CLOSED, solver.currentPhase());
        assertEquals(0.0, solver.currentOpeningRatio(), 1e-9);

        // During OPENING: ratio increases smoothly
        solver.setTime(0.1);
        assertEquals(SpatialRiftSolver.Phase.OPENING, solver.currentPhase());
        assertTrue(solver.currentOpeningRatio() > 0.0 && solver.currentOpeningRatio() < 1.2);

        // During HOLDING: ratio stays near 1.0
        solver.setTime(0.4);
        assertEquals(SpatialRiftSolver.Phase.HOLDING, solver.currentPhase());
        assertTrue(Math.abs(solver.currentOpeningRatio() - 1.0) < 0.05);

        // During COLLAPSING: ratio rapidly drops
        solver.setTime(0.8);
        assertEquals(SpatialRiftSolver.Phase.COLLAPSING, solver.currentPhase());
        assertTrue(solver.currentOpeningRatio() < 1.0 && solver.currentOpeningRatio() > 0.0);

        // At total time: CLOSED
        solver.setTime(1.0);
        assertEquals(SpatialRiftSolver.Phase.CLOSED, solver.currentPhase());
        assertEquals(0.0, solver.currentOpeningRatio(), 1e-9);

        // After total time: Blast is active, opening ratio is 0
        solver.setTime(1.05);
        assertEquals(SpatialRiftSolver.Phase.CLOSED, solver.currentPhase());
        assertEquals(0.0, solver.currentOpeningRatio(), 1e-9);
        assertTrue(solver.blastIntensity() > 0.0, "Blast should trigger right after collapse");
    }

    @Test
    void suctionAttractsInwardAndBlastPushesOutward() {
        var solver = new SpatialRiftSolver(16);
        double[] curve = new double[]{
                -2, 0, 0,
                0, 0, 0,
                2, 0, 0
        };
        solver.configure(curve, 3, 0, 1, 0, 0.5, 0.2, 0.6, 1.0, 3.0, 50.0, 0.0, 80.0);

        double[] out = new double[3];

        // 1. Suction during OPEN phase: point at (0, 1, 0) relative to axis at (0, 0, 0)
        solver.setTime(0.4);
        solver.sampleAcceleration(0, 1.0, 0, out);
        assertTrue(out[1] < 0.0, "Suction must pull inward towards y = 0");

        // 2. Blast during post-collapse window: point at (0, 1, 0)
        solver.setTime(1.02);
        solver.sampleAcceleration(0, 1.0, 0, out);
        assertTrue(out[1] > 0.0, "Blast must push outward away from y = 0");
    }

    @Test
    void pointOutsideSuctionRadiusReceivesZeroAcceleration() {
        var solver = new SpatialRiftSolver(16);
        double[] curve = new double[]{
                -2, 0, 0,
                0, 0, 0,
                2, 0, 0
        };
        solver.configure(curve, 3, 0, 1, 0, 0.5, 0.2, 0.6, 1.0, 2.0, 50.0, 10.0, 80.0);
        solver.setTime(0.4);

        double[] out = new double[3];
        // Query at distance 10.0 (suctionRadius is 2.0)
        solver.sampleAcceleration(0, 10.0, 0, out);
        assertEquals(0.0, out[0], 0.0);
        assertEquals(0.0, out[1], 0.0);
        assertEquals(0.0, out[2], 0.0);
    }

    @Test
    void steadyStateExecutionAllocatesZeroHeapBytes() {
        var solver = new SpatialRiftSolver(32);
        double[] curve = new double[]{
                -3, 0, 0,
                0, 1, 0,
                3, 0, 0
        };
        solver.configure(curve, 3, 0, 0, 1, 0.5, 0.2, 0.6, 1.0, 3.0, 50.0, 10.0, 80.0);

        double[] accOut = new double[3];
        double[] distOut = new double[3];

        // Warmup
        for (int i = 0; i < 20_000; i++) {
            solver.setTime((i % 200) * 0.006);
            solver.sampleAcceleration(0.5, 0.5, 0.2, accOut);
            solver.sampleDistortion(0.5, 0.5, 0.2, distOut);
        }

        java.lang.management.ThreadMXBean baseBean = ManagementFactory.getThreadMXBean();
        // SKIPPED, not passed, when the JVM cannot report per-thread allocation.
        org.junit.jupiter.api.Assumptions.assumeTrue(
                baseBean instanceof com.sun.management.ThreadMXBean,
                "Thread allocation counters are unavailable on this JVM");
        var mxBean = (com.sun.management.ThreadMXBean) baseBean;
        org.junit.jupiter.api.Assumptions.assumeTrue(mxBean.isThreadAllocatedMemorySupported(),
                "Thread allocation counters are unavailable on this JVM");
        if (!mxBean.isThreadAllocatedMemoryEnabled()) mxBean.setThreadAllocatedMemoryEnabled(true);

        long id = Thread.currentThread().threadId();
        mxBean.getThreadAllocatedBytes(id);
        solver.setTime(0.25); // Measure active sampling, not an already expired rift.
        long bytesBefore = mxBean.getThreadAllocatedBytes(id);
        for (int i = 0; i < 100; i++) {
            solver.step(0.005);
            solver.sampleAcceleration(0.2, 0.8, -0.3, accOut);
            solver.sampleDistortion(0.2, 0.8, -0.3, distOut);
            float[] meshPos = solver.meshPositions();
            float v0 = meshPos[0];
        }
        long bytesAfter = mxBean.getThreadAllocatedBytes(id);

        assertEquals(0L, bytesAfter - bytesBefore, "Steady-state spatial rift tick and sampling must allocate 0 heap bytes");
    }
}
