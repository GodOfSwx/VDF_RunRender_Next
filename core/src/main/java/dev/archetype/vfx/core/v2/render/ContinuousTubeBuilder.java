package dev.archetype.vfx.core.v2.render;

import dev.archetype.vfx.core.RotationMinimizingFrames;
import dev.archetype.vfx.core.v2.physics.BranchingCosseratRod;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.Arrays;

/**
 * Continuous Tubular Mesh Builder for linear rod chains.
 * Generates smooth cylindrical geometry with shared vertex rings at joints,
 * continuous rotation-minimizing reference frames, and non-repeating accumulated
 * rest-length texture coordinates (U around circumference, V along rest length).
 * Zero heap allocation during steady-state tick/render updates.
 */
public final class ContinuousTubeBuilder {
    public static final int FLOATS_PER_VERTEX = 8; // x, y, z, nx, ny, nz, u, v

    private int capacityNodes = 0;
    private int[] chainNodes = new int[0];
    private int[] chainSegments = new int[0];
    private double[] positions = new double[0];
    private double[] tangents = new double[0];
    private double[] right = new double[0];
    private double[] up = new double[0];
    private double[] restV = new double[0];

    // Temporal seeding for frame orientation stability across ticks
    private final double[] prevSeedRight = new double[3];
    private boolean hasSeed = false;

    // Cached trig tables for radial segments
    private int cachedRadialSegments = -1;
    private double[] cosTable = new double[0];
    private double[] sinTable = new double[0];

    // Scratch arrays for linear chain analysis
    private int[] nodeDegree = new int[0];
    private int[] nodeHeadSeg = new int[0];
    private int[] segNext = new int[0];
    private int[] segOtherNode = new int[0];

    public ContinuousTubeBuilder() {
    }

    public void resetSeed() {
        hasSeed = false;
        Arrays.fill(prevSeedRight, 0.0);
    }

    public boolean hasSeed() {
        return hasSeed;
    }

    public void getSeedRight(double[] out) {
        if (out != null && out.length >= 3) {
            out[0] = prevSeedRight[0];
            out[1] = prevSeedRight[1];
            out[2] = prevSeedRight[2];
        }
    }

    public void setSeed(double rx, double ry, double rz, boolean seedPresent) {
        this.hasSeed = seedPresent;
        this.prevSeedRight[0] = rx == 0.0 ? 0.0 : rx;
        this.prevSeedRight[1] = ry == 0.0 ? 0.0 : ry;
        this.prevSeedRight[2] = rz == 0.0 ? 0.0 : rz;
    }

    private void ensureTrigCache(int radialSegments) {
        if (cachedRadialSegments == radialSegments && cosTable.length > radialSegments) {
            return;
        }
        cachedRadialSegments = radialSegments;
        cosTable = new double[radialSegments + 1];
        sinTable = new double[radialSegments + 1];
        for (int k = 0; k <= radialSegments; k++) {
            double angle = ((double) k / radialSegments) * 2.0 * Math.PI;
            cosTable[k] = Math.cos(angle);
            sinTable[k] = Math.sin(angle);
        }
    }

    private void ensureCapacity(int nodes) {
        if (capacityNodes >= nodes) return;
        int newCap = Math.max(nodes + 16, capacityNodes * 2);
        capacityNodes = newCap;
        chainNodes = new int[newCap];
        chainSegments = new int[newCap];
        positions = new double[newCap * 3];
        tangents = new double[newCap * 3];
        right = new double[newCap * 3];
        up = new double[newCap * 3];
        restV = new double[newCap];
    }

    private void ensureGraphCapacity(int nodes, int segments) {
        if (nodeDegree.length < nodes) {
            int newCap = Math.max(nodes + 16, nodeDegree.length * 2);
            nodeDegree = new int[newCap];
            nodeHeadSeg = new int[newCap];
        }
        int edgeEntries = segments * 2;
        if (segNext.length < edgeEntries) {
            int newCap = Math.max(edgeEntries + 32, segNext.length * 2);
            segNext = new int[newCap];
            segOtherNode = new int[newCap];
        }
    }

