package dev.archetype.vfx.core.v2;

import dev.archetype.vfx.core.v2.collision.BallisticPunctureCutter;
import dev.archetype.vfx.core.v2.collision.SweptBladeCutter;
import dev.archetype.vfx.core.v2.collision.V2ContinuousCollider;
import dev.archetype.vfx.core.v2.physics.BranchingCosseratRod;
import dev.archetype.vfx.core.v2.physics.DynamicXpbdCloth;
import dev.archetype.vfx.core.v2.physics.V2SoftBodyCoupler;
import dev.archetype.vfx.core.v2.topology.HalfEdgeMesh;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class V2ClothInstanceAndCouplerTest {

    @Test
    void testV2ClothInstanceCompleteLifecycle() {
        V2ClothInstance cloth = new V2ClothInstance(64, 64);
        cloth.initGrid(5, 5, 2.0, 2.0, 1.0, true);

        assertEquals(25, cloth.getActiveVertexCount());
        assertEquals(32, cloth.getActiveTriangleCount()); // 4x4 quads * 2 = 32

        // Add capsule collider
        cloth.addCollider(V2ContinuousCollider.capsule(-1, -1, 0, 1, -1, 0, 0.2, 0.3, 0.0));

        // Step simulation
        cloth.step(0.016);
        assertNotNull(cloth.getVertexBuffer());
        assertNotNull(cloth.getIndexBuffer());

        // Slice with blade cutter
        SweptBladeCutter blade = new SweptBladeCutter(-1.5, -1.2, 0.5, 1.5, -1.2, 0.5);
        blade.updateBlade(-1.5, -1.2, -0.5, 1.5, -1.2, -0.5);
        int cuts = cloth.slice(blade);
        assertTrue(cuts > 0, "Blade must cut cloth");

        // Step after slicing: auto-rebuilds constraints and updates VBO
        cloth.step(0.016);
        assertTrue(cloth.getActiveTriangleCount() > 32, "Subdivision must increase triangle count");

        // Puncture with projectile
        BallisticPunctureCutter projectile = new BallisticPunctureCutter(0, -0.5, -0.1, 0, 0, 1, 0.2, 0.5);
        int punctures = cloth.puncture(projectile);
        assertTrue(punctures > 0, "Projectile must puncture cloth");

        // Step after puncturing
        cloth.step(0.016);
        assertTrue(cloth.getIndexCount() > 0);
    }

    @Test
    void testTwoWayClothRodCoupling() {
        // Create cable pinned at ends (0,0,0) and (2,0,0), free middle node at (1,0,0)
        BranchingCosseratRod rod = new BranchingCosseratRod(8, 8);
        rod.stretchCompliance = 0.005; // Sag needs finite stretch: the straight, taut cable has no slack.
        int r0 = rod.addNode(0, 0, 0, 1.0, true);
        int r1 = rod.addNode(1, 0, 0, 1.0, false);
        int r2 = rod.addNode(2, 0, 0, 1.0, true);
        rod.addSegment(r0, r1, 0.02);
        rod.addSegment(r1, r2, 0.02);

        // Create cloth with top center vertex at (1,0,0) unpinned
        HalfEdgeMesh mesh = new HalfEdgeMesh(8, 8);
        int c0 = mesh.addVertex(1, 0, 0, 0.5f, 0, 2.0, false); // heavy cloth vertex
        int c1 = mesh.addVertex(0.5, -1, 0, 0, 1, 1.0, false);
        int c2 = mesh.addVertex(1.5, -1, 0, 1, 1, 1.0, false);
        mesh.addTriangle(c0, c1, c2);

        DynamicXpbdCloth cloth = new DynamicXpbdCloth(mesh);

        // Couple cloth vertex c0 to rod node r1
        V2SoftBodyCoupler coupler = new V2SoftBodyCoupler(cloth, rod);
        coupler.weld(c0, r1);

        // Step simulation for 20 frames
        for (int i = 0; i < 20; i++) {
            coupler.step(0.016);
        }

        // The weight of the hanging cloth must pull the free rod node downward
        assertTrue(rod.posY[r1] < -0.05, "Cloth gravity must pull rod middle node downward");

        // The cloth vertex c0 must remain tightly attached to rod node r1
        double dist = Math.sqrt(
                Math.pow(mesh.posX[c0] - rod.posX[r1], 2) +
                Math.pow(mesh.posY[c0] - rod.posY[r1], 2) +
                Math.pow(mesh.posZ[c0] - rod.posZ[r1], 2)
        );
        assertTrue(dist < 0.05, "Cloth vertex and rod node must stay coupled");
    }

    @Test
    void testUnifiedSubstepCouplingTensionAndEquilibrium() {
        // Horizontal cable pinned at x=0 and x=2, middle node at x=1
        BranchingCosseratRod rod = new BranchingCosseratRod(16, 16);
        rod.stretchCompliance = 0.005; // Elastic cable allows physical sag under load
        rod.damping = 2.0;
        int r0 = rod.addNode(0, 0, 0, 1.0, true);
        int r1 = rod.addNode(1, 0, 0, 1.0, false);
        int r2 = rod.addNode(2, 0, 0, 1.0, true);
        rod.addSegment(r0, r1, 0.02);
        rod.addSegment(r1, r2, 0.02);

        // Hanging cloth with total mass = 3.0 kg (c0=1kg, c1=1kg, c2=1kg)
        HalfEdgeMesh mesh = new HalfEdgeMesh(16, 16);
        int c0 = mesh.addVertex(1, 0, 0, 0.5f, 0, 1.0, false);
        int c1 = mesh.addVertex(0.5, -0.8, 0, 0, 1, 1.0, false);
        int c2 = mesh.addVertex(1.5, -0.8, 0, 1, 1, 1.0, false);
        mesh.addTriangle(c0, c1, c2);

        DynamicXpbdCloth cloth = new DynamicXpbdCloth(mesh);
        cloth.damping = 2.0;

        V2SoftBodyCoupler coupler = new V2SoftBodyCoupler(cloth, rod);
        int pairId = coupler.weld(c0, r1);

        // Step simulation for 60 frames with unified substep scheduler
        for (int frame = 0; frame < 60; frame++) {
            coupler.step(0.016, 10);
        }

        // 1. Bilateral Weld Precision: cloth vertex and rod node remain tightly coincident
        double weldDist = Math.sqrt(
                Math.pow(mesh.posX[c0] - rod.posX[r1], 2) +
                Math.pow(mesh.posY[c0] - rod.posY[r1], 2) +
                Math.pow(mesh.posZ[c0] - rod.posZ[r1], 2)
        );
        assertTrue(weldDist < 1e-4, "Unified substep weld error must be under 0.1 mm: " + weldDist);

        // 2. Gravitational Deflection: Cable is pulled downward by cloth weight
        assertTrue(rod.posY[r1] < -0.05, "Cable middle node must deflect under cloth load: " + rod.posY[r1]);

        // 3. Force Transmission: Physical tension is tracked accurately
        double transmittedForce = coupler.getCouplingForce(pairId);
        assertTrue(transmittedForce > 5.0, "Transmitted vertical force must be positive and significant: " + transmittedForce);

        // 4. Zero Allocation during steady-state simulation
        var managementBean = java.lang.management.ManagementFactory.getThreadMXBean();
        if (managementBean instanceof com.sun.management.ThreadMXBean bean && bean.isThreadAllocatedMemorySupported()) {
            if (!bean.isThreadAllocatedMemoryEnabled()) bean.setThreadAllocatedMemoryEnabled(true);
            int quietBatches = 0;
            long id = Thread.currentThread().threadId();
            for (int batch = 0; batch < 20 && quietBatches < 3; batch++) {
                long before = bean.getThreadAllocatedBytes(id);
                for (int i = 0; i < 500; i++) coupler.step(0.016, 10);
                quietBatches = bean.getThreadAllocatedBytes(id) == before ? quietBatches + 1 : 0;
            }
            long before = bean.getThreadAllocatedBytes(id);
            for (int i = 0; i < 500; i++) {
                coupler.step(0.016, 10);
            }
            long after = bean.getThreadAllocatedBytes(id);
            assertEquals(0, after - before, "Coupled simulation must have zero GC heap allocation during steady-state");
        }
    }

    @Test
    void testCouplingWithBladeCutting() {
        // Horizontal cable with 3 segments: (0,0,0) -> (1,0,0) -> (2,0,0) -> (3,0,0)
        BranchingCosseratRod rod = new BranchingCosseratRod(16, 16);
        int r0 = rod.addNode(0, 0, 0, 1.0, true);
        int r1 = rod.addNode(1, 0, 0, 1.0, false);
        int r2 = rod.addNode(2, 0, 0, 1.0, false);
        int r3 = rod.addNode(3, 0, 0, 1.0, true);
        rod.addSegment(r0, r1, 0.02);
        rod.addSegment(r1, r2, 0.02);
        rod.addSegment(r2, r3, 0.02);

        // Hanging cloth with 2 triangles: (c0, c1, c2) and (c2, c1, c3)
        // c0 at (1,0,0) coupled to r1, c2 at (2,0,0) coupled to r2
        HalfEdgeMesh mesh = new HalfEdgeMesh(16, 16);
        int c0 = mesh.addVertex(1, 0, 0, 0, 0, 1.0, false);
        int c1 = mesh.addVertex(1.5, -1, 0, 0.5f, 1, 1.0, false);
        int c2 = mesh.addVertex(2, 0, 0, 1, 0, 1.0, false);
        int c3 = mesh.addVertex(2.5, -1, 0, 1, 1, 1.0, false);
        mesh.addTriangle(c0, c1, c2);
        mesh.addTriangle(c2, c1, c3);

        DynamicXpbdCloth cloth = new DynamicXpbdCloth(mesh);
        V2SoftBodyCoupler coupler = new V2SoftBodyCoupler(cloth, rod);
        int pairLeft = coupler.weld(c0, r1);
        int pairRight = coupler.weld(c2, r2);

        // Step initially to settle
        for (int i = 0; i < 20; i++) {
            coupler.step(0.016, 10);
        }

        assertTrue(coupler.getCouplingForce(pairLeft) > 0.0);
        assertTrue(coupler.getCouplingForce(pairRight) > 0.0);

        // Slice vertically between x=1.6 and x=1.8 (cutting off the right triangle)
        SweptBladeCutter blade = new SweptBladeCutter(1.7, 0.5, 0.5, 1.7, 0.5, -0.5);
        blade.updateBlade(1.7, -1.5, 0.5, 1.7, -1.5, -0.5);
        int cuts = blade.cut(mesh);
        assertTrue(cuts > 0, "Blade must cut mesh between the two coupled sections");
        cloth.rebuildConstraints();

        // Step simulation after cut
        for (int i = 0; i < 30; i++) {
            coupler.step(0.016, 10);
        }

        // Left section remains coupled and attached to cable
        double distLeft = Math.sqrt(
                Math.pow(mesh.posX[c0] - rod.posX[r1], 2) +
                Math.pow(mesh.posY[c0] - rod.posY[r1], 2) +
                Math.pow(mesh.posZ[c0] - rod.posZ[r1], 2)
        );
        assertTrue(distLeft < 1e-4, "Left attachment must remain tightly welded after cutting: " + distLeft);
    }

    @Test
    void testNestedMutationBatchingAndSnapshotInvariance() throws Exception {
        V2ClothInstance plain = new V2ClothInstance(1024, 2048);
        plain.initGrid(14, 14, 2.8, 2.8, 1.2, true);

        V2ClothInstance batched = new V2ClothInstance(1024, 2048);
        batched.initGrid(14, 14, 2.8, 2.8, 1.2, true);

        long initialRev = batched.renderBuffer.revision();

        // Nest two batches
        batched.beginMutationBatch();
        batched.beginMutationBatch();
        assertTrue(batched.isBatchingMutations());

        // First cut in both
        int cut1 = plain.slicePlane(0.13, 0, 0, 1, 0, 0);
        int cut2 = batched.slicePlane(0.13, 0, 0, 1, 0, 0);
        assertTrue(cut1 > 0 && cut1 == cut2, "First cut modifications must match");

        // Close inner batch: must NOT flush
        batched.endMutationBatch();
        assertTrue(batched.isBatchingMutations());
        assertEquals(initialRev, batched.renderBuffer.revision(), "Inner close must not flush prematurely");

        // Second cut in both
        int cut3 = plain.slicePlane(0, -1.17, 0, 0, 1, 0);
        int cut4 = batched.slicePlane(0, -1.17, 0, 0, 1, 0);
        assertTrue(cut3 > 0 && cut3 == cut4, "Second cut modifications must match");
        assertEquals(initialRev, batched.renderBuffer.revision(), "Mutations must not flush before outer close");

        // Close outer batch: must flush exactly once
        batched.endMutationBatch();
        assertFalse(batched.isBatchingMutations(), "Batch must be complete after outer close");
        assertFalse(batched.needsConstraintRebuild(), "Constraints must be rebuilt on outer close");
        assertEquals(initialRev + 1, batched.renderBuffer.revision(), "Outer close must flush exactly once");

        // Compare snapshots and constraint counts
        assertSnapshotsIdentical(plain, batched);

        // Step simulation for 20 frames and verify bit-for-bit invariance across every step
        for (int frame = 0; frame < 20; frame++) {
            plain.step(0.05);
            batched.step(0.05);
            assertSnapshotsIdentical(plain, batched);
        }
    }

    private static void assertSnapshotsIdentical(V2ClothInstance a, V2ClothInstance b) throws Exception {
        V2ClothInstance.Snapshot sa = a.saveSnapshot();
        V2ClothInstance.Snapshot sb = b.saveSnapshot();
        for (java.lang.reflect.Field f : V2ClothInstance.Snapshot.class.getDeclaredFields()) {
            if (!java.lang.reflect.Modifier.isStatic(f.getModifiers())) {
                Object va = f.get(sa);
                Object vb = f.get(sb);
                assertTrue(java.util.Objects.deepEquals(va, vb), "Snapshot field differs: " + f.getName());
            }
        }
        assertEquals(a.solver.getConstraintCount(), b.solver.getConstraintCount(), "Constraint count must match");
        assertEquals(a.solver.getHingeCount(), b.solver.getHingeCount(), "Hinge count must match");
    }
}
