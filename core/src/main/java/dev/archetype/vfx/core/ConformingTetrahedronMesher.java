package dev.archetype.vfx.core;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/**
 * Conforming six-tetrahedron marching decomposition for generic signed distance fields
 * and metaball surfaces. Independent of SPH fluid simulation and platform renderers.
 */
public final class ConformingTetrahedronMesher {

    /** 6 tetrahedra per voxel cube: conforming and face-sharing. */
    private static final int[][] TETS = {
            {0, 1, 3, 7},
            {0, 3, 2, 7},
            {0, 2, 6, 7},
            {0, 6, 4, 7},
            {0, 4, 5, 7},
            {0, 5, 1, 7}
    };

    /** 8 floats per vertex: x, y, z, nx, ny, nz, u, v. */
    public static final int FLOATS_PER_VERTEX = 8;
    public static final int DEFAULT_MAX_TRIANGLES = 8192;
    public static final long DEFAULT_MAX_WORK_BUDGET = 350_000L;
    public static final long DEFAULT_STATIC_LATTICE_BUDGET = 200_000L;
    public static final int MIN_RESOLUTION = 8;
    public static final int MAX_RESOLUTION = 40;
    public static final int MAX_SUBSET1_RESOLUTION = 24;
    public static final double MIN_TRIANGLE_AREA = 1e-12;
    public static final double MIN_GRADIENT_MAGNITUDE = 1e-7;

    @FunctionalInterface
    public interface DistanceSampler {
        double distance(double x, double y, double z);
    }

    public static final class MeshResult {
        public final float[] vertices;
        public final int vertexCount;
        public final int triangleCount;
        public final Bounds3 bounds;
        public final long workUnitsConsumed;
        public final double gridStep;
        public final double gridMinX, gridMinY, gridMinZ;
        public final double gridMaxX, gridMaxY, gridMaxZ;

        public MeshResult(float[] vertices, int vertexCount, int triangleCount, Bounds3 bounds,
                          long workUnitsConsumed, double gridStep,
                          double gridMinX, double gridMinY, double gridMinZ,
                          double gridMaxX, double gridMaxY, double gridMaxZ) {
            this.vertices = vertices;
            this.vertexCount = vertexCount;
            this.triangleCount = triangleCount;
            this.bounds = bounds;
            this.workUnitsConsumed = workUnitsConsumed;
            this.gridStep = gridStep;
            this.gridMinX = gridMinX;
            this.gridMinY = gridMinY;
            this.gridMinZ = gridMinZ;
            this.gridMaxX = gridMaxX;
            this.gridMaxY = gridMaxY;
            this.gridMaxZ = gridMaxZ;
        }

        /**
         * Copies triangle topology into line segments (6 vertices per triangle) for DEBUG_LINES wireframe rendering.
         */
        public int copyWireframeVertices(float[] out) {
            int outCount = 0;
            for (int t = 0; t < triangleCount; t++) {
                int base = t * 3 * FLOATS_PER_VERTEX;
                int v0 = base;
                int v1 = base + FLOATS_PER_VERTEX;
                int v2 = base + 2 * FLOATS_PER_VERTEX;

                // Edge 0: v0 -> v1
                System.arraycopy(vertices, v0, out, outCount * FLOATS_PER_VERTEX, FLOATS_PER_VERTEX);
                outCount++;
                System.arraycopy(vertices, v1, out, outCount * FLOATS_PER_VERTEX, FLOATS_PER_VERTEX);
                outCount++;

                // Edge 1: v1 -> v2
                System.arraycopy(vertices, v1, out, outCount * FLOATS_PER_VERTEX, FLOATS_PER_VERTEX);
                outCount++;
                System.arraycopy(vertices, v2, out, outCount * FLOATS_PER_VERTEX, FLOATS_PER_VERTEX);
                outCount++;

                // Edge 2: v2 -> v0
                System.arraycopy(vertices, v2, out, outCount * FLOATS_PER_VERTEX, FLOATS_PER_VERTEX);
                outCount++;
                System.arraycopy(vertices, v0, out, outCount * FLOATS_PER_VERTEX, FLOATS_PER_VERTEX);
                outCount++;
            }
            return outCount;
        }
    }

