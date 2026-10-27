package dev.archetype.vfx.core.v2.physics;

import dev.archetype.vfx.core.TriangleBvh;
import dev.archetype.vfx.core.v2.topology.HalfEdgeMesh;
import dev.archetype.vfx.core.v2.collision.ContinuousCapsuleQuery;
import dev.archetype.vfx.core.v2.collision.ContinuousCapsuleResult;
import dev.archetype.vfx.core.v2.collision.ContinuousCapsuleWorkspace;
import dev.archetype.vfx.core.v2.collision.QueryStatus;
import dev.archetype.vfx.core.v2.collision.CandidateDirection;
import java.util.Arrays;

/**
 * Continuous Self-Collision Engine for dynamic HalfEdgeMesh cloth.
 * Uses a Swept AABB Bounding Volume Hierarchy (BVH) to detect and resolve
 * continuous vertex-triangle and edge-edge self-penetrations with zero heap allocations.
 */
public final class DynamicClothSelfCollision {
    private final HalfEdgeMesh mesh;

    private int capacityFaces;
    private int capacityVertices;
    private TriangleBvh bvh;

    private double[] sweptFaceBoxes;
    private int[] activeFaceIndices;
    private int activeFaceCount;
    private int[] neighborOffsets, neighborCursor, neighbors;
    private long[] neighborBits;
    private int neighborWords;
    private long[] normalKeys;
    private double[] normalHintX, normalHintY, normalHintZ;
    private long[] setLruBits;
    private long[] edgeCanonicalBits;
    private long normalHintHits, normalHintMisses;
    public long normalHintHitCount() { return normalHintHits; }
    public long normalHintMissCount() { return normalHintMisses; }
    private double[] remainingDepenetration;
    private int[] lastActiveFaceIndices;
    private int lastActiveFaceCount = -1;
    private HalfEdgeMesh lastMesh;
    private int substepsSinceRebuild = 0;

    // --- Fine-grained Profiling Counters & Breakdown ---
    public boolean profilingEnabled = false;
    public long queryCount;
    public long cacheProbeCount;
    public long cacheKeyHit;
    public long cacheCertifiedHit;
    public long cacheSlotCollision;
    public long geomMidpointHit;
    public long geomNormalHit;
    public long fullCcdCalls;
    public long contactCount;
    public long unresolvedCount;
    public long correctedContacts;
    public long bvhRebuildCount;
    public long bvhRefitCount;

    public long vertexCandidatesTested;
    public long vertexCandidatesRejectedOneRing;
    public long edgeCandidatesTested;
    public long edgeCandidatesRejectedCanonical;
    public long edgeCandidatesRejectedOneRing;

    public long nanoBuildNeighbors;
    public long nanoSweptBoxes;
    public long nanoBvhUpdate;
    public long nanoTraversal;
    /** Candidate filtering/dispatch, excluding measured CCD and correction time. */
    public long nanoFiltering;
    public long nanoCcdExecution;
    public long nanoContactCorrection;
    public long nanoTotalSolve;

    public void resetProfiling() {
        queryCount = 0;
        cacheProbeCount = 0;
        cacheKeyHit = 0;
        cacheCertifiedHit = 0;
        cacheSlotCollision = 0;
        geomMidpointHit = 0;
        geomNormalHit = 0;
        fullCcdCalls = 0;
        contactCount = 0;
        unresolvedCount = 0;
        correctedContacts = 0;
        bvhRebuildCount = 0;
        bvhRefitCount = 0;
        vertexCandidatesTested = 0;
        vertexCandidatesRejectedOneRing = 0;
        edgeCandidatesTested = 0;
        edgeCandidatesRejectedCanonical = 0;
        edgeCandidatesRejectedOneRing = 0;
        nanoBuildNeighbors = 0;
        nanoSweptBoxes = 0;
        nanoBvhUpdate = 0;
        nanoTraversal = 0;
        nanoFiltering = 0;
        nanoCcdExecution = 0;
        nanoContactCorrection = 0;
        nanoTotalSolve = 0;
        normalHintHits = 0;
        normalHintMisses = 0;
        workspace.resetPathCounters();
    }

    public ContinuousCapsuleWorkspace workspace() { return workspace; }

    private final int[] candidates = new int[4];
    private final ContinuousCapsuleWorkspace workspace = new ContinuousCapsuleWorkspace();
    private final ContinuousCapsuleResult contact = new ContinuousCapsuleResult();
    private final int[] contactVertices = new int[4];
    private final double[] contactWeights = new double[4];

    public DynamicClothSelfCollision(HalfEdgeMesh mesh) {
        this.mesh = mesh;
        this.capacityFaces = Math.max(128, mesh.faceCount * 2);
        this.capacityVertices = Math.max(128, mesh.vertexCount * 2);
        allocateArrays();
    }

    private void allocateArrays() {
        bvh = new TriangleBvh(capacityFaces);
        sweptFaceBoxes = new double[capacityFaces * 6];
        activeFaceIndices = new int[capacityFaces];
        neighborOffsets = new int[capacityVertices + 1];
        neighborCursor = new int[capacityVertices];
        neighbors = new int[capacityFaces * 6];
        // Small cloths benefit from constant-time one-ring membership. Bound
        // this optional table to 512 KiB; large meshes retain sparse adjacency.
        neighborWords = (capacityVertices + 63) >>> 6;
        neighborBits = null;
        remainingDepenetration = new double[capacityVertices];
        normalKeys = null;
        setLruBits = null;
        edgeCanonicalBits = new long[Math.max(16, (capacityFaces * 6 + 63) >>> 6)];
        lastActiveFaceIndices = new int[capacityFaces];
        lastActiveFaceCount = -1;
        lastMesh = null;
        substepsSinceRebuild = 0;
    }

