package dev.archetype.vfx.core.v2.topology;

import java.util.Arrays;

/**
 * Next-Gen Dynamic Half-Edge Mesh data structure.
 * Supports arbitrary topology modifications, dynamic edge tearing, and exact CSG plane slicing.
 * Free from legacy fixed-topology array constraints.
 */
public final class HalfEdgeMesh {
    public static final int NULL_INDEX = -1;

    private int capacityVertices;
    private int capacityEdges;
    private int capacityFaces;

    public int vertexCount;
    public int halfEdgeCount;
    public int faceCount;
    public long topologyRevision = 1;
    public int capacityVertices() { return capacityVertices; }
    public int capacityFaces() { return capacityFaces; }
    public int capacityEdges() { return capacityEdges; }

    // Vertex attributes
    public double[] posX, posY, posZ;
    public double[] localX, localY, localZ;
    public double[] prevX, prevY, prevZ;
    public double[] velX, velY, velZ;
    public double[] invMass;
    public float[] u, v;
    public int[] vertexHalfEdge;
    public boolean[] isPinned;
    public boolean[] vertexActive;

    // Half-edge attributes
    public int[] edgeOrigin;
    public int[] edgeTwin;
    public int[] edgeNext;
    public int[] edgePrev;
    public int[] edgeFace;
    public double[] edgeRestLength;
    public boolean[] edgeActive;
    public boolean[] edgeCutBoundary;
    /** Topology classification: true for the quad-diagonal (shear) edge built by grid tessellation. */
    public boolean[] edgeIsShear;

    // Face attributes
    public int[] faceHalfEdge;
    public boolean[] faceActive;
    public double[] faceRestArea;

    // Preallocated scratch buffer
    private double[] scratchNodeMass;

    // Preallocated primitive table for linkTwins to guarantee 0 heap allocation
    private long[] linkEdgeKeys;
    private int[] linkEdgeValues;
    private int linkEdgeTableCap;

    // Preallocated primitive table for edge-cut cache during plane slicing
    private long[] cutMapKeys;
    private int[] cutMapVPos;
    private int[] cutMapVNeg;
    private int cutMapSize;

    // Preallocated scratch buffers for plane slicing and polygon clipping
    private final double[] sliceClipInterval = new double[2];
    private final int[] sliceNewFaces = new int[8];
    private final double[] sliceNewAreas = new double[8];
    private final double[] polyTu = new double[3];
    private final double[] polyTv = new double[3];
    private final double[] polyTriInterval = new double[2];

    public HalfEdgeMesh(int initialVertices, int initialFaces) {
        this.capacityVertices = Math.max(16, initialVertices);
        this.capacityFaces = Math.max(16, initialFaces);
        this.capacityEdges = capacityFaces * 3 * 2;

        allocateArrays();
    }

    private void allocateArrays() {
        posX = new double[capacityVertices];
        posY = new double[capacityVertices];
        posZ = new double[capacityVertices];
        localX = new double[capacityVertices];
        localY = new double[capacityVertices];
        localZ = new double[capacityVertices];
        prevX = new double[capacityVertices];
        prevY = new double[capacityVertices];
        prevZ = new double[capacityVertices];
        velX = new double[capacityVertices];
        velY = new double[capacityVertices];
        velZ = new double[capacityVertices];
        invMass = new double[capacityVertices];
        u = new float[capacityVertices];
        v = new float[capacityVertices];
        vertexHalfEdge = new int[capacityVertices];
        isPinned = new boolean[capacityVertices];
        vertexActive = new boolean[capacityVertices];
        Arrays.fill(vertexHalfEdge, NULL_INDEX);

        edgeOrigin = new int[capacityEdges];
        edgeTwin = new int[capacityEdges];
        edgeNext = new int[capacityEdges];
        edgePrev = new int[capacityEdges];
        edgeFace = new int[capacityEdges];
        edgeRestLength = new double[capacityEdges];
        edgeActive = new boolean[capacityEdges];
        edgeCutBoundary = new boolean[capacityEdges];
        edgeIsShear = new boolean[capacityEdges];
        Arrays.fill(edgeTwin, NULL_INDEX);
        Arrays.fill(edgeNext, NULL_INDEX);
        Arrays.fill(edgePrev, NULL_INDEX);
        Arrays.fill(edgeFace, NULL_INDEX);

        faceHalfEdge = new int[capacityFaces];
        faceActive = new boolean[capacityFaces];
        faceRestArea = new double[capacityFaces];
        Arrays.fill(faceHalfEdge, NULL_INDEX);

        scratchNodeMass = new double[capacityVertices];

        linkEdgeTableCap = Math.max(64, Integer.highestOneBit(capacityEdges * 4) * 2);
        linkEdgeKeys = new long[linkEdgeTableCap];
        linkEdgeValues = new int[linkEdgeTableCap];
        Arrays.fill(linkEdgeValues, NULL_INDEX);

        cutMapKeys = new long[Math.max(64, capacityEdges)];
        cutMapVPos = new int[cutMapKeys.length];
        cutMapVNeg = new int[cutMapKeys.length];
        cutMapSize = 0;
    }

    private void ensureVertexCapacity(int required) {
        if (required <= capacityVertices) return;
        int nextCap = Math.max(capacityVertices * 2, required + 64);
        posX = Arrays.copyOf(posX, nextCap);
        posY = Arrays.copyOf(posY, nextCap);
        posZ = Arrays.copyOf(posZ, nextCap);
        localX = Arrays.copyOf(localX, nextCap);
        localY = Arrays.copyOf(localY, nextCap);
        localZ = Arrays.copyOf(localZ, nextCap);
        prevX = Arrays.copyOf(prevX, nextCap);
        prevY = Arrays.copyOf(prevY, nextCap);
        prevZ = Arrays.copyOf(prevZ, nextCap);
        velX = Arrays.copyOf(velX, nextCap);
        velY = Arrays.copyOf(velY, nextCap);
        velZ = Arrays.copyOf(velZ, nextCap);
        invMass = Arrays.copyOf(invMass, nextCap);
        u = Arrays.copyOf(u, nextCap);
        v = Arrays.copyOf(v, nextCap);
        vertexHalfEdge = Arrays.copyOf(vertexHalfEdge, nextCap);
        isPinned = Arrays.copyOf(isPinned, nextCap);
        vertexActive = Arrays.copyOf(vertexActive, nextCap);
        scratchNodeMass = Arrays.copyOf(scratchNodeMass, nextCap);
        capacityVertices = nextCap;
    }

    private void ensureEdgeCapacity(int required) {
        if (required <= capacityEdges) return;
        int nextCap = Math.max(capacityEdges * 2, required + 128);
        edgeOrigin = Arrays.copyOf(edgeOrigin, nextCap);
        edgeTwin = Arrays.copyOf(edgeTwin, nextCap);
        edgeNext = Arrays.copyOf(edgeNext, nextCap);
        edgePrev = Arrays.copyOf(edgePrev, nextCap);
        edgeFace = Arrays.copyOf(edgeFace, nextCap);
        edgeRestLength = Arrays.copyOf(edgeRestLength, nextCap);
        edgeActive = Arrays.copyOf(edgeActive, nextCap);
        edgeCutBoundary = Arrays.copyOf(edgeCutBoundary, nextCap);
        edgeIsShear = Arrays.copyOf(edgeIsShear, nextCap);
        capacityEdges = nextCap;

        int newTableCap = Math.max(64, Integer.highestOneBit(capacityEdges * 4) * 2);
        if (newTableCap > linkEdgeTableCap) {
            linkEdgeTableCap = newTableCap;
            linkEdgeKeys = new long[linkEdgeTableCap];
            linkEdgeValues = new int[linkEdgeTableCap];
            Arrays.fill(linkEdgeValues, NULL_INDEX);
        }
        if (capacityEdges > cutMapKeys.length) {
            cutMapKeys = new long[capacityEdges];
            cutMapVPos = new int[capacityEdges];
            cutMapVNeg = new int[capacityEdges];
        }
    }

    private void ensureFaceCapacity(int required) {
        if (required <= capacityFaces) return;
        int nextCap = Math.max(capacityFaces * 2, required + 64);
        faceHalfEdge = Arrays.copyOf(faceHalfEdge, nextCap);
        faceActive = Arrays.copyOf(faceActive, nextCap);
        faceRestArea = Arrays.copyOf(faceRestArea, nextCap);
        capacityFaces = nextCap;
    }

    public int addVertex(double x, double y, double z, float uCoord, float vCoord, double inverseMass, boolean pinned) {
        return addVertex(x, y, z, x, y, z, uCoord, vCoord, inverseMass, pinned);
    }

    public int addVertex(double x, double y, double z, double lx, double ly, double lz, float uCoord, float vCoord, double inverseMass, boolean pinned) {
        ensureVertexCapacity(vertexCount + 1);
        int id = vertexCount++;
        posX[id] = x;
        posY[id] = y;
        posZ[id] = z;
        localX[id] = lx;
        localY[id] = ly;
        localZ[id] = lz;
        prevX[id] = x;
        prevY[id] = y;
        prevZ[id] = z;
        velX[id] = 0;
        velY[id] = 0;
        velZ[id] = 0;
        u[id] = uCoord;
        v[id] = vCoord;
        invMass[id] = pinned ? 0.0 : inverseMass;
        isPinned[id] = pinned;
        vertexHalfEdge[id] = NULL_INDEX;
        vertexActive[id] = true;
        topologyRevision++;
        return id;
    }