    private final int maxTriangles;
    private final long staticLatticeBudget;
    private final long maxWorkBudget;
    private final float[] vertexBuffer;
    private double[] gridBuffer;
    private boolean[] sampledBuffer;
    private int[] edgeVertexIndices;
    private double[] edgeVertexPositions;
    private double[] edgeVertexNormals;
    private int currentGridCapacity;

    public ConformingTetrahedronMesher() {
        this(DEFAULT_MAX_TRIANGLES, DEFAULT_STATIC_LATTICE_BUDGET, DEFAULT_MAX_WORK_BUDGET);
    }

    public ConformingTetrahedronMesher(int maxTriangles, long staticLatticeBudget, long maxWorkBudget) {
        if (maxTriangles < 1 || maxTriangles > 65536)
            throw new CoreException("CORE_MESH_CAPACITY", "maxTriangles", "Invalid triangle capacity: " + maxTriangles);
        this.maxTriangles = maxTriangles;
        this.staticLatticeBudget = staticLatticeBudget;
        this.maxWorkBudget = maxWorkBudget;
        this.vertexBuffer = new float[maxTriangles * 3 * FLOATS_PER_VERTEX];
        ensureGridCapacity(MAX_SUBSET1_RESOLUTION);
    }

    private void ensureGridCapacity(int resolution) {
        int capacity = resolution * resolution * resolution;
        if (gridBuffer == null || currentGridCapacity < capacity) {
            gridBuffer = new double[capacity];
            sampledBuffer = new boolean[capacity];
            edgeVertexIndices = new int[capacity * 7];
            edgeVertexPositions = new double[capacity * 7 * 3];
            edgeVertexNormals = new double[capacity * 7 * 3];
            currentGridCapacity = capacity;
        }
    }

    public MeshResult mesh(DistanceSampler sampler, Bounds3 contentBounds, int resolution,
                           Model.SdfNormalMode normalMode, int treeWeight) {
        return mesh(sampler, contentBounds, resolution, normalMode, treeWeight, maxWorkBudget, 2);
    }

