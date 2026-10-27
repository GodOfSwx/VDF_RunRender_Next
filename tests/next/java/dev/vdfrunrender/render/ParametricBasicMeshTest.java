package dev.vdfrunrender.render;

import dev.archetype.vfx.core.Model;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ParametricBasicMeshTest {
    @Test
    void annulusCacheSharesTopologyButKeepsBothSampledRadiiIndependent() {
        var firstDefinition = new Model.AnnulusGeometry(0.4, 1.0, Model.GeometryPlane.XZ);
        var secondDefinition = new Model.AnnulusGeometry(0.8, 2.0, Model.GeometryPlane.XZ);
        var cache = new ParametricBasicMeshCache();
        var firstMesh = cache.get(firstDefinition, 8);

        assertSame(firstMesh, cache.get(secondDefinition, 8), "dynamic radii and definition identity are not topology");
        assertEquals(32, firstMesh.vertexCount());
        assertEquals(1, cache.entryCount());

        double[] point = new double[3];
        double min = Double.POSITIVE_INFINITY, max = 0.0;
        for (int vertex = 0; vertex < firstMesh.vertexCount(); vertex++) {
            firstMesh.positionInto(vertex, 0.25, 1.5, point);
            double radial = Math.hypot(point[0], point[2]);
            min = Math.min(min, radial);
            max = Math.max(max, radial);
            assertEquals(0.0, point[1], 0.0, "XZ annulus lies in XZ");
        }
        assertEquals(0.25, min, 1e-6);
        assertEquals(1.5, max, 1e-6);
        assertRawBitParity(firstMesh, firstDefinition, 8, 0.25, 1.5);
    }

    @Test
    void annulusPlanesMatchCoreSamplerAxes() {
        var cache = new ParametricBasicMeshCache();
        var xy = cache.get(new Model.AnnulusGeometry(0, 1, Model.GeometryPlane.XY), 4);
        var xz = cache.get(new Model.AnnulusGeometry(0, 1, Model.GeometryPlane.XZ), 4);
        var yz = cache.get(new Model.AnnulusGeometry(0, 1, Model.GeometryPlane.YZ), 4);
        double[] p = new double[3];

        xy.positionInto(0, 0, 2, p);
        assertArrayEquals(new double[]{2, 0, 0}, p, 1e-6);
        xy.positionInto(1, 0, 2, p);
        assertTrue(p[1] > 0.0);

        xz.positionInto(0, 0, 2, p);
        assertArrayEquals(new double[]{2, 0, 0}, p, 1e-6);
        xz.positionInto(1, 0, 2, p);
        assertTrue(p[2] > 0.0, "Core sampleAnnulus uses +Z for the second XZ coordinate");

        yz.positionInto(0, 0, 2, p);
        assertArrayEquals(new double[]{0, 2, 0}, p, 1e-6);
        yz.positionInto(1, 0, 2, p);
        assertTrue(p[2] > 0.0);
    }

    @Test
    void arcAndShellAxialCoordinatesFollowAllThreeCorePlaneConventions() {
        var xyArc = new Model.ArcBladeGeometry(2, 0.5, 0, 90, 4, 1,
                0, 0, 0.2, Model.GeometryPlane.XY);
        var xzArc = new Model.ArcBladeGeometry(2, 0.5, 0, 90, 4, 1,
                0, 0, 0.2, Model.GeometryPlane.XZ);
        var yzArc = new Model.ArcBladeGeometry(2, 0.5, 0, 90, 4, 1,
                0, 0, 0.2, Model.GeometryPlane.YZ);
        var cache = new ParametricBasicMeshCache();
        double[] point = new double[3];
        cache.get(xyArc, 0).positionInto(0, 2, 0.5, point);
        assertArrayEquals(new double[]{2.25, 0, 0.1}, point, 1e-6);
        cache.get(xzArc, 0).positionInto(0, 2, 0.5, point);
        assertArrayEquals(new double[]{2.25, 0.1, 0}, point, 1e-6);
        cache.get(yzArc, 0).positionInto(0, 2, 0.5, point);
        assertArrayEquals(new double[]{0.1, 2.25, 0}, point, 1e-6);

        var xyShell = new Model.RingShellGeometry(2, 0.5, 0.3, Model.RingShellTopology.TORUS,
                false, 8, 8, Model.GeometryPlane.XY);
        var xzShell = new Model.RingShellGeometry(2, 0.5, 0.3, Model.RingShellTopology.TORUS,
                false, 8, 8, Model.GeometryPlane.XZ);
        var yzShell = new Model.RingShellGeometry(2, 0.5, 0.3, Model.RingShellTopology.TORUS,
                false, 8, 8, Model.GeometryPlane.YZ);
        cache.get(xyShell, 0).positionInto(0, 3, 1, point);
        assertArrayEquals(new double[]{3.5, 0, 0}, point, 1e-6);
        cache.get(xzShell, 0).positionInto(0, 3, 1, point);
        assertArrayEquals(new double[]{3.5, 0, 0}, point, 1e-6);
        cache.get(yzShell, 0).positionInto(0, 3, 1, point);
        assertArrayEquals(new double[]{0, 3.5, 0}, point, 1e-6);
    }

    @Test
    void solidArcFacesWallsAndCapsHaveIndependentAxialSidesAndValidWinding() {
        var arc = new Model.ArcBladeGeometry(1.0, 0.5, 0, 90, 4, 1,
                0, 0, 0.2, Model.GeometryPlane.XY);
        var cache = new ParametricBasicMeshCache();
        var mesh = cache.get(arc, 0);
        assertEquals(72, mesh.vertexCount(), "4 segments × (2 faces + 2 walls) + 2 end caps");

        double[] point = new double[3];
        double[] quad = new double[12];
        readQuad(mesh, 0, 2.0, 0.4, quad);
        assertFalse(properlyIntersects(quad), "front face must not self-intersect");
        assertTrue(signedAreaZ(quad) > 0.0, "front face has +Z winding");
        readQuad(mesh, 1, 2.0, 0.4, quad);
        assertTrue(signedAreaZ(quad) < 0.0, "back face has -Z winding");

        // Body order is front/back per width band, then outer/inner wall per segment.
        for (int wall = 2; wall <= 3; wall++) {
            readQuad(mesh, wall, 2.0, 0.4, quad);
            double minZ = Double.POSITIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
            for (int corner = 0; corner < 4; corner++) {
                double z = quad[corner * 3 + 2];
                minZ = Math.min(minZ, z);
                maxZ = Math.max(maxZ, z);
            }
            assertEquals(-0.1, minZ, 1e-6, "side wall must reach the back surface");
            assertEquals(0.1, maxZ, 1e-6, "side wall must reach the front surface");
        }
        for (int q = 0; q < mesh.vertexCount() / 4; q++) {
            readQuad(mesh, q, 2.0, 0.4, quad);
            assertTrue(quadArea(quad) > 1e-10, "solid arc quad " + q + " must have area");
        }
        assertRawBitParity(mesh, arc, 0, 2.0, 0.4);

        // Output scratch belongs to the caller and can be safely reused.
        mesh.positionInto(0, 2.0, 0.4, point);
        assertTrue(Double.isFinite(point[0]) && Double.isFinite(point[1]) && Double.isFinite(point[2]));
    }

    @Test
    void fullArcAndTaperedArcHaveExactSeamsAndExpectedTopologyCounts() {
        var full = new Model.ArcBladeGeometry(1, 0.5, 17, 360, 24, 2, 0, 0, 0.05, Model.GeometryPlane.XY);
        var tapered = new Model.ArcBladeGeometry(1, 0.5, -40, 180, 24, 2, 0.2, 0.2, 0.05, Model.GeometryPlane.XY);
        var oneEnded = new Model.ArcBladeGeometry(1, 0.5, -40, 180, 24, 2, 0.2, 0, 0.05, Model.GeometryPlane.XY);
        var cache = new ParametricBasicMeshCache();
        var fullMesh = cache.get(full, 0);
        var taperedMesh = cache.get(tapered, 0);
        var oneEndedMesh = cache.get(oneEnded, 0);
        assertEquals(576, fullMesh.vertexCount());
        assertEquals(576, taperedMesh.vertexCount());
        assertEquals(584, oneEndedMesh.vertexCount());
        assertRawBitParity(fullMesh, full, 0, 1.4, 0.6);
        assertRawBitParity(taperedMesh, tapered, 0, 1.4, 0.6);

        double[] start = new double[3], end = new double[3];
        // Last segment's outer start/end points coincide at a closed 360° seam.
        int firstSegmentOuter = 0;
        int lastSegmentOuter = ((full.arcSegments() - 1) * (2 * full.widthSegments() + 2)) * 4 + 1;
        fullMesh.positionInto(firstSegmentOuter, 1.4, 0.6, start);
        fullMesh.positionInto(lastSegmentOuter, 1.4, 0.6, end);
        assertRawFloatPointEquals(start, end, "full arc seam reuses its starting angle");
    }

    @Test
    void shellUsesCoreProfileEquationsAndSharesBothClosedSeams() {
        var torus = new Model.RingShellGeometry(1, 0.5, 0.3, Model.RingShellTopology.TORUS,
                false, 8, 8, Model.GeometryPlane.XZ);
        var cache = new ParametricBasicMeshCache();
        var mesh = cache.get(torus, 0);
        assertEquals(8 * 8 * 4, mesh.vertexCount());

        double[] point = new double[3];
        double minRadial = Double.POSITIVE_INFINITY, maxRadial = 0;
        double minAxial = Double.POSITIVE_INFINITY, maxAxial = Double.NEGATIVE_INFINITY;
        for (int vertex = 0; vertex < mesh.vertexCount(); vertex++) {
            mesh.positionInto(vertex, 3.0, 1.0, point);
            double radial = Math.hypot(point[0], point[2]);
            minRadial = Math.min(minRadial, radial);
            maxRadial = Math.max(maxRadial, radial);
            minAxial = Math.min(minAxial, point[1]);
            maxAxial = Math.max(maxAxial, point[1]);
        }
        assertEquals(2.5, minRadial, 1e-6);
        assertEquals(3.5, maxRadial, 1e-6);
        assertEquals(-0.15, minAxial, 1e-6);
        assertEquals(0.15, maxAxial, 1e-6);

        int profileSeamStart = 0;
        int profileSeamEnd = (torus.profileSegments() - 1) * 4 + 3;
        mesh.positionInto(profileSeamStart, 3.0, 1.0, point);
        double[] seamPoint = new double[3];
        mesh.positionInto(profileSeamEnd, 3.0, 1.0, seamPoint);
        assertRawFloatPointEquals(point, seamPoint, "torus profile seam");

        int ringSeamLast = ((torus.ringSegments() - 1) * torus.profileSegments()) * 4 + 1;
        int ringSeamFirst = 0;
        mesh.positionInto(ringSeamLast, 3.0, 1.0, point);
        mesh.positionInto(ringSeamFirst, 3.0, 1.0, seamPoint);
        assertRawFloatPointEquals(point, seamPoint, "torus ring seam");
        assertRawBitParity(mesh, torus, 0, 3.0, 1.0);
        for (int q = 0; q < mesh.vertexCount() / 4; q++) {
            readQuad(mesh, q, 3.0, 1.0, new double[12]);
            assertTrue(quadArea(readQuad(mesh, q, 3.0, 1.0)) > 1e-10, "torus face area " + q);
        }
    }

    @Test
    void coneMantleAndBaseHaveOutwardWinding() {
        float[] cone = BasicMeshes.cone(8);
        double[] mantleNormal = triangleNormal(cone, 0);
        double mantleCenterX = (cone[0] + cone[3] + cone[6] + cone[9]) * 0.25;
        double mantleCenterZ = (cone[2] + cone[5] + cone[8] + cone[11]) * 0.25;
        assertTrue(mantleNormal[0] * mantleCenterX + mantleNormal[2] * mantleCenterZ > 0,
                "cone mantle must face away from its axis");
        double[] baseNormal = triangleNormal(cone, 12);
        assertTrue(baseNormal[1] < 0, "cone base must face down, away from the solid");
    }

    @Test
    void torusAndDomeFacesHaveOutwardWindingIncludingDomeBottomCap() {
        var cache = new ParametricBasicMeshCache();
        var torus = new Model.RingShellGeometry(1, 0.5, 0.3, Model.RingShellTopology.TORUS,
                false, 8, 8, Model.GeometryPlane.XY);
        var torusMesh = cache.get(torus, 0);
        double[] quad = new double[12];
        readQuad(torusMesh, 0, 2, 0.5, quad);
        double[] torusNormal = quadNormal(quad);
        assertTrue(radialDot(torusNormal, quad) > 0, "torus outer body must face away from its axis");

        var dome = new Model.RingShellGeometry(1, 0.5, 0.5, Model.RingShellTopology.DOME,
                true, 8, 4, Model.GeometryPlane.XY);
        var domeMesh = cache.get(dome, 0);
        readQuad(domeMesh, 0, 2, 0.5, quad);
        assertTrue(radialDot(quadNormal(quad), quad) < 0,
                "dome inner endpoint must face toward the central axis");
        readQuad(domeMesh, 1, 2, 0.5, quad);
        assertTrue(quadNormal(quad)[2] > 0, "dome crown must face upward");
        readQuad(domeMesh, dome.profileSegments() - 1, 2, 0.5, quad);
        assertTrue(radialDot(quadNormal(quad), quad) > 0,
                "dome outer endpoint must face away from the central axis");
        int capQuad = dome.ringSegments() * dome.profileSegments();
        readQuad(domeMesh, capQuad, 2, 0.5, quad);
        assertTrue(quadNormal(quad)[2] < 0, "dome bottom cap must face below the shell");
    }

    @Test
    void coneRejectsFacetsOutsideTheSupportedTopologyRange() {
        assertThrows(IllegalArgumentException.class, () -> BasicMeshes.cone(0));
        assertThrows(IllegalArgumentException.class, () -> BasicMeshes.cone(2));
        assertThrows(IllegalArgumentException.class, () -> BasicMeshes.cone(129));
    }

    @Test
    void domeMinimumProfileKeepsCrownAndFlatBottomCap() {
        var dome = new Model.RingShellGeometry(1, 0.5, 0.5, Model.RingShellTopology.DOME,
                true, 8, 2, Model.GeometryPlane.XZ);
        var mesh = new ParametricBasicMeshCache().get(dome, 0);
        assertEquals((8 * 2 + 8) * 4, mesh.vertexCount());
        double[] point = new double[3];
        double maxAxial = -Double.MAX_VALUE, minAxial = Double.POSITIVE_INFINITY;
        double minRadial = Double.POSITIVE_INFINITY, maxRadial = 0;
        for (int vertex = 0; vertex < mesh.vertexCount(); vertex++) {
            mesh.positionInto(vertex, 2, 0.4, point);
            maxAxial = Math.max(maxAxial, point[1]);
            minAxial = Math.min(minAxial, point[1]);
            double radial = Math.hypot(point[0], point[2]);
            minRadial = Math.min(minRadial, radial);
            maxRadial = Math.max(maxRadial, radial);
        }
        assertEquals(0.5, maxAxial, 1e-6, "profile=2 includes phi=pi/2 crown");
        assertEquals(0.0, minAxial, 1e-6, "both dome endpoints and bottom cap lie at axial 0");
        assertEquals(1.8, minRadial, 1e-6);
        assertEquals(2.2, maxRadial, 1e-6);
        assertRawBitParity(mesh, dome, 0, 2, 0.4);
    }

    @Test
    void cacheRespectsPayloadAndEntryBudgetsAndClearReleasesAccounting() {
        var annulus = new Model.AnnulusGeometry(0.2, 1, Model.GeometryPlane.XY);
        var exact = new ParametricBasicMeshCache(32L * 9L * Float.BYTES, 1);
        var mesh = exact.get(annulus, 8);
        assertNotNull(mesh);
        assertEquals(32L * 9L * Float.BYTES, exact.payloadBytes());
        assertSame(mesh, exact.get(new Model.AnnulusGeometry(0.8, 2, Model.GeometryPlane.XY), 8));
        assertNull(exact.get(annulus, 9), "a second topology must fall back when entry/budget is full");
        assertEquals(1, exact.entryCount());

        exact.clear();
        assertEquals(0, exact.entryCount());
        assertEquals(0L, exact.payloadBytes());

        var tooSmall = new ParametricBasicMeshCache(1000, 8);
        assertNull(tooSmall.get(annulus, 8), "do not build payload before confirming the byte budget");
        assertEquals(0, tooSmall.entryCount());
        assertEquals(0L, tooSmall.payloadBytes());
        var noCache = new ParametricBasicMeshCache(0, 0);
        assertNull(noCache.get(annulus, 8));
        assertEquals(0, noCache.entryCount());
        assertEquals(0L, noCache.payloadBytes());
    }

    @Test
    void entryLimitIsBoundedAndCacheMissesDoNotAllocateEntries() {
        var cache = new ParametricBasicMeshCache();
        for (int i = 0; i < ParametricBasicMeshCache.MAX_ENTRIES; i++) {
            var arc = new Model.ArcBladeGeometry(1, 0.5, i * 0.25, 90, 3, 1,
                    0, 0, 0, Model.GeometryPlane.XY);
            assertNotNull(cache.get(arc, 0));
        }
        var overflow = new Model.ArcBladeGeometry(1, 0.5, ParametricBasicMeshCache.MAX_ENTRIES * 0.25,
                90, 3, 1, 0, 0, 0, Model.GeometryPlane.XY);
        assertNull(cache.get(overflow, 0));
        assertEquals(ParametricBasicMeshCache.MAX_ENTRIES, cache.entryCount());
        assertTrue(cache.payloadBytes() <= ParametricBasicMeshCache.MAX_PAYLOAD_BYTES);
    }

    @Test
    void analyticFallbackMatchesCachedFloatBitsForAllSupportedTopologies() {
        var cache = new ParametricBasicMeshCache();
        var annulus = new Model.AnnulusGeometry(0.4, 1, Model.GeometryPlane.YZ);
        var arc = new Model.ArcBladeGeometry(1, 0.5, -37, 180, 12, 2,
                0.2, 0.1, 0.08, Model.GeometryPlane.XZ);
        var torus = new Model.RingShellGeometry(1, 0.5, 0.3, Model.RingShellTopology.TORUS,
                false, 12, 8, Model.GeometryPlane.YZ);
        var dome = new Model.RingShellGeometry(1, 0.5, 0.3, Model.RingShellTopology.DOME,
                true, 12, 4, Model.GeometryPlane.XY);
        assertRawBitParity(cache.get(annulus, 9), annulus, 9, 0.3, 2.2);
        assertRawBitParity(cache.get(arc, 0), arc, 0, 2.4, 0.7);
        assertRawBitParity(cache.get(torus, 0), torus, 0, 2.4, 0.7);
        assertRawBitParity(cache.get(dome, 0), dome, 0, 2.4, 0.7);
    }

    private static void assertRawBitParity(ParametricBasicMesh mesh, Model.GeometrySpec shape,
                                          int detail, double first, double second) {
        assertNotNull(mesh);
        double[] cached = new double[3], fallback = new double[3];
        for (int vertex = 0; vertex < mesh.vertexCount(); vertex++) {
            mesh.positionInto(vertex, first, second, cached);
            ParametricBasicMesh.positionInto(shape, detail, vertex, first, second, fallback);
            assertRawFloatPointEquals(cached, fallback, "cached/fallback vertex " + vertex);
        }
    }

    private static void readQuad(ParametricBasicMesh mesh, int quad, double first, double second, double[] out) {
        for (int corner = 0; corner < 4; corner++) {
            double[] point = new double[3];
            mesh.positionInto(quad * 4 + corner, first, second, point);
            System.arraycopy(point, 0, out, corner * 3, 3);
        }
    }

    private static double[] readQuad(ParametricBasicMesh mesh, int quad, double first, double second) {
        double[] out = new double[12];
        readQuad(mesh, quad, first, second, out);
        return out;
    }

    private static boolean properlyIntersects(double[] q) {
        return properSegments(q[0], q[1], q[3], q[4], q[6], q[7], q[9], q[10]);
    }

    private static boolean properSegments(double ax, double ay, double bx, double by,
                                          double cx, double cy, double dx, double dy) {
        double abC = cross(bx - ax, by - ay, cx - ax, cy - ay);
        double abD = cross(bx - ax, by - ay, dx - ax, dy - ay);
        double cdA = cross(dx - cx, dy - cy, ax - cx, ay - cy);
        double cdB = cross(dx - cx, dy - cy, bx - cx, by - cy);
        return abC * abD < 0 && cdA * cdB < 0;
    }

    private static double signedAreaZ(double[] q) {
        double ax = q[3] - q[0], ay = q[4] - q[1];
        double bx = q[6] - q[0], by = q[7] - q[1];
        double cx = q[9] - q[0], cy = q[10] - q[1];
        return 0.5 * (cross(ax, ay, bx, by) + cross(bx, by, cx, cy));
    }

    private static double quadArea(double[] q) {
        double ax = q[3] - q[0], ay = q[4] - q[1], az = q[5] - q[2];
        double bx = q[6] - q[0], by = q[7] - q[1], bz = q[8] - q[2];
        double cx = q[9] - q[0], cy = q[10] - q[1], cz = q[11] - q[2];
        double n1x = ay * bz - az * by, n1y = az * bx - ax * bz, n1z = ax * by - ay * bx;
        double n2x = (q[7] - q[1]) * cz - (q[8] - q[2]) * cy;
        double n2y = (q[8] - q[2]) * cx - (q[6] - q[0]) * cz;
        double n2z = (q[6] - q[0]) * cy - (q[7] - q[1]) * cx;
        return 0.5 * Math.sqrt((n1x + n2x) * (n1x + n2x)
                + (n1y + n2y) * (n1y + n2y) + (n1z + n2z) * (n1z + n2z));
    }

    private static double[] triangleNormal(float[] mesh, int firstVertexOffset) {
        double ax = mesh[firstVertexOffset + 3] - mesh[firstVertexOffset];
        double ay = mesh[firstVertexOffset + 4] - mesh[firstVertexOffset + 1];
        double az = mesh[firstVertexOffset + 5] - mesh[firstVertexOffset + 2];
        double bx = mesh[firstVertexOffset + 6] - mesh[firstVertexOffset];
        double by = mesh[firstVertexOffset + 7] - mesh[firstVertexOffset + 1];
        double bz = mesh[firstVertexOffset + 8] - mesh[firstVertexOffset + 2];
        return new double[]{ay * bz - az * by, az * bx - ax * bz, ax * by - ay * bx};
    }

    private static double[] quadNormal(double[] q) {
        double ax = q[3] - q[0], ay = q[4] - q[1], az = q[5] - q[2];
        double bx = q[6] - q[0], by = q[7] - q[1], bz = q[8] - q[2];
        return new double[]{ay * bz - az * by, az * bx - ax * bz, ax * by - ay * bx};
    }

    private static double radialDot(double[] normal, double[] quad) {
        double centerX = (quad[0] + quad[3] + quad[6] + quad[9]) * 0.25;
        double centerY = (quad[1] + quad[4] + quad[7] + quad[10]) * 0.25;
        return normal[0] * centerX + normal[1] * centerY;
    }

    private static double cross(double ax, double ay, double bx, double by) {
        return ax * by - ay * bx;
    }

    private static void assertRawFloatPointEquals(double[] expected, double[] actual, String message) {
        for (int axis = 0; axis < 3; axis++) {
            assertEquals(Float.floatToRawIntBits((float) expected[axis]),
                    Float.floatToRawIntBits((float) actual[axis]), message + " axis " + axis);
        }
    }
}
