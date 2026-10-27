package dev.archetype.vfx.core;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.*;

class StaticSdfMeshAdapterTest {

    private static final Model.Vec3 ZERO = Model.Vec3.ZERO;

    // --- 1. Primitive Bounds with Independent Analytical Oracle ---

    @Test
    void offCenterSphereBoundsMatchExactAnalyticalOracle() {
        Model.SdfSphere sphere = new Model.SdfSphere(new Model.Vec3(5.0, -3.0, 2.5), 1.5, ZERO);
        Bounds3 bounds = StaticSdfMeshAdapter.computeBounds(sphere);

        assertEquals(3.5, bounds.minX, 1e-9);
        assertEquals(6.5, bounds.maxX, 1e-9);
        assertEquals(-4.5, bounds.minY, 1e-9);
        assertEquals(-1.5, bounds.maxY, 1e-9);
        assertEquals(1.0, bounds.minZ, 1e-9);
        assertEquals(4.0, bounds.maxZ, 1e-9);
        assertFalse(bounds.isEmpty());
    }

    @Test
    void rotatedRoundedBoxBoundsMatchExtremaOfRotatedCorners() {
        Model.Vec3 center = new Model.Vec3(2.0, -1.0, 3.0);
        Model.Vec3 extents = new Model.Vec3(2.0, 1.0, 0.5);
        Model.Vec3 rotation = new Model.Vec3(30.0, 45.0, 60.0);
        Model.SdfRoundedBox box = new Model.SdfRoundedBox(center, extents, 0.1, rotation);

        Bounds3 bounds = StaticSdfMeshAdapter.computeBounds(box);

        // Independent oracle: compute rotated coordinates of all 8 corners
        double[] r = StaticSdfMeshAdapter.rotationMatrix(rotation);
        double expectedMinX = Double.POSITIVE_INFINITY, expectedMaxX = Double.NEGATIVE_INFINITY;
        double expectedMinY = Double.POSITIVE_INFINITY, expectedMaxY = Double.NEGATIVE_INFINITY;
        double expectedMinZ = Double.POSITIVE_INFINITY, expectedMaxZ = Double.NEGATIVE_INFINITY;

        double[] sx = {-extents.x(), extents.x()};
        double[] sy = {-extents.y(), extents.y()};
        double[] sz = {-extents.z(), extents.z()};
        for (double x : sx) {
            for (double y : sy) {
                for (double z : sz) {
                    double vx = center.x() + r[0] * x + r[1] * y + r[2] * z;
                    double vy = center.y() + r[3] * x + r[4] * y + r[5] * z;
                    double vz = center.z() + r[6] * x + r[7] * y + r[8] * z;
                    expectedMinX = Math.min(expectedMinX, vx); expectedMaxX = Math.max(expectedMaxX, vx);
                    expectedMinY = Math.min(expectedMinY, vy); expectedMaxY = Math.max(expectedMaxY, vy);
                    expectedMinZ = Math.min(expectedMinZ, vz); expectedMaxZ = Math.max(expectedMaxZ, vz);
                }
            }
        }

        assertEquals(expectedMinX, bounds.minX, 1e-9, "minX must match corner extrema");
        assertEquals(expectedMaxX, bounds.maxX, 1e-9, "maxX must match corner extrema");
        assertEquals(expectedMinY, bounds.minY, 1e-9, "minY must match corner extrema");
        assertEquals(expectedMaxY, bounds.maxY, 1e-9, "maxY must match corner extrema");
        assertEquals(expectedMinZ, bounds.minZ, 1e-9, "minZ must match corner extrema");
        assertEquals(expectedMaxZ, bounds.maxZ, 1e-9, "maxZ must match corner extrema");
    }

    @Test
    void rotatedCapsuleBoundsMatchMinkowskiSegmentPlusSphere() {
        Model.Vec3 center = new Model.Vec3(1.0, 2.0, -1.0);
        double radius = 0.5;
        double halfHeight = 2.0;
        Model.Vec3 rotation = new Model.Vec3(45.0, 30.0, 0.0);
        Model.SdfCapsule capsule = new Model.SdfCapsule(center, radius, halfHeight, rotation);

        Bounds3 bounds = StaticSdfMeshAdapter.computeBounds(capsule);

        // Axis vector u = R * (0, hh, 0) = (R[1]*hh, R[4]*hh, R[7]*hh)
        double[] r = StaticSdfMeshAdapter.rotationMatrix(rotation);
        double ux = r[1] * halfHeight;
        double uy = r[4] * halfHeight;
        double uz = r[7] * halfHeight;

        assertEquals(center.x() - (Math.abs(ux) + radius), bounds.minX, 1e-9);
        assertEquals(center.x() + (Math.abs(ux) + radius), bounds.maxX, 1e-9);
        assertEquals(center.y() - (Math.abs(uy) + radius), bounds.minY, 1e-9);
        assertEquals(center.y() + (Math.abs(uy) + radius), bounds.maxY, 1e-9);
        assertEquals(center.z() - (Math.abs(uz) + radius), bounds.minZ, 1e-9);
        assertEquals(center.z() + (Math.abs(uz) + radius), bounds.maxZ, 1e-9);
    }

