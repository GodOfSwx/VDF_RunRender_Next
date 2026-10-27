package dev.archetype.vfx.core;

import java.util.Arrays;

/** Poly6 density isosurface, using a conforming six-tetrahedron cube decomposition. */
public final class FluidSurfaceMesh {
    private static final int[][] TETS = {{0,1,3,7},{0,3,2,7},{0,2,6,7},{0,6,4,7},{0,4,5,7},{0,5,1,7}};
    private static final int EDGE_ROOT_ITERATIONS = 12;
    private static final int EDGE_ROOT_SCALE = 1 << (EDGE_ROOT_ITERATIONS + 1);
    private static final int FULL_SPHERE_SLICES = 8, FULL_SPHERE_STACKS = 5, FULL_SPHERE_TRIANGLES = 64;
    private static final int MEDIUM_SPHERE_SLICES = 8, MEDIUM_SPHERE_STACKS = 3, MEDIUM_SPHERE_TRIANGLES = 32;
    private static final int LOW_SPHERE_SLICES = 4, LOW_SPHERE_STACKS = 2, LOW_SPHERE_TRIANGLES = 8;
    private static final int MIN_GROUP_TRIANGLES = FULL_SPHERE_TRIANGLES;

    private final FluidSurfaceSpec spec;
    private final int capacity;
    private final double[] density, gradients, corners = new double[32];
    private final short[] edgeParameterCodes;
    private final int[] cornerIndices = new int[8];
    private final int[] inside = new int[4], outside = new int[4];
    private final double[] polygon = new double[24];
    private final double[][] isolatedSphereDirections = new double[3][];
    private final int[][] isolatedSphereTriangles = new int[3][];
    private final SpatialHashGrid particleGrid;
    private final int[] componentParent, componentRootToGroup, particleGroups, groupCounts;
    private final int[] groupStarts, groupCursors, groupParticles, groupTriangleBudgets, groupTriangleDemand;
    private final long[] groupBudgetRemainders;
    private final boolean[] groupRemainderGranted;

    public final float[] vertices;
    public final Bounds3 bounds = new Bounds3();
    public int vertexCount;
    public boolean truncated;
    public double originX, originY, originZ;

    private double h, kernel, cellX, cellY, cellZ, iso, uvOriginX, uvOriginZ;
    private int gridResolution, groupCount, currentGroupTriangleBudget, currentGroupTriangleCount;
    private int groupedResolutionReduction;
    private boolean countOnly;

    public FluidSurfaceMesh(int capacity, FluidSurfaceSpec spec) {
        if (capacity < 1 || capacity > 65536) throw new IllegalArgumentException("Surface particle capacity");
        this.capacity = capacity;
        this.spec = spec;
        int gridCapacity = spec.resolution() * spec.resolution() * spec.resolution();
        density = new double[gridCapacity];
        gradients = new double[gridCapacity * 3];
        edgeParameterCodes = new short[gridCapacity * 7];
        vertices = new float[spec.maxTriangles() * 3 * 8];
        particleGrid = new SpatialHashGrid(capacity);
        componentParent = new int[capacity];
        componentRootToGroup = new int[capacity];
        particleGroups = new int[capacity];
        groupCounts = new int[capacity];
        groupStarts = new int[capacity + 1];
        groupCursors = new int[capacity];
        groupParticles = new int[capacity];
        groupTriangleBudgets = new int[capacity];
        groupTriangleDemand = new int[capacity];
        groupBudgetRemainders = new long[capacity];
        groupRemainderGranted = new boolean[capacity];
        initializeIsolatedSphere(0, FULL_SPHERE_SLICES, FULL_SPHERE_STACKS);
        initializeIsolatedSphere(1, MEDIUM_SPHERE_SLICES, MEDIUM_SPHERE_STACKS);
        initializeIsolatedSphere(2, LOW_SPHERE_SLICES, LOW_SPHERE_STACKS);
    }