    /**
     * Determines whether the rod topology forms a single unbranched linear chain of at least 2 nodes.
     * If true, populates the internal chain ordering.
     */
    public boolean analyzeLinearChain(BranchingCosseratRod rod) {
        int nNodes = rod.nodeCount;
        int nSegs = rod.segmentCount;
        if (nNodes < 2 || nSegs != nNodes - 1) {
            return false;
        }

        ensureGraphCapacity(nNodes, nSegs);
        Arrays.fill(nodeDegree, 0, nNodes, 0);
        Arrays.fill(nodeHeadSeg, 0, nNodes, -1);

        int activeSegCount = 0;
        int edgeIdx = 0;
        for (int s = 0; s < nSegs; s++) {
            if (!rod.segActive[s]) continue;
            int a = rod.segNodeA[s];
            int b = rod.segNodeB[s];
            if (a < 0 || a >= nNodes || b < 0 || b >= nNodes || a == b) return false;
            if (!rod.nodeActive[a] || !rod.nodeActive[b]) return false;

            // Add edge a -> b
            segOtherNode[edgeIdx] = b;
            segNext[edgeIdx] = nodeHeadSeg[a];
            nodeHeadSeg[a] = edgeIdx++;
            nodeDegree[a]++;

            // Add edge b -> a
            segOtherNode[edgeIdx] = a;
            segNext[edgeIdx] = nodeHeadSeg[b];
            nodeHeadSeg[b] = edgeIdx++;
            nodeDegree[b]++;

            activeSegCount++;
        }

        if (activeSegCount != nNodes - 1) return false;

        int endNodeCount = 0;
        int startNode = -1;
        for (int i = 0; i < nNodes; i++) {
            if (!rod.nodeActive[i]) return false;
            int deg = nodeDegree[i];
            if (deg == 1) {
                endNodeCount++;
                if (startNode == -1 || rod.isPinned[i]) {
                    startNode = i;
                }
            } else if (deg != 2) {
                return false; // Branching junction or disconnected node
            }
        }

        if (endNodeCount != 2 || startNode == -1) return false;

        ensureCapacity(nNodes);

        // Traverse chain from startNode to the other endpoint
        int curr = startNode;
        int prev = -1;
        for (int step = 0; step < nNodes; step++) {
            chainNodes[step] = curr;
            if (step == nNodes - 1) break;

            // Find next node
            int next = -1;
            int segId = -1;
            for (int e = nodeHeadSeg[curr]; e != -1; e = segNext[e]) {
                int neighbor = segOtherNode[e];
                if (neighbor != prev) {
                    next = neighbor;
                    segId = e / 2;
                    break;
                }
            }
            if (next == -1) return false; // Unexpected dead end
            chainSegments[step] = segId;
            prev = curr;
            curr = next;
        }

        return true;
    }

    public int getChainNodeCount(BranchingCosseratRod rod) {
        return rod.nodeCount;
    }

    public int buildTopology(BranchingCosseratRod rod, int radialSegments, IntBuffer indexBuffer) {
        int nNodes = rod.nodeCount;
        int nSegs = nNodes - 1;
        int activeTriangles = 0;

        for (int s = 0; s < nSegs; s++) {
            int ringA = s * (radialSegments + 1);
            int ringB = (s + 1) * (radialSegments + 1);

            for (int k = 0; k < radialSegments; k++) {
                int i0 = ringA + k;
                int i1 = ringB + k;
                int i2 = ringA + k + 1;
                int i3 = ringB + k + 1;

                // Tri 1: (i0, i2, i1) - Outward CCW
                indexBuffer.put(i0);
                indexBuffer.put(i2);
                indexBuffer.put(i1);

                // Tri 2: (i2, i3, i1) - Outward CCW
                indexBuffer.put(i2);
                indexBuffer.put(i3);
                indexBuffer.put(i1);

                activeTriangles += 2;
            }
        }

        return activeTriangles;
    }