    public MeshResult mesh(DistanceSampler sampler, Bounds3 contentBounds, int resolution,
                           Model.SdfNormalMode normalMode, int treeWeight, long budgetLimit, int maxRetries) {
        Objects.requireNonNull(sampler, "sampler");
        Objects.requireNonNull(contentBounds, "contentBounds");
        if (normalMode == null) normalMode = Model.SdfNormalMode.SMOOTH;
        if (resolution < MIN_RESOLUTION || resolution > MAX_RESOLUTION) {
            throw new CoreException("CORE_UNSUPPORTED_RESOLUTION", "resolution",
                    "Resolution must be within [" + MIN_RESOLUTION + ", " + MAX_RESOLUTION + "], got " + resolution);
        }
        if (treeWeight < 1) treeWeight = 1;

        ensureGridCapacity(resolution);
        int gridCount = resolution * resolution * resolution;
        Arrays.fill(gridBuffer, 0, gridCount, 0.0);
        Arrays.fill(sampledBuffer, 0, gridCount, false);
        Arrays.fill(edgeVertexIndices, 0, gridCount * 7, -1);

        double minX = contentBounds.minX;
        double minY = contentBounds.minY;
        double minZ = contentBounds.minZ;
        double maxX = contentBounds.maxX;
        double maxY = contentBounds.maxY;
        double maxZ = contentBounds.maxZ;
        if (contentBounds.isEmpty()) {
            minX = minY = minZ = -1.0;
            maxX = maxY = maxZ = 1.0;
        }

        double spanX = maxX - minX;
        double spanY = maxY - minY;
        double spanZ = maxZ - minZ;
        double maxSpan = Math.max(spanX, Math.max(spanY, spanZ));
        if (maxSpan < 1e-6) maxSpan = 1.0;

        // Formula 6.1: padding = 2 * maxSpan / (R - 5)
        double padding = (2.0 * maxSpan) / (resolution - 5);

        long workAccumulated = 0L;
        double finalGridMinX = 0, finalGridMinY = 0, finalGridMinZ = 0;
        double finalGridMaxX = 0, finalGridMaxY = 0, finalGridMaxZ = 0;
        double finalGridStep = 0;
        boolean boundaryOk = false;

        for (int attempt = 0; attempt <= maxRetries; attempt++) {
            // Cubic domain definition:
            // center = (contentMin + contentMax) / 2
            // L = maxSpan + 2 * padding
            // gridMin = center - L / 2
            // gridMax = center + L / 2
            // delta = L / (R - 1)
            double centerX = (minX + maxX) * 0.5;
            double centerY = (minY + maxY) * 0.5;
            double centerZ = (minZ + maxZ) * 0.5;
            double L = maxSpan + 2.0 * padding;
            double halfL = L * 0.5;

            double gridMinX = centerX - halfL;
            double gridMinY = centerY - halfL;
            double gridMinZ = centerZ - halfL;
            double gridMaxX = centerX + halfL;
            double gridMaxY = centerY + halfL;
            double gridMaxZ = centerZ + halfL;
            double delta = L / (resolution - 1);

            // Static admission check on first attempt
            if (attempt == 0) {
                long staticLatticeWork = (long) resolution * resolution * resolution * treeWeight;
                if (staticLatticeWork > staticLatticeBudget) {
                    throw new CoreException("CORE_MESH_BUDGET", "budget",
                            "Static lattice work budget exceeded at admission: " + staticLatticeWork + " > " + staticLatticeBudget);
                }
            }

            // Boundary sampling on 6 outer faces of the R x R x R cube
            boolean boundaryViolated = false;
            for (int iz = 0; iz < resolution; iz++) {
                for (int iy = 0; iy < resolution; iy++) {
                    for (int ix = 0; ix < resolution; ix++) {
                        if (ix == 0 || ix == resolution - 1 ||
                                iy == 0 || iy == resolution - 1 ||
                                iz == 0 || iz == resolution - 1) {
                            int index = (iz * resolution + iy) * resolution + ix;
                            // Debit budget before sampler evaluation
                            workAccumulated = debitWork(workAccumulated, treeWeight, budgetLimit);
                            double x = gridMinX + ix * delta;
                            double y = gridMinY + iy * delta;
                            double z = gridMinZ + iz * delta;
                            double d = sampler.distance(x, y, z);
                            if (!Double.isFinite(d)) {
                                throw new CoreException("CORE_SAMPLER_NON_FINITE", "sampler",
                                        "Distance sampler returned non-finite value " + d + " at (" + x + ", " + y + ", " + z + ")");
                            }
                            gridBuffer[index] = d;
                            sampledBuffer[index] = true;

                            if (d <= 0.0) {
                                boundaryViolated = true;
                            }
                        }
                    }
                }
            }

            if (boundaryViolated) {
                if (attempt < maxRetries) {
                    // Retry with 1.5x padding; workAccumulated is PRESERVED (never reset)!
                    padding *= 1.5;
                    Arrays.fill(sampledBuffer, 0, gridCount, false);
                    continue;
                } else {
                    throw new CoreException("CORE_BOUNDARY_CONTAINMENT", "boundary",
                            "Geometry isosurface touches or exceeds sampling boundary after retries");
                }
            }

            // Boundary succeeded! Sample remaining interior points (reusing already evaluated boundary points)
            for (int iz = 1; iz < resolution - 1; iz++) {
                for (int iy = 1; iy < resolution - 1; iy++) {
                    for (int ix = 1; ix < resolution - 1; ix++) {
                        int index = (iz * resolution + iy) * resolution + ix;
                        if (!sampledBuffer[index]) {
                            workAccumulated = debitWork(workAccumulated, treeWeight, budgetLimit);
                            double x = gridMinX + ix * delta;
                            double y = gridMinY + iy * delta;
                            double z = gridMinZ + iz * delta;
                            double d = sampler.distance(x, y, z);
                            if (!Double.isFinite(d)) {
                                throw new CoreException("CORE_SAMPLER_NON_FINITE", "sampler",
                                        "Distance sampler returned non-finite value " + d + " at (" + x + ", " + y + ", " + z + ")");
                            }
                            gridBuffer[index] = d;
                            sampledBuffer[index] = true;
                        }
                    }
                }
            }

            boundaryOk = true;
            finalGridMinX = gridMinX;
            finalGridMinY = gridMinY;
            finalGridMinZ = gridMinZ;
            finalGridMaxX = gridMaxX;
            finalGridMaxY = gridMaxY;
            finalGridMaxZ = gridMaxZ;
            finalGridStep = delta;
            break;
        }

        if (!boundaryOk) {
            throw new CoreException("CORE_BOUNDARY_CONTAINMENT", "boundary",
                    "Failed to enclose geometry within sampling grid");
        }

        // Polygonization via 6 tetrahedra per voxel cube
        int vertexCount = 0;
        int triangleCount = 0;
        Bounds3 meshBounds = new Bounds3();

        int[] cornerIndices = new int[8];
        double[] cornerDists = new double[8];
        double[] cornerX = new double[8];
        double[] cornerY = new double[8];
        double[] cornerZ = new double[8];
        int[] inside = new int[4];
        int[] outside = new int[4];
        double[] p0 = new double[3];
        double[] p1 = new double[3];
        double[] p2 = new double[3];
        double[] p3 = new double[3];
        double[] n0 = new double[3];
        double[] n1 = new double[3];
        double[] n2 = new double[3];
        double[] n3 = new double[3];

        for (int cz = 0; cz < resolution - 1; cz++) {
            for (int cy = 0; cy < resolution - 1; cy++) {
                for (int cx = 0; cx < resolution - 1; cx++) {

                    for (int corner = 0; corner < 8; corner++) {
                        int dx = corner & 1;
                        int dy = (corner >> 1) & 1;
                        int dz = corner >> 2;
                        int gx = cx + dx;
                        int gy = cy + dy;
                        int gz = cz + dz;
                        int gIdx = (gz * resolution + gy) * resolution + gx;
                        cornerIndices[corner] = gIdx;
                        cornerDists[corner] = gridBuffer[gIdx];
                        cornerX[corner] = finalGridMinX + gx * finalGridStep;
                        cornerY[corner] = finalGridMinY + gy * finalGridStep;
                        cornerZ[corner] = finalGridMinZ + gz * finalGridStep;
                    }

                    for (int[] tet : TETS) {
                        int insideCount = 0;
                        int outsideCount = 0;
                        for (int cIdx : tet) {
                            if (cornerDists[cIdx] <= 0.0) {
                                inside[insideCount++] = cIdx;
                            } else {
                                outside[outsideCount++] = cIdx;
                            }
                        }

                        if (insideCount == 0 || insideCount == 4) {
                            continue;
                        }

                        if (insideCount == 1) {
                            int in = inside[0];
                            int out0 = outside[0], out1 = outside[1], out2 = outside[2];
                            workAccumulated = getOrInterpolateEdge(in, out0, cornerIndices, cornerDists, cornerX, cornerY, cornerZ,
                                    resolution, sampler, normalMode, treeWeight, budgetLimit, workAccumulated, p0, n0);
                            workAccumulated = getOrInterpolateEdge(in, out1, cornerIndices, cornerDists, cornerX, cornerY, cornerZ,
                                    resolution, sampler, normalMode, treeWeight, budgetLimit, workAccumulated, p1, n1);
                            workAccumulated = getOrInterpolateEdge(in, out2, cornerIndices, cornerDists, cornerX, cornerY, cornerZ,
                                    resolution, sampler, normalMode, treeWeight, budgetLimit, workAccumulated, p2, n2);

                            double outDirX = cornerX[out0] - cornerX[in];
                            double outDirY = cornerY[out0] - cornerY[in];
                            double outDirZ = cornerZ[out0] - cornerZ[in];
                            triangleCount = emitTriangle(p0, n0, p1, n1, p2, n2, outDirX, outDirY, outDirZ,
                                    normalMode, triangleCount, meshBounds);
                            vertexCount = triangleCount * 3;
                        } else if (insideCount == 3) {
                            int out = outside[0];
                            int in0 = inside[0], in1 = inside[1], in2 = inside[2];
                            workAccumulated = getOrInterpolateEdge(in0, out, cornerIndices, cornerDists, cornerX, cornerY, cornerZ,
                                    resolution, sampler, normalMode, treeWeight, budgetLimit, workAccumulated, p0, n0);
                            workAccumulated = getOrInterpolateEdge(in1, out, cornerIndices, cornerDists, cornerX, cornerY, cornerZ,
                                    resolution, sampler, normalMode, treeWeight, budgetLimit, workAccumulated, p1, n1);
                            workAccumulated = getOrInterpolateEdge(in2, out, cornerIndices, cornerDists, cornerX, cornerY, cornerZ,
                                    resolution, sampler, normalMode, treeWeight, budgetLimit, workAccumulated, p2, n2);

                            double outDirX = cornerX[out] - cornerX[in0];
                            double outDirY = cornerY[out] - cornerY[in0];
                            double outDirZ = cornerZ[out] - cornerZ[in0];
                            triangleCount = emitTriangle(p0, n0, p1, n1, p2, n2, outDirX, outDirY, outDirZ,
                                    normalMode, triangleCount, meshBounds);
                            vertexCount = triangleCount * 3;
                        } else {
                            // insideCount == 2 -> Quad: two triangles (0, 1, 2) and (0, 2, 3)
                            int in0 = inside[0], in1 = inside[1];
                            int out0 = outside[0], out1 = outside[1];
                            workAccumulated = getOrInterpolateEdge(in0, out0, cornerIndices, cornerDists, cornerX, cornerY, cornerZ,
                                    resolution, sampler, normalMode, treeWeight, budgetLimit, workAccumulated, p0, n0);
                            workAccumulated = getOrInterpolateEdge(in0, out1, cornerIndices, cornerDists, cornerX, cornerY, cornerZ,
                                    resolution, sampler, normalMode, treeWeight, budgetLimit, workAccumulated, p1, n1);
                            workAccumulated = getOrInterpolateEdge(in1, out1, cornerIndices, cornerDists, cornerX, cornerY, cornerZ,
                                    resolution, sampler, normalMode, treeWeight, budgetLimit, workAccumulated, p2, n2);
                            workAccumulated = getOrInterpolateEdge(in1, out0, cornerIndices, cornerDists, cornerX, cornerY, cornerZ,
                                    resolution, sampler, normalMode, treeWeight, budgetLimit, workAccumulated, p3, n3);

                            double outDirX = cornerX[out0] - cornerX[in0];
                            double outDirY = cornerY[out0] - cornerY[in0];
                            double outDirZ = cornerZ[out0] - cornerZ[in0];

                            triangleCount = emitTriangle(p0, n0, p1, n1, p2, n2, outDirX, outDirY, outDirZ,
                                    normalMode, triangleCount, meshBounds);
                            triangleCount = emitTriangle(p0, n0, p2, n2, p3, n3, outDirX, outDirY, outDirZ,
                                    normalMode, triangleCount, meshBounds);
                            vertexCount = triangleCount * 3;
                        }
                    }
                }
            }
        }

        float[] outputVertices = Arrays.copyOf(vertexBuffer, vertexCount * FLOATS_PER_VERTEX);
        return new MeshResult(outputVertices, vertexCount, triangleCount, meshBounds, workAccumulated,
                finalGridStep, finalGridMinX, finalGridMinY, finalGridMinZ,
                finalGridMaxX, finalGridMaxY, finalGridMaxZ);
    }