    private void ensureCapacity(int reqFaces, int reqVertices) {
        if (reqFaces <= capacityFaces && reqVertices <= capacityVertices) return;
        int nextFaces = Math.max(capacityFaces * 2, reqFaces + 64);
        int nextVerts = Math.max(capacityVertices * 2, reqVertices + 64);
        capacityFaces = nextFaces;
        capacityVertices = nextVerts;
        allocateArrays();
    }

    /**
     * Resolves continuous self-collisions across all active faces and edges.
     *
     * @param thickness Collision radius/thickness of the cloth sheet
     * @param friction Coulomb friction coefficient for sliding contacts
     */
    public void solve(double thickness, double friction) {
        if (thickness <= 0.0 || mesh.faceCount < 2) return;
        long tStart = profilingEnabled ? System.nanoTime() : 0;
        int nFaces = mesh.faceCount;
        int nVerts = mesh.vertexCount;
        ensureCapacity(nFaces, nVerts);
        if (neighborBits == null && capacityVertices <= 2048)
            neighborBits = new long[capacityVertices * neighborWords];
        if (normalKeys == null) {
            int size = Integer.highestOneBit(Math.max(256, Math.min(8192, capacityFaces * 16)) - 1) << 1;
            normalKeys = new long[size];
            normalHintX = new double[size];
            normalHintY = new double[size];
            normalHintZ = new double[size];
            int numSets = size >>> 1;
            setLruBits = new long[(numSets + 63) >>> 6];
        }
        long tNB = profilingEnabled ? System.nanoTime() : 0;
        buildNeighbors();
        int edgeWords = (mesh.halfEdgeCount + 63) >>> 6;
        if (edgeCanonicalBits == null || edgeCanonicalBits.length < edgeWords) {
            edgeCanonicalBits = new long[edgeWords * 2];
        }
        Arrays.fill(edgeCanonicalBits, 0, edgeWords, 0L);
        for (int e = 0; e < mesh.halfEdgeCount; e++) {
            if (!mesh.edgeActive[e]) continue;
            int twin = mesh.edgeTwin[e];
            if (twin < 0 || !mesh.edgeActive[twin] || e <= twin) {
                edgeCanonicalBits[e >>> 6] |= (1L << (e & 63));
            }
        }
        if (profilingEnabled) nanoBuildNeighbors += (System.nanoTime() - tNB);

        double radius = thickness * 2.0;
        Arrays.fill(remainingDepenetration, 0, nVerts, radius);

        // 1. Build swept AABB boxes for all active faces
        long tSB = profilingEnabled ? System.nanoTime() : 0;
        activeFaceCount = 0;
        for (int f = 0; f < nFaces; f++) {
            if (!mesh.faceActive[f]) continue;
            int e0 = mesh.faceHalfEdge[f];
            if (e0 < 0) continue;
            int e1 = mesh.edgeNext[e0];
            int e2 = mesh.edgePrev[e0];
            int v0 = mesh.edgeOrigin[e0];
            int v1 = mesh.edgeOrigin[e1];
            int v2 = mesh.edgeOrigin[e2];
            if (v0 < 0 || v1 < 0 || v2 < 0) continue;

            double minX = Math.min(Math.min(mesh.prevX[v0], mesh.posX[v0]),
                          Math.min(Math.min(mesh.prevX[v1], mesh.posX[v1]),
                                   Math.min(mesh.prevX[v2], mesh.posX[v2]))) - radius;
            double maxX = Math.max(Math.max(mesh.prevX[v0], mesh.posX[v0]),
                          Math.max(Math.max(mesh.prevX[v1], mesh.posX[v1]),
                                   Math.max(mesh.prevX[v2], mesh.posX[v2]))) + radius;

            double minY = Math.min(Math.min(mesh.prevY[v0], mesh.posY[v0]),
                          Math.min(Math.min(mesh.prevY[v1], mesh.posY[v1]),
                                   Math.min(mesh.prevY[v2], mesh.posY[v2]))) - radius;
            double maxY = Math.max(Math.max(mesh.prevY[v0], mesh.posY[v0]),
                          Math.max(Math.max(mesh.prevY[v1], mesh.posY[v1]),
                                   Math.max(mesh.prevY[v2], mesh.posY[v2]))) + radius;

            double minZ = Math.min(Math.min(mesh.prevZ[v0], mesh.posZ[v0]),
                          Math.min(Math.min(mesh.prevZ[v1], mesh.posZ[v1]),
                                   Math.min(mesh.prevZ[v2], mesh.posZ[v2]))) - radius;
            double maxZ = Math.max(Math.max(mesh.prevZ[v0], mesh.posZ[v0]),
                          Math.max(Math.max(mesh.prevZ[v1], mesh.posZ[v1]),
                                   Math.max(mesh.prevZ[v2], mesh.posZ[v2]))) + radius;

            int boxIdx = activeFaceCount * 6;
            sweptFaceBoxes[boxIdx] = Math.nextDown(minX);
            sweptFaceBoxes[boxIdx + 1] = Math.nextDown(minY);
            sweptFaceBoxes[boxIdx + 2] = Math.nextDown(minZ);
            sweptFaceBoxes[boxIdx + 3] = Math.nextUp(maxX);
            sweptFaceBoxes[boxIdx + 4] = Math.nextUp(maxY);
            sweptFaceBoxes[boxIdx + 5] = Math.nextUp(maxZ);

            activeFaceIndices[activeFaceCount++] = f;
        }
        if (profilingEnabled) nanoSweptBoxes += (System.nanoTime() - tSB);

        if (activeFaceCount < 2) {
            if (profilingEnabled) nanoTotalSolve += (System.nanoTime() - tStart);
            return;
        }

        boolean canRefit = (lastMesh == mesh)
                && (activeFaceCount == lastActiveFaceCount)
                && (lastActiveFaceIndices != null)
                && (substepsSinceRebuild < 16);

        if (canRefit) {
            for (int i = 0; i < activeFaceCount; i++) {
                if (activeFaceIndices[i] != lastActiveFaceIndices[i]) {
                    canRefit = false;
                    break;
                }
            }
        }

        long tBvh = profilingEnabled ? System.nanoTime() : 0;
        if (canRefit) {
            bvh.refit();
            substepsSinceRebuild++;
            bvhRefitCount++;
        } else {
            bvh.rebuildBounds(sweptFaceBoxes, activeFaceCount);
            if (lastActiveFaceIndices == null || lastActiveFaceIndices.length < capacityFaces) {
                lastActiveFaceIndices = new int[capacityFaces];
            }
            System.arraycopy(activeFaceIndices, 0, lastActiveFaceIndices, 0, activeFaceCount);
            lastActiveFaceCount = activeFaceCount;
            lastMesh = mesh;
            substepsSinceRebuild = 0;
            bvhRebuildCount++;
        }
        if (profilingEnabled) nanoBvhUpdate += (System.nanoTime() - tBvh);

        // 2. Continuous Vertex-Triangle query & correction
        for (int v = 0; v < nVerts; v++) {
            // A moving free face can strike a pinned vertex in its interior.
            if (!mesh.vertexActive[v]) continue;

            double vx0 = mesh.prevX[v], vx1 = mesh.posX[v];
            double vy0 = mesh.prevY[v], vy1 = mesh.posY[v];
            double vz0 = mesh.prevZ[v], vz1 = mesh.posZ[v];

            // Faces already carry the full contact radius; do not inflate twice.
            double qMinX = Math.min(vx0, vx1);
            double qMaxX = Math.max(vx0, vx1);
            double qMinY = Math.min(vy0, vy1);
            double qMaxY = Math.max(vy0, vy1);
            double qMinZ = Math.min(vz0, vz1);
            double qMaxZ = Math.max(vz0, vz1);

            long tTrav = profilingEnabled ? System.nanoTime() : 0;
            bvh.query(qMinX, qMinY, qMinZ, qMaxX, qMaxY, qMaxZ);
            int n;
            while ((n = bvh.nextLeaf(candidates)) > 0) {
                if (profilingEnabled) nanoTraversal += (System.nanoTime() - tTrav);
                long filterStart = profilingEnabled ? System.nanoTime() : 0;
                long nestedBefore = nanoCcdExecution + nanoContactCorrection;
                for (int k = 0; k < n; k++) {
                    vertexCandidatesTested++;
                    // A BVH leaf contains several faces; its union can overlap
                    // while an individual face does not.
                    if (!faceBoxOverlaps(candidates[k], qMinX, qMinY, qMinZ, qMaxX, qMaxY, qMaxZ)) continue;
                    int faceId = activeFaceIndices[candidates[k]];
                    int e0 = mesh.faceHalfEdge[faceId];
                    int e1 = mesh.edgeNext[e0];
                    int e2 = mesh.edgePrev[e0];
                    int v0 = mesh.edgeOrigin[e0];
                    int v1 = mesh.edgeOrigin[e1];
                    int v2 = mesh.edgeOrigin[e2];

                    if (v == v0 || v == v1 || v == v2) continue;
                    if (isOneRingNeighbor(v, v0, v1, v2)) {
                        vertexCandidatesRejectedOneRing++;
                        continue;
                    }
                    if (inverseMass(v) + inverseMass(v0) + inverseMass(v1) + inverseMass(v2) == 0) continue;

                    solveVertexTriangleContact(v, faceId, v0, v1, v2, radius, friction);
                }
                if (profilingEnabled) {
                    nanoFiltering += Math.max(0, System.nanoTime() - filterStart
                            - (nanoCcdExecution + nanoContactCorrection - nestedBefore));
                    tTrav = System.nanoTime();
                }
            }
            if (profilingEnabled) nanoTraversal += (System.nanoTime() - tTrav);
        }

        // 3. Continuous Edge-Edge query & correction
        int nEdges = mesh.halfEdgeCount;
        for (int e = 0; e < nEdges; e++) {
            if (!mesh.edgeActive[e]) continue;
            if ((edgeCanonicalBits[e >>> 6] & (1L << (e & 63))) == 0) continue; // Check unique undirected edges

            int ea = mesh.edgeOrigin[e];
            int nextE = mesh.edgeNext[e];
            int eb = (nextE >= 0) ? mesh.edgeOrigin[nextE] : HalfEdgeMesh.NULL_INDEX;
            if (ea < 0 || eb < 0 || !mesh.vertexActive[ea] || !mesh.vertexActive[eb]) continue;

            double eax0 = mesh.prevX[ea], eax1 = mesh.posX[ea];
            double ebx0 = mesh.prevX[eb], ebx1 = mesh.posX[eb];
            double eay0 = mesh.prevY[ea], eay1 = mesh.posY[ea];
            double eby0 = mesh.prevY[eb], eby1 = mesh.posY[eb];
            double eaz0 = mesh.prevZ[ea], eaz1 = mesh.posZ[ea];
            double ebz0 = mesh.prevZ[eb], ebz1 = mesh.posZ[eb];

            double qMinX = Math.min(Math.min(eax0, eax1), Math.min(ebx0, ebx1));
            double qMaxX = Math.max(Math.max(eax0, eax1), Math.max(ebx0, ebx1));
            double qMinY = Math.min(Math.min(eay0, eay1), Math.min(eby0, eby1));
            double qMaxY = Math.max(Math.max(eay0, eay1), Math.max(eby0, eby1));
            double qMinZ = Math.min(Math.min(eaz0, eaz1), Math.min(ebz0, ebz1));
            double qMaxZ = Math.max(Math.max(eaz0, eaz1), Math.max(ebz0, ebz1));

            long tTrav = profilingEnabled ? System.nanoTime() : 0;
            bvh.query(qMinX, qMinY, qMinZ, qMaxX, qMaxY, qMaxZ);
            int n;
            while ((n = bvh.nextLeaf(candidates)) > 0) {
                if (profilingEnabled) nanoTraversal += (System.nanoTime() - tTrav);
                long filterStart = profilingEnabled ? System.nanoTime() : 0;
                long nestedBefore = nanoCcdExecution + nanoContactCorrection;
                for (int k = 0; k < n; k++) {
                    edgeCandidatesTested += 3;
                    if (!faceBoxOverlaps(candidates[k], qMinX, qMinY, qMinZ, qMaxX, qMaxY, qMaxZ)) continue;
                    int faceId = activeFaceIndices[candidates[k]];
                    int fe0 = mesh.faceHalfEdge[faceId];
                    int fe1 = mesh.edgeNext[fe0];
                    int fe2 = mesh.edgePrev[fe0];

                    if (e >= fe0 && e >= fe1 && e >= fe2) {
                        edgeCandidatesRejectedCanonical += 3;
                        continue;
                    }

                    if (e < fe0 && (edgeCanonicalBits[fe0 >>> 6] & (1L << (fe0 & 63))) != 0) {
                        int fv0 = mesh.edgeOrigin[fe0];
                        int fv1 = mesh.edgeOrigin[fe1];
                        testAndSolveEdgePair(e, fe0, ea, eb, fv0, fv1, radius, friction);
                    } else {
                        edgeCandidatesRejectedCanonical++;
                    }

                    if (e < fe1 && (edgeCanonicalBits[fe1 >>> 6] & (1L << (fe1 & 63))) != 0) {
                        int fv1 = mesh.edgeOrigin[fe1];
                        int fv2 = mesh.edgeOrigin[fe2];
                        testAndSolveEdgePair(e, fe1, ea, eb, fv1, fv2, radius, friction);
                    } else {
                        edgeCandidatesRejectedCanonical++;
                    }

                    if (e < fe2 && (edgeCanonicalBits[fe2 >>> 6] & (1L << (fe2 & 63))) != 0) {
                        int fv2 = mesh.edgeOrigin[fe2];
                        int fv0 = mesh.edgeOrigin[fe0];
                        testAndSolveEdgePair(e, fe2, ea, eb, fv2, fv0, radius, friction);
                    } else {
                        edgeCandidatesRejectedCanonical++;
                    }
                }
                if (profilingEnabled) {
                    nanoFiltering += Math.max(0, System.nanoTime() - filterStart
                            - (nanoCcdExecution + nanoContactCorrection - nestedBefore));
                    tTrav = System.nanoTime();
                }
            }
            if (profilingEnabled) nanoTraversal += (System.nanoTime() - tTrav);
        }
        if (profilingEnabled) nanoTotalSolve += (System.nanoTime() - tStart);
    }