    public int addTriangle(int v0, int v1, int v2) {
        ensureFaceCapacity(faceCount + 1);
        ensureEdgeCapacity(halfEdgeCount + 3);

        int fId = faceCount++;
        faceActive[fId] = true;

        int e0 = halfEdgeCount++;
        int e1 = halfEdgeCount++;
        int e2 = halfEdgeCount++;

        // Edge 0: v0 -> v1
        edgeOrigin[e0] = v0;
        edgeNext[e0] = e1;
        edgePrev[e0] = e2;
        edgeFace[e0] = fId;
        edgeActive[e0] = true;
        edgeCutBoundary[e0] = false;
        edgeIsShear[e0] = false;
        edgeTwin[e0] = NULL_INDEX;
        edgeRestLength[e0] = distance(v0, v1);

        // Edge 1: v1 -> v2
        edgeOrigin[e1] = v1;
        edgeNext[e1] = e2;
        edgePrev[e1] = e0;
        edgeFace[e1] = fId;
        edgeActive[e1] = true;
        edgeCutBoundary[e1] = false;
        edgeIsShear[e1] = false;
        edgeTwin[e1] = NULL_INDEX;
        edgeRestLength[e1] = distance(v1, v2);

        // Edge 2: v2 -> v0
        edgeOrigin[e2] = v2;
        edgeNext[e2] = e0;
        edgePrev[e2] = e1;
        edgeFace[e2] = fId;
        edgeActive[e2] = true;
        edgeCutBoundary[e2] = false;
        edgeIsShear[e2] = false;
        edgeTwin[e2] = NULL_INDEX;
        edgeRestLength[e2] = distance(v2, v0);

        faceHalfEdge[fId] = e0;
        vertexHalfEdge[v0] = e0;
        vertexHalfEdge[v1] = e1;
        vertexHalfEdge[v2] = e2;

        double ax = posX[v1] - posX[v0], ay = posY[v1] - posY[v0], az = posZ[v1] - posZ[v0];
        double bx = posX[v2] - posX[v0], by = posY[v2] - posY[v0], bz = posZ[v2] - posZ[v0];
        double nx = ay * bz - az * by, ny = az * bx - ax * bz, nz = ax * by - ay * bx;
        faceRestArea[fId] = 0.5 * Math.sqrt(nx * nx + ny * ny + nz * nz);
        topologyRevision++;

        return fId;
    }

    private void setFaceEdgesRestLength(int fId,
                                        double x0, double y0,
                                        double x1, double y1,
                                        double x2, double y2) {
        int e0 = faceHalfEdge[fId];
        int e1 = edgeNext[e0];
        int e2 = edgeNext[e1];

        double d0x = x1 - x0, d0y = y1 - y0;
        double d1x = x2 - x1, d1y = y2 - y1;
        double d2x = x0 - x2, d2y = y0 - y2;

        edgeRestLength[e0] = Math.sqrt(d0x * d0x + d0y * d0y);
        edgeRestLength[e1] = Math.sqrt(d1x * d1x + d1y * d1y);
        edgeRestLength[e2] = Math.sqrt(d2x * d2x + d2y * d2y);
    }

    private static int hashLong(long x) {
        x ^= (x >>> 30);
        x *= 0xbf58476d1ce4e5b9L;
        x ^= (x >>> 27);
        x *= 0x94d049bb133111ebL;
        x ^= (x >>> 31);
        return (int) x;
    }

    private int findCut(long key) {
        for (int i = 0; i < cutMapSize; i++) {
            if (cutMapKeys[i] == key) return i;
        }
        return -1;
    }

    private void putCut(long key, int vPos, int vNeg) {
        if (cutMapSize >= cutMapKeys.length) {
            int newCap = cutMapKeys.length * 2;
            cutMapKeys = Arrays.copyOf(cutMapKeys, newCap);
            cutMapVPos = Arrays.copyOf(cutMapVPos, newCap);
            cutMapVNeg = Arrays.copyOf(cutMapVNeg, newCap);
        }
        cutMapKeys[cutMapSize] = key;
        cutMapVPos[cutMapSize] = vPos;
        cutMapVNeg[cutMapSize] = vNeg;
        cutMapSize++;
    }

    public void linkTwins() {
        // Clear all previous twins first to ensure no stale invalid pointers remain
        Arrays.fill(edgeTwin, 0, halfEdgeCount, NULL_INDEX);
        if (halfEdgeCount == 0) return;

        int neededCap = Math.max(64, Integer.highestOneBit(halfEdgeCount * 4) * 2);
        if (linkEdgeKeys == null || linkEdgeTableCap < neededCap) {
            linkEdgeTableCap = neededCap;
            linkEdgeKeys = new long[linkEdgeTableCap];
            linkEdgeValues = new int[linkEdgeTableCap];
        }
        Arrays.fill(linkEdgeValues, 0, linkEdgeTableCap, NULL_INDEX);
        int mask = linkEdgeTableCap - 1;

        for (int e = 0; e < halfEdgeCount; e++) {
            if (!edgeActive[e] || (edgeCutBoundary != null && edgeCutBoundary[e])) continue;
            int vFrom = edgeOrigin[e];
            int vTo = edgeOrigin[edgeNext[e]];
            long keyOpposite = (((long) vTo) << 32) | (vFrom & 0xFFFFFFFFL);

            int h = hashLong(keyOpposite) & mask;
            int twin = NULL_INDEX;
            while (linkEdgeValues[h] != NULL_INDEX) {
                if (linkEdgeKeys[h] == keyOpposite) {
                    twin = linkEdgeValues[h];
                    break;
                }
                h = (h + 1) & mask;
            }

            if (twin != NULL_INDEX) {
                edgeTwin[e] = twin;
                edgeTwin[twin] = e;
            } else {
                long keySelf = (((long) vFrom) << 32) | (vTo & 0xFFFFFFFFL);
                h = hashLong(keySelf) & mask;
                while (linkEdgeValues[h] != NULL_INDEX) {
                    if (linkEdgeKeys[h] == keySelf) {
                        break;
                    }
                    h = (h + 1) & mask;
                }
                linkEdgeKeys[h] = keySelf;
                linkEdgeValues[h] = e;
            }
        }
    }

    public void buildGrid(int gridW, int gridH, double width, double height, double totalMass, boolean pinTop) {
        buildGrid(gridW, gridH, width, height, totalMass, pinTop ? dev.archetype.vfx.core.ClothSpec.PinningMode.TOP_EDGE : dev.archetype.vfx.core.ClothSpec.PinningMode.NONE);
    }

    public void buildGrid(int gridW, int gridH, double width, double height, double totalMass, dev.archetype.vfx.core.ClothSpec.PinningMode pin) {
        vertexCount = 0;
        halfEdgeCount = 0;
        faceCount = 0;

        double dx = width / (gridW - 1);
        double dy = height / (gridH - 1);
        double halfW = width * 0.5;
        double massPerVertex = totalMass / (gridW * gridH);
        double invM = 1.0 / massPerVertex;

        for (int y = 0; y < gridH; y++) {
            for (int x = 0; x < gridW; x++) {
                double vx = x * dx - halfW;
                double vy = -y * dy;
                double vz = 0.0;
                float uCoord = (float) x / (gridW - 1);
                float vCoord = (float) y / (gridH - 1);
                boolean pinned = switch (pin) {
                    case TOP_EDGE -> y == 0;
                    case LEFT_EDGE -> x == 0;
                    case TOP_CORNERS -> (y == 0 && (x == 0 || x == gridW - 1));
                    case ALL_CORNERS -> (y == 0 || y == gridH - 1) && (x == 0 || x == gridW - 1);
                    case NONE -> false;
                };
                addVertex(vx, vy, vz, vx, vy, vz, uCoord, vCoord, invM, pinned);
            }
        }

        // Add 2 triangles per quad
        for (int y = 0; y < gridH - 1; y++) {
            for (int x = 0; x < gridW - 1; x++) {
                int i0 = y * gridW + x;
                int i1 = y * gridW + (x + 1);
                int i2 = (y + 1) * gridW + x;
                int i3 = (y + 1) * gridW + (x + 1);

                // Tri 1: (i0, i1, i2)
                int f1 = addTriangle(i0, i1, i2);
                // Tri 2: (i1, i3, i2)
                int f2 = addTriangle(i1, i3, i2);

                // Quad diagonal i1<->i2 is the shear edge: in Tri1 (i0,i1,i2)
                // it is the second half-edge (i1->i2 = edgeNext of edge0);
                // its twin in Tri2 (i1,i3,i2) is the third half-edge (i2->i1 =
                // edgePrev of edge0). Topology classification, not a length
                // heuristic — rectangular grids have unequal dx/dy.
                edgeIsShear[edgeNext[faceHalfEdge[f1]]] = true;
                edgeIsShear[edgePrev[faceHalfEdge[f2]]] = true;
            }
        }

        linkTwins();
    }

