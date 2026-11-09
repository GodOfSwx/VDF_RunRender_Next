package dev.archetype.vfx.core.v2;

import dev.archetype.vfx.core.v2.collision.V2ContinuousCollider;
import dev.archetype.vfx.core.v2.physics.BranchingCosseratRod;
import dev.archetype.vfx.core.v2.physics.DynamicXpbdCloth;
import dev.archetype.vfx.core.v2.physics.V2SoftBodyCoupler;
import dev.archetype.vfx.core.v2.topology.HalfEdgeMesh;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class CouplingCollisionRegressionTest {
    private static final double EPS = 1e-7;

    private static DynamicXpbdCloth point(double x) {
        HalfEdgeMesh mesh = new HalfEdgeMesh(16, 16);
        mesh.addVertex(x, 0, 0, 0, 0, 1, false);
        DynamicXpbdCloth cloth = new DynamicXpbdCloth(mesh);
        cloth.gravY = 0; cloth.damping = 0; cloth.drag = 0; cloth.lift = 0; cloth.tearStrain = 0;
        return cloth;
    }

    private static BranchingCosseratRod rod(double x, double mass) {
        BranchingCosseratRod rod = new BranchingCosseratRod(16, 16);
        rod.addNode(x, 10, 0, 1, true);
        rod.addNode(x, 0, 0, mass, false);
        rod.addSegment(0, 1, 0);
        rod.gravY = 0; rod.damping = 0; rod.tearStrain = 0; rod.stretchCompliance = 1e30;
        return rod;
    }

    private static V2SoftBodyCoupler weld(DynamicXpbdCloth cloth, BranchingCosseratRod rod) {
        V2SoftBodyCoupler c = new V2SoftBodyCoupler(cloth, rod);
        c.weld(0, 1);
        return c;
    }

    private static void assertWeld(V2SoftBodyCoupler c) {
        for (int i = 0; i < c.pairCount; i++) {
            if (!c.active[i]) continue;
            int v = c.clothVertex[i], n = c.rodNode[i];
            assertEquals(c.cloth.mesh.posX[v], c.rod.posX[n], EPS);
            assertEquals(c.cloth.mesh.posY[v], c.rod.posY[n], EPS);
            assertEquals(c.cloth.mesh.posZ[v], c.rod.posZ[n], EPS);
            assertEquals(c.cloth.mesh.velX[v], c.rod.velX[n], EPS);
            assertEquals(c.cloth.mesh.velY[v], c.rod.velY[n], EPS);
            assertEquals(c.cloth.mesh.velZ[v], c.rod.velZ[n], EPS);
        }
    }

    @Test void largeStandaloneClothWithoutColliders() {
        V2ClothInstance c = new V2ClothInstance(400, 600);
        c.initGrid(17, 17, 1, 1, 1, false);
        assertDoesNotThrow(() -> c.step(0.016));
        assertEquals(289, c.getActiveVertexCount());
        for (int i = 0; i < c.mesh.vertexCount; i++) assertTrue(Double.isFinite(c.mesh.velY[i]));
    }

    @Test void largeCoupledClothWithoutColliders() {
        V2ClothInstance c = new V2ClothInstance(400, 600);
        c.initGrid(17, 17, 1, 1, 1, false);
        BranchingCosseratRod r = rod(c.mesh.posX[0], 1);
        r.posY[1] = r.prevY[1] = c.mesh.posY[0];
        V2SoftBodyCoupler k = new V2SoftBodyCoupler(c.solver, r);
        k.weld(0, 1);
        assertDoesNotThrow(() -> k.step(0.016, 2));
        assertWeld(k);
    }

    @Test void topologyGrowthWithoutColliders() {
        DynamicXpbdCloth c = point(0);
        c.step(0.01);
        for (int i = 1; i < 300; i++) c.mesh.addVertex(i, 0, 0, 0, 0, 1, false);
        assertDoesNotThrow(() -> c.step(0.01));
        assertEquals(300, c.mesh.vertexCount);
    }

    @Test void removedColliderDoesNotPreservePreviousContactVelocity() {
        DynamicXpbdCloth c = point(2);
        c.mesh.velX[0] = -150;
        c.addCollider(V2ContinuousCollider.sphere(0, 0, 0, 1, 0, 1));
        c.step(0.01);
        assertEquals(150, c.mesh.velX[0], EPS);
        c.colliders.clear();
        BranchingCosseratRod pinned = new BranchingCosseratRod(16, 16);
        pinned.addNode(c.mesh.posX[0], 0, 0, 1, true);
        V2SoftBodyCoupler k = new V2SoftBodyCoupler(c, pinned);
        k.weld(0, 0);
        double x = c.mesh.posX[0];
        k.step(0.01, 1);
        assertEquals(x, c.mesh.posX[0], EPS);
        assertEquals(0, c.mesh.velX[0], EPS);
    }

    @Test void impactTransfersRestitutionAndImpulseForDifferentMasses() {
        for (double m : new double[]{0.25, 2, 20}) {
            for (double e : new double[]{0, 0.5, 1}) {
                DynamicXpbdCloth c = point(2);
                BranchingCosseratRod r = rod(2, m);
                c.mesh.velX[0] = r.velX[1] = -150;
                c.addCollider(V2ContinuousCollider.sphere(0, 0, 0, 1, 0, e));
                V2SoftBodyCoupler k = weld(c, r);
                k.step(0.01, 1);
                assertWeld(k);
                assertEquals(1 + 0.5 * e, c.mesh.posX[0], EPS);
                assertEquals(150 * e, c.mesh.velX[0], EPS);
                assertEquals(m * 150 * (1 + e) / 0.01, k.getCouplingForce(0), 1e-5);
                assertTrue(c.mesh.posX[0] >= 1 - EPS);
                double beforeEnergy = 0.5 * (1 + m) * 150 * 150;
                double afterEnergy = 0.5 * (1 + m) * c.mesh.velX[0] * c.mesh.velX[0];
                assertTrue(afterEnergy <= beforeEnergy + 1e-5);
            }
        }
    }

    @Test void impactOnRodColliderPropagatesToClothAndRespectsFilters() {
        DynamicXpbdCloth c = point(2);
        c.mesh.addVertex(2, 0, 0, 0, 0, 1, false);
        BranchingCosseratRod r = rod(2, 2);
        c.mesh.velX[0] = c.mesh.velX[1] = r.velX[1] = -150;
        r.colliders.add(V2ContinuousCollider.sphere(0, 0, 0, 1, 0, 1));
        V2SoftBodyCoupler k = weld(c, r);
        k.step(0.01, 1);
        assertWeld(k);
        // addSegment clamps thickness to 1e-4; the segment hits before its endpoint.
        assertEquals(1.5 + 2 * r.segRadius[0], c.mesh.posX[0], EPS);
        assertEquals(150, c.mesh.velX[0], EPS);
        assertEquals(0.5, c.mesh.posX[1], EPS);
        assertEquals(-150, c.mesh.velX[1], EPS);
        assertEquals(30000, k.getCouplingForce(0), 1e-5);
    }

    @Test void movingColliderUsesTheActualSubstepInterval() {
        for (int steps : new int[]{1, 10}) {
            DynamicXpbdCloth c = point(3);
            BranchingCosseratRod r = rod(3, 2);
            c.addCollider(V2ContinuousCollider.movingSphere(3, 0, 0, 0, 0, 0, 1, 0, 1));
            V2SoftBodyCoupler k = weld(c, r);
            k.step(0.03, steps);
            assertWeld(k);
            assertEquals(5, c.mesh.posX[0], EPS);
            assertEquals(200, c.mesh.velX[0], EPS);
            assertTrue(c.mesh.posX[0] >= 4 - EPS);
        }
    }

    @Test void repeatedImpactsAdvanceTheWholeWeldGroup() {
        DynamicXpbdCloth c = point(2);
        BranchingCosseratRod r = rod(2, 2);
        c.mesh.velX[0] = r.velX[1] = 320;
        c.addCollider(V2ContinuousCollider.sphere(0, 0, 0, 1, 0, 1));
        c.addCollider(V2ContinuousCollider.sphere(4, 0, 0, 1, 0, 1));
        V2SoftBodyCoupler k = weld(c, r);
        k.step(0.02, 1);
        assertWeld(k);
        assertEquals(1.6, c.mesh.posX[0], EPS);
        assertEquals(-320, c.mesh.velX[0], EPS);
        assertEquals(64000, k.getCouplingForce(0), 1e-5);
    }

    @Test void severalWeldsAndRedundantPairDoNotMultiplyTheTransferredImpulse() {
        DynamicXpbdCloth c = point(2);
        c.mesh.addVertex(2, 0, 0, 0, 0, 1.0 / 3, false);
        BranchingCosseratRod r = rod(2, 2);
        c.mesh.velX[0] = c.mesh.velX[1] = r.velX[1] = -150;
        c.addCollider(V2ContinuousCollider.sphere(0, 0, 0, 1, 0, 1));
        V2SoftBodyCoupler k = weld(c, r);
        k.weld(1, 1); k.weld(0, 1);
        k.step(0.01, 1);
        assertWeld(k);
        assertEquals(150, r.velX[1], EPS);
        assertEquals(60000, k.getCouplingForce(0) + k.getCouplingForce(1), 1e-5);
        assertEquals(0, k.getCouplingForce(2), EPS);
    }

    @Test void segmentInteriorContactKeepsThicknessAndTheAttachedCloth() {
        DynamicXpbdCloth c = point(-2);
        c.mesh.posZ[0] = c.mesh.prevZ[0] = 2;
        BranchingCosseratRod r = new BranchingCosseratRod(16, 16);
        r.addNode(-2, 0, 2, 1, false); r.addNode(2, 0, 2, 1, false);
        r.addSegment(0, 1, 0.1);
        r.gravY = 0; r.damping = 0; r.tearStrain = 0; r.stretchCompliance = 1e30;
        c.mesh.velZ[0] = r.velZ[0] = r.velZ[1] = -300;
        r.colliders.add(V2ContinuousCollider.sphere(0, 0, 0, 0.5, 0, 1));
        V2SoftBodyCoupler k = new V2SoftBodyCoupler(c, r);
        k.weld(0, 0); k.step(0.01, 1);
        assertWeld(k);
        assertTrue(r.posZ[0] >= 0.6 - EPS);
        assertTrue(r.posZ[1] >= 0.6 - EPS);
        assertTrue(r.velZ[0] > 0);
        assertTrue(k.getCouplingForce(0) > 0);
    }

    @Test void clothTriangleInteriorContactTransfersImpulseThroughTheWeld() {
        DynamicXpbdCloth c = point(-2);
        c.mesh.posY[0] = c.mesh.prevY[0] = -2;
        c.mesh.posZ[0] = c.mesh.prevZ[0] = 2;
        c.mesh.addVertex(2, -2, 2, 0, 0, 1, false);
        c.mesh.addVertex(0, 2, 2, 0, 0, 1, false);
        c.mesh.addTriangle(0, 1, 2); c.rebuildConstraints();
        BranchingCosseratRod r = rod(-2, 2);
        r.posY[1] = r.prevY[1] = -2; r.posZ[1] = r.prevZ[1] = 2;
        for (int i = 0; i < 3; i++) c.mesh.velZ[i] = -300;
        r.velZ[1] = -300;
        c.addCollider(V2ContinuousCollider.sphere(0, 0, 0, 0.5, 0, 1));
        V2SoftBodyCoupler k = weld(c, r);
        k.step(0.01, 1);
        assertWeld(k);
        assertTrue(k.getCouplingForce(0) > 0);
        assertTrue(0.25 * c.mesh.posZ[0] + 0.25 * c.mesh.posZ[1] + 0.5 * c.mesh.posZ[2] >= 0.5 - EPS);
    }

    @Test void isolatedSupportForceMatchesWeightAcrossSubsteps() {
        for (int steps : new int[]{1, 2, 10}) {
            DynamicXpbdCloth c = point(0);
            c.mesh.invMass[0] = 0.5; c.gravY = -9.81;
            BranchingCosseratRod r = new BranchingCosseratRod(16, 16);
            r.addNode(0, 0, 0, 1, true);
            V2SoftBodyCoupler k = new V2SoftBodyCoupler(c, r);
            k.weld(0, 0); k.step(0.01, steps);
            assertEquals(19.62, k.getCouplingForce(0), EPS);
            assertEquals(0, c.mesh.posY[0], EPS);
            assertEquals(0, c.mesh.velY[0], EPS);
        }
    }

    @Test void noExternalForcePreservesMomentumWhenWeldingDifferentMasses() {
        DynamicXpbdCloth c = point(0);
        BranchingCosseratRod r = rod(0, 3);
        c.mesh.velX[0] = 3; r.velX[1] = -1;
        V2SoftBodyCoupler k = weld(c, r);
        k.step(0.01, 1);
        assertWeld(k);
        assertEquals(0, c.mesh.velX[0] + 3 * r.velX[1], EPS);
        assertEquals(300, k.getCouplingForce(0), EPS);
    }

    @Test void collisionSteadyStateDoesNotAllocate() {
        var genericBean = java.lang.management.ManagementFactory.getThreadMXBean();
        assumeTrue(genericBean instanceof com.sun.management.ThreadMXBean);
        var bean = (com.sun.management.ThreadMXBean) genericBean;
        assumeTrue(bean.isThreadAllocatedMemorySupported());
        if (!bean.isThreadAllocatedMemoryEnabled()) bean.setThreadAllocatedMemoryEnabled(true);
        DynamicXpbdCloth c = point(2);
        BranchingCosseratRod r = rod(2, 2);
        r.segRadius[0] = 0.02;
        r.colliders.add(V2ContinuousCollider.sphere(0, 0, 0, 1, 0, 1));
        V2SoftBodyCoupler k = weld(c, r);
        // Warm the exercised collision path before measuring; 100 steps still included transient allocations.
        for (int i = 0; i < 20_000; i++) { resetImpact(k); k.step(0.01, 1); }
        long id = Thread.currentThread().threadId();
        long before = bean.getThreadAllocatedBytes(id);
        assertTrue(before >= 0);
        before = bean.getThreadAllocatedBytes(id);
        for (int i = 0; i < 500; i++) { resetImpact(k); k.step(0.01, 1); }
        long after = bean.getThreadAllocatedBytes(id);
        assertTrue(after >= 0);
        assertEquals(0, after - before);
        assertWeld(k);
    }

    @Test void topologyGrowthWithCollidersRebuildsTheCollisionMapping() {
        DynamicXpbdCloth c = point(2);
        BranchingCosseratRod r = rod(2, 2);
        c.addCollider(V2ContinuousCollider.sphere(0, 0, 0, 1, 0, 1));
        V2SoftBodyCoupler k = weld(c, r);
        k.step(0.01, 1);
        for (int i = 1; i < 300; i++) c.mesh.addVertex(10 + i, 0, 0, 0, 0, 1, false);
        resetImpact(k);
        k.step(0.01, 1);
        assertWeld(k);
        assertEquals(1.5, c.mesh.posX[0], EPS);
        assertEquals(150, c.mesh.velX[0], EPS);
        assertEquals(60000, k.getCouplingForce(0), 1e-5);
        assertEquals(309, c.mesh.posX[299], EPS);
    }

    @Test void severedAttachmentLeavesNoCollisionGroupOrStaleForce() {
        DynamicXpbdCloth c = point(2);
        BranchingCosseratRod r = rod(2, 2);
        c.addCollider(V2ContinuousCollider.sphere(0, 0, 0, 1, 0, 1));
        V2SoftBodyCoupler k = weld(c, r);
        resetImpact(k); k.step(0.01, 1);
        assertTrue(k.getCouplingForce(0) > 0);
        r.severSegment(0);
        resetImpact(k); k.step(0.01, 1);
        assertFalse(k.active[0]);
        assertEquals(0, k.getCouplingForce(0), EPS);
        assertEquals(1.5, c.mesh.posX[0], EPS);
        assertEquals(0.5, r.posX[1], EPS);
        assertEquals(150, c.mesh.velX[0], EPS);
        assertEquals(-150, r.velX[1], EPS);
    }

    @Test void cuttingClothRebuildsTheSharedCollisionMesh() {
        DynamicXpbdCloth c = point(1);
        c.mesh.addVertex(1.5, -1, 0, 0, 0, 1, false);
        c.mesh.addVertex(2, 0, 0, 0, 0, 1, false);
        c.mesh.addVertex(2.5, -1, 0, 0, 0, 1, false);
        c.mesh.addTriangle(0, 1, 2); c.mesh.addTriangle(2, 1, 3);
        c.rebuildConstraints();
        c.addCollider(V2ContinuousCollider.sphere(100, 100, 100, 1, 0, 0));
        V2SoftBodyCoupler k = weld(c, rod(1, 2));
        k.step(0.01, 1);
        int previousVertices = c.mesh.vertexCount;
        assertTrue(c.mesh.slicePlane(1.7, 0, 0, 1, 0, 0) > 0);
        c.rebuildConstraints();
        assertTrue(c.mesh.vertexCount > previousVertices);
        for (int i = 0; i < 10; i++) { k.step(0.01, 1); assertWeld(k); }
        for (int i = 0; i < c.mesh.vertexCount; i++) {
            if (!c.mesh.vertexActive[i]) continue;
            assertTrue(Double.isFinite(c.mesh.posX[i]));
            assertTrue(Double.isFinite(c.mesh.posY[i]));
            assertTrue(Double.isFinite(c.mesh.velX[i]));
        }
    }

    private static void resetImpact(V2SoftBodyCoupler k) {
        k.cloth.mesh.posX[0] = k.rod.posX[1] = 2;
        k.cloth.mesh.posY[0] = k.rod.posY[1] = 0;
        k.cloth.mesh.posZ[0] = k.rod.posZ[1] = 0;
        k.cloth.mesh.velX[0] = k.rod.velX[1] = -150;
        k.cloth.mesh.velY[0] = k.rod.velY[1] = 0;
        k.cloth.mesh.velZ[0] = k.rod.velZ[1] = 0;
    }
}