    private boolean faceBoxOverlaps(int face, double minX, double minY, double minZ,
                                    double maxX, double maxY, double maxZ) {
        int o = face * 6;
        return sweptFaceBoxes[o] <= maxX && sweptFaceBoxes[o + 3] >= minX
                && sweptFaceBoxes[o + 1] <= maxY && sweptFaceBoxes[o + 4] >= minY
                && sweptFaceBoxes[o + 2] <= maxZ && sweptFaceBoxes[o + 5] >= minZ;
    }

    private boolean areVerticesConnected(int u, int v) {
        if (u == v) return true;
        if (neighborBits != null)
            return (neighborBits[u * neighborWords + (v >>> 6)] & (1L << (v & 63))) != 0;
        for (int i = neighborOffsets[u]; i < neighborOffsets[u + 1]; i++)
            if (neighbors[i] == v) return true;
        return false;
    }

    private void buildNeighbors() {
        int count = mesh.vertexCount;
        if (neighborBits != null) {
            Arrays.fill(neighborBits, 0, count * neighborWords, 0L);
            for (int e = 0; e < mesh.halfEdgeCount; e++) {
                if (!mesh.edgeActive[e] || mesh.edgeNext[e] < 0) continue;
                int twin = mesh.edgeTwin[e];
                if (twin >= 0 && mesh.edgeActive[twin] && e > twin) continue;
                int a = mesh.edgeOrigin[e], b = mesh.edgeOrigin[mesh.edgeNext[e]];
                if (a < 0 || b < 0 || !mesh.vertexActive[a] || !mesh.vertexActive[b]) continue;
                neighborBits[a * neighborWords + (b >>> 6)] |= 1L << (b & 63);
                neighborBits[b * neighborWords + (a >>> 6)] |= 1L << (a & 63);
            }
            return;
        }
        Arrays.fill(neighborOffsets, 0, count + 1, 0);
        if (neighbors.length < mesh.halfEdgeCount * 2) neighbors = new int[mesh.halfEdgeCount * 2];
        for (int e = 0; e < mesh.halfEdgeCount; e++) {
            if (!mesh.edgeActive[e] || mesh.edgeNext[e] < 0) continue;
            int twin = mesh.edgeTwin[e];
            if (twin >= 0 && mesh.edgeActive[twin] && e > twin) continue;
            int a = mesh.edgeOrigin[e], b = mesh.edgeOrigin[mesh.edgeNext[e]];
            if (a < 0 || b < 0 || !mesh.vertexActive[a] || !mesh.vertexActive[b]) continue;
            neighborOffsets[a + 1]++; neighborOffsets[b + 1]++;
        }
        for (int v = 1; v <= count; v++) neighborOffsets[v] += neighborOffsets[v - 1];
        System.arraycopy(neighborOffsets, 0, neighborCursor, 0, count);
        for (int e = 0; e < mesh.halfEdgeCount; e++) {
            if (!mesh.edgeActive[e] || mesh.edgeNext[e] < 0) continue;
            int twin = mesh.edgeTwin[e];
            if (twin >= 0 && mesh.edgeActive[twin] && e > twin) continue;
            int a = mesh.edgeOrigin[e], b = mesh.edgeOrigin[mesh.edgeNext[e]];
            if (a < 0 || b < 0 || !mesh.vertexActive[a] || !mesh.vertexActive[b]) continue;
            neighbors[neighborCursor[a]++] = b; neighbors[neighborCursor[b]++] = a;
        }
    }