    public void restoreSnapshot(
            int sVertexCount, int sHalfEdgeCount, int sFaceCount,
            double[] sPosX, double[] sPosY, double[] sPosZ,
            double[] sLocalX, double[] sLocalY, double[] sLocalZ,
            double[] sPrevX, double[] sPrevY, double[] sPrevZ,
            double[] sVelX, double[] sVelY, double[] sVelZ,
            double[] sInvMass, float[] sU, float[] sV,
            int[] sVertexHalfEdge, boolean[] sIsPinned, boolean[] sVertexActive,
            int[] sEdgeOrigin, int[] sEdgeTwin, int[] sEdgeNext, int[] sEdgePrev, int[] sEdgeFace,
            double[] sEdgeRestLength, boolean[] sEdgeActive, boolean[] sEdgeCutBoundary, boolean[] sEdgeIsShear,
            int[] sFaceHalfEdge, boolean[] sFaceActive, double[] sFaceRestArea) {
        ensureVertexCapacity(sVertexCount);
        ensureEdgeCapacity(sHalfEdgeCount);
        ensureFaceCapacity(sFaceCount);

        this.vertexCount = sVertexCount;
        this.halfEdgeCount = sHalfEdgeCount;
        this.faceCount = sFaceCount;

        System.arraycopy(sPosX, 0, this.posX, 0, sVertexCount);
        System.arraycopy(sPosY, 0, this.posY, 0, sVertexCount);
        System.arraycopy(sPosZ, 0, this.posZ, 0, sVertexCount);
        if (sLocalX != null) System.arraycopy(sLocalX, 0, this.localX, 0, sVertexCount);
        if (sLocalY != null) System.arraycopy(sLocalY, 0, this.localY, 0, sVertexCount);
        if (sLocalZ != null) System.arraycopy(sLocalZ, 0, this.localZ, 0, sVertexCount);
        System.arraycopy(sPrevX, 0, this.prevX, 0, sVertexCount);
        System.arraycopy(sPrevY, 0, this.prevY, 0, sVertexCount);
        System.arraycopy(sPrevZ, 0, this.prevZ, 0, sVertexCount);
        System.arraycopy(sVelX, 0, this.velX, 0, sVertexCount);
        System.arraycopy(sVelY, 0, this.velY, 0, sVertexCount);
        System.arraycopy(sVelZ, 0, this.velZ, 0, sVertexCount);
        System.arraycopy(sInvMass, 0, this.invMass, 0, sVertexCount);
        System.arraycopy(sU, 0, this.u, 0, sVertexCount);
        System.arraycopy(sV, 0, this.v, 0, sVertexCount);
        System.arraycopy(sVertexHalfEdge, 0, this.vertexHalfEdge, 0, sVertexCount);
        System.arraycopy(sIsPinned, 0, this.isPinned, 0, sVertexCount);
        System.arraycopy(sVertexActive, 0, this.vertexActive, 0, sVertexCount);

        System.arraycopy(sEdgeOrigin, 0, this.edgeOrigin, 0, sHalfEdgeCount);
        System.arraycopy(sEdgeTwin, 0, this.edgeTwin, 0, sHalfEdgeCount);
        System.arraycopy(sEdgeNext, 0, this.edgeNext, 0, sHalfEdgeCount);
        System.arraycopy(sEdgePrev, 0, this.edgePrev, 0, sHalfEdgeCount);
        System.arraycopy(sEdgeFace, 0, this.edgeFace, 0, sHalfEdgeCount);
        System.arraycopy(sEdgeRestLength, 0, this.edgeRestLength, 0, sHalfEdgeCount);
        System.arraycopy(sEdgeActive, 0, this.edgeActive, 0, sHalfEdgeCount);
        if (sEdgeCutBoundary != null && this.edgeCutBoundary != null) {
            System.arraycopy(sEdgeCutBoundary, 0, this.edgeCutBoundary, 0, sHalfEdgeCount);
        }
        if (sEdgeIsShear != null && this.edgeIsShear != null) {
            System.arraycopy(sEdgeIsShear, 0, this.edgeIsShear, 0, sHalfEdgeCount);
        } else if (this.edgeIsShear != null) {
            java.util.Arrays.fill(this.edgeIsShear, 0, sHalfEdgeCount, false);
        }

        System.arraycopy(sFaceHalfEdge, 0, this.faceHalfEdge, 0, sFaceCount);
        System.arraycopy(sFaceActive, 0, this.faceActive, 0, sFaceCount);
        if (sFaceRestArea != null && this.faceRestArea != null) {
            System.arraycopy(sFaceRestArea, 0, this.faceRestArea, 0, sFaceCount);
        }
        topologyRevision++;
    }

    public double distance(int vA, int vB) {
        double dX = posX[vB] - posX[vA];
        double dY = posY[vB] - posY[vA];
        double dZ = posZ[vB] - posZ[vA];
        return Math.sqrt(dX * dX + dY * dY + dZ * dZ);
    }

    private static long edgeKey(int u, int v) {
        return (((long) Math.min(u, v)) << 32) | (Math.max(u, v) & 0xFFFFFFFFL);
    }

    public double computeFaceArea(int f) {
        if (!faceActive[f]) return 0.0;
        int e0 = faceHalfEdge[f];
        int e1 = edgeNext[e0];
        int e2 = edgeNext[e1];
        int v0 = edgeOrigin[e0], v1 = edgeOrigin[e1], v2 = edgeOrigin[e2];
        double ax = posX[v1] - posX[v0], ay = posY[v1] - posY[v0], az = posZ[v1] - posZ[v0];
        double bx = posX[v2] - posX[v0], by = posY[v2] - posY[v0], bz = posZ[v2] - posZ[v0];
        double nx = ay * bz - az * by, ny = az * bx - ax * bz, nz = ax * by - ay * bx;
        return 0.5 * Math.sqrt(nx * nx + ny * ny + nz * nz);
    }

    public double computeStarArea(int v) {
        double area = 0.0;
        for (int f = 0; f < faceCount; f++) {
            if (!faceActive[f]) continue;
            int e0 = faceHalfEdge[f];
            int e1 = edgeNext[e0];
            int e2 = edgeNext[e1];
            if (edgeOrigin[e0] == v || edgeOrigin[e1] == v || edgeOrigin[e2] == v) {
                area += computeFaceArea(f);
            }
        }
        return area;
    }

    public double computeFaceRestArea(int f) {
        // A positive material area stays valid at every scale. Replacing a tiny
        // rest area with current area makes mass depend on stretch and corrupts
        // the ratios used for repeated cuts and strain tearing.
        if (faceRestArea != null && f >= 0 && f < faceRestArea.length
                && faceRestArea[f] > 0.0 && Double.isFinite(faceRestArea[f])) {
            return faceRestArea[f];
        }
        if (f >= 0 && f < faceCount && faceActive[f]) {
            return computeFaceArea(f);
        }
        return 0.0;
    }

    public double computeStarRestArea(int v) {
        double area = 0.0;
        for (int f = 0; f < faceCount; f++) {
            if (!faceActive[f]) continue;
            int e0 = faceHalfEdge[f];
            int e1 = edgeNext[e0];
            int e2 = edgeNext[e1];
            if (edgeOrigin[e0] == v || edgeOrigin[e1] == v || edgeOrigin[e2] == v) {
                area += computeFaceRestArea(f);
            }
        }
        return area;
    }

    public double computeTotalMass() {
        double total = 0.0;
        for (int v = 0; v < vertexCount; v++) {
            if (vertexActive[v] && invMass[v] > 0) {
                total += 1.0 / invMass[v];
            }
        }
        return total;
    }

    public void recomputeLumpedMass(double targetTotalMass) {
        if (targetTotalMass <= 0.0) return;
        double totalArea = 0.0;
        for (int f = 0; f < faceCount; f++) {
            if (faceActive[f]) {
                totalArea += computeFaceRestArea(f);
            }
        }
        if (!(totalArea > 0.0) || !Double.isFinite(totalArea)) return;

        if (scratchNodeMass == null || scratchNodeMass.length < capacityVertices) {
            scratchNodeMass = new double[capacityVertices];
        }
        Arrays.fill(scratchNodeMass, 0, vertexCount, 0.0);

        for (int f = 0; f < faceCount; f++) {
            if (!faceActive[f]) continue;
            double fArea = computeFaceRestArea(f);
            double fMass = targetTotalMass * (fArea / totalArea);
            int e0 = faceHalfEdge[f];
            int e1 = edgeNext[e0];
            int e2 = edgeNext[e1];
            int v0 = edgeOrigin[e0], v1 = edgeOrigin[e1], v2 = edgeOrigin[e2];
            scratchNodeMass[v0] += fMass / 3.0;
            scratchNodeMass[v1] += fMass / 3.0;
            scratchNodeMass[v2] += fMass / 3.0;
        }

        double avgMass = targetTotalMass / Math.max(1, vertexCount);
        double minNodeMass = 1e-6 * avgMass;
        double maxInvMass = 1.0 / minNodeMass;

        for (int v = 0; v < vertexCount; v++) {
            if (!vertexActive[v] || isPinned[v]) continue;
            if (scratchNodeMass[v] > minNodeMass) {
                invMass[v] = 1.0 / scratchNodeMass[v];
            } else if (scratchNodeMass[v] > 0.0) {
                invMass[v] = maxInvMass;
            } else if (invMass[v] > maxInvMass) {
                invMass[v] = maxInvMass;
            }
        }
    }