    public void rebuild(GpuParticleBuffer pool, SphFluidSpec fluid) {
        vertexCount = 0;
        truncated = false;
        groupedResolutionReduction = 0;
        countOnly = false;
        bounds.clear();
        if (pool.aliveCount > capacity) throw new IllegalArgumentException("Surface particle pool exceeds prepared capacity");
        if (pool.aliveCount == 0) return;

        h = fluid.smoothingRadius();
        kernel = fluid.particleMass() / fluid.restDensity() * 315 / (64 * Math.PI * Math.pow(h, 9));
        iso = spec.isoLevel();
        double minX = Double.POSITIVE_INFINITY, minY = minX, minZ = minX;
        double maxX = Double.NEGATIVE_INFINITY, maxY = maxX, maxZ = maxX;
        for (int i = 0; i < pool.aliveCount; i++) {
            minX = Math.min(minX, pool.posX[i]);
            minY = Math.min(minY, pool.posY[i]);
            minZ = Math.min(minZ, pool.posZ[i]);
            maxX = Math.max(maxX, pool.posX[i]);
            maxY = Math.max(maxY, pool.posY[i]);
            maxZ = Math.max(maxZ, pool.posZ[i]);
        }
        originX = (minX + maxX) * .5;
        originY = (minY + maxY) * .5;
        originZ = (minZ + maxZ) * .5;

        buildKernelGroups(pool);
        if (groupCount == 1) {
            // Preserve the established output for a coherent connected fluid body.
            currentGroupTriangleBudget = spec.maxTriangles();
            currentGroupTriangleCount = 0;
            rebuildGridGroup(pool, 0, pool.aliveCount, originX, originY, originZ,
                    spec.resolution(), true);
            return;
        }

        int maxResolution = spec.resolution();
        assignGroupTriangleBudgets(pool.aliveCount);
        long totalDemand = measureSeparatedGroupDemand(pool, pool.aliveCount, maxResolution);
        if (totalDemand > spec.maxTriangles()) {
            int targetResolution = Math.max(8,
                    (int) Math.floor(maxResolution * Math.sqrt(spec.maxTriangles() / (double) totalDemand)));
            groupedResolutionReduction = Math.max(1, maxResolution - targetResolution);
            while (true) {
                totalDemand = measureSeparatedGroupDemand(pool, pool.aliveCount, maxResolution);
                if (totalDemand <= spec.maxTriangles()
                        || !advanceGroupedResolution(pool.aliveCount, maxResolution)) break;
            }
        }

        boolean plannedFit = totalDemand <= spec.maxTriangles();
        if (!plannedFit) assignGroupTriangleBudgets(pool.aliveCount);
        for (int group = 0; group < groupCount; group++) {
            if (plannedFit && groupTriangleDemand[group] == 0) continue;
            currentGroupTriangleBudget = plannedFit ? groupTriangleDemand[group] : groupTriangleBudgets[group];
            currentGroupTriangleCount = 0;
            rebuildSeparatedGroup(pool, group, pool.aliveCount, maxResolution);
        }
    }

    private void rebuildSeparatedGroup(GpuParticleBuffer pool, int group, int totalParticles, int maxResolution) {
        if (currentGroupTriangleBudget <= 0) {
            truncated = true;
            return;
        }
        int start = groupStarts[group];
        int count = groupCounts[group];
        if (count == 1) {
            int particle = groupParticles[start];
            rebuildIsolatedSphere(pool.posX[particle], pool.posY[particle], pool.posZ[particle]);
            return;
        }
        int reducedMaximum = maxResolution - groupedResolutionReduction;
        int minimumResolution = reducedMaximum < 8 ? 6 : 8;
        int resolution = groupResolution(count, totalParticles, Math.max(6, reducedMaximum), minimumResolution);
        double groupMinX = Double.POSITIVE_INFINITY, groupMinY = groupMinX, groupMinZ = groupMinX;
        double groupMaxX = Double.NEGATIVE_INFINITY, groupMaxY = groupMaxX, groupMaxZ = groupMaxX;
        for (int offset = start; offset < start + count; offset++) {
            int particle = groupParticles[offset];
            groupMinX = Math.min(groupMinX, pool.posX[particle]);
            groupMinY = Math.min(groupMinY, pool.posY[particle]);
            groupMinZ = Math.min(groupMinZ, pool.posZ[particle]);
            groupMaxX = Math.max(groupMaxX, pool.posX[particle]);
            groupMaxY = Math.max(groupMaxY, pool.posY[particle]);
            groupMaxZ = Math.max(groupMaxZ, pool.posZ[particle]);
        }
        rebuildGridGroup(pool, start, count, (groupMinX + groupMaxX) * .5,
                (groupMinY + groupMaxY) * .5, (groupMinZ + groupMaxZ) * .5,
                resolution, false);
    }

