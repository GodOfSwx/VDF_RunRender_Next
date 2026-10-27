package dev.vdfrunrender.render;

import dev.archetype.vfx.core.Model;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Port nhóm Dễ (GEOMETRY-INVENTORY): mesh đơn vị cho PYRAMID/CONE/ANNULUS/
 * ARC_BLADE/RING_SHELL phải (a) tồn tại trong BasicMeshes, (b) đúng số đỉnh
 * QUADS (mỗi quad 4 đỉnh × 3 float), (c) giống hệt qua nhiều lần gọi
 * (cache/deterministic), (d) RenderQuality.vertices phải đếm đúng chi phí.
 * Đỏ trước khi port — các hàm chưa tồn tại.
 */
class BasicMeshPortTest {

    @Test
    void pyramidMeshIsStableQuadWoundAndBounded() {
        float[] mesh = BasicMeshes.pyramid();
        assertNotNull(mesh, "PYRAMID cần mesh đơn vị trong BasicMeshes");
        assertEquals(0, mesh.length % 12, "mesh phải là quads 4 đỉnh × XYZ");
        // 4 mặt bên + 1 đáy = 5 quads
        assertEquals(5 * 12, mesh.length, "pyramid = 4 side quads + 1 base quad");
        // Gọi lần 2 phải cùng instance/contents (cache, deterministic)
        assertSame(mesh, BasicMeshes.pyramid(), "pyramid mesh phải cache, không rebuild mỗi frame");
        // Đỉnh apex y=+0.5 tồn tại; mọi tọa độ trong [-0.5, 0.5]
        boolean apexFound = false;
        for (int i = 1; i < mesh.length; i += 3) {
            if (mesh[i] == 0.5f) apexFound = true;
            for (int c = 0; c < 3; c++) {
                float v = mesh[(i - 1) + c];
                assertTrue(v >= -0.51f && v <= 0.51f, "tọa độ ngoài unit box: " + v);
            }
        }
        assertTrue(apexFound, "pyramid phải có apex ở y=+0.5");
    }

    @Test
    void coneMeshMatchesFacetCountAndCachesPerFacet() {
        float[] c8 = BasicMeshes.cone(8);
        float[] c8Again = BasicMeshes.cone(8);
        assertNotNull(c8, "CONE cần mesh theo facets");
        assertSame(c8, c8Again, "cone(8) phải cache theo facets");
        assertNotSame(c8, BasicMeshes.cone(16), "cone(16) là mesh khác của cone(8)");
        // mantle 8 quads (fan quads) + đáy fan 8 quads = 16 quads
        assertEquals(16 * 12, c8.length);
        boolean apexFound = false;
        for (int i = 1; i < c8.length; i += 3) if (c8[i] == 0.5f) apexFound = true;
        assertTrue(apexFound, "cone phải có apex ở y=+0.5");
        boolean baseFound = false;
        for (int i = 1; i < c8.length; i += 3) if (c8[i] == -0.5f) baseFound = true;
        assertTrue(baseFound, "cone phải có đáy ở y=-0.5");
    }

    @Test
    void annulusMeshMatchesSegmentCountAndCaches() {
        var geometry = new Model.AnnulusGeometry(0.25, 0.5, Model.GeometryPlane.XY);
        float[] a8 = BasicMeshes.annulus(geometry, 8);
        float[] a8Again = BasicMeshes.annulus(geometry, 8);
        assertNotNull(a8);
        assertArrayEquals(a8, a8Again, "compatibility builder deterministic");
        assertNotEquals(a8.length, BasicMeshes.annulus(geometry, 12).length);
        // 1 dải quad/segment (NO_CULL màu), KHÔNG còn 4 dải sai của bản đầu
        assertEquals(8 * 12, a8.length);
    }

    @Test
    void arcBladeMeshMatchesSegmentsAndCaches() {
        var arc = new Model.ArcBladeGeometry(1.0, 0.5, -90, 180, 16, 2, 0.2, 0.2, 0.0, Model.GeometryPlane.XY);
        float[] b16 = BasicMeshes.arcBlade(arc);
        assertNotNull(b16);
        assertArrayEquals(b16, BasicMeshes.arcBlade(arc), "compatibility builder deterministic");
        // Flat (thickness=0): S×B quads
        assertEquals(16 * 2 * 12, b16.length);
        assertTrue(b16.length % 12 == 0, "quads");
    }

    @Test
    void ringShellMeshCachesByTopologyAndRespectsCaps() {
        var shell = new Model.RingShellGeometry(1.0, 0.6, 0.8, Model.RingShellTopology.DOME,
                true, 16, 4, Model.GeometryPlane.XY, null, null);
        float[] m = BasicMeshes.ringShell(shell);
        assertNotNull(m);
        assertArrayEquals(m, BasicMeshes.ringShell(shell), "compatibility builder deterministic");
        assertTrue(m.length % 12 == 0);
        // Contract §4.1: DOME Q = R*P + (closedBottom ? R : 0) = 16*4 + 16 = 80 quads
        assertEquals((16 * 4 + 16) * 12, m.length);
    }