    private boolean isOneRingNeighbor(int v, int v0, int v1, int v2) {
        return areVerticesConnected(v, v0) || areVerticesConnected(v, v1) || areVerticesConnected(v, v2);
    }

    private void solveVertexTriangleContact(int v, int face, int a, int b, int c, double radius, double friction) {
        long tCcd = profilingEnabled ? System.nanoTime() : 0;
        query(Long.MIN_VALUE | ((long)v << 32) | (face & 0xffffffffL), v, v, a, b, c, radius);
        if (profilingEnabled) nanoCcdExecution += (System.nanoTime() - tCcd);
        if (contact.status == QueryStatus.SEPARATED) return;
        contactVertices[0] = v; contactVertices[1] = a; contactVertices[2] = b; contactVertices[3] = c;
        contactWeights[0] = 1;
        contactWeights[1] = -contact.triW0;
        contactWeights[2] = -contact.triW1;
        contactWeights[3] = -contact.triW2;
        long tCor = profilingEnabled ? System.nanoTime() : 0;
        resolveContact(radius, friction);
        if (profilingEnabled) nanoContactCorrection += (System.nanoTime() - tCor);
    }

    private void testAndSolveEdgePair(int edge, int otherEdge, int a, int b, int c, int d,
                                     double radius, double friction) {
        if (a == c || a == d || b == c || b == d) {
            edgeCandidatesRejectedOneRing++;
            return;
        }
        if (areVerticesConnected(a, c) || areVerticesConnected(a, d) ||
            areVerticesConnected(b, c) || areVerticesConnected(b, d)) {
            edgeCandidatesRejectedOneRing++;
            return;
        }
        if (inverseMass(a) + inverseMass(b) + inverseMass(c) + inverseMass(d) == 0) return;
        if (!edgeBoxesOverlap(a, b, c, d, radius)) return;

        // A degenerate triangle [C,D,C] is exactly the second segment, so the
        // same certified capsule/triangle engine handles edge-interior contacts.
        long tCcd = profilingEnabled ? System.nanoTime() : 0;
        query(((long)edge << 32) | (otherEdge & 0xffffffffL), a, b, c, d, c, radius);
        if (profilingEnabled) nanoCcdExecution += (System.nanoTime() - tCcd);
        if (contact.status == QueryStatus.SEPARATED) return;
        contactVertices[0] = a; contactVertices[1] = b; contactVertices[2] = c; contactVertices[3] = d;
        contactWeights[0] = 1 - contact.capsuleU;
        contactWeights[1] = contact.capsuleU;
        contactWeights[2] = -(contact.triW0 + contact.triW2);
        contactWeights[3] = -contact.triW1;
        long tCor = profilingEnabled ? System.nanoTime() : 0;
        resolveContact(radius, friction);
        if (profilingEnabled) nanoContactCorrection += (System.nanoTime() - tCor);
    }

