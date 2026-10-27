package dev.archetype.vfx.core.v2.render;

import dev.archetype.vfx.core.v2.physics.BranchingCosseratRod;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;

/**
 * 3D Cylindrical Tube GPU Render Buffer for Branching Cosserat Rods, Cables, and Lightning Tendrils.
 * Extrudes 1D rod segments into full 3D cylindrical geometry with smooth normals and texture coordinates,
 * packing directly into native direct NIO buffers for zero-copy OpenGL/Vulkan rendering.
 */
public final class DynamicTubeRenderBuffer {
    public static final int FLOATS_PER_VERTEX = 8; // pos(3) + normal(3) + uv(2)

    public final int radialSegments;

    private FloatBuffer vertexBuffer;
    private IntBuffer indexBuffer;

    private int vertexCapacity;
    private int indexCapacity;

    public int activeVertexCount;
    public int activeTriangleCount;
    private long revision;
    private long poseRevision;
    private long topologyRevision;
    public long poseRevision() { return poseRevision; }
    public long topologyRevision() { return topologyRevision; }
    public long revision() { return revision; }

    private long lastRodTopologyRevision = -1;
    private int lastRadialSegments = -1;

    private double minX, minY, minZ;
    private double maxX, maxY, maxZ;
    public double minX() { return minX; }
    public double minY() { return minY; }
    public double minZ() { return minZ; }
    public double maxX() { return maxX; }
    public double maxY() { return maxY; }
    public double maxZ() { return maxZ; }

    /** Absolute float read without modifying buffer cursor. */
    public float getVertexFloat(int index) { return vertexBuffer.get(index); }
    /** Absolute index read without modifying buffer cursor. */
    public int getIndex(int index) { return indexBuffer.get(index); }

    public boolean hasSeedRight() { return continuousBuilder.hasSeed(); }
    public void getSeedRight(double[] out) { continuousBuilder.getSeedRight(out); }
    public void setSeedRight(double rx, double ry, double rz, boolean hasSeed) { continuousBuilder.setSeed(rx, ry, rz, hasSeed); }

    public DynamicTubeRenderBuffer(int initialSegments, int radialSegments) {
        if(radialSegments<3 || radialSegments>32) throw new IllegalArgumentException("3..32 tube radial segments required");
        this.radialSegments = radialSegments;
        ensureCapacity(initialSegments);
    }

    private void ensureCapacity(int reqSegments) {
        if(reqSegments < 0) throw new IllegalArgumentException("Nonnegative tube segment count required");
        long vertexFloats=(long)reqSegments*2*(radialSegments+1)*FLOATS_PER_VERTEX;
        long indices=(long)reqSegments*radialSegments*6;
        if(vertexFloats*4+indices*4 > 64L*1024*1024)
            throw new IllegalArgumentException("Tube buffers exceed the 64 MiB allocation budget");
        int reqVertFloats = Math.toIntExact(vertexFloats);
        int reqIndices = Math.toIntExact(indices);

        if (vertexBuffer == null || vertexCapacity < reqVertFloats) {
            vertexCapacity = Math.max(vertexCapacity * 2, reqVertFloats + 512);
            ByteBuffer bb = ByteBuffer.allocateDirect(vertexCapacity * 4).order(ByteOrder.nativeOrder());
            vertexBuffer = bb.asFloatBuffer();
        }

        if (indexBuffer == null || indexCapacity < reqIndices) {
            indexCapacity = Math.max(indexCapacity * 2, reqIndices + 512);
            ByteBuffer bb = ByteBuffer.allocateDirect(indexCapacity * 4).order(ByteOrder.nativeOrder());
            indexBuffer = bb.asIntBuffer();
        }
    }

    /**
     * Updates the tube GPU buffers directly from the given BranchingCosseratRod.
     */
    public void update(BranchingCosseratRod rod) {
        ensureCapacity(rod.segmentCount);

        boolean topologyChanged = (lastRodTopologyRevision != rod.topologyRevision
                || lastRadialSegments != radialSegments);

        if (topologyChanged) {
            updateTopology(rod);
        }
        updatePose(rod);
    }

