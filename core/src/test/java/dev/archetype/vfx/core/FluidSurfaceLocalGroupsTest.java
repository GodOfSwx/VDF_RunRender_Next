package dev.archetype.vfx.core;

import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class FluidSurfaceLocalGroupsTest {
    private static final double H = .22;
    private static final double MASS = .01;
    private static final double REST_DENSITY = 17.5;
    private static final double ISO = .001;

    private static SphFluidSpec fluid(FluidSurfaceSpec surface) {
        return new SphFluidSpec(H, MASS, REST_DENSITY, 4, .01, .005, .003,
                SphFluidSpec.Solver.PBF, 4, 1e-5, 0, null, surface);
    }

    private static double analyticRadius() {
        double centerDensity = MASS / REST_DENSITY * 315 / (64 * Math.PI * H * H * H);
        return H * Math.sqrt(1 - Math.cbrt(ISO / centerDensity));
    }

    private static void spawn(GpuParticleBuffer pool, float x, float y, float z, long seed) {
        assertTrue(pool.spawn(x, y, z, 0, 0, 0, 2, 1, 1, 1, 1, 1, 1, seed) >= 0);
    }

    @Test
    void separatedKernelsKeepTheirAnalyticThicknessAtCoarseResolutionInEveryOrientation() {
        FluidSurfaceSpec surface = new FluidSurfaceSpec(12, ISO, 16384);
        SphFluidSpec fluid = fluid(surface);
        double radius = analyticRadius();
        double separation = 6;

        for (int longAxis = 0; longAxis < 3; longAxis++) {
            GpuParticleBuffer pool = new GpuParticleBuffer(2);
            spawn(pool, longAxis == 0 ? (float) -separation / 2 : 0,
                    longAxis == 1 ? (float) -separation / 2 : 0,
                    longAxis == 2 ? (float) -separation / 2 : 0, 11);
            spawn(pool, longAxis == 0 ? (float) separation / 2 : 0,
                    longAxis == 1 ? (float) separation / 2 : 0,
                    longAxis == 2 ? (float) separation / 2 : 0, 12);

            FluidSurfaceMesh mesh = new FluidSurfaceMesh(pool.capacity, surface);
            mesh.rebuild(pool, fluid);

            assertFalse(mesh.truncated, "Separated groups must share the configured global triangle cap");
            assertTrue(mesh.vertexCount > 0, "Both isolated kernel surfaces must be emitted");
            double[] extents = {mesh.bounds.maxX - mesh.bounds.minX,
                    mesh.bounds.maxY - mesh.bounds.minY, mesh.bounds.maxZ - mesh.bounds.minZ};
            for (int axis = 0; axis < 3; axis++) {
                double expected = axis == longAxis ? separation + 2 * radius : 2 * radius;
                assertEquals(expected, extents[axis], .06,
                        "Independent support radius must not shrink with the other group's span; axis=" + axis);
            }
            assertSurfaceVerticesFollowCenters(mesh, new double[][]{
                    {longAxis == 0 ? -separation / 2 : 0,
                            longAxis == 1 ? -separation / 2 : 0,
                            longAxis == 2 ? -separation / 2 : 0},
                    {longAxis == 0 ? separation / 2 : 0,
                            longAxis == 1 ? separation / 2 : 0,
                            longAxis == 2 ? separation / 2 : 0}}, radius, .06, 3);
        }
    }

    @Test
    void isolatedKernelsRemainRoundAndVisibleAcrossAFullParticlePoolWithinOneGlobalBudget() {
        FluidSurfaceSpec surface = new FluidSurfaceSpec(24, ISO, 16384);
        SphFluidSpec fluid = fluid(surface);
        GpuParticleBuffer pool = new GpuParticleBuffer(128);
        double[][] centers = new double[128][3];
        int particle = 0;
        for (int z = 0; z < 2; z++) {
            for (int y = 0; y < 8; y++) {
                for (int x = 0; x < 8; x++) {
                    float px = x - 3.5f;
                    float py = y - 3.5f;
                    float pz = z - .5f;
                    centers[particle][0] = px;
                    centers[particle][1] = py;
                    centers[particle][2] = pz;
                    spawn(pool, px, py, pz, particle + 1);
                    particle++;
                }
            }
        }

        FluidSurfaceMesh mesh = new FluidSurfaceMesh(pool.capacity, surface);
        mesh.rebuild(pool, fluid);

        assertFalse(mesh.truncated, "The 128 isolated kernels fit under the one global triangle cap");
        assertTrue(mesh.vertexCount <= surface.maxTriangles() * 3);
        assertSurfaceVerticesFollowCenters(mesh, centers, analyticRadius(), .055, 24);
        assertTriangleCentroidsFollowCenters(mesh, centers, analyticRadius(), .055, 8);
    }

    @Test
    void truncatedBudgetIsGlobalAndStillLeavesEverySeparatedGroupVisible() {
        FluidSurfaceSpec surface = new FluidSurfaceSpec(24, ISO, 128);
        SphFluidSpec fluid = fluid(surface);
        GpuParticleBuffer pool = new GpuParticleBuffer(4);
        double[][] centers = {{-6, 0, 0}, {-2, 0, 0}, {2, 0, 0}, {6, 0, 0}};
        for (int i = 0; i < centers.length; i++)
            spawn(pool, (float) centers[i][0], 0, 0, i + 1);

        FluidSurfaceMesh mesh = new FluidSurfaceMesh(pool.capacity, surface);
        mesh.rebuild(pool, fluid);

        assertTrue(mesh.vertexCount <= surface.maxTriangles() * 3,
                "The cap applies to the combined mesh, not once per group");
        assertEveryGroupHasVertices(mesh, centers, 3);
    }

    @Test
    void groupedMeshesLowerPresentationResolutionBeforeTruncatingWhenActualDemandExceedsTheGlobalCap() {
        GpuParticleBuffer pool = new GpuParticleBuffer(16);
        long seed = 1;
        for (int group = 0; group < 2; group++) {
            float centerX = group == 0 ? -2 : 2;
            for (int z = 0; z < 2; z++) {
                for (int y = 0; y < 2; y++) {
                    for (int x = 0; x < 2; x++)
                        spawn(pool, centerX + x * .15f, y * .15f, z * .15f, seed++);
                }
            }
        }
        FluidSurfaceSpec minimumResolution = new FluidSurfaceSpec(8, ISO, 16384);
        FluidSurfaceSpec maximumResolution = new FluidSurfaceSpec(24, ISO, 16384);
        SphFluidSpec minimumFluid = fluid(minimumResolution);
        SphFluidSpec maximumFluid = fluid(maximumResolution);
        FluidSurfaceMesh minimumMesh = new FluidSurfaceMesh(pool.capacity, minimumResolution);
        FluidSurfaceMesh maximumMesh = new FluidSurfaceMesh(pool.capacity, maximumResolution);
        minimumMesh.rebuild(pool, minimumFluid);
        maximumMesh.rebuild(pool, maximumFluid);

        assertFalse(minimumMesh.truncated);
        assertFalse(maximumMesh.truncated);
        int minimumTriangles = minimumMesh.vertexCount / 3;
        int maximumTriangles = maximumMesh.vertexCount / 3;
        assertTrue(maximumTriangles > minimumTriangles + 1,
                "The crowded groups must have measurable presentation demand at the higher resolution");
        int lowTriangleCap = Math.max(128, (minimumTriangles + maximumTriangles) / 2);
        assertTrue(lowTriangleCap < maximumTriangles);
        FluidSurfaceSpec lowBudgetSpec = new FluidSurfaceSpec(24, ISO, lowTriangleCap);
        SphFluidSpec lowBudgetFluid = fluid(lowBudgetSpec);
        FluidSurfaceMesh lowBudget = new FluidSurfaceMesh(pool.capacity, lowBudgetSpec);
        lowBudget.rebuild(pool, lowBudgetFluid);

        assertFalse(lowBudget.truncated,
                "Lowering only presentation resolution should fit this mesh before cutting either group");
        assertTrue(lowBudget.vertexCount <= lowBudgetSpec.maxTriangles() * 3);
        assertTrue(maximumMesh.vertexCount > lowBudget.vertexCount,
                "The lower global cap should select a coarser complete mesh, not return a truncated high-resolution one");
        assertEveryGroupHasVertices(lowBudget, new double[][]{{-2, .075, .075}, {2, .075, .075}}, 3);
    }

    @Test
    void translatedRebuildPreservesLocalMeshAndMovesOnlyTheWorldOrigin() {
        FluidSurfaceSpec surface = new FluidSurfaceSpec(16, ISO, 16384);
        SphFluidSpec fluid = fluid(surface);
        GpuParticleBuffer pool = new GpuParticleBuffer(2);
        spawn(pool, -3, 0, 0, 1);
        spawn(pool, 3, 0, 0, 2);
        FluidSurfaceMesh mesh = new FluidSurfaceMesh(pool.capacity, surface);
        mesh.rebuild(pool, fluid);
        int originalVertexCount = mesh.vertexCount;
        float[] originalVertices = Arrays.copyOf(mesh.vertices, originalVertexCount * 8);
        double originalOriginX = mesh.originX;
        double originalOriginY = mesh.originY;
        double originalOriginZ = mesh.originZ;

        for (int i = 0; i < pool.aliveCount; i++) {
            pool.posX[i] += 128;
            pool.posY[i] -= 256;
            pool.posZ[i] += 512;
        }
        mesh.rebuild(pool, fluid);

        assertEquals(originalVertexCount, mesh.vertexCount);
        assertArrayEquals(originalVertices, Arrays.copyOf(mesh.vertices, mesh.vertexCount * 8), 0f,
                "Local vertices, normals, and UVs should be independent of world translation");
        assertEquals(originalOriginX + 128, mesh.originX, 0);
        assertEquals(originalOriginY - 256, mesh.originY, 0);
        assertEquals(originalOriginZ + 512, mesh.originZ, 0);
    }

    @Test
    void reusedMeshRebuildsSeparatedMergedAndSeparatedGroupsWithoutStaleMembership() {
        FluidSurfaceSpec surface = new FluidSurfaceSpec(16, ISO, 16384);
        SphFluidSpec fluid = fluid(surface);
        GpuParticleBuffer pool = new GpuParticleBuffer(2);
        spawn(pool, -3, 0, 0, 1);
        spawn(pool, 3, 0, 0, 2);
        FluidSurfaceMesh mesh = new FluidSurfaceMesh(pool.capacity, surface);

        mesh.rebuild(pool, fluid);
        double separatedWidth = mesh.bounds.maxX - mesh.bounds.minX;
        float[] separatedVertices = Arrays.copyOf(mesh.vertices, mesh.vertexCount * 8);
        assertTrue(separatedWidth > 5.5);

        pool.posX[0] = 0;
        pool.posX[1] = .3f;
        mesh.rebuild(pool, fluid);
        double mergedWidth = mesh.bounds.maxX - mesh.bounds.minX;
        assertTrue(mergedWidth < 1.2, "Kernels within 2h should become one local group");

        pool.posX[0] = -3;
        pool.posX[1] = 3;
        mesh.rebuild(pool, fluid);
        assertEquals(separatedWidth, mesh.bounds.maxX - mesh.bounds.minX, 0);
        assertArrayEquals(separatedVertices, Arrays.copyOf(mesh.vertices, mesh.vertexCount * 8), 0f,
                "Rebuild must clear union-find and spatial-hash state between particle layouts");
    }

    @Test
    void connectedChainRemainsOneFiniteBudgetedSurface() {
        FluidSurfaceSpec surface = new FluidSurfaceSpec(24, ISO, 16384);
        SphFluidSpec fluid = fluid(surface);
        GpuParticleBuffer pool = new GpuParticleBuffer(25);
        for (int i = 0; i < 25; i++) spawn(pool, (i - 12) * .38f, 0, 0, i + 1);

        FluidSurfaceMesh mesh = new FluidSurfaceMesh(pool.capacity, surface);
        mesh.rebuild(pool, fluid);

        assertFalse(mesh.truncated);
        assertTrue(mesh.vertexCount > 0);
        assertEveryVertexHasFiniteUnitNormal(mesh);
        float[] original = Arrays.copyOf(mesh.vertices, mesh.vertexCount * 8);
        FluidSurfaceMesh fresh = new FluidSurfaceMesh(pool.capacity, surface);
        fresh.rebuild(pool, fluid);
        assertEquals(mesh.vertexCount, fresh.vertexCount);
        assertArrayEquals(original, Arrays.copyOf(fresh.vertices, fresh.vertexCount * 8), 0f,
                "A connected chain stays on the established deterministic single-grid path");
    }

    private static void assertSurfaceVerticesFollowCenters(FluidSurfaceMesh mesh, double[][] centers,
                                                            double expectedRadius, double tolerance,
                                                            int minimumVerticesPerCenter) {
        int[] count = new int[centers.length];
        double[] minRadius = new double[centers.length];
        double[] maxRadius = new double[centers.length];
        Arrays.fill(minRadius, Double.POSITIVE_INFINITY);
        for (int i = 0; i < mesh.vertexCount * 8; i += 8) {
            double x = mesh.originX + mesh.vertices[i];
            double y = mesh.originY + mesh.vertices[i + 1];
            double z = mesh.originZ + mesh.vertices[i + 2];
            int nearest = 0;
            double nearestDistanceSquared = Double.POSITIVE_INFINITY;
            for (int center = 0; center < centers.length; center++) {
                double dx = x - centers[center][0], dy = y - centers[center][1], dz = z - centers[center][2];
                double distanceSquared = dx * dx + dy * dy + dz * dz;
                if (distanceSquared < nearestDistanceSquared) {
                    nearestDistanceSquared = distanceSquared;
                    nearest = center;
                }
            }
            double radius = Math.sqrt(nearestDistanceSquared);
            count[nearest]++;
            minRadius[nearest] = Math.min(minRadius[nearest], radius);
            maxRadius[nearest] = Math.max(maxRadius[nearest], radius);
            double nx = mesh.vertices[i + 3], ny = mesh.vertices[i + 4], nz = mesh.vertices[i + 5];
            double outward = (x - centers[nearest][0]) * nx
                    + (y - centers[nearest][1]) * ny + (z - centers[nearest][2]) * nz;
            assertTrue(outward > 0, "Normals of isolated kernel meshes must point away from their centers");
            assertEquals(1, Math.sqrt(nx * nx + ny * ny + nz * nz), 1e-5,
                    "Analytic and locally meshed normals must be normalized");
        }
        for (int center = 0; center < centers.length; center++) {
            assertTrue(count[center] >= minimumVerticesPerCenter,
                    "Kernel " + center + " must receive part of the shared budget and remain visible");
            assertEquals(expectedRadius, minRadius[center], tolerance,
                    "Kernel surface must preserve its inner radial extent, center=" + center);
            assertEquals(expectedRadius, maxRadius[center], tolerance,
                    "Kernel surface must preserve its outer radial extent, center=" + center);
        }
    }

    private static void assertEveryGroupHasVertices(FluidSurfaceMesh mesh, double[][] centers,
                                                    int minimumVerticesPerCenter) {
        int[] count = new int[centers.length];
        for (int i = 0; i < mesh.vertexCount * 8; i += 8) {
            double x = mesh.originX + mesh.vertices[i];
            double y = mesh.originY + mesh.vertices[i + 1];
            double z = mesh.originZ + mesh.vertices[i + 2];
            int nearest = 0;
            double nearestDistanceSquared = Double.POSITIVE_INFINITY;
            for (int center = 0; center < centers.length; center++) {
                double dx = x - centers[center][0], dy = y - centers[center][1], dz = z - centers[center][2];
                double distanceSquared = dx * dx + dy * dy + dz * dz;
                if (distanceSquared < nearestDistanceSquared) {
                    nearestDistanceSquared = distanceSquared;
                    nearest = center;
                }
            }
            count[nearest]++;
        }
        for (int center = 0; center < centers.length; center++)
            assertTrue(count[center] >= minimumVerticesPerCenter,
                    "Group " + center + " must not be starved by an earlier group's share of the global budget");
    }

    private static void assertTriangleCentroidsFollowCenters(FluidSurfaceMesh mesh, double[][] centers,
                                                              double expectedRadius, double tolerance,
                                                              int minimumTrianglesPerCenter) {
        int[] count = new int[centers.length];
        double[] maximumError = new double[centers.length];
        for (int i = 0; i < mesh.vertexCount * 8; i += 24) {
            double x = mesh.originX + (mesh.vertices[i] + mesh.vertices[i + 8] + mesh.vertices[i + 16]) / 3;
            double y = mesh.originY + (mesh.vertices[i + 1] + mesh.vertices[i + 9] + mesh.vertices[i + 17]) / 3;
            double z = mesh.originZ + (mesh.vertices[i + 2] + mesh.vertices[i + 10] + mesh.vertices[i + 18]) / 3;
            int nearest = 0;
            double nearestDistanceSquared = Double.POSITIVE_INFINITY;
            for (int center = 0; center < centers.length; center++) {
                double dx = x - centers[center][0], dy = y - centers[center][1], dz = z - centers[center][2];
                double distanceSquared = dx * dx + dy * dy + dz * dz;
                if (distanceSquared < nearestDistanceSquared) {
                    nearestDistanceSquared = distanceSquared;
                    nearest = center;
                }
            }
            count[nearest]++;
            maximumError[nearest] = Math.max(maximumError[nearest],
                    Math.abs(Math.sqrt(nearestDistanceSquared) - expectedRadius));
        }
        for (int center = 0; center < centers.length; center++) {
            assertTrue(count[center] >= minimumTrianglesPerCenter,
                    "Each isolated sphere needs enough triangles to describe a rounded surface");
            assertTrue(maximumError[center] <= tolerance,
                    "Triangle facets must track the analytic sphere radius; center=" + center
                            + ", maximum centroid error=" + maximumError[center]);
        }
    }

    private static void assertEveryVertexHasFiniteUnitNormal(FluidSurfaceMesh mesh) {
        for (int i = 0; i < mesh.vertexCount * 8; i += 8) {
            for (int j = 0; j < 8; j++) assertTrue(Float.isFinite(mesh.vertices[i + j]));
            double nx = mesh.vertices[i + 3], ny = mesh.vertices[i + 4], nz = mesh.vertices[i + 5];
            assertEquals(1, Math.sqrt(nx * nx + ny * ny + nz * nz), 1e-5,
                    "Connected nonconvex surfaces must retain finite normalized gradients");
        }
    }
}