    private boolean edgeBoxesOverlap(int a, int b, int c, int d, double radius) {
        return intervalsOverlap(mesh.prevX[a], mesh.posX[a], mesh.prevX[b], mesh.posX[b],
                mesh.prevX[c], mesh.posX[c], mesh.prevX[d], mesh.posX[d], radius)
                && intervalsOverlap(mesh.prevY[a], mesh.posY[a], mesh.prevY[b], mesh.posY[b],
                mesh.prevY[c], mesh.posY[c], mesh.prevY[d], mesh.posY[d], radius)
                && intervalsOverlap(mesh.prevZ[a], mesh.posZ[a], mesh.prevZ[b], mesh.posZ[b],
                mesh.prevZ[c], mesh.posZ[c], mesh.prevZ[d], mesh.posZ[d], radius);
    }

    private static boolean intervalsOverlap(double a0, double a1, double b0, double b1,
                                             double c0, double c1, double d0, double d1, double radius) {
        double low = Math.nextDown(Math.min(Math.min(a0, a1), Math.min(b0, b1)) - radius);
        double high = Math.nextUp(Math.max(Math.max(a0, a1), Math.max(b0, b1)) + radius);
        return low <= Math.max(Math.max(c0, c1), Math.max(d0, d1))
                && high >= Math.min(Math.min(c0, c1), Math.min(d0, d1));
    }

