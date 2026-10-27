package dev.archetype.vfx.core.v2;

import dev.archetype.vfx.core.v2.collision.BallisticPunctureCutter;
import dev.archetype.vfx.core.v2.physics.DynamicXpbdCloth;
import dev.archetype.vfx.core.v2.render.DynamicMeshRenderBuffer;
import dev.archetype.vfx.core.v2.topology.HalfEdgeMesh;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BallisticPunctureAndRenderTest {

    @Test
    void testBallisticPunctureCoreHoleAndImpulse() {
        HalfEdgeMesh mesh = new HalfEdgeMesh(64, 64);
        mesh.buildGrid(6, 6, 3.0, 3.0, 1.0, true);
        DynamicXpbdCloth cloth = new DynamicXpbdCloth(mesh);

        // Projectile impacts center (0, -1.5, 0) flying along +Z
        BallisticPunctureCutter projectile = new BallisticPunctureCutter(
                0.0, -1.5, -0.1,
                0.0, 0.0, 1.0,
                0.35, 1.0
        );
        projectile.impulse = 8.0;

        int modifications = projectile.puncture(mesh);
        assertTrue(modifications > 0, "Projectile must puncture and cut mesh");

        cloth.rebuildConstraints();

        // Check that surrounding vertices received +Z impulse
        boolean hasZVelocity = false;
        for (int v = 0; v < mesh.vertexCount; v++) {
            if (mesh.vertexActive[v] && mesh.velZ[v] > 1.0) {
                hasZVelocity = true;
                break;
            }
        }
        assertTrue(hasZVelocity, "Surrounding flaps must receive kinetic impulse along projectile direction");

        // Step simulation for 15 frames
        for (int i = 0; i < 15; i++) {
            cloth.step(0.016);
        }

        // Verify torn flaps flared into +Z space
        double maxZ = -999.0;
        for (int v = 0; v < mesh.vertexCount; v++) {
            if (mesh.vertexActive[v] && mesh.posZ[v] > maxZ) {
                maxZ = mesh.posZ[v];
            }
        }
        assertTrue(maxZ > 0.05, "Punctured flaps must flap backward along projectile path");
    }

    @Test
    void testDynamicMeshRenderBufferPacking() {
        HalfEdgeMesh mesh = new HalfEdgeMesh(32, 32);
        mesh.buildGrid(4, 4, 3.0, 3.0, 1.0, false);

        DynamicMeshRenderBuffer renderBuf = new DynamicMeshRenderBuffer(32, 32);
        renderBuf.update(mesh);

        assertEquals(16, renderBuf.activeVertexCount);
        assertEquals(18, renderBuf.activeTriangleCount);
        assertEquals(54, renderBuf.getIndexCount());

        FloatBuffer vb = renderBuf.getVertexBuffer();
        IntBuffer ib = renderBuf.getIndexBuffer();

        assertNotNull(vb);
        assertNotNull(ib);
        assertEquals(16 * DynamicMeshRenderBuffer.FLOATS_PER_VERTEX, vb.remaining());
        assertEquals(54, ib.remaining());

        // Verify normals are normalized unit vectors
        for (int i = 0; i < renderBuf.activeVertexCount; i++) {
            int offset = i * DynamicMeshRenderBuffer.FLOATS_PER_VERTEX;
            float nx = vb.get(offset + 3);
            float ny = vb.get(offset + 4);
            float nz = vb.get(offset + 5);
            float len = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
            assertEquals(1.0f, len, 1e-4f, "Vertex normal must be unit length");
        }

        // Verify index range
        for (int i = 0; i < renderBuf.getIndexCount(); i++) {
            int idx = ib.get(i);
            assertTrue(idx >= 0 && idx < renderBuf.activeVertexCount, "Index must be within active vertex bounds");
        }
    }

    @Test
    void testDoubleSidedRendering() {
        HalfEdgeMesh mesh = new HalfEdgeMesh(16, 16);
        mesh.buildGrid(3, 3, 2.0, 2.0, 1.0, false);

        DynamicMeshRenderBuffer renderBuf = new DynamicMeshRenderBuffer(16, 16);
        renderBuf.doubleSided = true;
        renderBuf.update(mesh);

        // 3x3 grid has 8 triangles (2x2 quads * 2 = 8). Double-sided means 16 triangles.
        assertEquals(16, renderBuf.activeTriangleCount);
        assertEquals(48, renderBuf.getIndexCount());

        FloatBuffer vb = renderBuf.getVertexBuffer();
        // Front vertices (0..8) have normal pointing along +Z (or -Z)
        // Back vertices (9..17) have inverted normals
        float frontNz = vb.get(0 * DynamicMeshRenderBuffer.FLOATS_PER_VERTEX + 5);
        float backNz = vb.get(9 * DynamicMeshRenderBuffer.FLOATS_PER_VERTEX + 5);
        assertEquals(-frontNz, backNz, 1e-4f, "Back face vertices must have inverted normals");
    }
}