    public void updateTopology(BranchingCosseratRod rod) {
        ensureCapacity(rod.segmentCount);
        indexBuffer.clear();
        isContinuousChain = continuousBuilder.analyzeLinearChain(rod);
        if (isContinuousChain) {
            activeTriangleCount = continuousBuilder.buildTopology(rod, radialSegments, indexBuffer);
        } else {
            activeTriangleCount = 0;
            int baseVertexIndex = 0;

            for (int s = 0; s < rod.segmentCount; s++) {
                if (!rod.segActive[s]) continue;

                int a = rod.segNodeA[s];
                int b = rod.segNodeB[s];
                if (!rod.nodeActive[a] || !rod.nodeActive[b]) continue;

                // Generate cylinder quads with outward-facing CCW triangle winding
                for (int k = 0; k < radialSegments; k++) {
                    int i0 = baseVertexIndex + k * 2;
                    int i1 = baseVertexIndex + k * 2 + 1;
                    int i2 = baseVertexIndex + (k + 1) * 2;
                    int i3 = baseVertexIndex + (k + 1) * 2 + 1;

                    // Tri 1: (i0, i2, i1) - Outward normal
                    indexBuffer.put(i0);
                    indexBuffer.put(i2);
                    indexBuffer.put(i1);

                    // Tri 2: (i2, i3, i1) - Outward normal
                    indexBuffer.put(i2);
                    indexBuffer.put(i3);
                    indexBuffer.put(i1);

                    activeTriangleCount += 2;
                }

                baseVertexIndex += (radialSegments + 1) * 2;
            }
        }

        indexBuffer.flip();
        lastRodTopologyRevision = rod.topologyRevision;
        lastRadialSegments = radialSegments;
        topologyRevision++;
    }