    private static long debitWork(long current, long amount, long limit) {
        long next = current + amount;
        if (next > limit) {
            throw new CoreException("CORE_MESH_BUDGET", "budget",
                    "Meshing work budget exceeded: " + next + " > " + limit);
        }
        return next;
    }

    private long getOrInterpolateEdge(int localA, int localB, int[] cornerIndices, double[] cornerDists,
                                      double[] cornerX, double[] cornerY, double[] cornerZ,
                                      int resolution, DistanceSampler sampler, Model.SdfNormalMode normalMode,
                                      int treeWeight, long budgetLimit, long workAccumulated,
                                      double[] outPos, double[] outNorm) {
        int a = localA;
        int b = localB;
        if (cornerIndices[a] > cornerIndices[b]) {
            int tmp = a; a = b; b = tmp;
        }

        int gA = cornerIndices[a];
        int gB = cornerIndices[b];
        int delta = gB - gA;
        int direction = edgeDirection(delta, resolution);

        int cacheIndex = -1;
        if (direction >= 0) {
            cacheIndex = gA * 7 + direction;
            if (edgeVertexIndices[cacheIndex] >= 0) {
                int base = cacheIndex * 3;
                outPos[0] = edgeVertexPositions[base];
                outPos[1] = edgeVertexPositions[base + 1];
                outPos[2] = edgeVertexPositions[base + 2];
                outNorm[0] = edgeVertexNormals[base];
                outNorm[1] = edgeVertexNormals[base + 1];
                outNorm[2] = edgeVertexNormals[base + 2];
                return workAccumulated;
            }
        }

        // Linear root on distance: t = d_a / (d_a - d_b)
        double da = cornerDists[a];
        double db = cornerDists[b];
        double t = 0.5;
        double denom = da - db;
        if (Math.abs(denom) > 1e-15) {
            t = da / denom;
            if (t < 0.0) t = 0.0;
            else if (t > 1.0) t = 1.0;
        }

        double px = cornerX[a] + t * (cornerX[b] - cornerX[a]);
        double py = cornerY[a] + t * (cornerY[b] - cornerY[a]);
        double pz = cornerZ[a] + t * (cornerZ[b] - cornerZ[a]);

        outPos[0] = px;
        outPos[1] = py;
        outPos[2] = pz;

        double nx = 0, ny = 0, nz = 0;
        if (normalMode == Model.SdfNormalMode.SMOOTH) {
            // Debit 6 * treeWeight for central-difference gradient
            workAccumulated = debitWork(workAccumulated, 6L * treeWeight, budgetLimit);
            double eps = 1e-4;
            double inv2Eps = 0.5 / eps;
            double dxPlus = sampler.distance(px + eps, py, pz);
            double dxMinus = sampler.distance(px - eps, py, pz);
            double dyPlus = sampler.distance(px, py + eps, pz);
            double dyMinus = sampler.distance(px, py - eps, pz);
            double dzPlus = sampler.distance(px, py, pz + eps);
            double dzMinus = sampler.distance(px, py, pz - eps);
            if (!Double.isFinite(dxPlus) || !Double.isFinite(dxMinus) ||
                    !Double.isFinite(dyPlus) || !Double.isFinite(dyMinus) ||
                    !Double.isFinite(dzPlus) || !Double.isFinite(dzMinus)) {
                throw new CoreException("CORE_SAMPLER_NON_FINITE", "sampler",
                        "Distance sampler returned non-finite value during gradient evaluation at (" + px + ", " + py + ", " + pz + ")");
            }
            double gx = (dxPlus - dxMinus) * inv2Eps;
            double gy = (dyPlus - dyMinus) * inv2Eps;
            double gz = (dzPlus - dzMinus) * inv2Eps;
            double lenSq = gx * gx + gy * gy + gz * gz;
            if (lenSq >= MIN_GRADIENT_MAGNITUDE * MIN_GRADIENT_MAGNITUDE && Double.isFinite(lenSq)) {
                double invLen = 1.0 / Math.sqrt(lenSq);
                nx = gx * invLen;
                ny = gy * invLen;
                nz = gz * invLen;
            }
        }

        outNorm[0] = nx;
        outNorm[1] = ny;
        outNorm[2] = nz;

        if (cacheIndex >= 0) {
            edgeVertexIndices[cacheIndex] = 1;
            int base = cacheIndex * 3;
            edgeVertexPositions[base] = px;
            edgeVertexPositions[base + 1] = py;
            edgeVertexPositions[base + 2] = pz;
            edgeVertexNormals[base] = nx;
            edgeVertexNormals[base + 1] = ny;
            edgeVertexNormals[base + 2] = nz;
        }

        return workAccumulated;
    }