    private double estimatePinnedMaterialMass(int v) {
        double totalUnpinnedMass = 0.0;
        double totalUnpinnedStarArea = 0.0;
        for (int i = 0; i < vertexCount; i++) {
            if (vertexActive[i] && !isPinned[i] && invMass[i] > 0) {
                totalUnpinnedMass += 1.0 / invMass[i];
                totalUnpinnedStarArea += computeStarRestArea(i);
            }
        }
        if (totalUnpinnedStarArea > 1e-12) {
            double density = totalUnpinnedMass / totalUnpinnedStarArea;
            return density * computeStarRestArea(v);
        }
        return Math.max(1e-4, computeStarRestArea(v) / 3.0);
    }

    private int[] getOrCreateCut(long key, int u, int v, double du, double dv, java.util.Map<Long, int[]> map) {
        int[] cached = map.get(key);
        if (cached != null) return cached;

        int posNode = (du >= 0) ? u : v;
        int negNode = (du >= 0) ? v : u;
        double dPos = (du >= 0) ? du : dv;
        double dNeg = (du >= 0) ? dv : du;

        double t = dPos / (dPos - dNeg);
        t = Math.max(0.001, Math.min(0.999, t));

        double x = posX[posNode] + t * (posX[negNode] - posX[posNode]);
        double y = posY[posNode] + t * (posY[negNode] - posY[posNode]);
        double z = posZ[posNode] + t * (posZ[negNode] - posZ[posNode]);
        float uCoord = (float) (this.u[posNode] + t * (this.u[negNode] - this.u[posNode]));
        float vCoord = (float) (this.v[posNode] + t * (this.v[negNode] - this.v[posNode]));
        double avgInvM = (invMass[posNode] + invMass[negNode]) * 0.5;

        double vx = velX[posNode] + t * (velX[negNode] - velX[posNode]);
        double vy = velY[posNode] + t * (velY[negNode] - velY[posNode]);
        double vz = velZ[posNode] + t * (velZ[negNode] - velZ[posNode]);

        double pxPrev = prevX[posNode] + t * (prevX[negNode] - prevX[posNode]);
        double pyPrev = prevY[posNode] + t * (prevY[negNode] - prevY[posNode]);
        double pzPrev = prevZ[posNode] + t * (prevZ[negNode] - prevZ[posNode]);

        // Create positive-side vertex and negative-side vertex
        double lx=localX[posNode]+t*(localX[negNode]-localX[posNode]);
        double ly=localY[posNode]+t*(localY[negNode]-localY[posNode]);
        double lz=localZ[posNode]+t*(localZ[negNode]-localZ[posNode]);
        int vPos = addVertex(x, y, z, lx, ly, lz, uCoord, vCoord, avgInvM, false);
        int vNeg = addVertex(x, y, z, lx, ly, lz, uCoord, vCoord, avgInvM, false);

        velX[vPos] = vx; velY[vPos] = vy; velZ[vPos] = vz;
        prevX[vPos] = pxPrev; prevY[vPos] = pyPrev; prevZ[vPos] = pzPrev;

        velX[vNeg] = vx; velY[vNeg] = vy; velZ[vNeg] = vz;
        prevX[vNeg] = pxPrev; prevY[vNeg] = pyPrev; prevZ[vNeg] = pzPrev;

        int[] result = new int[]{ vPos, vNeg };
        map.put(key, result);
        return result;
    }

    /**
     * Exact CSG plane slicing.
     * Cuts any intersected triangle with the plane (p, n), creating real dynamic subdivisions
     * and disconnecting physical twins along the cut line so both sides can fly apart freely.
     * Triangles on each side remain topologically connected via edge cut caching.
     */
    public int slicePlane(double px, double py, double pz, double nx, double ny, double nz) {
        return slicePlaneClipped(px, py, pz, nx, ny, nz,
                -1e30, -1e30, -1e30, 1e30, 1e30, 1e30);
    }

    /**
     * Exact CSG plane slicing clipped to an axis-aligned bounding box.
    /**
     * Exact CSG plane slicing clipped to an axis-aligned bounding box.
     * Only cuts triangles whose bounding box intersects [minX, maxX] x [minY, maxY] x [minZ, maxZ].
     */
    public int slicePlaneClipped(double px, double py, double pz, double nx, double ny, double nz,
                                 double minX, double minY, double minZ,
                                 double maxX, double maxY, double maxZ) {
        return slicePlanePolygon(px, py, pz, nx, ny, nz, minX, minY, minZ, maxX, maxY, maxZ, null);
    }

    /**
     * Exact CSG plane slicing with geometric swept polygon clipping.
     * Only slices triangles whose intersection segment crosses the swept polygon boundary.
     */
    public int slicePlanePolygon(double px, double py, double pz, double nx, double ny, double nz,
                                  double minX, double minY, double minZ,
                                  double maxX, double maxY, double maxZ,
                                  double[] polyVerts) {
        return slicePlanePolygon(px, py, pz, nx, ny, nz, minX, minY, minZ, maxX, maxY, maxZ, 0.0, polyVerts);
    }

