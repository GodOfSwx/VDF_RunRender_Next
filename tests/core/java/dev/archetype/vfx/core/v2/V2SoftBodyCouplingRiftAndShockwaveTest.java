package dev.archetype.vfx.core.v2;

import dev.archetype.vfx.core.AerodynamicShockwaveSolver;
import dev.archetype.vfx.core.SpatialRiftSolver;
import org.junit.jupiter.api.Test;

import java.lang.management.ManagementFactory;

import static org.junit.jupiter.api.Assertions.*;

class V2SoftBodyCouplingRiftAndShockwaveTest {

    @Test
    void testSpatialRiftSuctionPullsClothAndRodVertices() {
        V2ClothInstance cloth = new V2ClothInstance(64, 64);
        cloth.initGrid(4, 4, 2.0, 2.0, 1.0, true); // Top row pinned

        V2RodInstance rod = new V2RodInstance(16, 16, 4);
        rod.initChain(4, 2.0, 0.5, 0.02, true); // Root pinned

        V2CoupledClothRodInstance coupled = new V2CoupledClothRodInstance(cloth, rod);
        coupled.weld(0, 0);

        SpatialRiftSolver rift = new SpatialRiftSolver(16);
        double[] curve = new double[]{
                -3.0, 5.0, 0.0,
                0.0, 5.0, 0.0,
                3.0, 5.0, 0.0
        };
        rift.configure(curve, 3, 0, 1, 0, 0.8, 0.2, 0.8, 1.2, 10.0, 80.0, 10.0, 100.0);
        rift.setTime(0.4); // Phase: HOLDING

        // Before applying forces, all velocities are 0
        assertEquals(0.0, cloth.mesh.velY[12]); // Bottom unpinned vertex
        assertEquals(0.0, rod.rod.velY[3]);      // Tip unpinned node

        coupled.applyRiftForces(rift, 0.016);

        // Pinned vertex must receive 0 velocity
        assertEquals(0.0, cloth.mesh.velY[0], 0.0, "Pinned cloth vertex must retain 0.0 velocity");
        assertEquals(0.0, rod.rod.velY[0], 0.0, "Pinned rod node must retain 0.0 velocity");

        // Unpinned cloth vertex at (x, y=0, z) pulled towards rift at y=5.0 -> velY > 0
        assertTrue(cloth.mesh.velY[12] > 0.0, "Suction must pull unpinned cloth vertex towards rift");
        assertTrue(rod.rod.velY[3] > 0.0, "Suction must pull unpinned rod node towards rift");
    }

    @Test
    void testSpatialRiftSlicingClothAndRodMesh() {
        V2ClothInstance cloth = new V2ClothInstance(64, 64);
        // Cloth centered at origin on XY plane: [-1, 1] x [-1, 1], z = 0
        cloth.initGrid(5, 5, 2.0, 2.0, 1.0, false);

        V2RodInstance rod = new V2RodInstance(16, 16, 4);
        // Rod hanging down across y from 1.0 to -1.0 at x = 0, z = 0
        rod.initChain(5, 2.0, 0.5, 0.02, false);

        V2CoupledClothRodInstance coupled = new V2CoupledClothRodInstance(cloth, rod);

        SpatialRiftSolver rift = new SpatialRiftSolver(16);
        // Rift horizontally cuts through y = 0 from x = -2.0 to +2.0
        double[] curve = new double[]{
                -2.0, 0.0, 0.0,
                0.0, 0.0, 0.0,
                2.0, 0.0, 0.0
        };
        rift.configure(curve, 3, 0, 1, 0, 0.8, 0.2, 0.8, 1.2, 6.0, 50.0, 0.0, 60.0);
        rift.setTime(0.3); // Opened

        int cuts = coupled.sliceWithRift(rift);
        assertTrue(cuts > 0, "Spatial rift aperture must cut through intersecting cloth and rod");

        // Step simulation after slicing to verify mesh integrity and render buffer updates
        coupled.step(0.016, 2);
        assertTrue(coupled.getClothActiveVertexCount() > 0);
        assertTrue(coupled.getRodActiveVertexCount() > 0);
    }