    private static int edgeDirection(int delta, int resolution) {
        int plane = resolution * resolution;
        if (delta == 1) return 0;
        if (delta == resolution) return 1;
        if (delta == plane) return 2;
        if (delta == resolution + 1) return 3;
        if (delta == plane + 1) return 4;
        if (delta == plane + resolution) return 5;
        if (delta == plane + resolution + 1) return 6;
        return -1;
    }

    private int emitTriangle(double[] v0, double[] n0, double[] v1, double[] n1, double[] v2, double[] n2,
                             double outDirX, double outDirY, double outDirZ,
                             Model.SdfNormalMode normalMode, int triangleCount, Bounds3 meshBounds) {
        double ax = v1[0] - v0[0], ay = v1[1] - v0[1], az = v1[2] - v0[2];
        double bx = v2[0] - v0[0], by = v2[1] - v0[1], bz = v2[2] - v0[2];
        double fnx = ay * bz - az * by;
        double fny = az * bx - ax * bz;
        double fnz = ax * by - ay * bx;

        double lenSq = fnx * fnx + fny * fny + fnz * fnz;
        // Cull triangles with area < 10^-12 (len < 2 * 10^-12 -> lenSq < 4 * 10^-24)
        if (lenSq < 4.0 * MIN_TRIANGLE_AREA * MIN_TRIANGLE_AREA || !Double.isFinite(lenSq)) {
            return triangleCount; // skip degenerate triangle before capacity check
        }

        // Only enforce capacity immediately before emitting a valid triangle
        if (triangleCount >= maxTriangles) {
            throw new CoreException("CORE_MESH_CAPACITY", "triangles",
                    "Triangle count exceeds maximum capacity (" + maxTriangles + ")");
        }

        double invLen = 1.0 / Math.sqrt(lenSq);
        double faceNx = fnx * invLen;
        double faceNy = fny * invLen;
        double faceNz = fnz * invLen;

        // Ensure outward-facing normal: faceNormal . outDir > 0
        boolean swap = (faceNx * outDirX + faceNy * outDirY + faceNz * outDirZ) < 0.0;
        double[] ptA = v0;
        double[] ptB = swap ? v2 : v1;
        double[] ptC = swap ? v1 : v2;
        double[] normA = n0;
        double[] normB = swap ? n2 : n1;
        double[] normC = swap ? n1 : n2;
        if (swap) {
            faceNx = -faceNx;
            faceNy = -faceNy;
            faceNz = -faceNz;
        }

        int base = triangleCount * 3 * FLOATS_PER_VERTEX;
        writeVertex(base, ptA, normA, faceNx, faceNy, faceNz, normalMode, meshBounds);
        writeVertex(base + FLOATS_PER_VERTEX, ptB, normB, faceNx, faceNy, faceNz, normalMode, meshBounds);
        writeVertex(base + 2 * FLOATS_PER_VERTEX, ptC, normC, faceNx, faceNy, faceNz, normalMode, meshBounds);

        return triangleCount + 1;
    }