    @Test
    void rotatedCylinderBoundsMatchAnalyticalDiscPlusSegmentProjection() {
        Model.Vec3 center = new Model.Vec3(-3.0, 0.5, 4.0);
        double radius = 1.2;
        double halfHeight = 3.0;
        Model.Vec3 rotation = new Model.Vec3(20.0, -40.0, 50.0);
        Model.SdfCylinder cylinder = new Model.SdfCylinder(center, radius, halfHeight, rotation);

        Bounds3 bounds = StaticSdfMeshAdapter.computeBounds(cylinder);

        double[] r = StaticSdfMeshAdapter.rotationMatrix(rotation);
        double ax = r[1], ay = r[4], az = r[7];
        double expectedHx = Math.abs(ax * halfHeight) + radius * Math.sqrt(Math.max(0.0, 1.0 - ax * ax));
        double expectedHy = Math.abs(ay * halfHeight) + radius * Math.sqrt(Math.max(0.0, 1.0 - ay * ay));
        double expectedHz = Math.abs(az * halfHeight) + radius * Math.sqrt(Math.max(0.0, 1.0 - az * az));

        assertEquals(center.x() - expectedHx, bounds.minX, 1e-9);
        assertEquals(center.x() + expectedHx, bounds.maxX, 1e-9);
        assertEquals(center.y() - expectedHy, bounds.minY, 1e-9);
        assertEquals(center.y() + expectedHy, bounds.maxY, 1e-9);
        assertEquals(center.z() - expectedHz, bounds.minZ, 1e-9);
        assertEquals(center.z() + expectedHz, bounds.maxZ, 1e-9);
    }

    @Test
    void rotatedTorusBoundsMatchAnalyticalMajorCirclePlusMinorSphere() {
        Model.Vec3 center = new Model.Vec3(0.0, 1.0, -2.0);
        double majorRadius = 3.0;
        double minorRadius = 0.8;
        Model.Vec3 rotation = new Model.Vec3(-30.0, 60.0, -45.0);
        Model.SdfTorus torus = new Model.SdfTorus(center, majorRadius, minorRadius, rotation);

        Bounds3 bounds = StaticSdfMeshAdapter.computeBounds(torus);

        double[] r = StaticSdfMeshAdapter.rotationMatrix(rotation);
        double nx = r[1], ny = r[4], nz = r[7];
        double expectedHx = majorRadius * Math.sqrt(Math.max(0.0, 1.0 - nx * nx)) + minorRadius;
        double expectedHy = majorRadius * Math.sqrt(Math.max(0.0, 1.0 - ny * ny)) + minorRadius;
        double expectedHz = majorRadius * Math.sqrt(Math.max(0.0, 1.0 - nz * nz)) + minorRadius;

        assertEquals(center.x() - expectedHx, bounds.minX, 1e-9);
        assertEquals(center.x() + expectedHx, bounds.maxX, 1e-9);
        assertEquals(center.y() - expectedHy, bounds.minY, 1e-9);
        assertEquals(center.y() + expectedHy, bounds.maxY, 1e-9);
        assertEquals(center.z() - expectedHz, bounds.minZ, 1e-9);
        assertEquals(center.z() + expectedHz, bounds.maxZ, 1e-9);
    }

    // --- 2. Affine Transforms with Pivots ---

    @Test
    void translateNodeOffsetsChildBounds() {
        Model.SdfSphere sphere = new Model.SdfSphere(ZERO, 1.0, ZERO);
        Model.SdfTranslateNode translate = new Model.SdfTranslateNode(new Model.Vec3(10.0, -5.0, 3.0), sphere);

        Bounds3 bounds = StaticSdfMeshAdapter.computeBounds(translate);
        assertEquals(9.0, bounds.minX, 1e-9);
        assertEquals(11.0, bounds.maxX, 1e-9);
        assertEquals(-6.0, bounds.minY, 1e-9);
        assertEquals(-4.0, bounds.maxY, 1e-9);
        assertEquals(2.0, bounds.minZ, 1e-9);
        assertEquals(4.0, bounds.maxZ, 1e-9);
    }

