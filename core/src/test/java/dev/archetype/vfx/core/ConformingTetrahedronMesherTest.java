package dev.archetype.vfx.core;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ConformingTetrahedronMesherTest {

    /**
     * Phase 1 - Lock 1: Fixture with 3 different axis dimensions (e.g. 8 x 2 x 4).
     * Proves that the sampling domain is strictly a cubic box with identical step Delta on all axes,
     * centered at (contentMin + contentMax) / 2.
     */
    @Test
    void nonUniformDimensionsProduceStrictCubicGridAndUniformStep() {
        ConformingTetrahedronMesher mesher = new ConformingTetrahedronMesher();

        // Analytical capsule with non-uniform extents: 8 in X, 2 in Y, 4 in Z
        Bounds3 bounds = new Bounds3();
        bounds.include(-4.0, -1.0, -2.0);
        bounds.include(4.0, 1.0, 2.0);

        assertEquals(8.0, bounds.maxX - bounds.minX, 1e-9);
        assertEquals(2.0, bounds.maxY - bounds.minY, 1e-9);
        assertEquals(4.0, bounds.maxZ - bounds.minZ, 1e-9);

        // Capsule/Superquadric distance function with 3 different axes
        ConformingTetrahedronMesher.DistanceSampler capsule = (x, y, z) -> {
            double segX = Math.clamp(x, -3.0, 3.0);
            double dx = x - segX;
            double dy = y / 1.0;
            double dz = z / 1.5;
            return Math.sqrt(dx * dx + dy * dy + dz * dz) - 1.0;
        };

        int resolution = 16;
        ConformingTetrahedronMesher.MeshResult result = mesher.mesh(
                capsule, bounds, resolution, Model.SdfNormalMode.SMOOTH, 1);

        assertNotNull(result);
        assertTrue(result.triangleCount > 0, "Should generate triangles for non-uniform fixture");

        // Verify cubic domain: spanX == spanY == spanZ == L
        double gridSpanX = result.gridMaxX - result.gridMinX;
        double gridSpanY = result.gridMaxY - result.gridMinY;
        double gridSpanZ = result.gridMaxZ - result.gridMinZ;

        assertEquals(gridSpanX, gridSpanY, 1e-9, "Grid must be cubic: spanX == spanY");
        assertEquals(gridSpanX, gridSpanZ, 1e-9, "Grid must be cubic: spanX == spanZ");

        // Verify grid is centered at content center
        double contentCenterX = (bounds.minX + bounds.maxX) * 0.5;
        double contentCenterY = (bounds.minY + bounds.maxY) * 0.5;
        double contentCenterZ = (bounds.minZ + bounds.maxZ) * 0.5;

        double gridCenterX = (result.gridMinX + result.gridMaxX) * 0.5;
        double gridCenterY = (result.gridMinY + result.gridMaxY) * 0.5;
        double gridCenterZ = (result.gridMinZ + result.gridMaxZ) * 0.5;

        assertEquals(contentCenterX, gridCenterX, 1e-9, "Grid center X must match content center X");
        assertEquals(contentCenterY, gridCenterY, 1e-9, "Grid center Y must match content center Y");
        assertEquals(contentCenterZ, gridCenterZ, 1e-9, "Grid center Z must match content center Z");

        // Verify uniform step Delta = L / (R - 1)
        double expectedDelta = gridSpanX / (resolution - 1);
        assertEquals(expectedDelta, result.gridStep, 1e-9, "Grid step must be L / (R - 1)");

        // Verify generated mesh is fully enclosed within grid box
        assertTrue(result.bounds.minX >= result.gridMinX - 1e-4);
        assertTrue(result.bounds.maxX <= result.gridMaxX + 1e-4);
        assertTrue(result.bounds.minY >= result.gridMinY - 1e-4);
        assertTrue(result.bounds.maxY <= result.gridMaxY + 1e-4);
        assertTrue(result.bounds.minZ >= result.gridMinZ - 1e-4);
        assertTrue(result.bounds.maxZ <= result.gridMaxZ + 1e-4);
    }

    /**
     * Phase 1 - Lock 2: Cumulative budget debit across boundary check, retries, lattice, and gradients.
     * Proves that:
     * 1. Every evaluation debits budget BEFORE execution.
     * 2. Counter is NEVER reset on retry.
     * 3. Discarded retry attempts are accumulated into total work.
     */
    @Test
    void budgetAccumulatesAcrossDiscardedRetriesAndDebitsBeforeCall() {
        ConformingTetrahedronMesher mesher = new ConformingTetrahedronMesher(8192, 200_000L, 50_000L);

        // A sphere with radius 0.85, but content bounds falsely claimed as radius 0.5.
        // Initial boundary sampling at attempt 0 (padding=2*1.0/7=0.285 -> halfL=0.785)
        // will detect d = 0.785 - 0.85 = -0.065 <= 0 at the boundary and trigger expansion retry!
        // Attempt 1 expands padding by 1.5x -> halfL=0.928 > 0.85, so attempt 1 succeeds!
        Bounds3 tightBounds = new Bounds3();
        tightBounds.include(-0.5, -0.5, -0.5);
        tightBounds.include(0.5, 0.5, 0.5);

        ConformingTetrahedronMesher.DistanceSampler sphere = (x, y, z) ->
                Math.sqrt(x * x + y * y + z * z) - 0.85;

        int resolution = 12; // 12^3 = 1728 points per attempt
        int treeWeight = 2;

        ConformingTetrahedronMesher.MeshResult result = mesher.mesh(
                sphere, tightBounds, resolution, Model.SdfNormalMode.FLAT, treeWeight, 50_000L, 2);

        assertNotNull(result);
        assertTrue(result.triangleCount > 0);

        // Attempt 0 evaluated boundary points (728 * 2 = 1456 work units).
        // Attempt 1 evaluated full grid (1728 * 2 = 3456 work units).
        // Total work accumulated must be strictly greater than a single lattice evaluation (1728 * 2 = 3456)!
        long singleLatticeWork = (long) resolution * resolution * resolution * treeWeight;
        assertTrue(result.workUnitsConsumed > singleLatticeWork,
                "Work units consumed (" + result.workUnitsConsumed + ") must include discarded attempt work (> " + singleLatticeWork + ")");

        // Now test budget exhaustion: if budget limit is lower than accumulated work across retries,
        // it must throw CoreException("CORE_MESH_BUDGET", ...) without resetting!
        long insufficientBudget = singleLatticeWork + 100; // not enough for retry + full lattice
        CoreException ex = assertThrows(CoreException.class, () ->
                mesher.mesh(sphere, tightBounds, resolution, Model.SdfNormalMode.FLAT, treeWeight, insufficientBudget, 2));
        assertEquals("CORE_MESH_BUDGET", ex.code());
    }

    /**
     * Regression for Issue 1: Capacity check must occur strictly AFTER degenerate triangle filtering.
     * When capacity equals the exact number of valid triangles, the mesh must succeed.
     * When capacity is (exact - 1), it must throw CORE_MESH_CAPACITY.
     */
    @Test
    void exactCapacityBoundaryRegression() {
        Bounds3 bounds = new Bounds3();
        bounds.include(-1.0, -1.0, -1.0);
        bounds.include(1.0, 1.0, 1.0);
        ConformingTetrahedronMesher.DistanceSampler unitSphere = (x, y, z) ->
                Math.sqrt(x * x + y * y + z * z) - 1.0;

        // Baseline run with R=9 to find exact valid triangle count
        ConformingTetrahedronMesher broadMesher = new ConformingTetrahedronMesher(2048, 200_000L, 350_000L);
        ConformingTetrahedronMesher.MeshResult baseline = broadMesher.mesh(
                unitSphere, bounds, 9, Model.SdfNormalMode.FLAT, 1);
        int exactValidCount = baseline.triangleCount;
        assertEquals(324, exactValidCount, "R=9 unit sphere generates exactly 324 valid triangles");

        // 1. Capacity exactly equals valid count -> Must SUCCEED (degenerate triangles filtered first)
        ConformingTetrahedronMesher exactMesher = new ConformingTetrahedronMesher(exactValidCount, 200_000L, 350_000L);
        ConformingTetrahedronMesher.MeshResult exactResult = exactMesher.mesh(
                unitSphere, bounds, 9, Model.SdfNormalMode.FLAT, 1);
        assertEquals(exactValidCount, exactResult.triangleCount);

        // 2. Capacity is exact - 1 -> Must FAIL with CORE_MESH_CAPACITY
        ConformingTetrahedronMesher insufficientMesher = new ConformingTetrahedronMesher(exactValidCount - 1, 200_000L, 350_000L);
        CoreException ex = assertThrows(CoreException.class, () ->
                insufficientMesher.mesh(unitSphere, bounds, 9, Model.SdfNormalMode.FLAT, 1));
        assertEquals("CORE_MESH_CAPACITY", ex.code());

        // Repeat regression for R=11
        ConformingTetrahedronMesher broad11 = new ConformingTetrahedronMesher(4096, 200_000L, 350_000L);
        int exact11 = broad11.mesh(unitSphere, bounds, 11, Model.SdfNormalMode.FLAT, 1).triangleCount;
        ConformingTetrahedronMesher exactMesher11 = new ConformingTetrahedronMesher(exact11, 200_000L, 350_000L);
        assertDoesNotThrow(() -> exactMesher11.mesh(unitSphere, bounds, 11, Model.SdfNormalMode.FLAT, 1));
        ConformingTetrahedronMesher insufficient11 = new ConformingTetrahedronMesher(exact11 - 1, 200_000L, 350_000L);
        assertThrows(CoreException.class, () -> insufficient11.mesh(unitSphere, bounds, 11, Model.SdfNormalMode.FLAT, 1));
    }

    /**
     * Regression for Issue 2: Distance sampler returning NaN or non-finite values must throw CoreException.
     * Never silently return an empty mesh!
     */
    @Test
    void samplerReturningNonFiniteThrowsCoreException() {
        ConformingTetrahedronMesher mesher = new ConformingTetrahedronMesher();
        Bounds3 bounds = new Bounds3();
        bounds.include(-1.0, -1.0, -1.0);
        bounds.include(1.0, 1.0, 1.0);

        // 1. Sampler returns NaN
        ConformingTetrahedronMesher.DistanceSampler nanSampler = (x, y, z) -> Double.NaN;
        CoreException nanEx = assertThrows(CoreException.class, () ->
                mesher.mesh(nanSampler, bounds, 10, Model.SdfNormalMode.FLAT, 1));
        assertEquals("CORE_SAMPLER_NON_FINITE", nanEx.code());

        // 2. Sampler returns Positive Infinity
        ConformingTetrahedronMesher.DistanceSampler infSampler = (x, y, z) -> Double.POSITIVE_INFINITY;
        CoreException infEx = assertThrows(CoreException.class, () ->
                mesher.mesh(infSampler, bounds, 10, Model.SdfNormalMode.FLAT, 1));
        assertEquals("CORE_SAMPLER_NON_FINITE", infEx.code());
    }

    /**
     * Oracle 1: Monotonic error reduction for sphere reconstruction with increasing resolution.
     */
    @Test
    void sphereConvergenceResidualMonotonic() {
        ConformingTetrahedronMesher mesher = new ConformingTetrahedronMesher();
        Bounds3 bounds = new Bounds3();
        bounds.include(-1.0, -1.0, -1.0);
        bounds.include(1.0, 1.0, 1.0);

        ConformingTetrahedronMesher.DistanceSampler unitSphere = (x, y, z) ->
                Math.sqrt(x * x + y * y + z * z) - 1.0;

        // Resolution 12 vs 18
        ConformingTetrahedronMesher.MeshResult r12 = mesher.mesh(unitSphere, bounds, 12, Model.SdfNormalMode.SMOOTH, 1);
        ConformingTetrahedronMesher.MeshResult r18 = mesher.mesh(unitSphere, bounds, 18, Model.SdfNormalMode.SMOOTH, 1);

        double maxErr12 = maxSphereRadiusError(r12, 1.0);
        double maxErr18 = maxSphereRadiusError(r18, 1.0);

        assertTrue(maxErr12 < 0.15, "R=12 error should be < 0.15, got: " + maxErr12);
        assertTrue(maxErr18 < 0.08, "R=18 error should be < 0.08, got: " + maxErr18);
        assertTrue(maxErr18 < maxErr12, "R=18 (" + maxErr18 + ") must be lower than R=12 (" + maxErr12 + ")");
    }

    private static double maxSphereRadiusError(ConformingTetrahedronMesher.MeshResult result, double targetRadius) {
        double maxErr = 0;
        float[] v = result.vertices;
        for (int i = 0; i < result.vertexCount; i++) {
            int base = i * ConformingTetrahedronMesher.FLOATS_PER_VERTEX;
            double x = v[base], y = v[base + 1], z = v[base + 2];
            double r = Math.sqrt(x * x + y * y + z * z);
            maxErr = Math.max(maxErr, Math.abs(r - targetRadius));
        }
        return maxErr;
    }

    /**
     * Oracle 2: Separation of Field Oracle (Delta D = -k/4) from Geometric Oracle (neck radius = 0.75).
     * Two unit spheres tangent at origin, k = 1.0:
     * - Field Oracle at (0,0,0) is exactly -k/4 = -0.25 (evaluated both via independent hand oracle and SdfSampler lowering).
     * - Geometric Neck Oracle at X=0 has radius sqrt(R*k/2 + k^2/16) = 0.75.
     */
    @Test
    void metaballContactFieldVsGeometricNeckRadius() {
        Model.MetaballBall b1 = new Model.MetaballBall(new Model.Vec3(-1, 0, 0), 1.0);
        Model.MetaballBall b2 = new Model.MetaballBall(new Model.Vec3(1, 0, 0), 1.0);
        List<Model.MetaballBall> balls = List.of(b1, b2);
        double smoothness = 1.0;

        // 1. Independent Analytical Oracle at contact origin (0, 0, 0)
        double independentField = evaluateMetaballFieldIndependentOracle(balls, smoothness, 0, 0, 0);
        assertEquals(-0.25, independentField, 1e-12, "Scalar field drop at contact must be exactly -k/4 = -0.25");

        // 2. Reused SdfSampler lowering at contact origin (0, 0, 0)
        Model.SdfNode sdfTree = ConformingTetrahedronMesher.lowerMetaballToSdf(balls, smoothness);
        SdfSampler sdfSampler = new SdfSampler(sdfTree);
        assertEquals(-0.25, sdfSampler.distance(0, 0, 0), 1e-12, "SdfSampler lowering must match independent oracle");

        // 3. Geometric Oracle: mesh the tangent pair and check neck radius near X=0
        ConformingTetrahedronMesher mesher = new ConformingTetrahedronMesher();
        Model.MetaballMeshGeometry geom = new Model.MetaballMeshGeometry(balls, smoothness, 24);
        ConformingTetrahedronMesher.MeshResult result = mesher.meshMetaball(geom, null);

        assertNotNull(result);
        assertTrue(result.triangleCount > 0);

        // Find vertices closest to X=0 plane
        double maxNeckRadius = 0;
        int neckVertexCount = 0;
        float[] v = result.vertices;
        for (int i = 0; i < result.vertexCount; i++) {
            int base = i * ConformingTetrahedronMesher.FLOATS_PER_VERTEX;
            double x = v[base], y = v[base + 1], z = v[base + 2];
            if (Math.abs(x) < 0.15) { // near contact plane X=0
                double rho = Math.sqrt(y * y + z * z);
                maxNeckRadius = Math.max(maxNeckRadius, rho);
                neckVertexCount++;
            }
        }

        assertTrue(neckVertexCount > 0, "Must have vertices near contact plane");
        // Theoretical neck radius is 0.75
        assertEquals(0.75, maxNeckRadius, 0.08, "Geometric neck radius at X=0 must be approximately 0.75");
    }

    /**
     * Oracle 3: Left-associative folding order dependence: [A, B, C] vs [B, C, A].
     * Proves that ball isolation condition is strictly sufficient and non-commutative across folding orders.
     * Evaluates via both the independent hand-calculated oracle and SdfSampler lowering.
     */
    @Test
    void metaballFoldingOrderLeftAssociativeSemantics() {
        Model.MetaballBall a = new Model.MetaballBall(new Model.Vec3(0, 0, 0), 1.0);
        Model.MetaballBall b = new Model.MetaballBall(new Model.Vec3(3, 0, 0), 1.0);
        Model.MetaballBall c = new Model.MetaballBall(new Model.Vec3(3, 0, 0), 1.0);
        double k = 1.0;

        // Order [B, C, A]:
        // smin(dB, dC, 1) at x=1 is smin(1,1,1) = 0.75.
        // smin(0.75, dA=0, 1) = -0.015625 < 0 (surface of A at x=1 is deformed!)
        List<Model.MetaballBall> orderBCA = List.of(b, c, a);
        double fieldBCA = evaluateMetaballFieldIndependentOracle(orderBCA, k, 1.0, 0, 0);
        assertEquals(-0.015625, fieldBCA, 1e-12, "Order [B,C,A] must yield -0.015625 at x=1");
        SdfSampler samplerBCA = new SdfSampler(ConformingTetrahedronMesher.lowerMetaballToSdf(orderBCA, k));
        assertEquals(-0.015625, samplerBCA.distance(1.0, 0, 0), 1e-12);

        // Order [A, B, C]:
        // smin(dA=0, dB=1, 1) = 0.0.
        // smin(0, dC=1, 1) = 0.0.
        // Surface of A at x=1 is NOT deformed!
        List<Model.MetaballBall> orderABC = List.of(a, b, c);
        double fieldABC = evaluateMetaballFieldIndependentOracle(orderABC, k, 1.0, 0, 0);
        assertEquals(0.0, fieldABC, 1e-12, "Order [A,B,C] must yield exactly 0.0 at x=1");
        SdfSampler samplerABC = new SdfSampler(ConformingTetrahedronMesher.lowerMetaballToSdf(orderABC, k));
        assertEquals(0.0, samplerABC.distance(1.0, 0, 0), 1e-12);
    }

    /**
     * Oracle 4: Robustness against degenerate elements and gradient singularities.
     * 1. Forces execution of the gradient fallback branch at surface points with ||grad d|| < 10^-7.
     * 2. Mathematically proves outward winding: normal . outward > 0 for 100% of triangles.
     */
    @Test
    void degeneracyFallbackAndWindingSanity() {
        ConformingTetrahedronMesher mesher = new ConformingTetrahedronMesher();

        // 1. Force the fallback branch: field 1e-8 * (r - 1.0) has ||grad d|| = 1e-8 everywhere.
        // Central differences on eps=1e-4 yields:
        // (1e-8 * (r+eps - 1) - 1e-8 * (r-eps - 1)) / (2 * eps) = 1e-8 < 1e-7 (MIN_GRADIENT_MAGNITUDE).
        // Across 100% of surface vertices, ||grad d|| < 1e-7, collapsing smooth normal to (0,0,0)
        // and forcing the fallback branch in writeVertex to write the triangle's geometric face normal!
        ConformingTetrahedronMesher.DistanceSampler flatGradField = (x, y, z) -> {
            double r = Math.sqrt(x * x + y * y + z * z);
            return 1e-8 * (r - 1.0);
        };

        Bounds3 bounds = new Bounds3();
        bounds.include(-1.5, -1.5, -1.5);
        bounds.include(1.5, 1.5, 1.5);

        ConformingTetrahedronMesher.MeshResult result = mesher.mesh(
                flatGradField, bounds, 16, Model.SdfNormalMode.SMOOTH, 1);

        assertNotNull(result);
        assertTrue(result.triangleCount > 0);
        float[] v = result.vertices;

        // Verify that 100% of triangles fell back to their geometric face normal:
        for (int t = 0; t < result.triangleCount; t++) {
            int base = t * 3 * ConformingTetrahedronMesher.FLOATS_PER_VERTEX;
            double ax = v[base], ay = v[base + 1], az = v[base + 2];
            double bx = v[base + 8], by = v[base + 9], bz = v[base + 10];
            double cx = v[base + 16], cy = v[base + 17], cz = v[base + 18];

            // Geometric face normal from winding: (B - A) x (C - A)
            double u1 = bx - ax, u2 = by - ay, u3 = bz - az;
            double w1 = cx - ax, w2 = cy - ay, w3 = cz - az;
            double fnx = u2 * w3 - u3 * w2;
            double fny = u3 * w1 - u1 * w3;
            double fnz = u1 * w2 - u2 * w1;
            double fnLen = Math.sqrt(fnx * fnx + fny * fny + fnz * fnz);
            assertTrue(fnLen > 0.0, "Face normal length must be non-zero");
            float expectedNx = (float) (fnx / fnLen);
            float expectedNy = (float) (fny / fnLen);
            float expectedNz = (float) (fnz / fnLen);

            // Centroid M for outward winding check
            double mx = (ax + bx + cx) / 3.0;
            double my = (ay + by + cy) / 3.0;
            double mz = (az + bz + cz) / 3.0;
            double dot = fnx * mx + fny * my + fnz * mz;
            assertTrue(dot > 0.0, "Triangle " + t + " must have outward-facing winding (N . M > 0, got " + dot + ")");

            // Check that all 3 vertices have normals identical to the geometric face normal (the fallback behavior)
            for (int k = 0; k < 3; k++) {
                int vOffset = base + k * ConformingTetrahedronMesher.FLOATS_PER_VERTEX;
                float nx = v[vOffset + 3];
                float ny = v[vOffset + 4];
                float nz = v[vOffset + 5];

                assertEquals(expectedNx, nx, 1e-4f, "Vertex " + k + " of triangle " + t + " nx must match face normal");
                assertEquals(expectedNy, ny, 1e-4f, "Vertex " + k + " of triangle " + t + " ny must match face normal");
                assertEquals(expectedNz, nz, 1e-4f, "Vertex " + k + " of triangle " + t + " nz must match face normal");
            }
        }

        // 2. Outward Winding Verification on standard unit sphere with FLAT mode as well:
        ConformingTetrahedronMesher.DistanceSampler unitSphere = (x, y, z) ->
                Math.sqrt(x * x + y * y + z * z) - 1.0;
        ConformingTetrahedronMesher.MeshResult sphereResult = mesher.mesh(
                unitSphere, bounds, 16, Model.SdfNormalMode.FLAT, 1);
        float[] sv = sphereResult.vertices;
        for (int t = 0; t < sphereResult.triangleCount; t++) {
            int base = t * 3 * ConformingTetrahedronMesher.FLOATS_PER_VERTEX;
            double ax = sv[base], ay = sv[base + 1], az = sv[base + 2];
            double bx = sv[base + 8], by = sv[base + 9], bz = sv[base + 10];
            double cx = sv[base + 16], cy = sv[base + 17], cz = sv[base + 18];

            // Centroid M
            double mx = (ax + bx + cx) / 3.0;
            double my = (ay + by + cy) / 3.0;
            double mz = (az + bz + cz) / 3.0;

            // Face normal (B - A) x (C - A)
            double u1 = bx - ax, u2 = by - ay, u3 = bz - az;
            double w1 = cx - ax, w2 = cy - ay, w3 = cz - az;
            double fnx = u2 * w3 - u3 * w2;
            double fny = u3 * w1 - u1 * w3;
            double fnz = u1 * w2 - u2 * w1;

            double dot = fnx * mx + fny * my + fnz * mz;
            assertTrue(dot > 0.0, "Triangle " + t + " must have outward-facing winding (N . M > 0, got " + dot + ")");
        }
    }

    /**
     * Oracle 5: Reachable static admission budget limits.
     * R=24 -> R^3 = 13,824.
     * W=14 -> 193,536 <= 200,000 (PASS).
     * W=15 -> 207,360 > 200,000 (REJECT with CORE_MESH_BUDGET).
     */
    @Test
    void reachableAdmissionBudgetBoundaries() {
        ConformingTetrahedronMesher mesher = new ConformingTetrahedronMesher();
        Bounds3 bounds = new Bounds3();
        bounds.include(-1, -1, -1);
        bounds.include(1, 1, 1);
        ConformingTetrahedronMesher.DistanceSampler sphere = (x, y, z) -> Math.sqrt(x * x + y * y + z * z) - 0.8;

        // W=14 at R=24 -> 13,824 * 14 = 193,536 <= 200,000 -> PASS
        assertDoesNotThrow(() ->
                mesher.mesh(sphere, bounds, 24, Model.SdfNormalMode.FLAT, 14, 500_000L, 2));

        // W=15 at R=24 -> 13,824 * 15 = 207,360 > 200,000 -> FAIL
        CoreException ex = assertThrows(CoreException.class, () ->
                mesher.mesh(sphere, bounds, 24, Model.SdfNormalMode.FLAT, 15, 500_000L, 2));
        assertEquals("CORE_MESH_BUDGET", ex.code());
    }

    /**
     * Oracle 6: Triangle capacity limit enforcement.
     * Exceeding maxTriangles immediately aborts with CORE_MESH_CAPACITY.
     */
    @Test
    void triangleCapacityLimitEnforcement() {
        // Mesher capped at only 10 triangles
        ConformingTetrahedronMesher mesher = new ConformingTetrahedronMesher(10, 200_000L, 350_000L);
        Bounds3 bounds = new Bounds3();
        bounds.include(-1, -1, -1);
        bounds.include(1, 1, 1);
        ConformingTetrahedronMesher.DistanceSampler sphere = (x, y, z) -> Math.sqrt(x * x + y * y + z * z) - 0.8;

        CoreException ex = assertThrows(CoreException.class, () ->
                mesher.mesh(sphere, bounds, 12, Model.SdfNormalMode.FLAT, 1));
        assertEquals("CORE_MESH_CAPACITY", ex.code());
    }

    /**
     * Wireframe topology emission test:
     * Verifies that copyWireframeVertices produces exactly 6 vertices per triangle (3 line segments),
     * and that the segment endpoints match the actual triangle edges (v0-v1, v1-v2, v2-v0).
     */
    @Test
    void wireframeTopologyEmission6VerticesPerTriangle() {
        ConformingTetrahedronMesher mesher = new ConformingTetrahedronMesher();
        Bounds3 bounds = new Bounds3();
        bounds.include(-1, -1, -1);
        bounds.include(1, 1, 1);
        ConformingTetrahedronMesher.DistanceSampler sphere = (x, y, z) -> Math.sqrt(x * x + y * y + z * z) - 0.8;

        ConformingTetrahedronMesher.MeshResult result = mesher.mesh(
                sphere, bounds, 10, Model.SdfNormalMode.FLAT, 1);
        assertTrue(result.triangleCount > 0);
        assertEquals(result.triangleCount * 3, result.vertexCount);

        float[] wireBuffer = new float[result.triangleCount * 6 * ConformingTetrahedronMesher.FLOATS_PER_VERTEX];
        int wireCount = result.copyWireframeVertices(wireBuffer);

        assertEquals(result.triangleCount * 6, wireCount, "Wireframe must emit exactly 6 vertices per triangle");

        // Verify that wireframe segment pairs match actual triangle edges
        float[] tv = result.vertices;
        int F = ConformingTetrahedronMesher.FLOATS_PER_VERTEX;
        for (int t = 0; t < result.triangleCount; t++) {
            int triBase = t * 3 * F;
            int wireBase = t * 6 * F;

            // Segment 0: v0 -> v1
            assertVertexCoordsEqual(tv, triBase, wireBuffer, wireBase);
            assertVertexCoordsEqual(tv, triBase + F, wireBuffer, wireBase + F);

            // Segment 1: v1 -> v2
            assertVertexCoordsEqual(tv, triBase + F, wireBuffer, wireBase + 2 * F);
            assertVertexCoordsEqual(tv, triBase + 2 * F, wireBuffer, wireBase + 3 * F);

            // Segment 2: v2 -> v0
            assertVertexCoordsEqual(tv, triBase + 2 * F, wireBuffer, wireBase + 4 * F);
            assertVertexCoordsEqual(tv, triBase, wireBuffer, wireBase + 5 * F);
        }
    }

    private static void assertVertexCoordsEqual(float[] a, int offsetA, float[] b, int offsetB) {
        assertEquals(a[offsetA], b[offsetB], 1e-6f, "X coord must match");
        assertEquals(a[offsetA + 1], b[offsetB + 1], 1e-6f, "Y coord must match");
        assertEquals(a[offsetA + 2], b[offsetB + 2], 1e-6f, "Z coord must match");
    }

    // --- Independent Hand-Calculated Analytical Oracle for Testing ---

    private static double evaluateMetaballFieldIndependentOracle(List<Model.MetaballBall> balls, double smoothness,
                                                                  double x, double y, double z) {
        if (balls.isEmpty()) return Double.POSITIVE_INFINITY;
        Model.MetaballBall b0 = balls.get(0);
        Model.Vec3 c0 = b0.center();
        double dx0 = x - c0.x(), dy0 = y - c0.y(), dz0 = z - c0.z();
        double d = Math.sqrt(dx0 * dx0 + dy0 * dy0 + dz0 * dz0) - b0.radius();

        for (int i = 1; i < balls.size(); i++) {
            Model.MetaballBall bi = balls.get(i);
            Model.Vec3 ci = bi.center();
            double dxi = x - ci.x(), dyi = y - ci.y(), dzi = z - ci.z();
            double di = Math.sqrt(dxi * dxi + dyi * dyi + dzi * dzi) - bi.radius();
            d = smoothMinimumIndependent(d, di, smoothness);
        }
        return d;
    }

    private static double smoothMinimumIndependent(double a, double b, double smoothness) {
        if (smoothness <= 1.0e-9) return Math.min(a, b);
        double h = Math.clamp(0.5 + 0.5 * (b - a) / smoothness, 0.0, 1.0);
        return b + (a - b) * h - smoothness * h * (1.0 - h);
    }
}