    private void writeVertex(int offset, double[] pos, double[] smoothNorm,
                             double faceNx, double faceNy, double faceNz,
                             Model.SdfNormalMode normalMode, Bounds3 meshBounds) {
        float x = (float) pos[0];
        float y = (float) pos[1];
        float z = (float) pos[2];

        float nx, ny, nz;
        if (normalMode == Model.SdfNormalMode.FLAT) {
            nx = (float) faceNx;
            ny = (float) faceNy;
            nz = (float) faceNz;
        } else {
            // SMOOTH mode: fallback to face normal if gradient magnitude was near-zero (< 10^-7)
            double snLenSq = smoothNorm[0] * smoothNorm[0] + smoothNorm[1] * smoothNorm[1] + smoothNorm[2] * smoothNorm[2];
            if (snLenSq < 0.25 || !Double.isFinite(snLenSq)) {
                nx = (float) faceNx;
                ny = (float) faceNy;
                nz = (float) faceNz;
            } else {
                nx = (float) smoothNorm[0];
                ny = (float) smoothNorm[1];
                nz = (float) smoothNorm[2];
            }
        }

        vertexBuffer[offset] = x;
        vertexBuffer[offset + 1] = y;
        vertexBuffer[offset + 2] = z;
        vertexBuffer[offset + 3] = nx;
        vertexBuffer[offset + 4] = ny;
        vertexBuffer[offset + 5] = nz;
        vertexBuffer[offset + 6] = 0.0f; // u
        vertexBuffer[offset + 7] = 0.0f; // v

        meshBounds.include(x, y, z);
    }

