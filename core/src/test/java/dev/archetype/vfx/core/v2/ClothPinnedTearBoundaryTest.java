package dev.archetype.vfx.core.v2;

import dev.archetype.vfx.core.v2.physics.DynamicXpbdCloth;
import dev.archetype.vfx.core.v2.topology.HalfEdgeMesh;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * P7 gap (b) regression (ARCHITECTURE_DEBT_REPAIR_PLAN): pinned-mass tear
 * boundary on the V2 cloth. Oracle was pinned from source BEFORE writing this
 * test (HalfEdgeMesh.tearEdge:1319-1359):
 *
 *  1. A pinned original vertex keeps its pin across a tear — `isPinned` stays
 *     true and `invMass` is NOT rewritten (the mass split at :1348-1349 is
 *     guarded by `!isPinned`).
 *  2. The duplicated flap vertex is NEVER pinned ("detached flap is NOT pinned
 *     to world anchor", :1351-1353): `isPinned == false`, `invMass > 0`
 *     derived from `estimatePinnedMaterialMass` of the pinned original.
 *  3. Duplicate inherits position/prev/velocity but not the pin.
 *
 * Consequence under gravity: the pinned corner stays anchored while the
 * detached flap (duplicate vertex) falls — the tear does not rip the pin off
 * nor freeze the flap.
 */
class ClothPinnedTearBoundaryTest {

    /** 4×4 grid cloth pinned along the TOP edge, gravity pulls down.
     *  A grid corner owns only boundary edges (no twin), so the pinned vertex
     *  under test must be a mid-edge pinned vertex (v13) whose vertical edge
     *  (9,13) is shared by two triangles. */
    private static DynamicXpbdCloth pinnedCornerCloth() {
        var mesh = new HalfEdgeMesh(16, 18);
        int w = 4, h = 4;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                boolean pinned = (y == h - 1); // full TOP edge
                mesh.addVertex(x, y, 0, x, y, 0, x / (float) (w - 1), y / (float) (h - 1),
                        pinned ? 0.0 : 1.0 / 0.25, pinned);
            }
        }
        for (int y = 0; y < h - 1; y++) {
            for (int x = 0; x < w - 1; x++) {
                int a = y * w + x, b = y * w + x + 1, c = (y + 1) * w + x + 1, d = (y + 1) * w + x;
                mesh.addTriangle(a, b, c);
                mesh.addTriangle(a, c, d);
            }
        }
        mesh.linkTwins(); // half-edge twins are wired explicitly (HalfEdgeMesh:331)
        var cloth = new DynamicXpbdCloth(mesh);
        cloth.gravY = -10.0;
        cloth.tearStrain = 0.0; // manual tear only
        return cloth;
    }

    @Test
    void tearingAnEdgeAtAPinnedVertexKeepsThePinAndUnpinsTheDuplicate() {
        var cloth = pinnedCornerCloth();
        var mesh = cloth.mesh;
        // Settle a few steps so positions/prev/velocity are initialized.
        for (int i = 0; i < 5; i++) cloth.step(1 / 60.0);

        // Pick a pinned vertex that actually OWNS a tearable interior edge:
        // grid corners own only boundary edges (no twin), mid-edge pinned
        // vertices (e.g. v13 on the pinned top row) own shared edges.
        int pinnedVertex = -1;
        for (int v = 0; v < mesh.vertexCount; v++) {
            if (!mesh.isPinned[v]) continue;
            for (int e = 0; e < mesh.halfEdgeCount; e++) {
                if (!mesh.edgeActive[e] || mesh.edgeOrigin[e] != v) continue;
                int twin = mesh.edgeTwin[e];
                if (twin != HalfEdgeMesh.NULL_INDEX && mesh.edgeActive[twin]) { pinnedVertex = v; break; }
            }
            if (pinnedVertex >= 0) break;
        }
        assertTrue(pinnedVertex >= 0, "fixture must have a pinned vertex owning a tearable edge");
        double pinnedX = mesh.posX[pinnedVertex], pinnedY = mesh.posY[pinnedVertex], pinnedZ = mesh.posZ[pinnedVertex];

        // Find an active interior half-edge with an ACTIVE TWIN whose origin is the
        // pinned vertex. addTriangle+linkTwins wires each undirected edge twice
        // (once per direction); the pinned corner's interior edges qualify.
        int tearEdge = -1;
        for (int e = 0; e < mesh.halfEdgeCount; e++) {
            if (!mesh.edgeActive[e]) continue;
            int twin = mesh.edgeTwin[e];
            if (twin == HalfEdgeMesh.NULL_INDEX || !mesh.edgeActive[twin]) continue;
            // tearEdge uses edgeOrigin[e] as vA — search both orientations.
            if (mesh.edgeOrigin[e] == pinnedVertex || mesh.edgeOrigin[twin] == pinnedVertex) {
                tearEdge = mesh.edgeOrigin[e] == pinnedVertex ? e : twin;
                break;
            }
        }
        assertTrue(tearEdge >= 0, "fixture must have a tearable edge at the pinned vertex");
        int vA = mesh.edgeOrigin[tearEdge];
        int vB = mesh.edgeOrigin[mesh.edgeNext[tearEdge]];
        assertFalse(mesh.isPinned[vB], "the other endpoint must be free for the copy-state oracle");
        mesh.velX[vB] = 0.75; mesh.velY[vB] = -1.5; mesh.velZ[vB] = 0.25;
        mesh.prevX[vB] = mesh.posX[vB] - mesh.velX[vB] / 60;
        mesh.prevY[vB] = mesh.posY[vB] - mesh.velY[vB] / 60;
        mesh.prevZ[vB] = mesh.posZ[vB] - mesh.velZ[vB] / 60;
        double[] expectedA = vertexState(mesh, vA), expectedB = vertexState(mesh, vB);
        int vADupExpected = mesh.vertexCount; // duplicates are appended (vA then vB)

        assertTrue(mesh.tearEdge(tearEdge), "tear at the pinned boundary must succeed");

        // Oracle 1: the original pinned vertex keeps its pin untouched.
        assertTrue(mesh.isPinned[vA], "original pinned vertex must stay pinned after tear");
        assertEquals(0.0, mesh.invMass[vA], 0.0, "pinned vertex invMass must stay exactly 0 (guard :1348)");

        // Oracle 2: both duplicates are unpinned with positive mass.
        int vADup = vADupExpected, vBDup = vADupExpected + 1;
        assertEquals(vADupExpected + 2, mesh.vertexCount, "tear must create both endpoint duplicates");
        assertFalse(mesh.isPinned[vADup], "duplicate of pinned vertex must NOT be pinned (:1352)");
        assertTrue(mesh.invMass[vADup] > 0, "duplicate must carry positive mass from estimatePinnedMaterialMass");
        assertFalse(mesh.isPinned[vBDup], "duplicate of the other endpoint must not be pinned either");
        assertTrue(mesh.invMass[vBDup] > 0, "second duplicate must carry positive mass");

        // Oracle 3: duplicate inherits position/prev/velocity, not the pin.
        assertArrayEquals(expectedA, vertexState(mesh, vADup), 0, "first duplicate copies position/prev/velocity on all axes");
        assertArrayEquals(expectedB, vertexState(mesh, vBDup), 0, "second duplicate copies position/prev/velocity on all axes");

        // Behavior: step after tear — the pin holds, the detached flap moves.
        double flapY = mesh.posY[vADup];
        for (int i = 0; i < 10; i++) cloth.step(1 / 60.0);
        assertEquals(pinnedX, mesh.posX[pinnedVertex], 1e-9, "pinned vertex must not move (x)");
        assertEquals(pinnedY, mesh.posY[pinnedVertex], 1e-9, "pinned vertex must not move (y)");
        assertEquals(pinnedZ, mesh.posZ[pinnedVertex], 1e-9, "pinned vertex must not move (z)");
        assertTrue(Math.abs(mesh.posY[vADup] - flapY) > 1e-6,
                "detached flap duplicate must fall under gravity after the tear");
    }

    @Test
    void tearingInteriorEdgeSplitsAndConservesEndpointMass() {
        var cloth = pinnedCornerCloth();
        var mesh = cloth.mesh;
        for (int i = 0; i < 5; i++) cloth.step(1 / 60.0);

        // Find an interior edge (both endpoints unpinned, twin face active).
        int tearEdge = -1, vA = -1, vB = -1;
        for (int e = 0; e < mesh.halfEdgeCount; e++) {
            if (!mesh.edgeActive[e]) continue;
            int twin = mesh.edgeTwin[e];
            if (twin == HalfEdgeMesh.NULL_INDEX || !mesh.edgeActive[twin]) continue;
            int a = mesh.edgeOrigin[e], b = mesh.edgeOrigin[mesh.edgeNext[e]];
            if (!mesh.isPinned[a] && !mesh.isPinned[b] && mesh.edgeFace[twin] >= 0) { tearEdge = e; vA = a; vB = b; break; }
        }
        assertTrue(tearEdge >= 0, "fixture must have an interior tearable edge");
        double totalMassA = 1.0 / mesh.invMass[vA], totalMassB = 1.0 / mesh.invMass[vB];
        int firstDuplicate = mesh.vertexCount;

        assertTrue(mesh.tearEdge(tearEdge));
        assertEquals(firstDuplicate + 2, mesh.vertexCount, "mass oracle requires both new vertices");

        // Interior split: both original endpoints stay positive (they are unpinned).
        assertTrue(mesh.invMass[vA] > 0 && Double.isFinite(mesh.invMass[vA]), "unpinned original keeps positive invMass");
        assertTrue(mesh.invMass[vB] > 0 && Double.isFinite(mesh.invMass[vB]), "unpinned second endpoint keeps positive invMass");
        // Both endpoint checks are mandatory; a failed duplicate search cannot skip the oracle.
        assertEndpointMass(mesh, vA, firstDuplicate, totalMassA);
        assertEndpointMass(mesh, vB, firstDuplicate + 1, totalMassB);
    }

    private static double[] vertexState(HalfEdgeMesh mesh, int vertex) {
        return new double[]{mesh.posX[vertex], mesh.posY[vertex], mesh.posZ[vertex],
                mesh.prevX[vertex], mesh.prevY[vertex], mesh.prevZ[vertex],
                mesh.velX[vertex], mesh.velY[vertex], mesh.velZ[vertex]};
    }

    private static void assertEndpointMass(HalfEdgeMesh mesh, int original, int duplicate, double before) {
        assertTrue(mesh.vertexActive[duplicate], "duplicate must be active");
        assertFalse(mesh.isPinned[duplicate], "duplicate must be free");
        assertTrue(mesh.invMass[duplicate] > 0 && Double.isFinite(mesh.invMass[duplicate]));
        assertEquals(before, 1.0 / mesh.invMass[original] + 1.0 / mesh.invMass[duplicate], 1e-9,
                "original and duplicate must conserve each endpoint's mass");
    }
}