    public int buildPose(BranchingCosseratRod rod, int radialSegments, FloatBuffer vertexBuffer, double[] boundsOut) {
        int nNodes = rod.nodeCount;
        ensureCapacity(nNodes);
        ensureTrigCache(radialSegments);

        // 1. Collect positions along chain
        for (int i = 0; i < nNodes; i++) {
            int n = chainNodes[i];
            int p = i * 3;
            positions[p] = rod.posX[n];
            positions[p + 1] = rod.posY[n];
            positions[p + 2] = rod.posZ[n];
        }

        // 2. Compute smooth unit tangents along chain
        for (int i = 0; i < nNodes; i++) {
            int p = i * 3;
            if (i == 0) {
                double tx = positions[3] - positions[0];
                double ty = positions[4] - positions[1];
                double tz = positions[5] - positions[2];
                double len = Math.sqrt(tx * tx + ty * ty + tz * tz);
                if (len > 1e-12) { tx /= len; ty /= len; tz /= len; }
                else { tx = 0; ty = 1; tz = 0; }
                tangents[0] = tx; tangents[1] = ty; tangents[2] = tz;
            } else if (i == nNodes - 1) {
                int prev = (i - 1) * 3;
                double tx = positions[p] - positions[prev];
                double ty = positions[p + 1] - positions[prev + 1];
                double tz = positions[p + 2] - positions[prev + 2];
                double len = Math.sqrt(tx * tx + ty * ty + tz * tz);
                if (len > 1e-12) { tx /= len; ty /= len; tz /= len; }
                else { tx = 0; ty = 1; tz = 0; }
                tangents[p] = tx; tangents[p + 1] = ty; tangents[p + 2] = tz;
            } else {
                int prev = (i - 1) * 3;
                int next = (i + 1) * 3;
                double d1x = positions[p] - positions[prev];
                double d1y = positions[p + 1] - positions[prev + 1];
                double d1z = positions[p + 2] - positions[prev + 2];
                double l1 = Math.sqrt(d1x * d1x + d1y * d1y + d1z * d1z);
                if (l1 > 1e-12) { d1x /= l1; d1y /= l1; d1z /= l1; }

                double d2x = positions[next] - positions[p];
                double d2y = positions[next + 1] - positions[p + 1];
                double d2z = positions[next + 2] - positions[p + 2];
                double l2 = Math.sqrt(d2x * d2x + d2y * d2y + d2z * d2z);
                if (l2 > 1e-12) { d2x /= l2; d2y /= l2; d2z /= l2; }

                double tx = d1x + d2x;
                double ty = d1y + d2y;
                double tz = d1z + d2z;
                double len = Math.sqrt(tx * tx + ty * ty + tz * tz);
                if (len > 1e-6) {
                    tx /= len; ty /= len; tz /= len;
                } else if (l2 > 1e-12) {
                    tx = d2x; ty = d2y; tz = d2z; // Handle ~180 degree fold-back
                } else {
                    tx = 0; ty = 1; tz = 0;
                }
                tangents[p] = tx; tangents[p + 1] = ty; tangents[p + 2] = tz;
            }
        }

        // 3. Seed initial frame orientation
        double t0x = tangents[0], t0y = tangents[1], t0z = tangents[2];
        double r0x, r0y, r0z;
        if (hasSeed) {
            // Project previous seed right onto plane orthogonal to initial tangent
            double dot = prevSeedRight[0] * t0x + prevSeedRight[1] * t0y + prevSeedRight[2] * t0z;
            r0x = prevSeedRight[0] - dot * t0x;
            r0y = prevSeedRight[1] - dot * t0y;
            r0z = prevSeedRight[2] - dot * t0z;
            double rLen = Math.sqrt(r0x * r0x + r0y * r0y + r0z * r0z);
            if (rLen > 1e-6) {
                r0x /= rLen; r0y /= rLen; r0z /= rLen;
            } else {
                r0x = r0y = r0z = 0;
            }
        } else {
            r0x = r0y = r0z = 0;
        }

        if (r0x * r0x + r0y * r0y + r0z * r0z < 1e-6) {
            // Choose least parallel cardinal axis
            double refX, refY, refZ;
            if (Math.abs(t0x) <= Math.abs(t0y) && Math.abs(t0x) <= Math.abs(t0z)) {
                refX = 1; refY = 0; refZ = 0;
            } else if (Math.abs(t0y) <= Math.abs(t0z)) {
                refX = 0; refY = 1; refZ = 0;
            } else {
                refX = 0; refY = 0; refZ = 1;
            }
            double crossX = t0y * refZ - t0z * refY;
            double crossY = t0z * refX - t0x * refZ;
            double crossZ = t0x * refY - t0y * refX;
            double cLen = Math.sqrt(crossX * crossX + crossY * crossY + crossZ * crossZ);
            r0x = crossX / cLen; r0y = crossY / cLen; r0z = crossZ / cLen;
        }

        right[0] = r0x; right[1] = r0y; right[2] = r0z;

        // 4. Build rotation-minimizing frames along the chain
        RotationMinimizingFrames.build(positions, tangents, right, up, nNodes, false);

        // Update seed for next tick
        prevSeedRight[0] = right[0] == 0.0 ? 0.0 : right[0];
        prevSeedRight[1] = right[1] == 0.0 ? 0.0 : right[1];
        prevSeedRight[2] = right[2] == 0.0 ? 0.0 : right[2];
        hasSeed = true;

        // 5. Compute accumulated rest length V coordinates
        restV[0] = 0.0;
        for (int i = 1; i < nNodes; i++) {
            int seg = chainSegments[i - 1];
            double segRest = rod.segRestLength[seg];
            restV[i] = restV[i - 1] + segRest;
        }

        // 6. Generate vertices into vertexBuffer
        double minX = Double.POSITIVE_INFINITY, minY = Double.POSITIVE_INFINITY, minZ = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
        int activeVertices = 0;

        for (int i = 0; i < nNodes; i++) {
            int p = i * 3;
            double px = positions[p], py = positions[p + 1], pz = positions[p + 2];
            double rxAxis = right[p], ryAxis = right[p + 1], rzAxis = right[p + 2];
            double uxAxis = up[p], uyAxis = up[p + 1], uzAxis = up[p + 2];
            float vCoord = (float) restV[i];

            int segIdx = (i < nNodes - 1) ? chainSegments[i] : chainSegments[nNodes - 2];
            double radius = rod.segRadius[segIdx];

            for (int k = 0; k <= radialSegments; k++) {
                double cosA = cosTable[k];
                double sinA = sinTable[k];

                // Unit normal on circle
                double nx = cosA * rxAxis + sinA * uxAxis;
                double ny = cosA * ryAxis + sinA * uyAxis;
                double nz = cosA * rzAxis + sinA * uzAxis;

                float vx = (float) (px + nx * radius);
                float vy = (float) (py + ny * radius);
                float vz = (float) (pz + nz * radius);

                if (vx < minX) minX = vx; if (vx > maxX) maxX = vx;
                if (vy < minY) minY = vy; if (vy > maxY) maxY = vy;
                if (vz < minZ) minZ = vz; if (vz > maxZ) maxZ = vz;

                float uCoord = (float) k / radialSegments;

                vertexBuffer.put(vx);
                vertexBuffer.put(vy);
                vertexBuffer.put(vz);
                vertexBuffer.put((float) nx);
                vertexBuffer.put((float) ny);
                vertexBuffer.put((float) nz);
                vertexBuffer.put(uCoord);
                vertexBuffer.put(vCoord);

                activeVertices++;
            }
        }

        if (boundsOut != null && boundsOut.length >= 6) {
            boundsOut[0] = minX; boundsOut[1] = minY; boundsOut[2] = minZ;
            boundsOut[3] = maxX; boundsOut[4] = maxY; boundsOut[5] = maxZ;
        }

        return activeVertices;
    }
}
