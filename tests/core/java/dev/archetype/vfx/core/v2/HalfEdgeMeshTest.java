package dev.archetype.vfx.core.v2;

import dev.archetype.vfx.core.v2.collision.SweptBladeCutter;
import dev.archetype.vfx.core.v2.topology.HalfEdgeMesh;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class HalfEdgeMeshTest {

    @Test
    void testGridGenerationAndTopology() {
        HalfEdgeMesh mesh = new HalfEdgeMesh(32, 32);
        mesh.buildGrid(4, 4, 3.0, 3.0, 1.0, true);

        assertEquals(16, mesh.vertexCount);
        assertEquals(18, mesh.faceCount); // 3x3 quads * 2 = 18 triangles
        assertEquals(54, mesh.halfEdgeCount); // 18 * 3 = 54 half-edges

        // Top row vertices (y=0) should be pinned
        for (int i = 0; i < 4; i++) {
            assertTrue(mesh.isPinned[i]);
            assertEquals(0.0, mesh.invMass[i], 1e-9);
        }
        // Non-top vertices should not be pinned
        for (int i = 4; i < 16; i++) {
            assertFalse(mesh.isPinned[i]);
            assertTrue(mesh.invMass[i] > 0.0);
        }

        // Check twin pairing
        int pairedCount = 0;
        for (int e = 0; e < mesh.halfEdgeCount; e++) {
            int twin = mesh.edgeTwin[e];
            if (twin != HalfEdgeMesh.NULL_INDEX) {
                assertEquals(e, mesh.edgeTwin[twin], "Twin relationship must be symmetric");
                pairedCount++;
            }
        }
        assertTrue(pairedCount > 0, "Interior edges must have twins");
    }

    @Test
    void testExactCsgPlaneSlicing() {
        HalfEdgeMesh mesh = new HalfEdgeMesh(64, 64);
        mesh.buildGrid(4, 4, 3.0, 3.0, 1.0, true);

        // Grid spans y in [0, -3.0]. Slice horizontally at y = -1.5
        // Plane passing through (0, -1.5, 0) with normal (0, 1, 0)
        int cutFaces = mesh.slicePlane(0.0, -1.5, 0.0, 0.0, 1.0, 0.0);
        assertTrue(cutFaces > 0, "Plane must cut intersected triangles");

        // Verify active faces increased (subdivided into 3 triangles per cut quad)
        int activeFaces = 0;
        for (int f = 0; f < mesh.faceCount; f++) {
            if (mesh.faceActive[f]) activeFaces++;
        }
        assertTrue(activeFaces > 18, "Subdivision must increase active faces");

        // Verify no twin half-edge crosses the cut line between positive and negative half-spaces
        for (int e = 0; e < mesh.halfEdgeCount; e++) {
            if (!mesh.edgeActive[e]) continue;
            int twin = mesh.edgeTwin[e];
            if (twin != HalfEdgeMesh.NULL_INDEX && mesh.edgeActive[twin]) {
                int vA = mesh.edgeOrigin[e];
                int vB = mesh.edgeOrigin[twin];
                // Both origins should be on the same side or within epsilon of plane
                double dyA = mesh.posY[vA] - (-1.5);
                double dyB = mesh.posY[vB] - (-1.5);
                if (Math.abs(dyA) > 1e-4 && Math.abs(dyB) > 1e-4) {
                    assertEquals(Math.signum(dyA), Math.signum(dyB), 1e-5,
                            "Twins cannot link across the cut plane");
                }
            }
        }
    }

    @Test
    void testEdgeTearing() {
        HalfEdgeMesh mesh = new HalfEdgeMesh(32, 32);
        mesh.buildGrid(3, 3, 2.0, 2.0, 1.0, false);

        // Find an interior half-edge with a twin
        int targetEdge = HalfEdgeMesh.NULL_INDEX;
        for (int e = 0; e < mesh.halfEdgeCount; e++) {
            if (mesh.edgeActive[e] && mesh.edgeTwin[e] != HalfEdgeMesh.NULL_INDEX) {
                targetEdge = e;
                break;
            }
        }
        assertNotEquals(HalfEdgeMesh.NULL_INDEX, targetEdge);

        int oldVertexCount = mesh.vertexCount;
        int twin = mesh.edgeTwin[targetEdge];

        boolean torn = mesh.tearEdge(targetEdge);
        assertTrue(torn);
        assertEquals(HalfEdgeMesh.NULL_INDEX, mesh.edgeTwin[targetEdge]);
        assertEquals(HalfEdgeMesh.NULL_INDEX, mesh.edgeTwin[twin]);
        assertEquals(oldVertexCount + 2, mesh.vertexCount, "Tearing must duplicate vertices along the torn edge");
    }

    @Test
    void testBufferExport() {
        HalfEdgeMesh mesh = new HalfEdgeMesh(16, 16);
        mesh.buildGrid(2, 2, 1.0, 1.0, 1.0, false);

        float[] pos = new float[mesh.vertexCount * 3];
        float[] norm = new float[mesh.vertexCount * 3];
        float[] uv = new float[mesh.vertexCount * 2];
        int[] indices = new int[mesh.faceCount * 3];

        int tris = mesh.exportBuffers(pos, norm, uv, indices);
        assertEquals(2, tris); // 1 quad = 2 tris

        // Verify normal is unit vector pointing in Z direction (grid is in XY plane)
        for (int i = 0; i < mesh.vertexCount; i++) {
            float nx = norm[i * 3];
            float ny = norm[i * 3 + 1];
            float nz = norm[i * 3 + 2];
            float len = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
            assertEquals(1.0f, len, 1e-4f, "Normals must be normalized");
        }
    }

    @Test
    void testTearEdgePinnedAnchorLogic() {
        HalfEdgeMesh mesh = new HalfEdgeMesh(32, 32);
        mesh.buildGrid(3, 3, 2.0, 2.0, 1.0, true);

        // Find an edge between pinned top vertices (y=0: vertices 0, 1, 2)
        int targetEdge = HalfEdgeMesh.NULL_INDEX;
        for (int e = 0; e < mesh.halfEdgeCount; e++) {
            if (!mesh.edgeActive[e]) continue;
            int vFrom = mesh.edgeOrigin[e];
            if (mesh.isPinned[vFrom] && mesh.edgeTwin[e] != HalfEdgeMesh.NULL_INDEX) {
                targetEdge = e;
                break;
            }
        }
        assertNotEquals(HalfEdgeMesh.NULL_INDEX, targetEdge);
        int vA = mesh.edgeOrigin[targetEdge];
        assertTrue(mesh.isPinned[vA]);

        int initialVertexCount = mesh.vertexCount;
        boolean torn = mesh.tearEdge(targetEdge);
        assertTrue(torn);

        // Original vertex vA remains pinned at world anchor
        assertTrue(mesh.isPinned[vA]);
        assertEquals(0.0, mesh.invMass[vA], 1e-9);

        // Duplicate vertex vA_dup belongs to the detached flap and must NOT be pinned
        int vA_dup = initialVertexCount; // first duplicated vertex
        assertFalse(mesh.isPinned[vA_dup], "Detached flap vertex must not remain pinned");
        assertTrue(mesh.invMass[vA_dup] > 0.0, "Detached flap vertex must have finite positive mass");
    }

    @Test
    void testRestAreaInvarianceUnderDeformation() {
        HalfEdgeMesh mesh = new HalfEdgeMesh(32, 32);
        mesh.buildGrid(3, 3, 2.0, 2.0, 1.0, false);
        double initialTotalMass = mesh.computeTotalMass();
        assertEquals(1.0, initialTotalMass, 1e-6);

        // Heavily deform mesh (simulate 2x stretch in X)
        for (int i = 0; i < mesh.vertexCount; i++) {
            mesh.posX[i] *= 2.0;
        }

        // Slice mesh in deformed state
        int cuts = mesh.slicePlane(0.0, -1.0, 0.0, 0.0, 1.0, 0.0);
        assertTrue(cuts > 0);

        // Total mass must still be strictly conserved
        double postSliceMass = mesh.computeTotalMass();
        assertEquals(1.0, postSliceMass, 1e-6, "Mass must be conserved and invariant to rest-area deformation");
    }

    @Test
    void testRestAreaPreservedExactAfterSlice() {
        HalfEdgeMesh mesh = new HalfEdgeMesh(16, 16);
        // Triangle with vertices (0,0,0), (1,0,0), (0,1,0) -> initial rest area = 0.5
        int v0 = mesh.addVertex(0.0, 0.0, 0.0, 0, 0, 1.0, false);
        int v1 = mesh.addVertex(1.0, 0.0, 0.0, 1, 0, 1.0, false);
        int v2 = mesh.addVertex(0.0, 1.0, 0.0, 0, 1, 1.0, false);
        int f0 = mesh.addTriangle(v0, v1, v2);

        assertEquals(0.5, mesh.faceRestArea[f0], 1e-6);

        // Deform triangle heavily (stretch 10x in X): deformed area is now 5.0
        mesh.posX[v1] = 10.0;
        assertEquals(5.0, mesh.computeFaceArea(f0), 1e-6);

        // Slice deformed triangle at x = 5.0
        int cuts = mesh.slicePlane(5.0, 0.0, 0.0, 1.0, 0.0, 0.0);
        assertEquals(1, cuts);

        // Sum of rest area of the resulting active child triangles must be EXACTLY 0.5, not 0 and not 5.0
        double totalChildRestArea = 0.0;
        for (int f = 0; f < mesh.faceCount; f++) {
            if (mesh.faceActive[f]) {
                totalChildRestArea += mesh.faceRestArea[f];
            }
        }
        assertEquals(0.5, totalChildRestArea, 1e-6, "Sum of child rest areas must equal original 0.5 rest area");
    }

    @Test
    void testShortInternalCutCreatesOpenSeamBoundary() {
        HalfEdgeMesh m = new HalfEdgeMesh(32, 32);
        int v0 = m.addVertex(-10, -1, 0, 0, 0, 1.0, false);
        int v1 = m.addVertex(10, -1, 0, 1, 0, 1.0, false);
        int v2 = m.addVertex(0, 1, 0, 0, 1, 1.0, false);
        m.addTriangle(v0, v1, v2);
        m.linkTwins();

        SweptBladeCutter blade = new SweptBladeCutter(-0.5, 0, 1, 0.5, 0, 1);
        blade.margin = 0;
        blade.updateBlade(-0.5, 0, -1, 0.5, 0, -1);
        int cuts = blade.cut(m);
        assertEquals(1, cuts, "Cut must succeed");

        int seamEdges = 0, seamTwinned = 0, seamBoundary = 0;
        int badBoundaryOutsideSeam = 0;

        for (int e = 0; e < m.halfEdgeCount; e++) {
            if (!m.edgeActive[e]) continue;
            int a = m.edgeOrigin[e], b = m.edgeOrigin[m.edgeNext[e]];
            boolean onCutLine = Math.abs(m.posY[a]) < 1e-9 && Math.abs(m.posY[b]) < 1e-9
                    && Math.abs(m.posX[a]) <= 0.500000001 && Math.abs(m.posX[b]) <= 0.500000001;

            if (onCutLine) {
                seamEdges++;
                if (m.edgeTwin[e] != HalfEdgeMesh.NULL_INDEX) seamTwinned++;
                else seamBoundary++;
            } else if (m.edgeTwin[e] == HalfEdgeMesh.NULL_INDEX) {
                // Must be one of the original 3 boundary edges
                boolean isOrigBoundary = (Math.abs(m.posY[a] + 1) < 1e-9 && Math.abs(m.posY[b] + 1) < 1e-9)
                        || (Math.abs(m.posY[a] - 0.2 * m.posX[a] - 1) < 1e-9 && Math.abs(m.posY[b] - 0.2 * m.posX[b] - 1) < 1e-9)
                        || (Math.abs(m.posY[a] + 0.2 * m.posX[a] - 1) < 1e-9 && Math.abs(m.posY[b] + 0.2 * m.posX[b] - 1) < 1e-9);
                if (!isOrigBoundary) {
                    badBoundaryOutsideSeam++;
                }
            }
        }

        assertTrue(seamEdges >= 2, "Must produce directed seam edges along cut lips");
        assertEquals(0, seamTwinned, "Cut seam lips must NEVER be twinned together");
        assertEquals(seamEdges, seamBoundary, "All cut seam edges must be open boundary edges");
        assertEquals(0, badBoundaryOutsideSeam, "Must have zero unmatched internal boundary edges outside seam");
    }

    @Test
    void testStretchedCutPreservesUncutEdgeRestLength() {
        HalfEdgeMesh m = new HalfEdgeMesh(32, 32);
        int a = m.addVertex(-10, -1, 0, 0, 0, 1.0, false);
        int b = m.addVertex(10, -1, 0, 0, 0, 1.0, false);
        int c = m.addVertex(0, 1, 0, 0, 0, 1.0, false);
        m.addTriangle(a, b, c);
        m.linkTwins();

        double originalRest = m.edgeRestLength[0];
        assertEquals(20.0, originalRest, 1e-9);

        // Stretch mesh base from length 20 to 40
        m.posX[a] = -20;
        m.posX[b] = 20;
        assertEquals(40.0, m.distance(a, b), 1e-9);

        SweptBladeCutter blade = new SweptBladeCutter(-0.5, 0, 1, 0.5, 0, 1);
        blade.margin = 0;
        blade.updateBlade(-0.5, 0, -1, 0.5, 0, -1);
        int cuts = blade.cut(m);
        assertEquals(1, cuts, "Cut must succeed");

        double retainedRest = -1.0;
        for (int e = 0; e < m.halfEdgeCount; e++) {
            if (m.edgeActive[e]) {
                int ea = m.edgeOrigin[e];
                int eb = m.edgeOrigin[m.edgeNext[e]];
                if ((ea == a && eb == b) || (ea == b && eb == a)) {
                    retainedRest = m.edgeRestLength[e];
                }
            }
        }
        assertEquals(20.0, retainedRest, 1e-9, "Uncut edge must retain original rest length of 20, not deformed length of 40");
    }
}
