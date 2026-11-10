package dev.archetype.vfx.core.v2;

import dev.archetype.vfx.core.v2.collision.SweptBladeCutter;
import dev.archetype.vfx.core.v2.physics.DynamicXpbdCloth;
import dev.archetype.vfx.core.v2.topology.HalfEdgeMesh;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class DynamicXpbdClothTest {

    @Test
    void testClothHangingUnderGravity() {
        HalfEdgeMesh mesh = new HalfEdgeMesh(32, 32);
        mesh.buildGrid(4, 4, 3.0, 3.0, 1.0, true);
        DynamicXpbdCloth cloth = new DynamicXpbdCloth(mesh);
        cloth.stretchCompliance = 0.01;

        // Step 10 frames
        for (int i = 0; i < 10; i++) {
            cloth.step(0.016);
        }

        // Top vertices (0..3) must remain at original positions
        for (int i = 0; i < 4; i++) {
            assertEquals(0.0, mesh.posY[i], 1e-6, "Pinned vertex must not move");
        }

        // Bottom vertices must have moved down under gravity
        for (int i = 12; i < 16; i++) {
            assertTrue(mesh.posY[i] < -3.0, "Free vertices must accelerate downwards");
            assertTrue(Double.isFinite(mesh.posY[i]));
            assertTrue(Double.isFinite(mesh.velY[i]));
        }
    }

    @Test
    void testClothSlicingAndFallingSeparation() {
        HalfEdgeMesh mesh = new HalfEdgeMesh(64, 64);
        mesh.buildGrid(4, 4, 3.0, 3.0, 1.0, true);
        DynamicXpbdCloth cloth = new DynamicXpbdCloth(mesh);

        // Slice horizontally at y = -1.5
        int cuts = mesh.slicePlane(0.0, -1.5, 0.0, 0.0, 1.0, 0.0);
        assertTrue(cuts > 0, "Must slice mesh");

        cloth.rebuildConstraints();

        // Step simulation for 0.5 seconds
        for (int i = 0; i < 30; i++) {
            cloth.step(0.016);
        }

        // Top pinned row remains at 0
        for (int i = 0; i < 4; i++) {
            assertEquals(0.0, mesh.posY[i], 1e-6);
        }

        // Vertices originally at bottom (y <= -2.0) must fall freely
        double maxBottomY = -999.0;
        for (int i = 12; i < 16; i++) {
            if (mesh.posY[i] > maxBottomY) maxBottomY = mesh.posY[i];
        }
        assertTrue(maxBottomY < -3.5, "Severed bottom piece must fall under gravity");
    }

    @Test
    void testDynamicStrainRupture() {
        HalfEdgeMesh mesh = new HalfEdgeMesh(16, 16);
        // Quad with 2 triangles: (0,1,2) and (1,3,2)
        int v0 = mesh.addVertex(0, 0, 0, 0, 0, 1.0, true);
        int v1 = mesh.addVertex(1, 0, 0, 1, 0, 1.0, true);
        int v2 = mesh.addVertex(0, -1, 0, 0, 1, 1.0, false);
        int v3 = mesh.addVertex(1, -1, 0, 1, 1, 1.0, false);

        mesh.addTriangle(v0, v1, v2);
        mesh.addTriangle(v1, v3, v2);
        mesh.linkTwins();

        DynamicXpbdCloth cloth = new DynamicXpbdCloth(mesh);
        cloth.tearStrain = 0.5; // Rupture if stretched > 50%

        // Pull v2 and v3 far down to cause excessive strain on the interior diagonal
        mesh.posY[v2] = -5.0;
        mesh.posY[v3] = -5.0;

        cloth.step(0.016);

        // Diagonal between v1 and v2 should rupture
        int interiorTwinCount = 0;
        for (int e = 0; e < mesh.halfEdgeCount; e++) {
            if (mesh.edgeTwin[e] != HalfEdgeMesh.NULL_INDEX) {
                interiorTwinCount++;
            }
        }
        assertEquals(0, interiorTwinCount, "Excessive strain must sever interior twin edge");
    }

    @Test
    void testSlitOpensUnderTensileForceWithoutSeamHinges() {
        HalfEdgeMesh mesh = new HalfEdgeMesh(32, 32);
        // Triangle with top vertex at (0, 1, 0) and bottom vertices at (-10, -1, 0) and (10, -1, 0)
        int v0 = mesh.addVertex(-10, -1, 0, 0, 0, 1.0, true);
        int v1 = mesh.addVertex(10, -1, 0, 1, 0, 1.0, true);
        int v2 = mesh.addVertex(0, 1, 0, 0.5f, 1, 1.0, false);
        mesh.addTriangle(v0, v1, v2);
        mesh.linkTwins();

        // Short blade cut at y = 0, x in [-0.5, 0.5]
        SweptBladeCutter blade = new SweptBladeCutter(-0.5, 0, 1, 0.5, 0, 1);
        blade.margin = 0;
        blade.updateBlade(-0.5, 0, -1, 0.5, 0, -1);
        int cuts = blade.cut(mesh);
        assertEquals(1, cuts, "Cut must succeed");

        DynamicXpbdCloth cloth = new DynamicXpbdCloth(mesh);
        cloth.stretchCompliance = 1e-4; // stiff cloth
        cloth.shearCompliance = 1e-4;  // diagonals keep pre-G3c stiffness semantics
        cloth.rebuildConstraints();

        // Find midpoint vertices of positive and negative lips near x=0, y=0
        int vPosLip = -1, vNegLip = -1;
        for (int v = 3; v < mesh.vertexCount; v++) {
            if (!mesh.vertexActive[v]) continue;
            if (Math.abs(mesh.posX[v]) < 0.1 && Math.abs(mesh.posY[v]) < 0.1) {
                if (vPosLip == -1) vPosLip = v;
                else if (vNegLip == -1) vNegLip = v;
            }
        }
        assertNotEquals(-1, vPosLip, "Positive lip midpoint vertex must exist");
        assertNotEquals(-1, vNegLip, "Negative lip midpoint vertex must exist");

        // Verify no dihedral bending hinge spans across the slit seam between vPosLip and vNegLip
        for (int h = 0; h < cloth.getHingeCount(); h++) {
            int oppA = cloth.getHingeOppositeA(h);
            int oppB = cloth.getHingeOppositeB(h);
            boolean spansSeam = (oppA == vPosLip && oppB == vNegLip) || (oppA == vNegLip && oppB == vPosLip);
            assertFalse(spansSeam, "No bending hinge may span across the slit seam");
        }

        // Pull top vertex v2 upwards
        mesh.velY[v2] = 20.0;

        // Step simulation for 10 frames
        for (int i = 0; i < 10; i++) {
            cloth.step(0.016);
        }

        // The slit must physically open: positive lip must have separated from negative lip
        double openingGap = Math.abs(mesh.posY[vPosLip] - mesh.posY[vNegLip]);
        assertTrue(openingGap > 0.02, "Slit lips must open physically under tensile force, got gap " + openingGap);

        // Intact cloth wings must maintain connection: all vertices remain finite
        for (int v = 0; v < mesh.vertexCount; v++) {
            if (mesh.vertexActive[v]) {
                assertTrue(Double.isFinite(mesh.posX[v]));
                assertTrue(Double.isFinite(mesh.posY[v]));
                assertTrue(Double.isFinite(mesh.posZ[v]));
            }
        }
    }

    @Test
    void testSteadyStateZeroAllocationDuringCollisionTicks() {
        HalfEdgeMesh mesh = new HalfEdgeMesh(32, 32);
        mesh.buildGrid(4, 4, 3.0, 3.0, 1.0, true);
        DynamicXpbdCloth cloth = new DynamicXpbdCloth(mesh);
        cloth.addCollider(dev.archetype.vfx.core.v2.collision.V2ContinuousCollider.sphere(0, -1.5, 0, 0.4, 0.2, 0.5));
        cloth.addCollider(dev.archetype.vfx.core.v2.collision.V2ContinuousCollider.sphere(1.0, -1.0, 0, 0.3, 0.2, 0.5));

        // Warm up long enough for every lazy capacity array and every JIT specialization to
        // settle. The legacy cloth gate uses 10_000 steps; 10 frames left the exact-zero window
        // measuring capacity growth instead of steady state.
        for (int i = 0; i < 10_000; i++) {
            cloth.step(0.016);
        }

        java.lang.management.ThreadMXBean threadBean = java.lang.management.ManagementFactory.getThreadMXBean();
        if (threadBean instanceof com.sun.management.ThreadMXBean sunBean) {
            // An unsupported counter must report SKIPPED, never a silent pass: a pass here
            // would be read as "zero bytes measured" when nothing was measured.
            org.junit.jupiter.api.Assumptions.assumeTrue(sunBean.isThreadAllocatedMemorySupported(),
                    "Thread allocation tracking is unavailable on this JVM");
            sunBean.setThreadAllocatedMemoryEnabled(true);
            long threadId = Thread.currentThread().threadId();

            long startBytes = sunBean.getThreadAllocatedBytes(threadId);
            for (int i = 0; i < 2000; i++) {
                cloth.step(0.016);
            }
            long endBytes = sunBean.getThreadAllocatedBytes(threadId);
            long delta = endBytes - startBytes;
            assertEquals(0, delta, "Steady-state cloth simulation ticks with collisions must produce zero heap allocation");
        } else {
            org.junit.jupiter.api.Assumptions.abort("Thread allocation tracking is unavailable on this JVM");
        }
    }

    @Test
    void testContinuousClothSelfCollision() {
        runContinuousClothSelfCollision();
    }

    @Test
    void continuousClothSelfCollisionAllocatesNothingInSteadyState() {
        var managementBean = java.lang.management.ManagementFactory.getThreadMXBean();
        if (!(managementBean instanceof com.sun.management.ThreadMXBean bean)
                || !bean.isThreadAllocatedMemorySupported()) {
            org.junit.jupiter.api.Assumptions.abort("Thread allocation tracking is unavailable on this JVM");
            return;
        }
        bean.setThreadAllocatedMemoryEnabled(true);
        DynamicXpbdCloth cloth = runContinuousClothSelfCollision();
        long threadId = Thread.currentThread().threadId();
        long startBytes = bean.getThreadAllocatedBytes(threadId);
        for (int i = 0; i < 20; i++) {
            cloth.step(0.016);
        }
        long endBytes = bean.getThreadAllocatedBytes(threadId);
        assertTrue(startBytes >= 0L, "Allocation counter returned no reading");
        assertEquals(0, endBytes - startBytes, "Continuous self-collision must produce 0 heap bytes at steady state");
    }

    private static DynamicXpbdCloth runContinuousClothSelfCollision() {
        HalfEdgeMesh mesh = new HalfEdgeMesh(64, 64);
        int v0 = mesh.addVertex(-0.5, 0.5, 0.15, 0, 0, 1.0, false);
        int v1 = mesh.addVertex(0.5, 0.5, 0.15, 1, 0, 1.0, false);
        int v2 = mesh.addVertex(0.0, -0.5, 0.15, 0.5f, 1, 1.0, false);
        mesh.addTriangle(v0, v1, v2);

        int v3 = mesh.addVertex(-0.5, 0.5, -0.15, 0, 0, 1.0, false);
        int v4 = mesh.addVertex(0.5, 0.5, -0.15, 1, 0, 1.0, false);
        int v5 = mesh.addVertex(0.0, -0.5, -0.15, 0.5f, 1, 1.0, false);
        mesh.addTriangle(v3, v4, v5);

        mesh.linkTwins();
        DynamicXpbdCloth cloth = new DynamicXpbdCloth(mesh);
        cloth.gravY = 0;
        cloth.selfCollisionThickness = 0.04;

        mesh.velZ[v0] = mesh.velZ[v1] = mesh.velZ[v2] = -5.0;
        mesh.velZ[v3] = mesh.velZ[v4] = mesh.velZ[v5] = 5.0;

        for (int i = 0; i < 15; i++) {
            cloth.step(0.016);
        }

        double zSheet1 = (mesh.posZ[v0] + mesh.posZ[v1] + mesh.posZ[v2]) / 3.0;
        double zSheet2 = (mesh.posZ[v3] + mesh.posZ[v4] + mesh.posZ[v5]) / 3.0;
        double sep = zSheet1 - zSheet2;

        assertTrue(sep >= 0.05, "Continuous self-collision must prevent sheets from penetrating through each other, got separation: " + sep);

        return cloth;
    }

    @Test
    void testSeparatingNormalHintsRecertifiedAndAccurate() {
        HalfEdgeMesh mesh = new HalfEdgeMesh(32, 32);
        mesh.buildGrid(4, 4, 2.0, 2.0, 1.0, true);
        DynamicXpbdCloth cloth = new DynamicXpbdCloth(mesh);
        var collider = dev.archetype.vfx.core.v2.collision.V2ContinuousCollider.sphere(0, -1.0, 0.0, 0.35, 0.0, 0.0);
        cloth.addCollider(collider);

        // Step 1: cloth drapes/collides with sphere; neighboring faces record separating hints
        cloth.step(0.016);
        // Step 2: separated candidate faces verify separation via normal hints
        cloth.step(0.016);
        assertTrue(cloth.faceHintHitCount() > 0 || cloth.vertexHintHitCount() > 0,
                "Fixture must exercise candidate separating normal hints");

        double[] zBefore = mesh.posZ.clone();

        // Adversarial test: Move collider directly into the cloth plane
        collider.updatePosition(0, -0.5, 0.0, 0, -0.5, 0.0);
        cloth.step(0.016);
        // Ensure collision was detected and vertices were pushed away despite hints
        boolean moved = false;
        for (int v = 0; v < mesh.vertexCount; v++) {
            if (!mesh.isPinned[v] && Math.abs(mesh.posZ[v] - zBefore[v]) > 0.01) {
                moved = true;
                break;
            }
        }
        assertTrue(moved, "Separating normal hints must never suppress actual collision response");
    }
}