    private long measureSeparatedGroupDemand(GpuParticleBuffer pool, int totalParticles, int maxResolution) {
        // Count tetrahedra from density signs only; this is a safe triangle upper bound for planning LOD.
        long totalDemand = 0;
        countOnly = true;
        for (int group = 0; group < groupCount; group++) {
            currentGroupTriangleBudget = Integer.MAX_VALUE;
            currentGroupTriangleCount = 0;
            int start = groupStarts[group];
            if (groupCounts[group] == 1) {
                int particle = groupParticles[start];
                groupTriangleDemand[group] = isolatedSphereTriangleDemand(groupTriangleBudgets[group]);
            } else {
                rebuildSeparatedGroup(pool, group, totalParticles, maxResolution);
                groupTriangleDemand[group] = currentGroupTriangleCount;
            }
            totalDemand += currentGroupTriangleCount;
            if (groupCounts[group] == 1) totalDemand += groupTriangleDemand[group];
        }
        countOnly = false;
        return totalDemand;
    }

    private int isolatedSphereTriangleDemand(int budget) {
        double centerDensity = kernel * h * h * h * h * h * h;
        double radiusSquared = h * h - Math.cbrt(iso / kernel);
        if (!(centerDensity > iso) || !(radiusSquared > 0) || !Double.isFinite(radiusSquared)) return 0;
        if (budget >= FULL_SPHERE_TRIANGLES) return FULL_SPHERE_TRIANGLES;
        if (budget >= MEDIUM_SPHERE_TRIANGLES) return MEDIUM_SPHERE_TRIANGLES;
        return LOW_SPHERE_TRIANGLES;
    }

    private boolean advanceGroupedResolution(int totalParticles, int maxResolution) {
        int currentMaximum = Math.max(6, maxResolution - groupedResolutionReduction);
        int currentMinimum = currentMaximum < 8 ? 6 : 8;
        int candidateReduction = groupedResolutionReduction;
        while (candidateReduction < maxResolution - 6) {
            candidateReduction++;
            int candidateMaximum = Math.max(6, maxResolution - candidateReduction);
            int candidateMinimum = candidateMaximum < 8 ? 6 : 8;
            for (int group = 0; group < groupCount; group++) {
                int count = groupCounts[group];
                if (count <= 1) continue;
                int before = groupResolution(count, totalParticles, currentMaximum, currentMinimum);
                int after = groupResolution(count, totalParticles, candidateMaximum, candidateMinimum);
                if (after != before) {
                    groupedResolutionReduction = candidateReduction;
                    return true;
                }
            }
        }
        return false;
    }