    @Test
    void rotateNodeTransformsChildCornersAroundPivot() {
        // Child sphere at (4, 0, 0) with radius 1: unrotated bounds [3, 5] x [-1, 1] x [-1, 1]
        // Rotate 90 degrees around Y axis with pivot at origin (0, 0, 0)
        // (4, 0, 0) rotated by 90 deg around Y maps to (0, 0, -4)
        Model.SdfSphere sphere = new Model.SdfSphere(new Model.Vec3(4.0, 0.0, 0.0), 1.0, ZERO);
        Model.SdfRotateNode rotate = new Model.SdfRotateNode(new Model.Vec3(0.0, 90.0, 0.0), ZERO, sphere);

        Bounds3 bounds = StaticSdfMeshAdapter.computeBounds(rotate);
        assertEquals(-1.0, bounds.minX, 1e-9);
        assertEquals(1.0, bounds.maxX, 1e-9);
        assertEquals(-1.0, bounds.minY, 1e-9);
        assertEquals(1.0, bounds.maxY, 1e-9);
        assertEquals(-5.0, bounds.minZ, 1e-9);
        assertEquals(-3.0, bounds.maxZ, 1e-9);
    }

    @Test
    void uniformScaleNodeTransformsAroundPivot() {
        // Child sphere at (2, 2, 2) with radius 1: bounds [1, 3] x [1, 3] x [1, 3]
        // Pivot at (1, 1, 1), scale factor = 2.0
        // min = 1 + 2 * (1 - 1) = 1
        // max = 1 + 2 * (3 - 1) = 5
        Model.SdfSphere sphere = new Model.SdfSphere(new Model.Vec3(2.0, 2.0, 2.0), 1.0, ZERO);
        Model.SdfScaleNode scale = new Model.SdfScaleNode(
                new Model.Vec3(2.0, 2.0, 2.0), List.of(), Model.Interpolation.LINEAR,
                new Model.Vec3(1.0, 1.0, 1.0), sphere);

        Bounds3 bounds = StaticSdfMeshAdapter.computeBounds(scale);
        assertEquals(1.0, bounds.minX, 1e-9);
        assertEquals(5.0, bounds.maxX, 1e-9);
        assertEquals(1.0, bounds.minY, 1e-9);
        assertEquals(5.0, bounds.maxY, 1e-9);
        assertEquals(1.0, bounds.minZ, 1e-9);
        assertEquals(5.0, bounds.maxZ, 1e-9);
    }

    // --- 3. CSG Operations & Empty Intersection ---

    @Test
    void csgUnionAndSmoothUnionExpansion() {
        Model.SdfSphere left = new Model.SdfSphere(new Model.Vec3(-2.0, 0.0, 0.0), 1.0, ZERO);
        Model.SdfSphere right = new Model.SdfSphere(new Model.Vec3(2.0, 0.0, 0.0), 1.0, ZERO);

        // Standard UNION
        Model.SdfCsgNode union = new Model.SdfCsgNode(new Model.SdfOperation(Model.SdfOperationKind.UNION, 0.0), left, right);
        Bounds3 unionBounds = StaticSdfMeshAdapter.computeBounds(union);
        assertEquals(-3.0, unionBounds.minX, 1e-9);
        assertEquals(3.0, unionBounds.maxX, 1e-9);
        assertEquals(-1.0, unionBounds.minY, 1e-9);
        assertEquals(1.0, unionBounds.maxY, 1e-9);

        // SMOOTH_UNION with smoothness k = 0.5 expands all bounds by k
        Model.SdfCsgNode smoothUnion = new Model.SdfCsgNode(new Model.SdfOperation(Model.SdfOperationKind.SMOOTH_UNION, 0.5), left, right);
        Bounds3 smoothBounds = StaticSdfMeshAdapter.computeBounds(smoothUnion);
        assertEquals(-3.5, smoothBounds.minX, 1e-9);
        assertEquals(3.5, smoothBounds.maxX, 1e-9);
        assertEquals(-1.5, smoothBounds.minY, 1e-9);
        assertEquals(1.5, smoothBounds.maxY, 1e-9);
        assertEquals(-1.5, smoothBounds.minZ, 1e-9);
        assertEquals(1.5, smoothBounds.maxZ, 1e-9);
    }