    @Test
    void renderQualityVerticesCountsNewMeshes() {
        // Sau khi port, quality.vertices phải đếm đúng chi phí budget của mesh mới
        var pyramid = new dev.archetype.vfx.core.Model.PyramidGeometry(1.0, 1.0);
        long v = RenderQuality.vertices(pyramid, 0, false, false);
        assertEquals(5 * 4, v, "pyramid = 5 quads × 4 vertices");
        var cone = new dev.archetype.vfx.core.Model.ConeGeometry(1.0, 1.0, 8, null, null);
        // cone theo facets: (mantle + base) facets quads
        assertEquals((8 + 8) * 4, RenderQuality.vertices(cone, 8, false, false));
        var annulus = new Model.AnnulusGeometry(0.4, 1.0, Model.GeometryPlane.XY);
        assertEquals(8 * 4, RenderQuality.vertices(annulus, 8, false, false), "annulus = 1 dải quad/segment");
    }

    @Test
    void solidArcFrontBandDoesNotSelfIntersect() {
        var arc = new Model.ArcBladeGeometry(1.0, 0.5, 0, 90, 4, 1,
                0.0, 0.0, 0.2, Model.GeometryPlane.XY);
        float[] mesh = BasicMeshes.arcBlade(arc);
        assertFalse(properlyIntersects(mesh, 0, 6),
                "front band must be ordered outer-start, outer-end, inner-end, inner-start; current ordering bow-ties");
    }

    @Test
    void solidArcSideWallVerticesSpanPositiveAndNegativeThickness() {
        var arc = new Model.ArcBladeGeometry(1.0, 0.5, 0, 90, 4, 1,
                0.0, 0.0, 0.2, Model.GeometryPlane.XY);
        float[] mesh = BasicMeshes.arcBlade(arc);
        int bodyQuads = 2 * arc.widthSegments();
        for (int side = 0; side < 2; side++) {
            int offset = (bodyQuads + side) * 12;
            float minZ = Float.POSITIVE_INFINITY, maxZ = Float.NEGATIVE_INFINITY;
            for (int vertex = 0; vertex < 4; vertex++) {
                float z = mesh[offset + vertex * 3 + 2];
                minZ = Math.min(minZ, z);
                maxZ = Math.max(maxZ, z);
            }
            assertEquals(-0.1f, minZ, 1e-6f, "each side wall must include its back-face axial coordinate");
            assertEquals(0.1f, maxZ, 1e-6f, "each side wall must include its front-face axial coordinate");
        }
    }

    @Test
    void annulusXzPlaneMatchesCoreAxisConvention() {
        var annulus = new Model.AnnulusGeometry(0.0, 1.0, Model.GeometryPlane.XZ);
        float[] mesh = BasicMeshes.annulus(annulus, 4);
        assertEquals(1.0f, mesh[0], 1e-6f);
        assertEquals(0.0f, mesh[1], 1e-6f);
        assertEquals(0.0f, mesh[2], 1e-6f);
        assertTrue(mesh[5] > 0.0f,
                "the next XZ annulus vertex must follow +Z, as Core sampleAnnulus does");
    }

    @Test
    void torusProfileSeamUsesBitIdenticalEndpointCoordinates() {
        var torus = new Model.RingShellGeometry(1.0, 0.5, 0.3, Model.RingShellTopology.TORUS,
                false, 8, 8, Model.GeometryPlane.XY);
        float[] mesh = BasicMeshes.ringShell(torus);
        int firstProfileVertex = 0;
        int lastProfileVertex = (torus.profileSegments() - 1) * 12 + 9;
        for (int axis = 0; axis < 3; axis++) {
            assertEquals(Float.floatToRawIntBits(mesh[firstProfileVertex + axis]),
                    Float.floatToRawIntBits(mesh[lastProfileVertex + axis]),
                    "closed TORUS profile seam must reuse the exact first profile coordinate, axis " + axis);
        }
    }

    private static boolean properlyIntersects(float[] mesh, int firstOffset, int secondOffset) {
        double ax = mesh[firstOffset], ay = mesh[firstOffset + 1];
        double bx = mesh[firstOffset + 3], by = mesh[firstOffset + 4];
        double cx = mesh[secondOffset], cy = mesh[secondOffset + 1];
        double dx = mesh[secondOffset + 3], dy = mesh[secondOffset + 4];
        double abC = cross(bx - ax, by - ay, cx - ax, cy - ay);
        double abD = cross(bx - ax, by - ay, dx - ax, dy - ay);
        double cdA = cross(dx - cx, dy - cy, ax - cx, ay - cy);
        double cdB = cross(dx - cx, dy - cy, bx - cx, by - cy);
        return abC * abD < 0.0 && cdA * cdB < 0.0;
    }

    private static double cross(double ax, double ay, double bx, double by) {
        return ax * by - ay * bx;
    }
}