    public void updatePose(BranchingCosseratRod rod) {
        vertexBuffer.clear();
        if (isContinuousChain) {
            activeVertexCount = continuousBuilder.buildPose(rod, radialSegments, vertexBuffer, boundsScratch);
            minX = boundsScratch[0]; minY = boundsScratch[1]; minZ = boundsScratch[2];
            maxX = boundsScratch[3]; maxY = boundsScratch[4]; maxZ = boundsScratch[5];
            if (activeVertexCount == 0) {
                minX = minY = minZ = maxX = maxY = maxZ = 0.0;
            }
        } else {
            activeVertexCount = 0;
            minX = Double.POSITIVE_INFINITY; minY = Double.POSITIVE_INFINITY; minZ = Double.POSITIVE_INFINITY;
            maxX = Double.NEGATIVE_INFINITY; maxY = Double.NEGATIVE_INFINITY; maxZ = Double.NEGATIVE_INFINITY;

            for (int s = 0; s < rod.segmentCount; s++) {
                if (!rod.segActive[s]) continue;

                int a = rod.segNodeA[s];
                int b = rod.segNodeB[s];
                if (!rod.nodeActive[a] || !rod.nodeActive[b]) continue;

                double ax = rod.posX[a], ay = rod.posY[a], az = rod.posZ[a];
                double bx = rod.posX[b], by = rod.posY[b], bz = rod.posZ[b];
                double radius = rod.segRadius[s];

                // Segment tangent vector
                double tx = bx - ax, ty = by - ay, tz = bz - az;
                double tLen = Math.sqrt(tx * tx + ty * ty + tz * tz);
                if (tLen < 1e-12) continue;
                tx /= tLen; ty /= tLen; tz /= tLen;

                // Orthonormal basis (N, B) perpendicular to tangent via cross product with least-parallel cardinal axis
                double refX, refY, refZ;
                if (Math.abs(tx) <= Math.abs(ty) && Math.abs(tx) <= Math.abs(tz)) {
                    refX = 1; refY = 0; refZ = 0;
                } else if (Math.abs(ty) <= Math.abs(tz)) {
                    refX = 0; refY = 1; refZ = 0;
                } else {
                    refX = 0; refY = 0; refZ = 1;
                }

                double nx = ty * refZ - tz * refY;
                double ny = tz * refX - tx * refZ;
                double nz = tx * refY - ty * refX;
                double nLen = Math.sqrt(nx * nx + ny * ny + nz * nz);
                nx /= nLen; ny /= nLen; nz /= nLen;

                double bxN = ty * nz - tz * ny;
                double byN = tz * nx - tx * nz;
                double bzN = tx * ny - ty * nx;

                // Generate radial cylinder rings for node A and node B
                for (int k = 0; k <= radialSegments; k++) {
                    double frac = (double) k / radialSegments;
                    double angle = frac * 2.0 * Math.PI;
                    double cosA = Math.cos(angle);
                    double sinA = Math.sin(angle);

                    // Radial normal
                    double rx = cosA * nx + sinA * bxN;
                    double ry = cosA * ny + sinA * byN;
                    double rz = cosA * nz + sinA * bzN;

                    // Vertex at ring A
                    float vxA = (float) (ax + rx * radius);
                    float vyA = (float) (ay + ry * radius);
                    float vzA = (float) (az + rz * radius);
                    if (vxA < minX) minX = vxA; if (vxA > maxX) maxX = vxA;
                    if (vyA < minY) minY = vyA; if (vyA > maxY) maxY = vyA;
                    if (vzA < minZ) minZ = vzA; if (vzA > maxZ) maxZ = vzA;

                    vertexBuffer.put(vxA);
                    vertexBuffer.put(vyA);
                    vertexBuffer.put(vzA);
                    vertexBuffer.put((float) rx);
                    vertexBuffer.put((float) ry);
                    vertexBuffer.put((float) rz);
                    vertexBuffer.put((float) frac);
                    vertexBuffer.put(0.0f);

                    // Vertex at ring B
                    float vxB = (float) (bx + rx * radius);
                    float vyB = (float) (by + ry * radius);
                    float vzB = (float) (bz + rz * radius);
                    if (vxB < minX) minX = vxB; if (vxB > maxX) maxX = vxB;
                    if (vyB < minY) minY = vyB; if (vyB > maxY) maxY = vyB;
                    if (vzB < minZ) minZ = vzB; if (vzB > maxZ) maxZ = vzB;

                    vertexBuffer.put(vxB);
                    vertexBuffer.put(vyB);
                    vertexBuffer.put(vzB);
                    vertexBuffer.put((float) rx);
                    vertexBuffer.put((float) ry);
                    vertexBuffer.put((float) rz);
                    vertexBuffer.put((float) frac);
                    vertexBuffer.put(1.0f);

                    activeVertexCount += 2;
                }
            }

            if (activeVertexCount == 0) {
                minX = minY = minZ = maxX = maxY = maxZ = 0.0;
            }
        }

        vertexBuffer.flip();
        poseRevision++;
        revision++;
    }

    private final ContinuousTubeBuilder continuousBuilder = new ContinuousTubeBuilder();
    private boolean isContinuousChain = false;
    private final double[] boundsScratch = new double[6];

    public boolean isContinuousChain() { return isContinuousChain; }

    public FloatBuffer getVertexBuffer() {
        return vertexBuffer;
    }

    public IntBuffer getIndexBuffer() {
        return indexBuffer;
    }

    public int getIndexCount() {
        return activeTriangleCount * 3;
    }

    /**
     * Copies active tube triangle vertices into the destination array in unindexed interleaved format
     * [x, y, z, nx, ny, nz, u, v] per vertex (3 vertices per triangle).
     *
     * @param destination target array with capacity >= activeTriangleCount * 3 * FLOATS_PER_VERTEX
     * @return the number of floats written, or -1 if destination is insufficient
     */
    public int copyUnindexedVertices(float[] destination) {
        int reqFloats = activeTriangleCount * 3 * FLOATS_PER_VERTEX;
        if (destination == null || destination.length < reqFloats) {
            return -1;
        }
        int outIdx = 0;
        int triCount = activeTriangleCount;
        for (int t = 0; t < triCount; t++) {
            for (int vCorner = 0; vCorner < 3; vCorner++) {
                int vertIdx = indexBuffer.get(t * 3 + vCorner);
                int baseFloat = vertIdx * FLOATS_PER_VERTEX;
                for (int f = 0; f < FLOATS_PER_VERTEX; f++) {
                    destination[outIdx++] = vertexBuffer.get(baseFloat + f);
                }
            }
        }
        return reqFloats;
    }
}