    /**
     * Exact CSG plane slicing with geometric swept polygon clipping.
     * Only slices triangles whose intersection segment crosses the swept polygon boundary.
     * Uses lazy vertex creation so rejected cuts never leak vertices or alter mass.
     * Clips the cut segment to the exact swept bounds to prevent overcut seams.
     */
    public int slicePlanePolygon(double px, double py, double pz, double nx, double ny, double nz,
                                  double minX, double minY, double minZ,
                                  double maxX, double maxY, double maxZ,
                                  double margin,
                                  double[] polyVerts) {
        double len = Math.sqrt(nx * nx + ny * ny + nz * nz);
        if (len < 1e-12) return 0;
        nx /= len; ny /= len; nz /= len;

        double massBefore = computeTotalMass();
        int initialFaces = faceCount;
        int cuts = 0;
        cutMapSize = 0;

        // Orthonormal basis in cutting plane for exact distance/clipping
        double ux, uy, uz, vx, vy, vz;
        if (Math.abs(nx) < 0.9) {
            ux = 1.0; uy = 0.0; uz = 0.0;
        } else {
            ux = 0.0; uy = 1.0; uz = 0.0;
        }
        double dotU = ux * nx + uy * ny + uz * nz;
        ux -= dotU * nx; uy -= dotU * ny; uz -= dotU * nz;
        double uLen = Math.sqrt(ux * ux + uy * uy + uz * uz);
        ux /= uLen; uy /= uLen; uz /= uLen;

        vx = ny * uz - nz * uy;
        vy = nz * ux - nx * uz;
        vz = nx * uy - ny * ux;

        for (int f = 0; f < initialFaces; f++) {
            if (!faceActive[f]) continue;

            int e0 = faceHalfEdge[f];
            int e1 = edgeNext[e0];
            int e2 = edgeNext[e1];

            int v0 = edgeOrigin[e0];
            int v1 = edgeOrigin[e1];
            int v2 = edgeOrigin[e2];

            // AABB overlap check
            double fMinX = Math.min(posX[v0], Math.min(posX[v1], posX[v2]));
            double fMaxX = Math.max(posX[v0], Math.max(posX[v1], posX[v2]));
            double fMinY = Math.min(posY[v0], Math.min(posY[v1], posY[v2]));
            double fMaxY = Math.max(posY[v0], Math.max(posY[v1], posY[v2]));
            double fMinZ = Math.min(posZ[v0], Math.min(posZ[v1], posZ[v2]));
            double fMaxZ = Math.max(posZ[v0], Math.max(posZ[v1], posZ[v2]));

            if (fMaxX < minX || fMinX > maxX ||
                fMaxY < minY || fMinY > maxY ||
                fMaxZ < minZ || fMinZ > maxZ) {
                continue;
            }

            double d0 = (posX[v0] - px) * nx + (posY[v0] - py) * ny + (posZ[v0] - pz) * nz;
            double d1 = (posX[v1] - px) * nx + (posY[v1] - py) * ny + (posZ[v1] - pz) * nz;
            double d2 = (posX[v2] - px) * nx + (posY[v2] - py) * ny + (posZ[v2] - pz) * nz;

            // Check if triangle is split by the plane
            boolean p0 = d0 >= 0, p1 = d1 >= 0, p2 = d2 >= 0;
            if ((p0 && p1 && p2) || (!p0 && !p1 && !p2)) {
                // All vertices on same side, no intersection
                continue;
            }

            // Find isolated vertex (the one with different sign)
            int vi, vj, vk;
            double di, dj, dk;

            if (p0 != p1 && p0 != p2) {
                vi = v0; vj = v1; vk = v2;
                di = d0; dj = d1; dk = d2;
            } else if (p1 != p0 && p1 != p2) {
                vi = v1; vj = v2; vk = v0;
                di = d1; dj = d2; dk = d0;
            } else {
                vi = v2; vj = v0; vk = v1;
                di = d2; dj = d0; dk = d1;
            }

            // Edge intersection parameters computed purely as scalars (LAZY vertex creation)
            double tIJ = di / (di - dj);
            tIJ = Math.max(0.0001, Math.min(0.9999, tIJ));

            double c1x = posX[vi] + tIJ * (posX[vj] - posX[vi]);
            double c1y = posY[vi] + tIJ * (posY[vj] - posY[vi]);
            double c1z = posZ[vi] + tIJ * (posZ[vj] - posZ[vi]);

            double tIK = di / (di - dk);
            tIK = Math.max(0.0001, Math.min(0.9999, tIK));

            double c2x = posX[vi] + tIK * (posX[vk] - posX[vi]);
            double c2y = posY[vi] + tIK * (posY[vk] - posY[vi]);
            double c2z = posZ[vi] + tIK * (posZ[vk] - posZ[vi]);

            // Liang-Barsky 3D segment vs AABB clipping
            double boxTMin = 0.0, boxTMax = 1.0;
            double dx = c2x - c1x, dy = c2y - c1y, dz = c2z - c1z;

            double bMinX = minX - margin, bMaxX = maxX + margin;
            double bMinY = minY - margin, bMaxY = maxY + margin;
            double bMinZ = minZ - margin, bMaxZ = maxZ + margin;

            if (Math.abs(dx) > 1e-12) {
                double tx1 = (bMinX - c1x) / dx;
                double tx2 = (bMaxX - c1x) / dx;
                boxTMin = Math.max(boxTMin, Math.min(tx1, tx2));
                boxTMax = Math.min(boxTMax, Math.max(tx1, tx2));
            } else {
                if (c1x < bMinX || c1x > bMaxX) continue;
            }

            if (Math.abs(dy) > 1e-12) {
                double ty1 = (bMinY - c1y) / dy;
                double ty2 = (bMaxY - c1y) / dy;
                boxTMin = Math.max(boxTMin, Math.min(ty1, ty2));
                boxTMax = Math.min(boxTMax, Math.max(ty1, ty2));
            } else {
                if (c1y < bMinY || c1y > bMaxY) continue;
            }

            if (Math.abs(dz) > 1e-12) {
                double tz1 = (bMinZ - c1z) / dz;
                double tz2 = (bMaxZ - c1z) / dz;
                boxTMin = Math.max(boxTMin, Math.min(tz1, tz2));
                boxTMax = Math.min(boxTMax, Math.max(tz1, tz2));
            } else {
                if (c1z < bMinZ || c1z > bMaxZ) continue;
            }

            if (boxTMin > boxTMax - 1e-6) {
                continue;
            }

            double tMin = boxTMin, tMax = boxTMax;
            if (polyVerts != null) {
                if (!clipSegmentPolygon(c1x, c1y, c1z, c2x, c2y, c2z, px, py, pz, ux, uy, uz, vx, vy, vz, polyVerts, margin, sliceClipInterval)) {
                    continue;
                }
                tMin = Math.max(tMin, sliceClipInterval[0]);
                tMax = Math.min(tMax, sliceClipInterval[1]);
            }

            if (tMax - tMin < 1e-5) {
                continue;
            }

            if (tMin <= 1e-6) tMin = 0.0;
            if (tMax >= 1.0 - 1e-6) tMax = 1.0;

            // Cut accepted! Interpolate attributes at clipped endpoints K1 and K2
            double w1_i = 1.0 - tIJ - tMin * (tIK - tIJ);
            double w1_j = (1.0 - tMin) * tIJ;
            double w1_k = tMin * tIK;

            double w2_i = 1.0 - tIJ - tMax * (tIK - tIJ);
            double w2_j = (1.0 - tMax) * tIJ;
            double w2_k = tMax * tIK;

            double k1x = w1_i * posX[vi] + w1_j * posX[vj] + w1_k * posX[vk];
            double k1y = w1_i * posY[vi] + w1_j * posY[vj] + w1_k * posY[vk];
            double k1z = w1_i * posZ[vi] + w1_j * posZ[vj] + w1_k * posZ[vk];

            double k2x = w2_i * posX[vi] + w2_j * posX[vj] + w2_k * posX[vk];
            double k2y = w2_i * posY[vi] + w2_j * posY[vj] + w2_k * posY[vk];
            double k2z = w2_i * posZ[vi] + w2_j * posZ[vj] + w2_k * posZ[vk];
            double l1x=w1_i*localX[vi]+w1_j*localX[vj]+w1_k*localX[vk];
            double l1y=w1_i*localY[vi]+w1_j*localY[vj]+w1_k*localY[vk];
            double l1z=w1_i*localZ[vi]+w1_j*localZ[vj]+w1_k*localZ[vk];
            double l2x=w2_i*localX[vi]+w2_j*localX[vj]+w2_k*localX[vk];
            double l2y=w2_i*localY[vi]+w2_j*localY[vj]+w2_k*localY[vk];
            double l2z=w2_i*localZ[vi]+w2_j*localZ[vj]+w2_k*localZ[vk];

            float u1 = (float) (w1_i * u[vi] + w1_j * u[vj] + w1_k * u[vk]);
            float vCoord1 = (float) (w1_i * v[vi] + w1_j * v[vj] + w1_k * v[vk]);
            double invM1 = w1_i * invMass[vi] + w1_j * invMass[vj] + w1_k * invMass[vk];

            float u2 = (float) (w2_i * u[vi] + w2_j * u[vj] + w2_k * u[vk]);
            float vCoord2 = (float) (w2_i * v[vi] + w2_j * v[vj] + w2_k * v[vk]);
            double invM2 = w2_i * invMass[vi] + w2_j * invMass[vj] + w2_k * invMass[vk];

            double vx1 = w1_i * velX[vi] + w1_j * velX[vj] + w1_k * velX[vk];
            double vy1 = w1_i * velY[vi] + w1_j * velY[vj] + w1_k * velY[vk];
            double vz1 = w1_i * velZ[vi] + w1_j * velZ[vj] + w1_k * velZ[vk];

            double px1 = w1_i * prevX[vi] + w1_j * prevX[vj] + w1_k * prevX[vk];
            double py1 = w1_i * prevY[vi] + w1_j * prevY[vj] + w1_k * prevY[vk];
            double pz1 = w1_i * prevZ[vi] + w1_j * prevZ[vj] + w1_k * prevZ[vk];

            double vx2 = w2_i * velX[vi] + w2_j * velX[vj] + w2_k * velX[vk];
            double vy2 = w2_i * velY[vi] + w2_j * velY[vj] + w2_k * velY[vk];
            double vz2 = w2_i * velZ[vi] + w2_j * velZ[vj] + w2_k * velZ[vk];

            double px2 = w2_i * prevX[vi] + w2_j * prevX[vj] + w2_k * prevX[vk];
            double py2 = w2_i * prevY[vi] + w2_j * prevY[vj] + w2_k * prevY[vk];
            double pz2 = w2_i * prevZ[vi] + w2_j * prevZ[vj] + w2_k * prevZ[vk];

            boolean internalSlit = (tMin > 1e-6 && tMax < 1.0 - 1e-6);

            if (internalSlit) {
                ensureVertexCapacity(vertexCount + 4);
                ensureFaceCapacity(faceCount + 7);
                ensureEdgeCapacity(halfEdgeCount + 21);

                int vK1 = addVertex(k1x, k1y, k1z, l1x, l1y, l1z, u1, vCoord1, invM1, false);
                velX[vK1] = vx1; velY[vK1] = vy1; velZ[vK1] = vz1;
                prevX[vK1] = px1; prevY[vK1] = py1; prevZ[vK1] = pz1;

                int vK2 = addVertex(k2x, k2y, k2z, l2x, l2y, l2z, u2, vCoord2, invM2, false);
                velX[vK2] = vx2; velY[vK2] = vy2; velZ[vK2] = vz2;
                prevX[vK2] = px2; prevY[vK2] = py2; prevZ[vK2] = pz2;

                double mx = 0.5 * (k1x + k2x), my = 0.5 * (k1y + k2y), mz = 0.5 * (k1z + k2z);
                float mu = 0.5f * (u1 + u2), mv = 0.5f * (vCoord1 + vCoord2);
                double mInvM = 0.5 * (invM1 + invM2);
                double mvx = 0.5 * (vx1 + vx2), mvy = 0.5 * (vy1 + vy2), mvz = 0.5 * (vz1 + vz2);
                double mpx = 0.5 * (px1 + px2), mpy = 0.5 * (py1 + py2), mpz = 0.5 * (pz1 + pz2);

                int vM_pos = addVertex(mx, my, mz, .5*(l1x+l2x), .5*(l1y+l2y), .5*(l1z+l2z), mu, mv, mInvM, false);
                velX[vM_pos] = mvx; velY[vM_pos] = mvy; velZ[vM_pos] = mvz;
                prevX[vM_pos] = mpx; prevY[vM_pos] = mpy; prevZ[vM_pos] = mpz;

                int vM_neg = addVertex(mx, my, mz, .5*(l1x+l2x), .5*(l1y+l2y), .5*(l1z+l2z), mu, mv, mInvM, false);
                velX[vM_neg] = mvx; velY[vM_neg] = mvy; velZ[vM_neg] = mvz;
                prevX[vM_neg] = mpx; prevY[vM_neg] = mpy; prevZ[vM_neg] = mpz;

                boolean isViPositive = (di >= 0);
                int vM_side1 = isViPositive ? vM_pos : vM_neg;
                int vM_side2 = isViPositive ? vM_neg : vM_pos;

                double origRest = computeFaceRestArea(f);
                double restIJ = 0.0, restJK = 0.0, restKI = 0.0;
                if (edgeOrigin[e0] == vi) restIJ = edgeRestLength[e0];
                else if (edgeOrigin[e0] == vj) restJK = edgeRestLength[e0];
                else if (edgeOrigin[e0] == vk) restKI = edgeRestLength[e0];

                if (edgeOrigin[e1] == vi) restIJ = edgeRestLength[e1];
                else if (edgeOrigin[e1] == vj) restJK = edgeRestLength[e1];
                else if (edgeOrigin[e1] == vk) restKI = edgeRestLength[e1];

                if (edgeOrigin[e2] == vi) restIJ = edgeRestLength[e2];
                else if (edgeOrigin[e2] == vj) restJK = edgeRestLength[e2];
                else if (edgeOrigin[e2] == vk) restKI = edgeRestLength[e2];

                if (restIJ <= 1e-12) restIJ = distance(vi, vj);
                if (restJK <= 1e-12) restJK = distance(vj, vk);
                if (restKI <= 1e-12) restKI = distance(vk, vi);

                double viRestX = 0.0, viRestY = 0.0;
                double vjRestX = restIJ, vjRestY = 0.0;
                double vkRestX = (restIJ * restIJ + restKI * restKI - restJK * restJK) / (2.0 * Math.max(1e-12, restIJ));
                double vkRestY = Math.sqrt(Math.max(0.0, restKI * restKI - vkRestX * vkRestX));

                double rK1_x = w1_j * restIJ + w1_k * vkRestX;
                double rK1_y = w1_k * vkRestY;

                double rK2_x = w2_j * restIJ + w2_k * vkRestX;
                double rK2_y = w2_k * vkRestY;

                double rM_x = 0.5 * (rK1_x + rK2_x);
                double rM_y = 0.5 * (rK1_y + rK2_y);

                faceActive[f] = false;
                edgeActive[e0] = false;
                edgeActive[e1] = false;
                edgeActive[e2] = false;
                if (edgeTwin[e0] != NULL_INDEX) { edgeTwin[edgeTwin[e0]] = NULL_INDEX; edgeTwin[e0] = NULL_INDEX; }
                if (edgeTwin[e1] != NULL_INDEX) { edgeTwin[edgeTwin[e1]] = NULL_INDEX; edgeTwin[e1] = NULL_INDEX; }
                if (edgeTwin[e2] != NULL_INDEX) { edgeTwin[edgeTwin[e2]] = NULL_INDEX; edgeTwin[e2] = NULL_INDEX; }

                int nNew = 0;
                int fP1 = addTriangle(vi, vK1, vM_side1);
                sliceNewFaces[nNew++] = fP1;
                setFaceEdgesRestLength(fP1, viRestX, viRestY, rK1_x, rK1_y, rM_x, rM_y);

                int fP2 = addTriangle(vi, vM_side1, vK2);
                sliceNewFaces[nNew++] = fP2;
                setFaceEdgesRestLength(fP2, viRestX, viRestY, rM_x, rM_y, rK2_x, rK2_y);

                int fN1 = addTriangle(vj, vk, vK2);
                sliceNewFaces[nNew++] = fN1;
                setFaceEdgesRestLength(fN1, vjRestX, vjRestY, vkRestX, vkRestY, rK2_x, rK2_y);

                int fN2 = addTriangle(vj, vK2, vM_side2);
                sliceNewFaces[nNew++] = fN2;
                setFaceEdgesRestLength(fN2, vjRestX, vjRestY, rK2_x, rK2_y, rM_x, rM_y);

                int fN3 = addTriangle(vj, vM_side2, vK1);
                sliceNewFaces[nNew++] = fN3;
                setFaceEdgesRestLength(fN3, vjRestX, vjRestY, rM_x, rM_y, rK1_x, rK1_y);

                int fW1 = addTriangle(vi, vj, vK1);
                sliceNewFaces[nNew++] = fW1;
                setFaceEdgesRestLength(fW1, viRestX, viRestY, vjRestX, vjRestY, rK1_x, rK1_y);

                int fW2 = addTriangle(vi, vK2, vk);
                sliceNewFaces[nNew++] = fW2;
                setFaceEdgesRestLength(fW2, viRestX, viRestY, rK2_x, rK2_y, vkRestX, vkRestY);

                // Mark cut seam boundary half-edges on both lips
                edgeCutBoundary[edgeNext[faceHalfEdge[fP1]]] = true; // vK1 -> vM_side1
                edgeCutBoundary[edgeNext[faceHalfEdge[fP2]]] = true; // vM_side1 -> vK2
                edgeCutBoundary[edgeNext[faceHalfEdge[fN2]]] = true; // vK2 -> vM_side2
                edgeCutBoundary[edgeNext[faceHalfEdge[fN3]]] = true; // vM_side2 -> vK1

                double aTot = 0.0;
                for (int i = 0; i < nNew; i++) {
                    sliceNewAreas[i] = computeFaceArea(sliceNewFaces[i]);
                    aTot += sliceNewAreas[i];
                }
                if (aTot > 0.0 && Double.isFinite(aTot)) {
                    if (origRest > 0.0 && Double.isFinite(origRest)) {
                        for (int i = 0; i < nNew; i++) {
                            faceRestArea[sliceNewFaces[i]] = origRest * (sliceNewAreas[i] / aTot);
                        }
                    } else {
                        for (int i = 0; i < nNew; i++) {
                            faceRestArea[sliceNewFaces[i]] = sliceNewAreas[i];
                        }
                    }
                }

                cuts++;
                continue;
            }

            ensureVertexCapacity(vertexCount + 4);
            ensureFaceCapacity(faceCount + 5);
            ensureEdgeCapacity(halfEdgeCount + 15);

            int vK1_pos, vK1_neg;
            if (tMin <= 1e-6) {
                long key = edgeKey(vi, vj);
                int idx = findCut(key);
                if (idx >= 0) {
                    vK1_pos = cutMapVPos[idx];
                    vK1_neg = cutMapVNeg[idx];
                } else {
                    vK1_pos = addVertex(k1x, k1y, k1z, l1x, l1y, l1z, u1, vCoord1, invM1, false);
                    vK1_neg = addVertex(k1x, k1y, k1z, l1x, l1y, l1z, u1, vCoord1, invM1, false);
                    velX[vK1_pos] = vx1; velY[vK1_pos] = vy1; velZ[vK1_pos] = vz1;
                    prevX[vK1_pos] = px1; prevY[vK1_pos] = py1; prevZ[vK1_pos] = pz1;
                    velX[vK1_neg] = vx1; velY[vK1_neg] = vy1; velZ[vK1_neg] = vz1;
                    prevX[vK1_neg] = px1; prevY[vK1_neg] = py1; prevZ[vK1_neg] = pz1;
                    putCut(key, vK1_pos, vK1_neg);
                }
            } else {
                vK1_pos = addVertex(k1x, k1y, k1z, l1x, l1y, l1z, u1, vCoord1, invM1, false);
                vK1_neg = vK1_pos;
                velX[vK1_pos] = vx1; velY[vK1_pos] = vy1; velZ[vK1_pos] = vz1;
                prevX[vK1_pos] = px1; prevY[vK1_pos] = py1; prevZ[vK1_pos] = pz1;
            }

            int vK2_pos, vK2_neg;
            if (tMax >= 1.0 - 1e-6) {
                long key = edgeKey(vi, vk);
                int idx = findCut(key);
                if (idx >= 0) {
                    vK2_pos = cutMapVPos[idx];
                    vK2_neg = cutMapVNeg[idx];
                } else {
                    vK2_pos = addVertex(k2x, k2y, k2z, l2x, l2y, l2z, u2, vCoord2, invM2, false);
                    vK2_neg = addVertex(k2x, k2y, k2z, l2x, l2y, l2z, u2, vCoord2, invM2, false);
                    velX[vK2_pos] = vx2; velY[vK2_pos] = vy2; velZ[vK2_pos] = vz2;
                    prevX[vK2_pos] = px2; prevY[vK2_pos] = py2; prevZ[vK2_pos] = pz2;
                    velX[vK2_neg] = vx2; velY[vK2_neg] = vy2; velZ[vK2_neg] = vz2;
                    prevX[vK2_neg] = px2; prevY[vK2_neg] = py2; prevZ[vK2_neg] = pz2;
                    putCut(key, vK2_pos, vK2_neg);
                }
            } else {
                vK2_pos = addVertex(k2x, k2y, k2z, l2x, l2y, l2z, u2, vCoord2, invM2, false);
                vK2_neg = vK2_pos;
                velX[vK2_pos] = vx2; velY[vK2_pos] = vy2; velZ[vK2_pos] = vz2;
                prevX[vK2_pos] = px2; prevY[vK2_pos] = py2; prevZ[vK2_pos] = pz2;
            }

            boolean isViPositive = (di >= 0);
            int vK1_side1 = isViPositive ? vK1_pos : vK1_neg;
            int vK1_side2 = isViPositive ? vK1_neg : vK1_pos;
            int vK2_side1 = isViPositive ? vK2_pos : vK2_neg;
            int vK2_side2 = isViPositive ? vK2_neg : vK2_pos;

            // CRITICAL: Capture rest area and edge rest lengths BEFORE deactivating old face
            double origRest = computeFaceRestArea(f);
            double restIJ = 0.0, restJK = 0.0, restKI = 0.0;
            if (edgeOrigin[e0] == vi) restIJ = edgeRestLength[e0];
            else if (edgeOrigin[e0] == vj) restJK = edgeRestLength[e0];
            else if (edgeOrigin[e0] == vk) restKI = edgeRestLength[e0];

            if (edgeOrigin[e1] == vi) restIJ = edgeRestLength[e1];
            else if (edgeOrigin[e1] == vj) restJK = edgeRestLength[e1];
            else if (edgeOrigin[e1] == vk) restKI = edgeRestLength[e1];

            if (edgeOrigin[e2] == vi) restIJ = edgeRestLength[e2];
            else if (edgeOrigin[e2] == vj) restJK = edgeRestLength[e2];
            else if (edgeOrigin[e2] == vk) restKI = edgeRestLength[e2];

            if (restIJ <= 1e-12) restIJ = distance(vi, vj);
            if (restJK <= 1e-12) restJK = distance(vj, vk);
            if (restKI <= 1e-12) restKI = distance(vk, vi);

            double viRestX = 0.0, viRestY = 0.0;
            double vjRestX = restIJ, vjRestY = 0.0;
            double vkRestX = (restIJ * restIJ + restKI * restKI - restJK * restJK) / (2.0 * Math.max(1e-12, restIJ));
            double vkRestY = Math.sqrt(Math.max(0.0, restKI * restKI - vkRestX * vkRestX));

            double rK1_x = w1_j * restIJ + w1_k * vkRestX;
            double rK1_y = w1_k * vkRestY;

            double rK2_x = w2_j * restIJ + w2_k * vkRestX;
            double rK2_y = w2_k * vkRestY;

            // Deactivate old face and its half-edges
            faceActive[f] = false;
            edgeActive[e0] = false;
            edgeActive[e1] = false;
            edgeActive[e2] = false;
            if (edgeTwin[e0] != NULL_INDEX) { edgeTwin[edgeTwin[e0]] = NULL_INDEX; edgeTwin[e0] = NULL_INDEX; }
            if (edgeTwin[e1] != NULL_INDEX) { edgeTwin[edgeTwin[e1]] = NULL_INDEX; edgeTwin[e1] = NULL_INDEX; }
            if (edgeTwin[e2] != NULL_INDEX) { edgeTwin[edgeTwin[e2]] = NULL_INDEX; edgeTwin[e2] = NULL_INDEX; }

            int nNew = 0;
            int fPos = addTriangle(vi, vK1_side1, vK2_side1);
            sliceNewFaces[nNew++] = fPos;
            setFaceEdgesRestLength(fPos, viRestX, viRestY, rK1_x, rK1_y, rK2_x, rK2_y);

            int fNeg1 = addTriangle(vj, vk, vK2_side2);
            sliceNewFaces[nNew++] = fNeg1;
            setFaceEdgesRestLength(fNeg1, vjRestX, vjRestY, vkRestX, vkRestY, rK2_x, rK2_y);

            int fNeg2 = addTriangle(vj, vK2_side2, vK1_side2);
            sliceNewFaces[nNew++] = fNeg2;
            setFaceEdgesRestLength(fNeg2, vjRestX, vjRestY, rK2_x, rK2_y, rK1_x, rK1_y);

            if (tMin > 1e-6) {
                int fW1 = addTriangle(vi, vj, vK1_side2);
                sliceNewFaces[nNew++] = fW1;
                setFaceEdgesRestLength(fW1, viRestX, viRestY, vjRestX, vjRestY, rK1_x, rK1_y);
            }
            if (tMax < 1.0 - 1e-6) {
                int fW2 = addTriangle(vi, vK2_side1, vk);
                sliceNewFaces[nNew++] = fW2;
                setFaceEdgesRestLength(fW2, viRestX, viRestY, rK2_x, rK2_y, vkRestX, vkRestY);
            }

            // Mark cut seam edges
            edgeCutBoundary[edgeNext[faceHalfEdge[fPos]]] = true;
            edgeCutBoundary[edgeNext[faceHalfEdge[fNeg2]]] = true;

            double aTot = 0.0;
            for (int i = 0; i < nNew; i++) {
                sliceNewAreas[i] = computeFaceArea(sliceNewFaces[i]);
                aTot += sliceNewAreas[i];
            }
            if (aTot > 0.0 && Double.isFinite(aTot)) {
                if (origRest > 0.0 && Double.isFinite(origRest)) {
                    for (int i = 0; i < nNew; i++) {
                        faceRestArea[sliceNewFaces[i]] = origRest * (sliceNewAreas[i] / aTot);
                    }
                } else {
                    for (int i = 0; i < nNew; i++) {
                        faceRestArea[sliceNewFaces[i]] = sliceNewAreas[i];
                    }
                }
            }

            cuts++;
        }

        if (cuts > 0) {
            linkTwins();
            recomputeLumpedMass(massBefore);
        }
        return cuts;
    }