    @Test
    void csgSubtractPreservesLeftBounds() {
        Model.SdfSphere left = new Model.SdfSphere(ZERO, 2.0, ZERO);
        Model.SdfSphere right = new Model.SdfSphere(new Model.Vec3(1.0, 0.0, 0.0), 1.0, ZERO);
        Model.SdfCsgNode subtract = new Model.SdfCsgNode(new Model.SdfOperation(Model.SdfOperationKind.SUBTRACT, 0.0), left, right);

        Bounds3 bounds = StaticSdfMeshAdapter.computeBounds(subtract);
        assertEquals(-2.0, bounds.minX, 1e-9);
        assertEquals(2.0, bounds.maxX, 1e-9);
        assertEquals(-2.0, bounds.minY, 1e-9);
        assertEquals(2.0, bounds.maxY, 1e-9);
    }

    @Test
    void csgIntersectOverlappingShapesTightensBounds() {
        Model.SdfSphere left = new Model.SdfSphere(new Model.Vec3(0.0, 0.0, 0.0), 2.0, ZERO); // [-2, 2]
        Model.SdfSphere right = new Model.SdfSphere(new Model.Vec3(1.0, 0.0, 0.0), 2.0, ZERO); // [-1, 3]
        Model.SdfCsgNode intersect = new Model.SdfCsgNode(new Model.SdfOperation(Model.SdfOperationKind.INTERSECT, 0.0), left, right);

        Bounds3 bounds = StaticSdfMeshAdapter.computeBounds(intersect);
        assertFalse(bounds.isEmpty());
        assertEquals(-1.0, bounds.minX, 1e-9);
        assertEquals(2.0, bounds.maxX, 1e-9);
        assertEquals(-2.0, bounds.minY, 1e-9);
        assertEquals(2.0, bounds.maxY, 1e-9);
    }

    @Test
    void csgIntersectDisjointShapesProducesEmptyBounds() {
        // Disjoint spheres: [-11, -9] and [9, 11]
        Model.SdfSphere left = new Model.SdfSphere(new Model.Vec3(-10.0, 0.0, 0.0), 1.0, ZERO);
        Model.SdfSphere right = new Model.SdfSphere(new Model.Vec3(10.0, 0.0, 0.0), 1.0, ZERO);
        Model.SdfCsgNode intersect = new Model.SdfCsgNode(new Model.SdfOperation(Model.SdfOperationKind.INTERSECT, 0.0), left, right);

        Bounds3 bounds = StaticSdfMeshAdapter.computeBounds(intersect);
        assertTrue(bounds.isEmpty(), "Bounds of disjoint intersection must be empty");
    }

    // --- 4. Real Mesh Generation & Vertex Enclosure ---

    @Test
    void realMeshVerticesAreStrictlyEnclosedInComputedBounds() {
        ConformingTetrahedronMesher mesher = new ConformingTetrahedronMesher();

        // Test 1: Rotated rounded box
        Model.SdfRoundedBox box = new Model.SdfRoundedBox(
                new Model.Vec3(1.0, 0.5, -0.5), new Model.Vec3(1.2, 0.8, 1.0), 0.2, new Model.Vec3(25.0, 35.0, 15.0));
        var prepBox = StaticSdfMeshAdapter.prepare(box, 16, Model.SdfNormalMode.SMOOTH);
        var resBox = prepBox.buildMesh(mesher);
        assertTrue(resBox.triangleCount > 0);
        assertVerticesEnclosed(resBox, prepBox.bounds(), "Rotated rounded box");

        // Test 2: Rotated capsule
        Model.SdfCapsule capsule = new Model.SdfCapsule(
                new Model.Vec3(-0.5, 1.0, 0.5), 0.6, 1.2, new Model.Vec3(-30.0, 45.0, 0.0));
        var prepCapsule = StaticSdfMeshAdapter.prepare(capsule, 16, Model.SdfNormalMode.SMOOTH);
        var resCapsule = prepCapsule.buildMesh(mesher);
        assertTrue(resCapsule.triangleCount > 0);
        assertVerticesEnclosed(resCapsule, prepCapsule.bounds(), "Rotated capsule");

        // Test 3: Rotated cylinder
        Model.SdfCylinder cylinder = new Model.SdfCylinder(
                new Model.Vec3(0.0, -1.0, 0.0), 0.8, 1.5, new Model.Vec3(15.0, -25.0, 40.0));
        var prepCylinder = StaticSdfMeshAdapter.prepare(cylinder, 16, Model.SdfNormalMode.SMOOTH);
        var resCylinder = prepCylinder.buildMesh(mesher);
        assertTrue(resCylinder.triangleCount > 0);
        assertVerticesEnclosed(resCylinder, prepCylinder.bounds(), "Rotated cylinder");

        // Test 4: Rotated torus
        Model.SdfTorus torus = new Model.SdfTorus(
                new Model.Vec3(0.5, 0.0, -0.5), 1.5, 0.5, new Model.Vec3(20.0, -30.0, 10.0));
        var prepTorus = StaticSdfMeshAdapter.prepare(torus, 20, Model.SdfNormalMode.SMOOTH);
        var resTorus = prepTorus.buildMesh(mesher);
        assertTrue(resTorus.triangleCount > 0);
        assertVerticesEnclosed(resTorus, prepTorus.bounds(), "Rotated torus");

        // Test 5: CSG Union with translation and scale
        Model.SdfSphere sphere = new Model.SdfSphere(ZERO, 1.0, ZERO);
        Model.SdfScaleNode scaledBox = new Model.SdfScaleNode(
                new Model.Vec3(1.5, 1.5, 1.5), List.of(), Model.Interpolation.LINEAR, ZERO,
                new Model.SdfRoundedBox(new Model.Vec3(0.8, 0.0, 0.0), new Model.Vec3(0.6, 0.6, 0.6), 0.1, ZERO));
        Model.SdfCsgNode union = new Model.SdfCsgNode(
                new Model.SdfOperation(Model.SdfOperationKind.UNION, 0.0), sphere, scaledBox);
        var prepUnion = StaticSdfMeshAdapter.prepare(union, 18, Model.SdfNormalMode.SMOOTH);
        var resUnion = prepUnion.buildMesh(mesher);
        assertTrue(resUnion.triangleCount > 0);
        assertVerticesEnclosed(resUnion, prepUnion.bounds(), "CSG Union");
    }

