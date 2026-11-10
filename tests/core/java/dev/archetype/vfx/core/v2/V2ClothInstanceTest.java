package dev.archetype.vfx.core.v2;

import dev.archetype.vfx.core.v2.collision.BallisticPunctureCutter;
import dev.archetype.vfx.core.v2.collision.SweptBladeCutter;
import dev.archetype.vfx.core.v2.collision.V2ContinuousCollider;
import dev.archetype.vfx.core.v2.physics.DynamicXpbdCloth;
import dev.archetype.vfx.core.v2.topology.HalfEdgeMesh;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class V2ClothInstanceTest {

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
/**
     * A large standalone cloth steps without colliders and produces finite velocities.
     *
     * <p>Ported from {@code CouplingCollisionRegressionTest.largeStandaloneClothWithoutColliders}
     * when the coupler tests were deleted with {@code V2SoftBodyCoupler}. The original sat in a
     * coupling suite but never touched the coupler - it only exercised V2ClothInstance, which is
     * still the production cloth path, so the case had to survive the cleanup.
     */
    @Test
    void largeStandaloneClothWithoutCollidersStaysFinite() {
        V2ClothInstance c = new V2ClothInstance(400, 600);
        c.initGrid(17, 17, 1, 1, 1, false);
        assertDoesNotThrow(() -> c.step(0.016));
        assertEquals(289, c.getActiveVertexCount());
        for (int i = 0; i < c.mesh.vertexCount; i++) {
            assertTrue(Double.isFinite(c.mesh.velY[i]), "vertex " + i + " must have finite velocity");
        }
    }

    /**
     * Topology may grow between steps without breaking the solver.
     *
     * <p>Ported from {@code CouplingCollisionRegressionTest.topologyGrowthWithoutColliders} for the
     * same reason: it exercises DynamicXpbdCloth directly, not the deleted coupler.
     */
    @Test
    void topologyGrowthWithoutCollidersRebuildsCleanly() {
        DynamicXpbdCloth c = new DynamicXpbdCloth(new HalfEdgeMesh(512, 1024));
        // addVertex(x, y, z, uCoord, vCoord, inverseMass, pinned)
        int a = c.mesh.addVertex(0, 0, 0, 0f, 0f, 1, false);
        int b = c.mesh.addVertex(1, 0, 0, 1f, 0f, 1, false);
        int d = c.mesh.addVertex(0, 1, 0, 0f, 1f, 1, false);
        c.mesh.addTriangle(a, b, d);
        c.mesh.linkTwins();
        c.rebuildConstraints();
        c.step(0.01);
        int before = c.mesh.vertexCount;
        for (int i = before; i < 300; i++) c.mesh.addVertex(i, 0, 0, 0f, 0f, 1, false);
        assertDoesNotThrow(() -> c.step(0.01));
        assertEquals(300, c.mesh.vertexCount);
    }
}