    private boolean clipSegmentPolygon(double c1x, double c1y, double c1z,
                                       double c2x, double c2y, double c2z,
                                       double px, double py, double pz,
                                       double ux, double uy, double uz,
                                       double vx, double vy, double vz,
                                       double[] polyVerts,
                                       double margin,
                                       double[] outInterval) {
        if (polyVerts == null || polyVerts.length < 9) {
            outInterval[0] = 0.0;
            outInterval[1] = 1.0;
            return true;
        }

        // Project segment C1->C2 onto orthonormal plane basis (u, v)
        double c1u = (c1x - px) * ux + (c1y - py) * uy + (c1z - pz) * uz;
        double c1v = (c1x - px) * vx + (c1y - py) * vy + (c1z - pz) * vz;
        double c2u = (c2x - px) * ux + (c2y - py) * uy + (c2z - pz) * uz;
        double c2v = (c2x - px) * vx + (c2y - py) * vy + (c2z - pz) * vz;

        double bestMin = Double.POSITIVE_INFINITY;
        double bestMax = Double.NEGATIVE_INFINITY;
        boolean hitAny = false;

        // Tri 1: polyVerts[0..8] (vertices 0, 1, 2)
        for (int i = 0; i < 3; i++) {
            double x = polyVerts[i * 3] - px;
            double y = polyVerts[i * 3 + 1] - py;
            double z = polyVerts[i * 3 + 2] - pz;
            polyTu[i] = x * ux + y * uy + z * uz;
            polyTv[i] = x * vx + y * vy + z * vz;
        }
        if (clipSegmentTriangle2D(c1u, c1v, c2u, c2v, polyTu, polyTv, margin, polyTriInterval)) {
            bestMin = Math.min(bestMin, polyTriInterval[0]);
            bestMax = Math.max(bestMax, polyTriInterval[1]);
            hitAny = true;
        }

        // If Quad, Tri 2: vertices 0, 2, 3
        if (polyVerts.length >= 12) {
            // vertex 0:
            polyTu[0] = (polyVerts[0] - px) * ux + (polyVerts[1] - py) * uy + (polyVerts[2] - pz) * uz;
            polyTv[0] = (polyVerts[0] - px) * vx + (polyVerts[1] - py) * vy + (polyVerts[2] - pz) * vz;
            // vertex 2:
            polyTu[1] = (polyVerts[6] - px) * ux + (polyVerts[7] - py) * uy + (polyVerts[8] - pz) * uz;
            polyTv[1] = (polyVerts[6] - px) * vx + (polyVerts[7] - py) * vy + (polyVerts[8] - pz) * vz;
            // vertex 3:
            polyTu[2] = (polyVerts[9] - px) * ux + (polyVerts[10] - py) * uy + (polyVerts[11] - pz) * uz;
            polyTv[2] = (polyVerts[9] - px) * vx + (polyVerts[10] - py) * vy + (polyVerts[11] - pz) * vz;

            if (clipSegmentTriangle2D(c1u, c1v, c2u, c2v, polyTu, polyTv, margin, polyTriInterval)) {
                bestMin = Math.min(bestMin, polyTriInterval[0]);
                bestMax = Math.max(bestMax, polyTriInterval[1]);
                hitAny = true;
            }
        }

        if (hitAny && bestMin <= bestMax) {
            outInterval[0] = Math.max(0.0, bestMin);
            outInterval[1] = Math.min(1.0, bestMax);
            return true;
        }
        return false;
    }