    private void storeHint(int set, long key, double nx, double ny, double nz) {
        int slot0 = set << 1;
        int slot1 = slot0 + 1;
        int targetSlot;
        if (normalKeys[slot0] == key) {
            targetSlot = slot0;
        } else if (normalKeys[slot1] == key) {
            targetSlot = slot1;
        } else if (normalKeys[slot0] == 0) {
            targetSlot = slot0;
        } else if (normalKeys[slot1] == 0) {
            targetSlot = slot1;
        } else {
            boolean lruIsSlot1 = (setLruBits[set >>> 6] & (1L << (set & 63))) != 0;
            targetSlot = lruIsSlot1 ? slot1 : slot0;
        }
        normalKeys[targetSlot] = key;
        normalHintX[targetSlot] = nx;
        normalHintY[targetSlot] = ny;
        normalHintZ[targetSlot] = nz;
        if (targetSlot == slot0) {
            setLruBits[set >>> 6] |= (1L << (set & 63));
        } else {
            setLruBits[set >>> 6] &= ~(1L << (set & 63));
        }
    }

    private void query(long key, int s, int e, int a, int b, int c, double radius) {
        queryCount++;
        long hash = key ^ (key >>> 33);
        hash *= 0xff51afd7ed558ccdL;
        hash ^= hash >>> 33;
        int numSets = normalKeys.length >>> 1;
        int set = (int)hash & (numSets - 1);
        int slot0 = set << 1;
        int slot1 = slot0 + 1;
        cacheProbeCount++;
        int hitSlot = -1;
        if (normalKeys[slot0] == key) {
            hitSlot = slot0;
        } else if (normalKeys[slot1] == key) {
            hitSlot = slot1;
        }

        if (hitSlot >= 0) {
            cacheKeyHit++;
            if (ContinuousCapsuleQuery.trySeparateAlong(
                    normalHintX[hitSlot], normalHintY[hitSlot], normalHintZ[hitSlot],
                    mesh.prevX[s], mesh.prevY[s], mesh.prevZ[s], mesh.prevX[e], mesh.prevY[e], mesh.prevZ[e],
                    mesh.posX[s], mesh.posY[s], mesh.posZ[s], mesh.posX[e], mesh.posY[e], mesh.posZ[e], radius,
                    mesh.prevX[a], mesh.prevY[a], mesh.prevZ[a], mesh.prevX[b], mesh.prevY[b], mesh.prevZ[b], mesh.prevX[c], mesh.prevY[c], mesh.prevZ[c],
                    mesh.posX[a], mesh.posY[a], mesh.posZ[a], mesh.posX[b], mesh.posY[b], mesh.posZ[b], mesh.posX[c], mesh.posY[c], mesh.posZ[c], contact)) {
                cacheCertifiedHit++;
                normalHintHits++;
                if (hitSlot == slot0) {
                    setLruBits[set >>> 6] |= (1L << (set & 63));
                } else {
                    setLruBits[set >>> 6] &= ~(1L << (set & 63));
                }
                return;
            }
        } else if (normalKeys[slot0] != 0 && normalKeys[slot1] != 0) {
            cacheSlotCollision++;
        }

        // Geometric candidate separating directions: radial midpoint separation or natural normal
        boolean isSeg = (a == c);
        double ms0x = 0.5 * (mesh.prevX[s] + mesh.prevX[e]);
        double ms0y = 0.5 * (mesh.prevY[s] + mesh.prevY[e]);
        double ms0z = 0.5 * (mesh.prevZ[s] + mesh.prevZ[e]);
        double ma0x, ma0y, ma0z;
        if (isSeg) {
            ma0x = 0.5 * (mesh.prevX[a] + mesh.prevX[b]);
            ma0y = 0.5 * (mesh.prevY[a] + mesh.prevY[b]);
            ma0z = 0.5 * (mesh.prevZ[a] + mesh.prevZ[b]);
        } else {
            ma0x = (mesh.prevX[a] + mesh.prevX[b] + mesh.prevX[c]) * (1.0 / 3.0);
            ma0y = (mesh.prevY[a] + mesh.prevY[b] + mesh.prevY[c]) * (1.0 / 3.0);
            ma0z = (mesh.prevZ[a] + mesh.prevZ[b] + mesh.prevZ[c]) * (1.0 / 3.0);
        }
        double rx = ms0x - ma0x, ry = ms0y - ma0y, rz = ms0z - ma0z;
        double rLen = CandidateDirection.length(rx, ry, rz);
        if (rLen > 1e-12) {
            rx /= rLen; ry /= rLen; rz /= rLen;
            if (ContinuousCapsuleQuery.trySeparateAlong(
                    rx, ry, rz,
                    mesh.prevX[s], mesh.prevY[s], mesh.prevZ[s], mesh.prevX[e], mesh.prevY[e], mesh.prevZ[e],
                    mesh.posX[s], mesh.posY[s], mesh.posZ[s], mesh.posX[e], mesh.posY[e], mesh.posZ[e], radius,
                    mesh.prevX[a], mesh.prevY[a], mesh.prevZ[a], mesh.prevX[b], mesh.prevY[b], mesh.prevZ[b], mesh.prevX[c], mesh.prevY[c], mesh.prevZ[c],
                    mesh.posX[a], mesh.posY[a], mesh.posZ[a], mesh.posX[b], mesh.posY[b], mesh.posZ[b], mesh.posX[c], mesh.posY[c], mesh.posZ[c], contact)) {
                storeHint(set, key, rx, ry, rz);
                geomMidpointHit++;
                normalHintHits++;
                return;
            }
        }

        double nx, ny, nz;
        if (isSeg) {
            // Edge-edge cross direction
            double esx = mesh.prevX[e] - mesh.prevX[s], esy = mesh.prevY[e] - mesh.prevY[s], esz = mesh.prevZ[e] - mesh.prevZ[s];
            double ebx = mesh.prevX[b] - mesh.prevX[a], eby = mesh.prevY[b] - mesh.prevY[a], ebz = mesh.prevZ[b] - mesh.prevZ[a];
            nx = esy * ebz - esz * eby;
            ny = esz * ebx - esx * ebz;
            nz = esx * eby - esy * ebx;
        } else {
            // Triangle normal
            double abx = mesh.prevX[b] - mesh.prevX[a];
            double aby = mesh.prevY[b] - mesh.prevY[a], abz = mesh.prevZ[b] - mesh.prevZ[a];
            double acx = mesh.prevX[c] - mesh.prevX[a], acy = mesh.prevY[c] - mesh.prevY[a], acz = mesh.prevZ[c] - mesh.prevZ[a];
            nx = aby * acz - abz * acy;
            ny = abz * acx - abx * acz;
            nz = abx * acy - aby * acx;
        }
        double nLen = CandidateDirection.length(nx, ny, nz);
        if (nLen > 1e-12) {
            nx /= nLen; ny /= nLen; nz /= nLen;
            if (nx * rx + ny * ry + nz * rz < 0) {
                nx = -nx; ny = -ny; nz = -nz;
            }
            if (ContinuousCapsuleQuery.trySeparateAlong(
                    nx, ny, nz,
                    mesh.prevX[s], mesh.prevY[s], mesh.prevZ[s], mesh.prevX[e], mesh.prevY[e], mesh.prevZ[e],
                    mesh.posX[s], mesh.posY[s], mesh.posZ[s], mesh.posX[e], mesh.posY[e], mesh.posZ[e], radius,
                    mesh.prevX[a], mesh.prevY[a], mesh.prevZ[a], mesh.prevX[b], mesh.prevY[b], mesh.prevZ[b], mesh.prevX[c], mesh.prevY[c], mesh.prevZ[c],
                    mesh.posX[a], mesh.posY[a], mesh.posZ[a], mesh.posX[b], mesh.posY[b], mesh.posZ[b], mesh.posX[c], mesh.posY[c], mesh.posZ[c], contact)) {
                storeHint(set, key, nx, ny, nz);
                geomNormalHit++;
                normalHintHits++;
                return;
            }
        }

        fullCcdCalls++;
        normalHintMisses++;
        ContinuousCapsuleQuery.queryContinuous(
                mesh.prevX[s], mesh.prevY[s], mesh.prevZ[s], mesh.prevX[e], mesh.prevY[e], mesh.prevZ[e],
                mesh.posX[s], mesh.posY[s], mesh.posZ[s], mesh.posX[e], mesh.posY[e], mesh.posZ[e], radius,
                mesh.prevX[a], mesh.prevY[a], mesh.prevZ[a], mesh.prevX[b], mesh.prevY[b], mesh.prevZ[b],
                mesh.prevX[c], mesh.prevY[c], mesh.prevZ[c],
                mesh.posX[a], mesh.posY[a], mesh.posZ[a], mesh.posX[b], mesh.posY[b], mesh.posZ[b],
                mesh.posX[c], mesh.posY[c], mesh.posZ[c], workspace, contact);
        // 2-way set-associative replacement only affects hit rate. Keys identify vertex/
        // face or canonical edge pairs; no stored axis can bypass recertification.
        if (contact.status == QueryStatus.SEPARATED
                && Double.isFinite(contact.normalX) && Double.isFinite(contact.normalY) && Double.isFinite(contact.normalZ)
                && Math.max(Math.abs(contact.normalX), Math.max(Math.abs(contact.normalY), Math.abs(contact.normalZ))) > 0) {
            storeHint(set, key, contact.normalX, contact.normalY, contact.normalZ);
        } else {
            // A contact normal is not a separating direction. Repeatedly trying
            // it in a dense fold only adds work before the mandatory CCD query.
            if (normalKeys[slot0] == key) normalKeys[slot0] = 0;
            if (normalKeys[slot1] == key) normalKeys[slot1] = 0;
        }
    }