    @Test
    void emptyIntersectionBuildsCleanZeroTrianglesMesh() {
        ConformingTetrahedronMesher mesher = new ConformingTetrahedronMesher();
        Model.SdfSphere left = new Model.SdfSphere(new Model.Vec3(-10.0, 0.0, 0.0), 1.0, ZERO);
        Model.SdfSphere right = new Model.SdfSphere(new Model.Vec3(10.0, 0.0, 0.0), 1.0, ZERO);
        Model.SdfCsgNode intersect = new Model.SdfCsgNode(
                new Model.SdfOperation(Model.SdfOperationKind.INTERSECT, 0.0), left, right);

        var prep = StaticSdfMeshAdapter.prepare(intersect, 16, Model.SdfNormalMode.SMOOTH);
        assertTrue(prep.bounds().isEmpty());

        var result = prep.buildMesh(mesher);
        assertNotNull(result);
        assertEquals(0, result.triangleCount, "Disjoint intersection must produce 0 triangles");
        assertEquals(0, result.vertexCount, "Disjoint intersection must produce 0 vertices");
    }

    @Test
    void smoothUnionWithEmptyIntersectionBranchCorrectlyEnclosesRealMesh() {
        ConformingTetrahedronMesher mesher = new ConformingTetrahedronMesher();

        // Independent reproduction from audit:
        // A = intersect(sphere(center=[-2, 0, 0], r=1), sphere(center=[2, 0, 0], r=1))
        Model.SdfSphere sLeft = new Model.SdfSphere(new Model.Vec3(-2.0, 0.0, 0.0), 1.0, ZERO);
        Model.SdfSphere sRight = new Model.SdfSphere(new Model.Vec3(2.0, 0.0, 0.0), 1.0, ZERO);
        Model.SdfCsgNode intersectA = new Model.SdfCsgNode(
                new Model.SdfOperation(Model.SdfOperationKind.INTERSECT, 0.0), sLeft, sRight);

        // Origin sphere (center=[0, 0, 0], r=1)
        Model.SdfSphere sOrigin = new Model.SdfSphere(ZERO, 1.0, ZERO);

        // Root = smooth-union(A, sOrigin, k = 4.0)
        Model.SdfCsgNode root = new Model.SdfCsgNode(
                new Model.SdfOperation(Model.SdfOperationKind.SMOOTH_UNION, 4.0), intersectA, sOrigin);

        var prepared = StaticSdfMeshAdapter.prepare(root, 16, Model.SdfNormalMode.SMOOTH);
        Bounds3 bounds = prepared.bounds();

        // Verify distance at (0, 1.5, 0) is negative as in repro (-0.0625)
        var sampler = prepared.createSampler();
        double d = sampler.distance(0.0, 1.5, 0.0);
        assertEquals(-0.0625, d, 1e-6, "Field at (0, 1.5, 0) must be -0.0625 due to smooth blending");

        // Build real mesh
        var result = prepared.buildMesh(mesher);
        assertTrue(result.triangleCount > 0);
        assertTrue(result.bounds.maxY > 1.0, "Mesh maxY must expand beyond unit sphere due to smooth union blending");

        // Assert that the computed bounds safely enclose the real mesh
        assertTrue(bounds.maxY >= result.bounds.maxY,
                "Computed bounds.maxY (" + bounds.maxY + ") must enclose real mesh maxY (" + result.bounds.maxY + ")");
        assertTrue(bounds.minY <= result.bounds.minY,
                "Computed bounds.minY (" + bounds.minY + ") must enclose real mesh minY (" + result.bounds.minY + ")");
        assertTrue(bounds.maxX >= result.bounds.maxX,
                "Computed bounds.maxX (" + bounds.maxX + ") must enclose real mesh maxX (" + result.bounds.maxX + ")");
        assertTrue(bounds.minX <= result.bounds.minX,
                "Computed bounds.minX (" + bounds.minX + ") must enclose real mesh minX (" + result.bounds.minX + ")");
        assertVerticesEnclosed(result, bounds, "Smooth-union with empty intersection branch");
    }