    private static boolean clipSegmentTriangle2D(double c1u, double c1v,
                                                 double c2u, double c2v,
                                                 double[] tu, double[] tv,
                                                 double margin,
                                                 double[] outInterval) {
        // Ensure CCW orientation
        double cross = (tu[1] - tu[0]) * (tv[2] - tv[0]) - (tv[1] - tv[0]) * (tu[2] - tu[0]);
        if (Math.abs(cross) < 1e-12) return false;
        double u0 = tu[0], v0 = tv[0];
        double u1 = tu[1], v1 = tv[1];
        double u2 = tu[2], v2 = tv[2];
        if (cross < 0.0) {
            double tmpU = u1; u1 = u2; u2 = tmpU;
            double tmpV = v1; v1 = v2; v2 = tmpV;
        }

        double tMin = 0.0, tMax = 1.0;
        double dcU = c2u - c1u, dcV = c2v - c1v;

        for (int k = 0; k < 3; k++) {
            double pkU = (k == 0) ? u0 : ((k == 1) ? u1 : u2);
            double pkV = (k == 0) ? v0 : ((k == 1) ? v1 : v2);
            double pnU = (k == 0) ? u1 : ((k == 1) ? u2 : u0);
            double pnV = (k == 0) ? v1 : ((k == 1) ? v2 : v0);

            double du = pnU - pkU, dv = pnV - pkV;
            double edgeLen = Math.sqrt(du * du + dv * dv);
            if (edgeLen < 1e-12) continue;

            double nInU = -dv, nInV = du;
            double C = (margin > 0.0) ? -(margin * edgeLen) : 0.0;
            double N = (c1u - pkU) * nInU + (c1v - pkV) * nInV - C;
            double D = dcU * nInU + dcV * nInV;

            if (D > 1e-12) {
                double t = -N / D;
                tMin = Math.max(tMin, t);
            } else if (D < -1e-12) {
                double t = -N / D;
                tMax = Math.min(tMax, t);
            } else {
                if (N < -1e-11) return false;
            }

            if (tMin > tMax + 1e-11) return false;
        }

        outInterval[0] = Math.max(0.0, tMin);
        outInterval[1] = Math.min(1.0, tMax);
        return (outInterval[0] <= outInterval[1]);
    }

