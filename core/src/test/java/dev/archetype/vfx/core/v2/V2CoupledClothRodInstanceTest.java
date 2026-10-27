package dev.archetype.vfx.core.v2;

import dev.archetype.vfx.core.v2.collision.BallisticPunctureCutter;
import dev.archetype.vfx.core.v2.collision.SweptBladeCutter;
import dev.archetype.vfx.core.v2.collision.V2ContinuousCollider;
import dev.archetype.vfx.core.v2.physics.BranchingCosseratRod;
import dev.archetype.vfx.core.v2.topology.HalfEdgeMesh;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class V2CoupledClothRodInstanceTest {
    private static final double EPS = 1e-6;

    @Test
    void testCoupledInstanceFullLifecycle() {
        V2ClothInstance cloth = new V2ClothInstance(64, 64);
        cloth.initGrid(5, 5, 2.0, 2.0, 1.0, false);

        V2RodInstance rod = new V2RodInstance(16, 16, 6);
        rod.initChain(5, 2.0, 0.5, 0.02, true);

        V2CoupledClothRodInstance coupled = new V2CoupledClothRodInstance(cloth, rod);

        // Weld top-left of cloth (vertex 0) to rod node 0, top-right (vertex 4) to rod node 4
        int w0 = coupled.weld(0, 0);
        int w1 = coupled.weld(4, 4);
        assertEquals(0, w0);
        assertEquals(1, w1);

        // Add shared collider
        coupled.addCollider(V2ContinuousCollider.capsule(-1, -1, 0, 1, -1, 0, 0.2, 0.3, 0.0));

        // Step simulation
        coupled.step(0.016, 5);

        assertNotNull(coupled.getClothVertexBuffer());
        assertNotNull(coupled.getClothIndexBuffer());
        assertTrue(coupled.getClothIndexCount() > 0);
        assertTrue(coupled.getClothActiveVertexCount() > 0);

        assertNotNull(coupled.getRodVertexBuffer());
        assertNotNull(coupled.getRodIndexBuffer());
        assertTrue(coupled.getRodIndexCount() > 0);

        // Test unindexed export
        float[] clothFloats = new float[coupled.getClothActiveTriangleCount() * 24];
        int written = coupled.copyClothUnindexedVertices(clothFloats);
        assertEquals(clothFloats.length, written);

        float[] rodFloats = new float[coupled.getRodActiveTriangleCount() * 24];
        int rodWritten = coupled.copyRodUnindexedVertices(rodFloats);
        assertEquals(rodFloats.length, rodWritten);
    }

    @Test
    void testStaticEquilibriumAndDirectionalForceBalance() {
        V2ClothInstance cloth = new V2ClothInstance(16, 16);
        // Single suspended vertex with mass = 2.5 kg -> inverseMass = 1.0 / 2.5 = 0.4
        int v0 = cloth.mesh.addVertex(0, 0, 0, 0, 0, 0.4, false);
        cloth.solver.gravY = -9.81;
        cloth.solver.damping = 0;
        cloth.solver.drag = 0;
        cloth.solver.lift = 0;

        V2RodInstance rod = new V2RodInstance(16, 16, 6);
        int r0 = rod.rod.addNode(0, 0, 0, 1.0, true); // pinned at origin

        V2CoupledClothRodInstance coupled = new V2CoupledClothRodInstance(cloth, rod);
        int pairId = coupled.weld(v0, r0);

        // Step simulation for 10 frames
        for (int frame = 0; frame < 10; frame++) {
            coupled.step(0.016, 10);
        }

        double expectedWeight = 2.5 * 9.81; // 24.525 N
        double totalForce = coupled.getCouplingForce(pairId);
        double forceY = coupled.getCouplingForceY(pairId);
        double forceX = coupled.getCouplingForceX(pairId);
        double forceZ = coupled.getCouplingForceZ(pairId);

        // 1. Force magnitude matches weight within tight numerical tolerance
        assertEquals(expectedWeight, totalForce, 1e-5, "Coupling force must balance weight");

        // 2. Vertical reaction force balances gravitational pull upward
        assertEquals(expectedWeight, forceY, 1e-5, "Vertical force must equal mass * g");

        // 3. Horizontal components are zero
        assertEquals(0.0, forceX, 1e-7, "Horizontal X reaction must be zero");
        assertEquals(0.0, forceZ, 1e-7, "Horizontal Z reaction must be zero");

        // 4. Position remains pinned at origin
        assertEquals(0.0, cloth.mesh.posX[v0], 1e-7);
        assertEquals(0.0, cloth.mesh.posY[v0], 1e-7);
        assertEquals(0.0, cloth.mesh.posZ[v0], 1e-7);
    }

    @Test
    void testCoupledBannerSlicingSeveranceAndFreefall() {
        // Horizontal cable: N0(0,0,0) pinned -> N1(1,0,0) free -> N2(2,0,0) free -> N3(3,0,0) pinned
        V2RodInstance rod = new V2RodInstance(16, 16, 6);
        int n0 = rod.rod.addNode(0, 0, 0, 1.0, true);
        int n1 = rod.rod.addNode(1, 0, 0, 1.0, false);
        int n2 = rod.rod.addNode(2, 0, 0, 1.0, false);
        int n3 = rod.rod.addNode(3, 0, 0, 1.0, true);
        int seg0 = rod.rod.addSegment(n0, n1, 0.02);
        int seg1 = rod.rod.addSegment(n1, n2, 0.02);
        int seg2 = rod.rod.addSegment(n2, n3, 0.02);
        rod.rod.addJunction(seg0, seg1);
        rod.rod.addJunction(seg1, seg2);

        // Hanging cloth banner:
        // Left triangle (c0, c1, c2) where c0 is at (1,0,0) welded to n1
        // Right triangle (c2, c1, c3) where c2 is at (2,0,0) welded to n2
        V2ClothInstance cloth = new V2ClothInstance(32, 32);
        int c0 = cloth.mesh.addVertex(1, 0, 0, 0, 0, 1.0, false);
        int c1 = cloth.mesh.addVertex(1.5, -1, 0, 0.5f, 1, 1.0, false);
        int c2 = cloth.mesh.addVertex(2, 0, 0, 1, 0, 1.0, false);
        int c3 = cloth.mesh.addVertex(2.5, -1, 0, 1, 1, 1.0, false);
        cloth.mesh.addTriangle(c0, c1, c2);
        cloth.mesh.addTriangle(c2, c1, c3);
        cloth.rebuildConstraintsIfNeeded();

        assertEquals(5, cloth.solver.getConstraintCount(), "Custom mesh 2-triangle banner must yield 5 unique structural edge constraints");
        assertEquals(1, cloth.solver.getHingeCount(), "Custom mesh 2-triangle banner must yield 1 dihedral hinge");

        V2CoupledClothRodInstance coupled = new V2CoupledClothRodInstance(cloth, rod);
        int pairLeft = coupled.weld(c0, n1);
        int pairRight = coupled.weld(c2, n2);

        // Settle banner
        for (int i = 0; i < 20; i++) {
            coupled.step(0.016, 10);
        }

        assertTrue(coupled.getCouplingForce(pairLeft) > 0.0);
        assertTrue(coupled.getCouplingForce(pairRight) > 0.0);

        // Slice cloth vertically down the middle at x = 1.7 (between left and right)
        SweptBladeCutter bladeCloth = new SweptBladeCutter(1.7, 0.5, 0.5, 1.7, 0.5, -0.5);
        bladeCloth.updateBlade(1.7, -1.5, 0.5, 1.7, -1.5, -0.5);
        int cuts = coupled.sliceCloth(bladeCloth);
        assertTrue(cuts > 0, "Blade must cut cloth banner into two separate halves");

        // Step simulation after cut: cloth rebuild is automatic
        for (int i = 0; i < 20; i++) {
            coupled.step(0.016, 10);
        }

        // Both halves remain held by their respective cable attachments
        assertTrue(coupled.getCouplingForce(pairLeft) > 0.0, "Left attachment still holds left half");
        assertTrue(coupled.getCouplingForce(pairRight) > 0.0, "Right attachment still holds right half");

        // Now sever cable segment 2 (between n2 and pinned n3) and segment 1 (between n1 and n2)
        // This leaves the right rod node n2 with NO connection to any pinned node!
        coupled.severRod(seg2);
        coupled.severRod(seg1);

        // Step for 40 frames: right half must drop in freefall under gravity
        for (int i = 0; i < 40; i++) {
            coupled.step(0.016, 10);
        }

        // 1. Right rod node n2 and right cloth vertex c2 fell significantly (freefall without tether)
        assertTrue(rod.rod.posY[n2] < -1.5, "Severed untethered cable node must drop into freefall: " + rod.rod.posY[n2]);
        assertTrue(cloth.mesh.posY[c2] < -1.2, "Severed untethered cloth half must drop into freefall: " + cloth.mesh.posY[c2]);

        // 2. Left cable node n1 remains tethered to pinned n0 via seg0 (rest length = 1.0 m)
        double tetherDist = Math.sqrt(
                Math.pow(rod.rod.posX[n1] - rod.rod.posX[n0], 2) +
                Math.pow(rod.rod.posY[n1] - rod.rod.posY[n0], 2) +
                Math.pow(rod.rod.posZ[n1] - rod.rod.posZ[n0], 2)
        );
        assertTrue(tetherDist <= 1.05, "Left cable node cannot fall past its 1.0 m tether: " + tetherDist);
        assertTrue(rod.rod.posY[n1] >= -1.05, "Tethered left node height bounded by cable length: " + rod.rod.posY[n1]);

        // 3. Left cloth c0 remains tightly welded to n1
        double weldLeftDist = Math.sqrt(
                Math.pow(cloth.mesh.posX[c0] - rod.rod.posX[n1], 2) +
                Math.pow(cloth.mesh.posY[c0] - rod.rod.posY[n1], 2) +
                Math.pow(cloth.mesh.posZ[c0] - rod.rod.posZ[n1], 2)
        );
        assertTrue(weldLeftDist < 1e-4, "Left cloth must remain welded to tethered cable: " + weldLeftDist);
        assertTrue(coupled.getCouplingForce(pairLeft) > 0.0, "Left weld continues supporting load");

        // 4. Check finite state across all active cloth and rod nodes
        for (int v = 0; v < cloth.mesh.vertexCount; v++) {
            if (!cloth.mesh.vertexActive[v]) continue;
            assertTrue(Double.isFinite(cloth.mesh.posX[v]));
            assertTrue(Double.isFinite(cloth.mesh.posY[v]));
            assertTrue(Double.isFinite(cloth.mesh.velY[v]));
        }
        for (int n = 0; n < rod.rod.nodeCount; n++) {
            if (!rod.rod.nodeActive[n]) continue;
            assertTrue(Double.isFinite(rod.rod.posX[n]));
            assertTrue(Double.isFinite(rod.rod.posY[n]));
            assertTrue(Double.isFinite(rod.rod.velY[n]));
        }
    }

    @Test
    void testBallisticPunctureOnCoupledBanner() {
        V2ClothInstance cloth = new V2ClothInstance(128, 128);
        cloth.initGrid(7, 7, 3.0, 3.0, 2.0, false);

        V2RodInstance rod = new V2RodInstance(16, 16, 6);
        rod.initChain(7, 3.0, 1.0, 0.02, true);

        V2CoupledClothRodInstance coupled = new V2CoupledClothRodInstance(cloth, rod);
        // Weld top edges: cloth vertices 0..6 to rod nodes 0..6
        for (int i = 0; i < 7; i++) {
            coupled.weld(i, i);
        }

        // Step initially
        for (int i = 0; i < 15; i++) {
            coupled.step(0.016, 5);
        }

        // High-speed projectile punctures the center of the cloth
        BallisticPunctureCutter bullet = new BallisticPunctureCutter(0, -1.5, -0.2, 0, 0, 1, 0.3, 0.7);
        int punctures = coupled.punctureCloth(bullet);
        assertTrue(punctures > 0, "Projectile must puncture cloth");

        // Step simulation after puncture
        assertDoesNotThrow(() -> {
            for (int i = 0; i < 30; i++) {
                coupled.step(0.016, 5);
            }
        });

        // Verify buffers are valid and non-empty
        assertTrue(coupled.getClothActiveTriangleCount() > 0);
        assertTrue(coupled.getClothIndexCount() > 0);
        assertNotNull(coupled.getClothVertexBuffer());
    }

    @Test
    void testCoupledSteadyStateZeroAllocation() {
        var genericBean = java.lang.management.ManagementFactory.getThreadMXBean();
        assumeTrue(genericBean instanceof com.sun.management.ThreadMXBean);
        var bean = (com.sun.management.ThreadMXBean) genericBean;
        assumeTrue(bean.isThreadAllocatedMemorySupported());
        if (!bean.isThreadAllocatedMemoryEnabled()) bean.setThreadAllocatedMemoryEnabled(true);

        V2ClothInstance cloth = new V2ClothInstance(32, 32);
        cloth.initGrid(4, 4, 1.0, 1.0, 1.0, false);

        V2RodInstance rod = new V2RodInstance(16, 16, 6);
        rod.initChain(4, 1.0, 0.5, 0.02, true);

        V2CoupledClothRodInstance coupled = new V2CoupledClothRodInstance(cloth, rod);
        coupled.weld(0, 0);
        coupled.weld(3, 3);
        coupled.addCollider(V2ContinuousCollider.sphere(0.5, -0.5, 0, 0.2, 0, 1));

        long id = Thread.currentThread().threadId();
        assertTrue(bean.getThreadAllocatedBytes(id) >= 0);
        // Cache initialization, deferred class loading and JIT compilation can
        // outlast a fixed warmup. Require three allocation-free batches within
        // a bounded warmup before measuring the steady-state contract.
        int quietBatches = 0;
        for (int batch = 0; batch < 20 && quietBatches < 3; batch++) {
            long before = bean.getThreadAllocatedBytes(id);
            for (int i = 0; i < 500; i++) {
                coupled.step(0.016, 5);
            }
            quietBatches = bean.getThreadAllocatedBytes(id) == before ? quietBatches + 1 : 0;
        }
        assertEquals(3, quietBatches, "Coupled instance must reach allocation-free steady state");

        // Keep assertions outside the final allocation window.
        long before = bean.getThreadAllocatedBytes(id);

        // Run 500 ticks in steady state
        for (int i = 0; i < 500; i++) {
            coupled.step(0.016, 5);
        }

        long after = bean.getThreadAllocatedBytes(id);
        assertTrue(after >= 0);
        assertEquals(0, after - before, "Coupled instance step must produce 0 GC heap allocations in steady state");
    }

    @Test
    void substepCouplerForceMagnitudeMatchesVectorNormAcrossMultipleSteps() {
        dev.archetype.vfx.core.v2.topology.HalfEdgeMesh mesh = new dev.archetype.vfx.core.v2.topology.HalfEdgeMesh(16, 16);
        mesh.addVertex(1.0, 2.0, -1.0, 0, 0, 1.0, false);

        dev.archetype.vfx.core.v2.physics.BranchingCosseratRod rod = new dev.archetype.vfx.core.v2.physics.BranchingCosseratRod(16, 16);
        rod.addNode(0, 0, 0, 1.0, true);

        dev.archetype.vfx.core.v2.physics.V2SoftBodyCoupler legacy = new dev.archetype.vfx.core.v2.physics.V2SoftBodyCoupler(
                new dev.archetype.vfx.core.v2.physics.DynamicXpbdCloth(mesh), rod);
        int pair = legacy.attach(0, 0, 0.0, 0.0);

        for (int iter = 1; iter <= 5; iter++) {
            legacy.step(0.01);
            double fx = legacy.getCouplingForceX(pair);
            double fy = legacy.getCouplingForceY(pair);
            double fz = legacy.getCouplingForceZ(pair);
            double norm = Math.sqrt(fx * fx + fy * fy + fz * fz);
            double magnitude = legacy.getCouplingForce(pair);

            assertEquals(magnitude, norm, 1e-6, "Substep coupling force magnitude must match vector Euclidean norm at step " + iter);
            assertTrue(magnitude > 0.0, "Reaction force must be positive for zero-distance displacement");
        }
    }
}
