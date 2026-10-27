package dev.archetype.vfx.core;

import dev.archetype.vfx.core.v2.V2ClothInstance;
import dev.archetype.vfx.core.v2.V2RodInstance;
import dev.archetype.vfx.core.v2.render.DynamicMeshRenderBuffer;
import dev.archetype.vfx.core.v2.render.DynamicTubeRenderBuffer;
import dev.archetype.vfx.core.v2.topology.HalfEdgeMesh;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MeshFrameBufferTest {

    @Test
    void meshFrameBufferRejectsExcessCapacity() {
        var entry = new MeshFrameBuffer.Entry();
        assertThrows(CoreException.class, () -> entry.ensureCapacity(4097, 100));
        assertThrows(CoreException.class, () -> entry.ensureCapacity(100, 8193));
        assertThrows(CoreException.class, () -> new MeshFrameBuffer(33));
    }

    @Test
    void meshFrameBufferCopiesEntriesAndMetadataWithoutMutatingBuffers() {
        var source = new MeshFrameBuffer(2);
        var entry = source.getOrCreate("cloth_main");
        entry.setMetadata("cloth_main", 1, 0.5, 10, 2, 4, 2, -1, -2, -3, 1, 2, 3, true, false);

        float[] verts = new float[4 * MeshFrameBuffer.FLOATS_PER_VERTEX];
        for (int i = 0; i < verts.length; i++) verts[i] = (float) i;
        entry.writeVertices(verts, verts.length);

        int[] indices = new int[]{0, 1, 2, 2, 3, 0};
        entry.writeIndices(indices, indices.length);

        var dest = new MeshFrameBuffer(2);
        dest.copyFrom(source);

        assertEquals(1, dest.count());
        var destEntry = dest.find("cloth_main");
        assertNotNull(destEntry);
        assertEquals("cloth_main", destEntry.componentId());
        assertEquals(10, destEntry.poseRevision());
        assertEquals(2, destEntry.topologyRevision());
        assertEquals(4, destEntry.activeVertexCount());
        assertEquals(2, destEntry.activeTriangleCount());
        assertTrue(destEntry.doubleSided());
        assertFalse(destEntry.cull());
        assertEquals(-1.0, destEntry.minX());
        assertEquals(3.0, destEntry.maxZ());

        for (int i = 0; i < verts.length; i++) {
            assertEquals(verts[i], destEntry.getVertexFloat(i));
        }
        for (int i = 0; i < indices.length; i++) {
            assertEquals(indices[i], destEntry.getIndex(i));
        }
    }

    @Test
    void separatedPoseAndTopologyRevisionsInDynamicMesh() {
        var m = new HalfEdgeMesh(16, 16);
        int a = m.addVertex(0, 0, 0, 0, 0, 1, false);
        int b = m.addVertex(1, 0, 0, 1, 0, 1, false);
        int c = m.addVertex(0, 1, 0, 0, 1, 1, false);
        m.addTriangle(a, b, c);

        var buffer = new DynamicMeshRenderBuffer(16, 16);
        buffer.update(m);

        long topoRev1 = buffer.topologyRevision();
        long poseRev1 = buffer.poseRevision();
        assertTrue(topoRev1 > 0);
        assertTrue(poseRev1 > 0);

        // Move vertices without modifying topology:
        m.posX[a] += 1.0;
        m.posY[b] += 1.0;
        buffer.update(m);

        assertEquals(topoRev1, buffer.topologyRevision(), "Topology revision must NOT change when only positions move");
        assertTrue(buffer.poseRevision() > poseRev1, "Pose revision MUST increment when positions move");

        // Now modify topology:
        int d = m.addVertex(1, 1, 0, 1, 1, 1, false);
        m.addTriangle(b, d, c);
        buffer.update(m);

        assertTrue(buffer.topologyRevision() > topoRev1, "Topology revision MUST increment when a triangle is added");
    }

    @Test
    void separatedPoseAndTopologyRevisionsInDynamicTube() {
        var rodInstance = new V2RodInstance(8, 7, 6);
        rodInstance.initChain(4, 2.0, 1.0, 0.05, true);

        long topoRev1 = rodInstance.renderBuffer.topologyRevision();
        long poseRev1 = rodInstance.renderBuffer.poseRevision();
        assertTrue(topoRev1 > 0);
        assertTrue(poseRev1 > 0);

        // Simulate 3 physics steps:
        rodInstance.step(0.016);
        assertEquals(topoRev1, rodInstance.renderBuffer.topologyRevision(), "Tube topology revision must stay constant during simulation steps");
        assertTrue(rodInstance.renderBuffer.poseRevision() > poseRev1);

        // Sever a segment -> topology changes:
        rodInstance.sever(1);
        rodInstance.updateRenderBuffer();
        assertTrue(rodInstance.renderBuffer.topologyRevision() > topoRev1, "Tube topology revision MUST increment on segment severing");
    }

    @Test
    void multiSubstepSolveDoesNotRebuildMeshUntilPublish() {
        var cloth = new V2ClothInstance(16, 16);
        cloth.initGrid(4, 4, 1.0, 1.0, 1.0, true);

        long poseBefore = cloth.poseRevision();
        long topoBefore = cloth.topologyRevision();

        // 5 substeps of solve:
        for (int i = 0; i < 5; i++) {
            cloth.solve(0.005);
        }

        // Before publish, renderBuffer was not updated by solve:
        assertEquals(poseBefore, cloth.renderBuffer.poseRevision());

        // Publish once:
        cloth.publish();
        assertTrue(cloth.poseRevision() > poseBefore, "Publish should update render buffer once for all substeps");
        assertEquals(topoBefore, cloth.topologyRevision(), "Topology should remain unchanged during standard solve/publish");
    }
}