    private void assertVerticesEnclosed(ConformingTetrahedronMesher.MeshResult res, Bounds3 computedBounds, String name) {
        double eps = 1e-3;
        float[] v = res.vertices;
        int count = res.vertexCount;
        for (int i = 0; i < count; i++) {
            int base = i * ConformingTetrahedronMesher.FLOATS_PER_VERTEX;
            float vx = v[base];
            float vy = v[base + 1];
            float vz = v[base + 2];
            assertTrue(vx >= computedBounds.minX - eps, () -> name + " vertex X " + vx + " below minX " + computedBounds.minX);
            assertTrue(vx <= computedBounds.maxX + eps, () -> name + " vertex X " + vx + " above maxX " + computedBounds.maxX);
            assertTrue(vy >= computedBounds.minY - eps, () -> name + " vertex Y " + vy + " below minY " + computedBounds.minY);
            assertTrue(vy <= computedBounds.maxY + eps, () -> name + " vertex Y " + vy + " above maxY " + computedBounds.maxY);
            assertTrue(vz >= computedBounds.minZ - eps, () -> name + " vertex Z " + vz + " below minZ " + computedBounds.minZ);
            assertTrue(vz <= computedBounds.maxZ + eps, () -> name + " vertex Z " + vz + " above maxZ " + computedBounds.maxZ);
        }
    }

    // --- 5. Whitelist Rejection & Animation Diagnostics ---

    @Test
    void rejectsUnsupportedPrimitives() {
        Model.SdfCone cone = new Model.SdfCone(ZERO, 1.0, 2.0, ZERO);
        CoreException exCone = assertThrows(CoreException.class, () -> StaticSdfMeshAdapter.prepare(cone, 16, null));
        assertEquals("CORE_UNSUPPORTED_SDF_NODE", exCone.code());

        Model.SdfStarPrism star = new Model.SdfStarPrism(ZERO, 5, 1.5, 0.7, 1.0, ZERO);
        CoreException exStar = assertThrows(CoreException.class, () -> StaticSdfMeshAdapter.prepare(star, 16, null));
        assertEquals("CORE_UNSUPPORTED_SDF_NODE", exStar.code());
    }

    @Test
    void rejectsUnsupportedDeformationNodes() {
        Model.SdfSphere sphere = new Model.SdfSphere(ZERO, 1.0, ZERO);
        Model.SdfNoiseDisplaceNode noise = new Model.SdfNoiseDisplaceNode(0.2, 0.5, 42, sphere);
        CoreException exNoise = assertThrows(CoreException.class, () -> StaticSdfMeshAdapter.prepare(noise, 16, null));
        assertEquals("CORE_UNSUPPORTED_SDF_NODE", exNoise.code());

        Model.SdfShearNode shear = new Model.SdfShearNode(0.5, 0.0, 0.0, 0.0, 0.0, 0.0, sphere);
        CoreException exShear = assertThrows(CoreException.class, () -> StaticSdfMeshAdapter.prepare(shear, 16, null));
        assertEquals("CORE_UNSUPPORTED_SDF_NODE", exShear.code());
    }