    private void buildKernelGroups(GpuParticleBuffer pool) {
        int count = pool.aliveCount;
        groupCount = 0;
        particleGrid.rebuild(count, pool.posX, pool.posY, pool.posZ, 2 * h);
        for (int i = 0; i < count; i++) componentParent[i] = i;
        double maximumDistanceSquared = 4 * h * h;
        for (int i = 0; i < count; i++) {
            int cx = particleGrid.x(i), cy = particleGrid.y(i), cz = particleGrid.z(i);
            for (int dz = -1; dz <= 1; dz++) {
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dx = -1; dx <= 1; dx++) {
                        for (int candidate = particleGrid.head(cx + dx, cy + dy, cz + dz);
                             candidate >= 0; candidate = particleGrid.next(candidate)) {
                            if (candidate <= i || !particleGrid.matches(candidate, cx + dx, cy + dy, cz + dz)) continue;
                            double deltaX = pool.posX[i] - pool.posX[candidate];
                            double deltaY = pool.posY[i] - pool.posY[candidate];
                            double deltaZ = pool.posZ[i] - pool.posZ[candidate];
                            if (deltaX * deltaX + deltaY * deltaY + deltaZ * deltaZ <= maximumDistanceSquared)
                                unionComponents(i, candidate);
                        }
                    }
                }
            }
        }

        Arrays.fill(componentRootToGroup, 0, count, -1);
        Arrays.fill(groupCounts, 0, count, 0);
        for (int i = 0; i < count; i++) {
            int root = findComponent(i);
            int group = componentRootToGroup[root];
            if (group < 0) {
                group = groupCount++;
                componentRootToGroup[root] = group;
            }
            particleGroups[i] = group;
            groupCounts[group]++;
        }
        groupStarts[0] = 0;
        for (int group = 0; group < groupCount; group++) {
            groupStarts[group + 1] = groupStarts[group] + groupCounts[group];
            groupCursors[group] = groupStarts[group];
        }
        for (int particle = 0; particle < count; particle++) {
            int group = particleGroups[particle];
            groupParticles[groupCursors[group]++] = particle;
        }
    }

    private int findComponent(int particle) {
        int root = particle;
        while (componentParent[root] != root) root = componentParent[root];
        while (componentParent[particle] != particle) {
            int next = componentParent[particle];
            componentParent[particle] = root;
            particle = next;
        }
        return root;
    }

    private void unionComponents(int first, int second) {
        int firstRoot = findComponent(first), secondRoot = findComponent(second);
        if (firstRoot == secondRoot) return;
        if (firstRoot < secondRoot) componentParent[secondRoot] = firstRoot;
        else componentParent[firstRoot] = secondRoot;
    }

    private void assignGroupTriangleBudgets(int totalParticles) {
        Arrays.fill(groupTriangleBudgets, 0, groupCount, 0);
        Arrays.fill(groupBudgetRemainders, 0, groupCount, 0);
        Arrays.fill(groupRemainderGranted, 0, groupCount, false);
        int maximumTriangles = spec.maxTriangles();
        int minimumPerGroup = Math.min(MIN_GROUP_TRIANGLES, maximumTriangles / groupCount);
        int remaining = maximumTriangles - minimumPerGroup * groupCount;
        int multiParticleWeight = 0;
        for (int group = 0; group < groupCount; group++) {
            groupTriangleBudgets[group] = minimumPerGroup;
            if (groupCounts[group] > 1) multiParticleWeight += groupCounts[group];
        }
        if (remaining <= 0 || multiParticleWeight == 0) return;
        long assigned = 0;
        for (int group = 0; group < groupCount; group++) {
            if (groupCounts[group] == 1) continue;
            long weighted = (long) remaining * groupCounts[group];
            int extra = (int) (weighted / multiParticleWeight);
            groupTriangleBudgets[group] += extra;
            groupBudgetRemainders[group] = weighted % multiParticleWeight;
            assigned += extra;
        }
        distributeRemainder((int) (remaining - assigned), false);
    }

    private void distributeRemainder(int remaining, boolean includeSingletonGroups) {
        Arrays.fill(groupRemainderGranted, 0, groupCount, false);
        for (int share = 0; share < remaining; share++) {
            int best = -1;
            long bestRemainder = -1;
            for (int group = 0; group < groupCount; group++) {
                if (!includeSingletonGroups && groupCounts[group] == 1) continue;
                if (!groupRemainderGranted[group] && groupBudgetRemainders[group] > bestRemainder) {
                    best = group;
                    bestRemainder = groupBudgetRemainders[group];
                }
            }
            if (best < 0) break;
            groupTriangleBudgets[best]++;
            groupRemainderGranted[best] = true;
        }
    }

    private static int groupResolution(int groupParticles, int totalParticles, int maximumResolution,
                                       int minimumResolution) {
        double scaled = maximumResolution * Math.cbrt(groupParticles / (double) totalParticles);
        return Math.max(minimumResolution, Math.min(maximumResolution, (int) Math.ceil(scaled)));
    }

    private void rebuildIsolatedSphere(double centerX, double centerY, double centerZ) {
        double centerDensity = kernel * h * h * h * h * h * h;
        if (!(centerDensity > iso)) return;
        double radiusSquared = h * h - Math.cbrt(iso / kernel);
        if (!(radiusSquared > 0) || !Double.isFinite(radiusSquared)) return;
        double radius = Math.sqrt(radiusSquared);
        double localCenterX = centerX - originX, localCenterY = centerY - originY, localCenterZ = centerZ - originZ;
        uvOriginX = localCenterX - radius;
        uvOriginZ = localCenterZ - radius;
        cellX = 2 * radius;
        cellZ = 2 * radius;
        int template = currentGroupTriangleBudget >= FULL_SPHERE_TRIANGLES ? 0
                : currentGroupTriangleBudget >= MEDIUM_SPHERE_TRIANGLES ? 1
                : currentGroupTriangleBudget >= LOW_SPHERE_TRIANGLES ? 2 : -1;
        if (template < 0) { truncated = true; return; }
        double[] directions = isolatedSphereDirections[template];
        int[] triangles = isolatedSphereTriangles[template];
        int triangleCount = triangles.length / 3;
        for (int triangle = 0; triangle < triangleCount; triangle++) {
            for (int vertex = 0; vertex < 3; vertex++) {
                int direction = triangles[triangle * 3 + vertex] * 3;
                int polygonOffset = vertex * 6;
                double dx = directions[direction];
                double dy = directions[direction + 1];
                double dz = directions[direction + 2];
                polygon[polygonOffset] = localCenterX + dx * radius;
                polygon[polygonOffset + 1] = localCenterY + dy * radius;
                polygon[polygonOffset + 2] = localCenterZ + dz * radius;
                polygon[polygonOffset + 3] = dx;
                polygon[polygonOffset + 4] = dy;
                polygon[polygonOffset + 5] = dz;
            }
            if (!triangle(0, 1, 2)) return;
        }
    }

    private void initializeIsolatedSphere(int template, int slices, int stacks) {
        int verticesPerSphere = 2 + (stacks - 1) * slices;
        int trianglesPerSphere = 2 * slices * (stacks - 1);
        double[] directions = new double[verticesPerSphere * 3];
        int[] triangles = new int[trianglesPerSphere * 3];
        isolatedSphereDirections[template] = directions;
        isolatedSphereTriangles[template] = triangles;
        directions[0] = 0;
        directions[1] = 1;
        directions[2] = 0;
        int direction = 1;
        for (int stack = 1; stack < stacks; stack++) {
            double latitude = Math.PI * stack / stacks;
            double ringRadius = Math.sin(latitude), y = Math.cos(latitude);
            for (int slice = 0; slice < slices; slice++) {
                double longitude = 2 * Math.PI * slice / slices;
                int offset = direction++ * 3;
                directions[offset] = ringRadius * Math.cos(longitude);
                directions[offset + 1] = y;
                directions[offset + 2] = ringRadius * Math.sin(longitude);
            }
        }
        int south = verticesPerSphere - 1;
        directions[south * 3 + 1] = -1;
        int triangle = 0;
        int firstRing = 1;
        for (int slice = 0; slice < slices; slice++) {
            int next = (slice + 1) % slices;
            addSphereTriangle(triangles, triangle++, 0, firstRing + slice, firstRing + next);
        }
        for (int stack = 0; stack < stacks - 2; stack++) {
            int upper = firstRing + stack * slices;
            int lower = upper + slices;
            for (int slice = 0; slice < slices; slice++) {
                int next = (slice + 1) % slices;
                addSphereTriangle(triangles, triangle++, upper + slice, lower + slice, lower + next);
                addSphereTriangle(triangles, triangle++, upper + slice, lower + next, upper + next);
            }
        }
        int lastRing = south - slices;
        for (int slice = 0; slice < slices; slice++) {
            int next = (slice + 1) % slices;
            addSphereTriangle(triangles, triangle++, lastRing + slice, south, lastRing + next);
        }
    }

    private static void addSphereTriangle(int[] triangles, int triangle, int a, int b, int c) {
        int offset = triangle * 3;
        triangles[offset] = a;
        triangles[offset + 1] = b;
        triangles[offset + 2] = c;
    }

    private void rebuildGridGroup(GpuParticleBuffer pool, int particleStart, int particleCount,
                                  double centerX, double centerY, double centerZ,
                                  int resolution, boolean preserveOldUv) {
        gridResolution = resolution;
        int gridCount = resolution * resolution * resolution;
        Arrays.fill(density, 0, gridCount, 0);
        if (!countOnly) {
            Arrays.fill(gradients, 0, gridCount * 3, 0);
            Arrays.fill(edgeParameterCodes, 0, gridCount * 7, (short) 0);
        }

        double minX = Double.POSITIVE_INFINITY, minY = minX, minZ = minX;
        double maxX = Double.NEGATIVE_INFINITY, maxY = maxX, maxZ = maxX;
        for (int offset = particleStart; offset < particleStart + particleCount; offset++) {
            int particle = groupParticles[offset];
            minX = Math.min(minX, pool.posX[particle]);
            minY = Math.min(minY, pool.posY[particle]);
            minZ = Math.min(minZ, pool.posZ[particle]);
            maxX = Math.max(maxX, pool.posX[particle]);
            maxY = Math.max(maxY, pool.posY[particle]);
            maxZ = Math.max(maxZ, pool.posZ[particle]);
        }
        double extentX = maxX - minX + 2 * h, extentY = maxY - minY + 2 * h, extentZ = maxZ - minZ + 2 * h;
        double minimumExtent = Math.max(extentX, Math.max(extentY, extentZ)) / 3;
        extentX = Math.max(extentX, minimumExtent);
        extentY = Math.max(extentY, minimumExtent);
        extentZ = Math.max(extentZ, minimumExtent);
        cellX = extentX / (resolution - 1);
        cellY = extentY / (resolution - 1);
        cellZ = extentZ / (resolution - 1);
        double lowX = centerX - originX - extentX * .5;
        double lowY = centerY - originY - extentY * .5;
        double lowZ = centerZ - originZ - extentZ * .5;
        uvOriginX = preserveOldUv ? 0 : lowX;
        uvOriginZ = preserveOldUv ? 0 : lowZ;

        for (int offset = particleStart; offset < particleStart + particleCount; offset++) {
            int particle = groupParticles[offset];
            double px = pool.posX[particle] - originX - lowX;
            double py = pool.posY[particle] - originY - lowY;
            double pz = pool.posZ[particle] - originZ - lowZ;
            int x0 = Math.max(0, (int) Math.ceil((px - h) / cellX));
            int x1 = Math.min(resolution - 1, (int) Math.floor((px + h) / cellX));
            int y0 = Math.max(0, (int) Math.ceil((py - h) / cellY));
            int y1 = Math.min(resolution - 1, (int) Math.floor((py + h) / cellY));
            int z0 = Math.max(0, (int) Math.ceil((pz - h) / cellZ));
            int z1 = Math.min(resolution - 1, (int) Math.floor((pz + h) / cellZ));
            for (int z = z0; z <= z1; z++) {
                double rz = z * cellZ - pz, qz = h * h - rz * rz;
                if (qz <= 0) continue;
                for (int y = y0; y <= y1; y++) {
                    double ry = y * cellY - py, qy = qz - ry * ry;
                    if (qy <= 0) continue;
                    for (int x = x0; x <= x1; x++) {
                        double rx = x * cellX - px, q = qy - rx * rx;
                        if (q <= 0) continue;
                        int index = (z * resolution + y) * resolution + x;
                        double value = kernel * q * q;
                        density[index] += value * q;
                        if (!countOnly) {
                            int gradient = index * 3;
                            value *= 6;
                            gradients[gradient] += value * rx;
                            gradients[gradient + 1] += value * ry;
                            gradients[gradient + 2] += value * rz;
                        }
                    }
                }
            }
        }

        for (int z = 0; z < resolution - 1; z++) {
            for (int y = 0; y < resolution - 1; y++) {
                for (int x = 0; x < resolution - 1; x++) {
                    for (int corner = 0; corner < 8; corner++) {
                        int dx = corner & 1, dy = (corner >> 1) & 1, dz = corner >> 2;
                        int gridIndex = ((z + dz) * resolution + y + dy) * resolution + x + dx;
                        int offset = corner * 4;
                        if (!countOnly) {
                            corners[offset] = lowX + (x + dx) * cellX;
                            corners[offset + 1] = lowY + (y + dy) * cellY;
                            corners[offset + 2] = lowZ + (z + dz) * cellZ;
                            cornerIndices[corner] = gridIndex;
                        }
                        corners[offset + 3] = density[gridIndex];
                    }
                    for (int[] tet : TETS) {
                        int insideCount = 0, outsideCount = 0;
                        for (int corner : tet) {
                            if (corners[corner * 4 + 3] >= iso) inside[insideCount++] = corner;
                            else outside[outsideCount++] = corner;
                        }
                        if (insideCount == 0 || insideCount == 4) continue;
                        if (countOnly) {
                            currentGroupTriangleCount += insideCount == 2 ? 2 : 1;
                            continue;
                        }
                        if (insideCount == 1 || insideCount == 3) {
                            int a = insideCount == 1 ? inside[0] : outside[0];
                            int[] other = insideCount == 1 ? outside : inside;
                            for (int j = 0; j < 3; j++) intersection(a, other[j], j);
                            if (!triangle(0, 1, 2)) return;
                        } else {
                            intersection(inside[0], outside[0], 0);
                            intersection(inside[0], outside[1], 1);
                            intersection(inside[1], outside[1], 2);
                            intersection(inside[1], outside[0], 3);
                            if (!triangle(0, 1, 2) || !triangle(0, 2, 3)) return;
                        }
                    }
                }
            }
        }
    }

    private void intersection(int a, int b, int index) {
        if (cornerIndices[a] > cornerIndices[b]) { int swap = a; a = b; b = swap; }
        int ga = cornerIndices[a] * 3, gb = cornerIndices[b] * 3;
        int ca = a * 4, cb = b * 4;
        int direction = edgeDirection(cornerIndices[b] - cornerIndices[a], gridResolution);
        double t;
        if (direction < 0) t = solveEdgeParameter(ca, cb, ga, gb);
        else {
            int cacheIndex = cornerIndices[a] * 7 + direction;
            int encoded = edgeParameterCodes[cacheIndex] & 0xffff;
            if (encoded == 0) {
                t = solveEdgeParameter(ca, cb, ga, gb);
                edgeParameterCodes[cacheIndex] = (short) (Math.round(t * EDGE_ROOT_SCALE) + 1);
            } else t = (encoded - 1) / (double) EDGE_ROOT_SCALE;
        }
        int offset = index * 6;
        for (int j = 0; j < 3; j++) {
            polygon[offset + j] = corners[ca + j] + t * (corners[cb + j] - corners[ca + j]);
            polygon[offset + 3 + j] = gradients[ga + j] + t * (gradients[gb + j] - gradients[ga + j]);
        }
        double length = Math.sqrt(polygon[offset + 3] * polygon[offset + 3]
                + polygon[offset + 4] * polygon[offset + 4] + polygon[offset + 5] * polygon[offset + 5]);
        for (int j = 0; j < 3; j++) polygon[offset + 3 + j] = length > 1e-15 ? polygon[offset + 3 + j] / length : 0;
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

    private double solveEdgeParameter(int ca, int cb, int ga, int gb) {
        double y0 = corners[ca + 3], y1 = corners[cb + 3], delta = y1 - y0;
        if (y0 == iso) return 0;
        if (y1 == iso) return 1;
        if (!Double.isFinite(delta)) return .5;
        double m0 = 0, m1 = 0;
        if (Math.abs(delta) > 1e-30) {
            double dx = corners[cb] - corners[ca], dy = corners[cb + 1] - corners[ca + 1], dz = corners[cb + 2] - corners[ca + 2];
            double alpha = -(gradients[ga] * dx + gradients[ga + 1] * dy + gradients[ga + 2] * dz) / delta;
            double beta = -(gradients[gb] * dx + gradients[gb + 1] * dy + gradients[gb + 2] * dz) / delta;
            if (!Double.isFinite(alpha) || alpha < 0) alpha = 0;
            if (!Double.isFinite(beta) || beta < 0) beta = 0;
            double magnitude = alpha * alpha + beta * beta;
            if (!Double.isFinite(magnitude)) { alpha = 0; beta = 0; }
            else if (magnitude > 9) { double scale = 3 / Math.sqrt(magnitude); alpha *= scale; beta *= scale; }
            m0 = alpha * delta;
            m1 = beta * delta;
        }
        double low = 0, high = 1;
        for (int iteration = 0; iteration < EDGE_ROOT_ITERATIONS; iteration++) {
            double mid = (low + high) * .5;
            double value = hermiteValue(y0, y1, m0, m1, mid);
            if ((delta > 0 && value < iso) || (delta < 0 && value > iso)) low = mid;
            else high = mid;
        }
        return (low + high) * .5;
    }

    private static double hermiteValue(double y0, double y1, double m0, double m1, double t) {
        double t2 = t * t, t3 = t2 * t;
        return (2 * t3 - 3 * t2 + 1) * y0 + (t3 - 2 * t2 + t) * m0
                + (-2 * t3 + 3 * t2) * y1 + (t3 - t2) * m1;
    }

    private boolean triangle(int a, int b, int c) {
        if (!countOnly && vertexCount + 3 > vertices.length / 8) { truncated = true; return false; }
        a *= 6;
        b *= 6;
        c *= 6;
        double ax = polygon[b] - polygon[a], ay = polygon[b + 1] - polygon[a + 1], az = polygon[b + 2] - polygon[a + 2];
        double bx = polygon[c] - polygon[a], by = polygon[c + 1] - polygon[a + 1], bz = polygon[c + 2] - polygon[a + 2];
        double nx = ay * bz - az * by, ny = az * bx - ax * bz, nz = ax * by - ay * bx;
        if (nx * nx + ny * ny + nz * nz < 1e-24) return true;
        if (currentGroupTriangleCount >= currentGroupTriangleBudget) { truncated = true; return false; }
        if (nx * (polygon[a + 3] + polygon[b + 3] + polygon[c + 3])
                + ny * (polygon[a + 4] + polygon[b + 4] + polygon[c + 4])
                + nz * (polygon[a + 5] + polygon[b + 5] + polygon[c + 5]) < 0) {
            int tmp = b;
            b = c;
            c = tmp;
        }
        if (countOnly) {
            currentGroupTriangleCount++;
            return true;
        }
        for (int j = 0; j < 3; j++) {
            int point = j == 0 ? a : j == 1 ? b : c;
            int output = vertexCount++ * 8;
            for (int k = 0; k < 6; k++) vertices[output + k] = (float) polygon[point + k];
            vertices[output + 6] = (float) ((polygon[point] - uvOriginX) / cellX);
            vertices[output + 7] = (float) ((polygon[point + 2] - uvOriginZ) / cellZ);
            bounds.include(originX + vertices[output], originY + vertices[output + 1], originZ + vertices[output + 2]);
        }
        currentGroupTriangleCount++;
        return true;
    }
}