    private double inverseMass(int v) {
        return mesh.isPinned[v] ? 0 : mesh.invMass[v];
    }

    private void resolveContact(double radius, double friction) {
        if (contact.status == QueryStatus.UNRESOLVED) {
            unresolvedCount++;
            // This is a motion barrier, not evidence of an impact. No guessed
            // normal, penetration depth or friction impulse is applied.
            double safeTime = Math.max(0, Math.min(1, contact.tIntervalMin));
            for (int i = 0; i < 4; i++) {
                int v = contactVertices[i];
                if (inverseMass(v) <= 0) continue;
                mesh.posX[v] = mesh.prevX[v] + safeTime * (mesh.posX[v] - mesh.prevX[v]);
                mesh.posY[v] = mesh.prevY[v] + safeTime * (mesh.posY[v] - mesh.prevY[v]);
                mesh.posZ[v] = mesh.prevZ[v] + safeTime * (mesh.posZ[v] - mesh.prevZ[v]);
            }
            return;
        }
        contactCount++;

        // Use witnesses at the verified TOI, rather than the directions of two
        // endpoint distance vectors. Positive normal points from triangle to capsule.
        double nx = contact.witnessCapsuleX - contact.witnessTriangleX;
        double ny = contact.witnessCapsuleY - contact.witnessTriangleY;
        double nz = contact.witnessCapsuleZ - contact.witnessTriangleZ;
        double length = Math.hypot(Math.hypot(nx, ny), nz);
        if (length <= 1e-12) {
            nx = contact.normalX; ny = contact.normalY; nz = contact.normalZ;
            length = Math.hypot(Math.hypot(nx, ny), nz);
        }
        if (!(length > 0) || !Double.isFinite(length)) return;
        nx /= length; ny /= length; nz /= length;

        int anchor = contactVertices[0];
        double rx = 0, ry = 0, rz = 0, denom = 0;
        for (int i = 0; i < 4; i++) {
            int v = contactVertices[i];
            double weight = contactWeights[i];
            rx += weight * (mesh.posX[v] - mesh.posX[anchor]);
            ry += weight * (mesh.posY[v] - mesh.posY[anchor]);
            rz += weight * (mesh.posZ[v] - mesh.posZ[anchor]);
            denom += inverseMass(v) * weight * weight;
        }
        double depth = radius - (rx * nx + ry * ny + rz * nz);
        if (!(depth > 0) || !Double.isFinite(depth) || !(denom > 1e-12)) return;
        double scale = depth / denom;
        if (contact.toi == 0.0) {
            // Initial overlap near a pinned edge can have almost zero movable
            // barycentric mass. An exact projection would move its opposite
            // vertex hundreds of metres. Bound total normal depenetration per
            // vertex to one radius per pass, including all overlapping pairs.
            // The remaining overlap is handled on later passes.
            // Swept contacts from separated geometry retain their full barrier.
            for (int i = 0; i < 4; i++) {
                int v = contactVertices[i];
                double factor = inverseMass(v) * Math.abs(contactWeights[i]);
                if (factor > 0) scale = Math.min(scale, remainingDepenetration[v] / factor);
            }
        }
        if (!(scale > 0)) return;
        correctedContacts++;
        double resolvedDepth = scale * denom;
        for (int i = 0; i < 4; i++) {
            int v = contactVertices[i];
            double correction = inverseMass(v) * contactWeights[i] * scale;
            if (contact.toi == 0.0) remainingDepenetration[v] = Math.max(0, remainingDepenetration[v] - Math.abs(correction));
            mesh.posX[v] += correction * nx;
            mesh.posY[v] += correction * ny;
            mesh.posZ[v] += correction * nz;
        }

        if (friction > 0) {
            double vx = 0, vy = 0, vz = 0;
            for (int i = 0; i < 4; i++) {
                int v = contactVertices[i];
                double weight = contactWeights[i];
                vx += weight * (mesh.posX[v] - mesh.prevX[v]);
                vy += weight * (mesh.posY[v] - mesh.prevY[v]);
                vz += weight * (mesh.posZ[v] - mesh.prevZ[v]);
            }
            double normal = vx * nx + vy * ny + vz * nz;
            vx -= normal * nx; vy -= normal * ny; vz -= normal * nz;
            double tangentLength = Math.hypot(Math.hypot(vx, vy), vz);
            if (tangentLength > 1e-12) {
                double frictionScale = Math.min(tangentLength, friction * resolvedDepth) / (tangentLength * denom);
                for (int i = 0; i < 4; i++) {
                    int v = contactVertices[i];
                    double correction = inverseMass(v) * contactWeights[i] * frictionScale;
                    mesh.posX[v] -= correction * vx;
                    mesh.posY[v] -= correction * vy;
                    mesh.posZ[v] -= correction * vz;
                }
            }
        }
    }
}