    @Test
    void rejectsAnimationAndKeyframes() {
        Model.SdfSphere sphere = new Model.SdfSphere(ZERO, 1.0, ZERO);

        // Animated translation
        List<Model.VectorKey> transKeys = List.of(
                new Model.VectorKey(0.0, ZERO),
                new Model.VectorKey(1.0, new Model.Vec3(1.0, 0.0, 0.0))
        );
        Model.SdfTranslateNode animTranslate = new Model.SdfTranslateNode(
                ZERO, transKeys, Model.Interpolation.LINEAR, sphere);
        CoreException exTrans = assertThrows(CoreException.class, () -> StaticSdfMeshAdapter.prepare(animTranslate, 16, null));
        assertEquals("CORE_SDF_ANIMATION_REJECTED", exTrans.code());

        // Animated rotation
        List<Model.VectorKey> rotKeys = List.of(
                new Model.VectorKey(0.0, ZERO),
                new Model.VectorKey(1.0, new Model.Vec3(0.0, 90.0, 0.0))
        );
        Model.SdfRotateNode animRotate = new Model.SdfRotateNode(
                ZERO, rotKeys, Model.Interpolation.LINEAR, ZERO, sphere);
        CoreException exRot = assertThrows(CoreException.class, () -> StaticSdfMeshAdapter.prepare(animRotate, 16, null));
        assertEquals("CORE_SDF_ANIMATION_REJECTED", exRot.code());

        // Animated scale
        List<Model.VectorKey> scaleKeys = List.of(
                new Model.VectorKey(0.0, new Model.Vec3(1.0, 1.0, 1.0)),
                new Model.VectorKey(1.0, new Model.Vec3(2.0, 2.0, 2.0))
        );
        Model.SdfScaleNode animScale = new Model.SdfScaleNode(
                new Model.Vec3(1.0, 1.0, 1.0), scaleKeys, Model.Interpolation.LINEAR, ZERO, sphere);
        CoreException exScale = assertThrows(CoreException.class, () -> StaticSdfMeshAdapter.prepare(animScale, 16, null));
        assertEquals("CORE_SDF_ANIMATION_REJECTED", exScale.code());

        // Animated CSG smoothness
        List<Model.ScalarKey> smoothKeys = List.of(
                new Model.ScalarKey(0.0, 0.1),
                new Model.ScalarKey(1.0, 0.8)
        );
        Model.SdfCsgNode animCsg = new Model.SdfCsgNode(
                new Model.SdfOperation(Model.SdfOperationKind.SMOOTH_UNION, 0.1, smoothKeys, Model.Interpolation.LINEAR),
                sphere, sphere);
        CoreException exCsg = assertThrows(CoreException.class, () -> StaticSdfMeshAdapter.prepare(animCsg, 16, null));
        assertEquals("CORE_SDF_ANIMATION_REJECTED", exCsg.code());
    }

    @Test
    void rejectsNonUniformScale() {
        Model.SdfSphere sphere = new Model.SdfSphere(ZERO, 1.0, ZERO);

        // Non-uniform scale (2.0, 1.0, 2.0)
        Model.SdfScaleNode nonUniformX = new Model.SdfScaleNode(new Model.Vec3(2.0, 1.0, 2.0), sphere);
        CoreException exX = assertThrows(CoreException.class, () -> StaticSdfMeshAdapter.prepare(nonUniformX, 16, null));
        assertEquals("CORE_SDF_NON_UNIFORM_SCALE", exX.code());

        // Non-uniform scale (1.0, 1.0, 3.0)
        Model.SdfScaleNode nonUniformZ = new Model.SdfScaleNode(new Model.Vec3(1.0, 1.0, 3.0), sphere);
        CoreException exZ = assertThrows(CoreException.class, () -> StaticSdfMeshAdapter.prepare(nonUniformZ, 16, null));
        assertEquals("CORE_SDF_NON_UNIFORM_SCALE", exZ.code());

        // Slightly non-uniform scale without epsilon tolerance: (1.0, 1.0 + 5e-10, 1.0)
        Model.SdfScaleNode slightlyNonUniform = new Model.SdfScaleNode(new Model.Vec3(1.0, 1.0 + 5e-10, 1.0), sphere);
        CoreException exTight = assertThrows(CoreException.class, () -> StaticSdfMeshAdapter.prepare(slightlyNonUniform, 16, null));
        assertEquals("CORE_SDF_NON_UNIFORM_SCALE", exTight.code());
    }

    @Test
    void rejectsUnsupportedCsgOperations() {
        Model.SdfSphere sphere = new Model.SdfSphere(ZERO, 1.0, ZERO);
        Model.SdfCsgNode smoothSubtract = new Model.SdfCsgNode(
                new Model.SdfOperation(Model.SdfOperationKind.SMOOTH_SUBTRACT, 0.2), sphere, sphere);
        CoreException ex = assertThrows(CoreException.class, () -> StaticSdfMeshAdapter.prepare(smoothSubtract, 16, null));
        assertEquals("CORE_UNSUPPORTED_CSG_OPERATION", ex.code());
    }

    // --- 6. Resolution Range Bounds ---