    /**
     * Lowers a list of MetaballBalls and smoothness into an SdfNode expression tree,
     * folding left-associatively:
     * D_0 = SdfSphere(c_0, r_0)
     * D_i = SdfCsgNode(SMOOTH_UNION, D_{i-1}, SdfSphere(c_i, r_i))
     */
    public static Model.SdfNode lowerMetaballToSdf(List<Model.MetaballBall> balls, double smoothness) {
        if (balls == null || balls.isEmpty()) {
            throw new CoreException("CORE_METABALL_MESH", "balls", "Metaball mesh requires at least 1 ball");
        }
        Model.SdfNode root = new Model.SdfSphere(balls.get(0).center(), balls.get(0).radius(), Model.Vec3.ZERO);
        Model.SdfOperation op = new Model.SdfOperation(Model.SdfOperationKind.SMOOTH_UNION, smoothness);
        for (int i = 1; i < balls.size(); i++) {
            Model.SdfSphere nextSphere = new Model.SdfSphere(balls.get(i).center(), balls.get(i).radius(), Model.Vec3.ZERO);
            root = new Model.SdfCsgNode(op, root, nextSphere);
        }
        return root;
    }

    /**
     * Meshes a MetaballMeshGeometry by lowering it into an SdfNode tree and reusing SdfSampler.
     */
    public MeshResult meshMetaball(Model.MetaballMeshGeometry geometry, Bounds3 overrideBounds) {
        Objects.requireNonNull(geometry, "geometry");
        List<Model.MetaballBall> balls = geometry.balls();
        double smoothness = geometry.smoothness();
        int resolution = geometry.resolution();

        Bounds3 contentBounds = overrideBounds;
        if (contentBounds == null) {
            contentBounds = new Bounds3();
            for (Model.MetaballBall ball : balls) {
                Model.Vec3 c = ball.center();
                double r = ball.radius() + smoothness;
                contentBounds.include(c.x() - r, c.y() - r, c.z() - r);
                contentBounds.include(c.x() + r, c.y() + r, c.z() + r);
            }
        }

        Model.SdfNode sdfTree = lowerMetaballToSdf(balls, smoothness);
        SdfSampler sdfSampler = new SdfSampler(sdfTree);
        return mesh(sdfSampler::distance, contentBounds, resolution, Model.SdfNormalMode.SMOOTH, balls.size());
    }
}