    /**
     * Sever an edge completely: duplicates shared boundary vertices between the two incident faces,
     * partitions mass according to incident material area, and cleans up twins so manifold connectivity
     * remains 100% valid.
     */
    public boolean tearEdge(int halfEdge) {
        if (!edgeActive[halfEdge]) return false;
        int twin = edgeTwin[halfEdge];
        if (twin == NULL_INDEX || !edgeActive[twin]) return false;

        int vA = edgeOrigin[halfEdge];
        int vB = edgeOrigin[edgeNext[halfEdge]];
        int fTwin = edgeFace[twin];

        double areaTwin = computeFaceRestArea(fTwin);
        double starA = computeStarRestArea(vA);
        double starB = computeStarRestArea(vB);

        double fracA = (starA > 0.0 && Double.isFinite(starA) && areaTwin < starA) ? (areaTwin / starA) : 0.5;
        double fracB = (starB > 0.0 && Double.isFinite(starB) && areaTwin < starB) ? (areaTwin / starB) : 0.5;

        double origMA = (invMass[vA] > 0) ? 1.0 / invMass[vA] : estimatePinnedMaterialMass(vA);
        double origMB = (invMass[vB] > 0) ? 1.0 / invMass[vB] : estimatePinnedMaterialMass(vB);

        double mANew = origMA * (1.0 - fracA);
        double mADup = origMA * fracA;
        double mBNew = origMB * (1.0 - fracB);
        double mBDup = origMB * fracB;

        double invM_A = (mANew > 0) ? 1.0 / mANew : 0.0;
        double invM_ADup = (mADup > 0) ? 1.0 / mADup : 0.0;
        double invM_B = (mBNew > 0) ? 1.0 / mBNew : 0.0;
        double invM_BDup = (mBDup > 0) ? 1.0 / mBDup : 0.0;

        if (!isPinned[vA]) invMass[vA] = invM_A;
        if (!isPinned[vB]) invMass[vB] = invM_B;

        // Duplicate vA and vB for twin's incident face (detached flap is NOT pinned to world anchor)
        int vA_dup = addVertex(posX[vA], posY[vA], posZ[vA], localX[vA], localY[vA], localZ[vA], u[vA], v[vA], invM_ADup, false);
        int vB_dup = addVertex(posX[vB], posY[vB], posZ[vB], localX[vB], localY[vB], localZ[vB], u[vB], v[vB], invM_BDup, false);

        prevX[vA_dup] = prevX[vA]; prevY[vA_dup] = prevY[vA]; prevZ[vA_dup] = prevZ[vA];
        velX[vA_dup] = velX[vA]; velY[vA_dup] = velY[vA]; velZ[vA_dup] = velZ[vA];

        prevX[vB_dup] = prevX[vB]; prevY[vB_dup] = prevY[vB]; prevZ[vB_dup] = prevZ[vB];
        velX[vB_dup] = velX[vB]; velY[vB_dup] = velY[vB]; velZ[vB_dup] = velZ[vB];

        // Update twin half-edge cycle vertices
        int twinNext = edgeNext[twin];
        int twinPrev = edgeNext[twinNext];
        edgeOrigin[twin] = vB_dup;
        edgeOrigin[twinNext] = vA_dup;

        vertexHalfEdge[vA_dup] = twinNext;
        vertexHalfEdge[vB_dup] = twin;

        // Unlink old twins on the detached face so all twins remain completely valid
        int twinEt1 = edgeTwin[twinNext];
        if (twinEt1 != NULL_INDEX) {
            edgeTwin[twinEt1] = NULL_INDEX;
            edgeTwin[twinNext] = NULL_INDEX;
        }
        int twinEt2 = edgeTwin[twinPrev];
        if (twinEt2 != NULL_INDEX) {
            edgeTwin[twinEt2] = NULL_INDEX;
            edgeTwin[twinPrev] = NULL_INDEX;
        }

        // Disconnect twin references of the torn edge
        edgeTwin[halfEdge] = NULL_INDEX;
        edgeTwin[twin] = NULL_INDEX;
        return true;
    }

    /**
     * Packs active vertices and triangles into float arrays for OpenGL/Vulkan rendering.
     * Computes surface normals per active vertex.
     */
    public int exportBuffers(float[] outPos, float[] outNorm, float[] outUv, int[] outIndices) {
        // Accumulate face normals into vertices
        double[] nx = new double[vertexCount];
        double[] ny = new double[vertexCount];
        double[] nz = new double[vertexCount];

        int activeTris = 0;
        for (int f = 0; f < faceCount; f++) {
            if (!faceActive[f]) continue;
            int e0 = faceHalfEdge[f];
            int e1 = edgeNext[e0];
            int e2 = edgeNext[e1];

            int v0 = edgeOrigin[e0];
            int v1 = edgeOrigin[e1];
            int v2 = edgeOrigin[e2];

            double ax = posX[v1] - posX[v0], ay = posY[v1] - posY[v0], az = posZ[v1] - posZ[v0];
            double bx = posX[v2] - posX[v0], by = posY[v2] - posY[v0], bz = posZ[v2] - posZ[v0];
            double fnx = ay * bz - az * by;
            double fny = az * bx - ax * bz;
            double fnz = ax * by - ay * bx;

            nx[v0] += fnx; ny[v0] += fny; nz[v0] += fnz;
            nx[v1] += fnx; ny[v1] += fny; nz[v1] += fnz;
            nx[v2] += fnx; ny[v2] += fny; nz[v2] += fnz;

            if (outIndices != null && activeTris * 3 + 2 < outIndices.length) {
                outIndices[activeTris * 3] = v0;
                outIndices[activeTris * 3 + 1] = v1;
                outIndices[activeTris * 3 + 2] = v2;
            }
            activeTris++;
        }

        // Fill position, normal, UV buffers
        int nVerts = Math.min(vertexCount, outPos != null ? outPos.length / 3 : 0);
        for (int i = 0; i < nVerts; i++) {
            if (!vertexActive[i]) continue;
            if (outPos != null) {
                outPos[i * 3] = (float) posX[i];
                outPos[i * 3 + 1] = (float) posY[i];
                outPos[i * 3 + 2] = (float) posZ[i];
            }
            if (outNorm != null) {
                double len = Math.sqrt(nx[i] * nx[i] + ny[i] * ny[i] + nz[i] * nz[i]);
                if (len > 1e-12) {
                    outNorm[i * 3] = (float) (nx[i] / len);
                    outNorm[i * 3 + 1] = (float) (ny[i] / len);
                    outNorm[i * 3 + 2] = (float) (nz[i] / len);
                } else {
                    outNorm[i * 3] = 0; outNorm[i * 3 + 1] = 1; outNorm[i * 3 + 2] = 0;
                }
            }
            if (outUv != null && i * 2 + 1 < outUv.length) {
                outUv[i * 2] = u[i];
                outUv[i * 2 + 1] = v[i];
            }
        }

        return activeTris;
    }
}