    @Test
    void resolutionEnforcesCoreRange8To40() {
        Model.SdfSphere sphere = new Model.SdfSphere(ZERO, 1.0, ZERO);

        CoreException exLow = assertThrows(CoreException.class, () -> StaticSdfMeshAdapter.prepare(sphere, 7, null));
        assertEquals("CORE_UNSUPPORTED_RESOLUTION", exLow.code());

        CoreException exHigh = assertThrows(CoreException.class, () -> StaticSdfMeshAdapter.prepare(sphere, 41, null));
        assertEquals("CORE_UNSUPPORTED_RESOLUTION", exHigh.code());

        // Valid boundaries: 8, 24, 40 must all succeed in Core
        assertDoesNotThrow(() -> StaticSdfMeshAdapter.prepare(sphere, 8, null));
        assertDoesNotThrow(() -> StaticSdfMeshAdapter.prepare(sphere, 24, null));
        assertDoesNotThrow(() -> StaticSdfMeshAdapter.prepare(sphere, 40, null));
    }

    // --- 7. Worker Concurrency & Sampler Thread Isolation ---

    @Test
    void concurrentWorkerBuildsDoNotShareMutableSamplerAndProduceBitwiseParity() throws Exception {
        Model.SdfSphere sphere = new Model.SdfSphere(ZERO, 1.0, ZERO);
        var prepared = StaticSdfMeshAdapter.prepare(sphere, 16, Model.SdfNormalMode.SMOOTH);

        var pool = Executors.newFixedThreadPool(2);
        try {
            Callable<ConformingTetrahedronMesher.MeshResult> task = () -> {
                ConformingTetrahedronMesher localMesher = new ConformingTetrahedronMesher();
                return prepared.buildMesh(localMesher);
            };

            Future<ConformingTetrahedronMesher.MeshResult> f1 = pool.submit(task);
            Future<ConformingTetrahedronMesher.MeshResult> f2 = pool.submit(task);

            var r1 = f1.get();
            var r2 = f2.get();

            assertEquals(r1.triangleCount, r2.triangleCount);
            assertEquals(r1.vertexCount, r2.vertexCount);
            assertArrayEquals(r1.vertices, r2.vertices, "Concurrent builds must produce bitwise identical vertices");
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void preparedBuildIsStrictlyImmutableAgainstInputAndAccessorMutation() {
        ConformingTetrahedronMesher mesher = new ConformingTetrahedronMesher();
        Model.SdfSphere sphere = new Model.SdfSphere(ZERO, 1.0, ZERO);
        Bounds3 originalBounds = StaticSdfMeshAdapter.computeBounds(sphere);
        double origMinX = originalBounds.minX;

        // Directly instantiate PreparedBuild passing originalBounds instance into constructor
        var prepared = new StaticSdfMeshAdapter.PreparedBuild(
                sphere, originalBounds, 16, Model.SdfNormalMode.SMOOTH, 1, 1000L);

        // 1. Mutate original bounds object directly after passing to constructor
        originalBounds.minX = 999.0;
        originalBounds.maxX = -999.0;
        assertEquals(origMinX, prepared.bounds().minX, 1e-9, "Direct input bounds mutation must not affect prepared build");

        // 2. Mutate accessor result
        Bounds3 accessed = prepared.bounds();
        accessed.minX = 100.0;
        accessed.maxX = -100.0;
        assertEquals(origMinX, prepared.bounds().minX, 1e-9, "Accessor result mutation must not affect internal bounds");

        // 3. Verify worker build still uses original unmutated bounds
        var result = prepared.buildMesh(mesher);
        assertTrue(result.triangleCount > 0);
        assertTrue(result.bounds.minX >= origMinX - 1e-3);
        assertTrue(result.bounds.maxX <= 1.0 + 1e-3);
    }

    // --- 8. Tree Weight Calculation Reuses CoreCompiler ---

    @Test
    void treeWeightCalculationMatchesCoreCompiler() {
        Model.SdfSphere s1 = new Model.SdfSphere(ZERO, 1.0, ZERO);
        Model.SdfCylinder c1 = new Model.SdfCylinder(ZERO, 0.5, 1.0, ZERO);
        Model.SdfCsgNode union = new Model.SdfCsgNode(
                new Model.SdfOperation(Model.SdfOperationKind.UNION, 0.0), s1, c1);
        Model.SdfTranslateNode translated = new Model.SdfTranslateNode(new Model.Vec3(1.0, 0.0, 0.0), union);

        assertEquals((int) CoreCompiler.sdfEvaluationWeight(translated),
                StaticSdfMeshAdapter.computeTreeWeight(translated));
        assertEquals(2, StaticSdfMeshAdapter.computeTreeWeight(translated));
    }
}
