package dev.archetype.vfx.core.v2;

import dev.archetype.vfx.core.v2.physics.BranchingCosseratRod;
import dev.archetype.vfx.core.v2.render.ContinuousTubeBuilder;
import dev.archetype.vfx.core.v2.render.DynamicTubeRenderBuffer;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

public class ContinuousTubeTest {

    @Test
    void linearChainUsesContinuousTubeWithSharedJointRings() {
        int nodes = 5;
        int radialSegments = 8;
        V2RodInstance rodInst = new V2RodInstance(16, 16, radialSegments);
        rodInst.initChain(nodes, 4.0, 1.0, 0.2, true);

        DynamicTubeRenderBuffer buf = rodInst.renderBuffer;
        assertTrue(buf.isContinuousChain(), "Linear rod chain must be recognized as continuous tube");

        // Shared rings: nodes * (radialSegments + 1) vertices
        int expectedVertices = nodes * (radialSegments + 1);
        assertEquals(expectedVertices, buf.activeVertexCount);

        // Triangles: (nodes - 1) * radialSegments * 2
        int expectedTriangles = (nodes - 1) * radialSegments * 2;
        assertEquals(expectedTriangles, buf.activeTriangleCount);

        // Verify index count
        assertEquals(expectedTriangles * 3, buf.getIndexCount());

        // Verify vertex properties
        for (int i = 0; i < buf.activeVertexCount; i++) {
            int base = i * DynamicTubeRenderBuffer.FLOATS_PER_VERTEX;
            float vx = buf.getVertexFloat(base);
            float vy = buf.getVertexFloat(base + 1);
            float vz = buf.getVertexFloat(base + 2);
            float nx = buf.getVertexFloat(base + 3);
            float ny = buf.getVertexFloat(base + 4);
            float nz = buf.getVertexFloat(base + 5);
            float u = buf.getVertexFloat(base + 6);
            float v = buf.getVertexFloat(base + 7);

            assertFalse(Float.isNaN(vx) || Float.isNaN(vy) || Float.isNaN(vz), "Vertex positions must be finite");
            assertFalse(Float.isNaN(nx) || Float.isNaN(ny) || Float.isNaN(nz), "Normals must be finite");
            assertTrue(u >= 0.0f && u <= 1.0f, "U must be normalized [0, 1]");
            assertTrue(v >= 0.0f && v <= 4.0f + 1e-4f, "V must follow accumulated rest length");

            // Unit normal length ~ 1.0
            float normalLen = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
            assertEquals(1.0f, normalLen, 1e-4f, "Normal must be unit length");
        }
    }

    @Test
    void continuousUVProgressesMonotonicallyAlongLength() {
        int nodes = 4;
        int radialSegments = 6;
        V2RodInstance rodInst = new V2RodInstance(16, 16, radialSegments);
        rodInst.initChain(nodes, 6.0, 1.0, 0.1, true);

        DynamicTubeRenderBuffer buf = rodInst.renderBuffer;
        int ringSize = radialSegments + 1;

        // V should be constant around each ring, and strictly increasing from ring to ring
        float prevRingV = -1.0f;
        for (int n = 0; n < nodes; n++) {
            float ringV = buf.getVertexFloat((n * ringSize) * DynamicTubeRenderBuffer.FLOATS_PER_VERTEX + 7);
            assertTrue(ringV > prevRingV, "V must strictly increase from ring to ring along rest length");
            prevRingV = ringV;

            for (int k = 0; k < ringSize; k++) {
                int vertIdx = n * ringSize + k;
                float v = buf.getVertexFloat(vertIdx * DynamicTubeRenderBuffer.FLOATS_PER_VERTEX + 7);
                assertEquals(ringV, v, 1e-5f, "V must be constant around ring");
                float u = buf.getVertexFloat(vertIdx * DynamicTubeRenderBuffer.FLOATS_PER_VERTEX + 6);
                assertEquals((float) k / radialSegments, u, 1e-5f, "U must advance around circumference");
            }
        }
        assertEquals(0.0f, buf.getVertexFloat(7), 1e-5f, "First ring V must be 0");
        assertEquals(6.0f, prevRingV, 1e-4f, "Last ring V must equal total rest length (6.0)");
    }

    @Test
    void branchingTreeFallsBackToLegacyExtrusion() {
        int radialSegments = 6;
        V2RodInstance rodInst = new V2RodInstance(32, 32, radialSegments);
        rodInst.initTree(2, 2, 1.0, 1.0, 0.1, true);

        DynamicTubeRenderBuffer buf = rodInst.renderBuffer;
        assertFalse(buf.isContinuousChain(), "Branching tree must NOT be treated as linear chain");

        // Segment-by-segment: each segment has (radialSegments + 1) * 2 vertices
        int expectedVertices = rodInst.rod.segmentCount * 2 * (radialSegments + 1);
        assertEquals(expectedVertices, buf.activeVertexCount);
    }

    @Test
    void sharpBendAndCoincidentNodesDoNotProduceNaN() {
        ContinuousTubeBuilder builder = new ContinuousTubeBuilder();
        BranchingCosseratRod rod = new BranchingCosseratRod(8, 8);

        // Create 3 nodes in folded 180-degree hairpin configuration
        int n0 = rod.addNode(0, 0, 0, 1.0, true);
        int n1 = rod.addNode(1, 0, 0, 1.0, false);
        int n2 = rod.addNode(0, 0, 0, 1.0, false); // folded back to (0, 0, 0)
        rod.addSegment(n0, n1, 0.1);
        rod.addSegment(n1, n2, 0.1);

        assertTrue(builder.analyzeLinearChain(rod));

        DynamicTubeRenderBuffer buf = new DynamicTubeRenderBuffer(4, 6);
        buf.update(rod);

        for (int i = 0; i < buf.activeVertexCount; i++) {
            int base = i * DynamicTubeRenderBuffer.FLOATS_PER_VERTEX;
            for (int f = 0; f < DynamicTubeRenderBuffer.FLOATS_PER_VERTEX; f++) {
                assertFalse(Float.isNaN(buf.getVertexFloat(base + f)), "No NaN in folded rod");
            }
        }
    }
}