    @Test
    void testNegativeBoundaryConditionsZeroCorrection() {
        V2ClothInstance cloth = new V2ClothInstance(32, 32);
        cloth.initGrid(3, 3, 1.0, 1.0, 0.5, false);

        V2RodInstance rod = new V2RodInstance(8, 8, 4);
        rod.initChain(3, 1.0, 0.2, 0.02, false);

        V2CoupledClothRodInstance coupled = new V2CoupledClothRodInstance(cloth, rod);

        SpatialRiftSolver rift = new SpatialRiftSolver(8);
        double[] curve = new double[]{ -1, 0, 0, 1, 0, 0 };
        rift.configure(curve, 2, 0, 1, 0, 0.5, 0.1, 0.4, 0.8, 2.0, 30.0, 0.0, 40.0);

        // 1. Closed rift slicing produces exactly 0 cuts
        rift.setTime(0.0); // Ratio == 0
        int cuts = coupled.sliceWithRift(rift);
        assertEquals(0, cuts, "Closed spatial rift must produce 0 cuts");

        // 2. Far away cloth & rod: translate cloth and rod to 1000m away
        for (int i = 0; i < cloth.mesh.vertexCount; i++) {
            cloth.mesh.posX[i] += 1000.0;
        }
        for (int i = 0; i < rod.rod.nodeCount; i++) {
            rod.rod.posX[i] += 1000.0;
        }

        rift.setTime(0.3); // Holding phase
        coupled.applyRiftForces(rift, 0.016);

        // Forces outside suction radius must be exactly 0.0
        for (int i = 0; i < cloth.mesh.vertexCount; i++) {
            assertEquals(0.0, cloth.mesh.velX[i], 0.0, "Far vertex must receive 0 force");
            assertEquals(0.0, cloth.mesh.velY[i], 0.0, "Far vertex must receive 0 force");
            assertEquals(0.0, cloth.mesh.velZ[i], 0.0, "Far vertex must receive 0 force");
        }
    }

    @Test
    void testAerodynamicShockwaveWakeEntrainment() {
        V2ClothInstance cloth = new V2ClothInstance(32, 32);
        cloth.initGrid(3, 3, 1.0, 1.0, 0.5, false);

        V2RodInstance rod = new V2RodInstance(8, 8, 4);
        rod.initChain(3, 1.0, 0.2, 0.02, false);

        V2CoupledClothRodInstance coupled = new V2CoupledClothRodInstance(cloth, rod);

        AerodynamicShockwaveSolver shock = new AerodynamicShockwaveSolver();
        shock.configureMedium(340.0, 1.225, 2.26e-4);
        // Projectile flying along +Z at 850 m/s (Mach 2.5) positioned at (0, 0, 2.0)
        // Cloth and rod are behind it at z ~ 0
        shock.update(0.0, 0.0, 2.0, 0.0, 0.0, 850.0);

        coupled.applyAerodynamicWake(shock, 0.1, 0.016);

        // Unpinned cloth vertices and rod nodes behind projectile must be accelerated in +Z wake jet
        boolean clothEntrained = false;
        for (int i = 0; i < cloth.mesh.vertexCount; i++) {
            assertFalse(Double.isNaN(cloth.mesh.velZ[i]));
            if (cloth.mesh.velZ[i] > 0.0) clothEntrained = true;
        }
        assertTrue(clothEntrained, "Supersonic wake must entrain cloth in forward jet");

        boolean rodEntrained = false;
        for (int i = 0; i < rod.rod.nodeCount; i++) {
            assertFalse(Double.isNaN(rod.rod.velZ[i]));
            if (rod.rod.velZ[i] > 0.0) rodEntrained = true;
        }
        assertTrue(rodEntrained, "Supersonic wake must entrain rod nodes in forward jet");
    }

    @Test
    void testSteadyStateZeroHeapAllocationGate() {
        V2ClothInstance cloth = new V2ClothInstance(32, 32);
        cloth.initGrid(4, 4, 1.5, 1.5, 0.8, false);

        V2RodInstance rod = new V2RodInstance(8, 8, 4);
        rod.initChain(4, 1.5, 0.3, 0.02, false);

        V2CoupledClothRodInstance coupled = new V2CoupledClothRodInstance(cloth, rod);

        SpatialRiftSolver rift = new SpatialRiftSolver(8);
        double[] curve = new double[]{ -2, 0, 0, 2, 0, 0 };
        rift.configure(curve, 2, 0, 1, 0, 0.5, 0.1, 0.4, 0.8, 4.0, 40.0, 5.0, 50.0);
        rift.setTime(0.25);

        AerodynamicShockwaveSolver shock = new AerodynamicShockwaveSolver();
        shock.configureMedium(340.0, 1.225, 2.26e-4);
        shock.update(0, 0, 3.0, 0, 0, 900.0);

        // Warm up JIT to trigger full C2 compilation
        for (int i = 0; i < 20_000; i++) {
            coupled.applyRiftForces(rift, 0.016);
            coupled.applyAerodynamicWake(shock, 0.016 * (i % 100), 0.016);
        }

        var threadBean = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        org.junit.jupiter.api.Assumptions.assumeTrue(threadBean.isThreadAllocatedMemorySupported(),
                "Thread allocation counters are unavailable on this JVM");
        if (!threadBean.isThreadAllocatedMemoryEnabled()) threadBean.setThreadAllocatedMemoryEnabled(true);

        long threadId = Thread.currentThread().threadId();
        long before = threadBean.getThreadAllocatedBytes(threadId);

        // Measured steady-state loop
        for (int i = 0; i < 100; i++) {
            coupled.applyRiftForces(rift, 0.016);
            coupled.applyAerodynamicWake(shock, 0.016 * i, 0.016);
        }

        long after = threadBean.getThreadAllocatedBytes(threadId);
        assertEquals(0L, after - before, "Steady-state physical coupling loop must allocate exactly 0 heap bytes");
    }
}
