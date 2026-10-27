package dev.archetype.vfx.core.v2.render;

import dev.archetype.vfx.core.v2.topology.HalfEdgeMesh;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.Arrays;

/**
 * High-performance GPU Render Buffer Adapter for dynamic V2 meshes.
 * Interleaves [Position(3), Normal(3), UV(2)] into native direct buffers for zero-copy
 * OpenGL/Vulkan/Direct3D draw calls. Supports compact re-indexing and double-sided fabric rendering.
 */
public final class DynamicMeshRenderBuffer {
    public static final int FLOATS_PER_VERTEX = 8; // pos(3) + normal(3) + uv(2)

    private FloatBuffer vertexBuffer;
    private IntBuffer indexBuffer;

    private int vertexCapacity;
    private int indexCapacity;

    public int activeVertexCount;
    public int activeTriangleCount;

    public boolean doubleSided = false;
    private boolean lastDoubleSided;
    private long revision;
    private long poseRevision;
    private long topologyRevision;
    public long poseRevision() { return poseRevision; }
    public long topologyRevision() { return topologyRevision; }
    public long revision() { return revision; }

    private long lastMeshTopologyRevision = -1;
    private int lastVertexCount = -1;
    private int lastFaceCount = -1;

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

    // Temporary scratch arrays
    private int[] reindexMap = new int[256];
    private int[] sourceVertices = new int[256];
    private boolean stableVertexMapping;
    private double[] normalX = new double[256];
    private double[] normalY = new double[256];
    private double[] normalZ = new double[256];

    public DynamicMeshRenderBuffer(int initialVertices, int initialTriangles) {
        ensureCapacity(initialVertices, initialTriangles);
    }

    private void ensureCapacity(int reqVerts, int reqTris) {
        int mult = doubleSided ? 2 : 1;
        int reqVertFloats = reqVerts * mult * FLOATS_PER_VERTEX;
        int reqIndices = reqTris * mult * 3;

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

        if (reindexMap.length < reqVerts) {
            int newCap = reqVerts + 256;
            reindexMap = new int[newCap];
            sourceVertices = new int[newCap];
            normalX = new double[newCap];
            normalY = new double[newCap];
            normalZ = new double[newCap];
        }
    }

    /**
     * Updates the GPU buffers directly from the given HalfEdgeMesh.
     * Computes surface normals, re-indexes active geometry compactly, and generates
     * interleaved vertex attributes.
     */
    /**
     * Updates the GPU buffers directly from the given HalfEdgeMesh.
     * Computes surface normals, re-indexes active geometry compactly, and generates
     * interleaved vertex attributes.
     */
    public void update(HalfEdgeMesh mesh) {
        stableVertexMapping = true;
        ensureCapacity(Math.max(mesh.vertexCount, mesh.capacityVertices()), Math.max(mesh.faceCount, mesh.capacityFaces()));

        boolean topologyChanged = (lastMeshTopologyRevision != mesh.topologyRevision
                || lastVertexCount != mesh.vertexCount
                || lastFaceCount != mesh.faceCount
                || lastDoubleSided != doubleSided);

        if (topologyChanged) {
            updateTopology(mesh);
        }
        updatePose(mesh);
    }

    public void updateTopology(HalfEdgeMesh mesh) {
        ensureCapacity(Math.max(mesh.vertexCount, mesh.capacityVertices()), Math.max(mesh.faceCount, mesh.capacityFaces()));

        // 1. Build compact re-index map for active vertices used by active faces
        Arrays.fill(reindexMap, 0, mesh.vertexCount, -1);
        for (int f = 0; f < mesh.faceCount; f++) {
            if (!mesh.faceActive[f]) continue;
            int e0 = mesh.faceHalfEdge[f];
            int e1 = mesh.edgeNext[e0];
            int e2 = mesh.edgeNext[e1];

            int v0 = mesh.edgeOrigin[e0];
            int v1 = mesh.edgeOrigin[e1];
            int v2 = mesh.edgeOrigin[e2];

            if (mesh.vertexActive[v0]) reindexMap[v0] = -2;
            if (mesh.vertexActive[v1]) reindexMap[v1] = -2;
            if (mesh.vertexActive[v2]) reindexMap[v2] = -2;
        }

        activeVertexCount = 0;
        for (int v = 0; v < mesh.vertexCount; v++) {
            if (reindexMap[v] == -2) {
                reindexMap[v] = activeVertexCount;
                sourceVertices[activeVertexCount++] = v;
            }
        }

        activeTriangleCount = 0;
        indexBuffer.clear();

        for (int f = 0; f < mesh.faceCount; f++) {
            if (!mesh.faceActive[f]) continue;

            int e0 = mesh.faceHalfEdge[f];
            int e1 = mesh.edgeNext[e0];
            int e2 = mesh.edgeNext[e1];

            int v0 = mesh.edgeOrigin[e0];
            int v1 = mesh.edgeOrigin[e1];
            int v2 = mesh.edgeOrigin[e2];

            int i0 = reindexMap[v0];
            int i1 = reindexMap[v1];
            int i2 = reindexMap[v2];
            if (i0 < 0 || i1 < 0 || i2 < 0) continue;

            // Front face indices
            indexBuffer.put(i0);
            indexBuffer.put(i1);
            indexBuffer.put(i2);
            activeTriangleCount++;
        }

        // Double-sided back faces (if enabled)
        if (doubleSided && activeTriangleCount > 0) {
            int backOffset = activeVertexCount;
            int frontTris = activeTriangleCount;
            for (int t = 0; t < frontTris; t++) {
                int i0 = indexBuffer.get(t * 3);
                int i1 = indexBuffer.get(t * 3 + 1);
                int i2 = indexBuffer.get(t * 3 + 2);

                indexBuffer.put(i0 + backOffset);
                indexBuffer.put(i2 + backOffset);
                indexBuffer.put(i1 + backOffset);
                activeTriangleCount++;
            }
            activeVertexCount += backOffset;
        }

        indexBuffer.flip();
        lastMeshTopologyRevision = mesh.topologyRevision;
        lastVertexCount = mesh.vertexCount;
        lastFaceCount = mesh.faceCount;
        lastDoubleSided = doubleSided;
        topologyRevision++;
    }

    public void updatePose(HalfEdgeMesh mesh) {
        int frontCount = doubleSided ? activeVertexCount / 2 : activeVertexCount;

        // 1. Accumulate smooth vertex normals across active triangles
        Arrays.fill(normalX, 0, frontCount, 0.0);
        Arrays.fill(normalY, 0, frontCount, 0.0);
        Arrays.fill(normalZ, 0, frontCount, 0.0);

        for (int f = 0; f < mesh.faceCount; f++) {
            if (!mesh.faceActive[f]) continue;

            int e0 = mesh.faceHalfEdge[f];
            int e1 = mesh.edgeNext[e0];
            int e2 = mesh.edgeNext[e1];

            int v0 = mesh.edgeOrigin[e0];
            int v1 = mesh.edgeOrigin[e1];
            int v2 = mesh.edgeOrigin[e2];

            int i0 = reindexMap[v0];
            int i1 = reindexMap[v1];
            int i2 = reindexMap[v2];
            if (i0 < 0 || i1 < 0 || i2 < 0) continue;

            // Face normal
            double ax = mesh.posX[v1] - mesh.posX[v0], ay = mesh.posY[v1] - mesh.posY[v0], az = mesh.posZ[v1] - mesh.posZ[v0];
            double bx = mesh.posX[v2] - mesh.posX[v0], by = mesh.posY[v2] - mesh.posY[v0], bz = mesh.posZ[v2] - mesh.posZ[v0];
            double fnx = ay * bz - az * by;
            double fny = az * bx - ax * bz;
            double fnz = ax * by - ay * bx;

            normalX[i0] += fnx; normalY[i0] += fny; normalZ[i0] += fnz;
            normalX[i1] += fnx; normalY[i1] += fny; normalZ[i1] += fnz;
            normalX[i2] += fnx; normalY[i2] += fny; normalZ[i2] += fnz;
        }

        // 2. Write interleaved vertices: [pos(3), normal(3), uv(2)] and calculate local bounds
        minX = Double.POSITIVE_INFINITY; minY = Double.POSITIVE_INFINITY; minZ = Double.POSITIVE_INFINITY;
        maxX = Double.NEGATIVE_INFINITY; maxY = Double.NEGATIVE_INFINITY; maxZ = Double.NEGATIVE_INFINITY;

        vertexBuffer.clear();
        for (int v = 0; v < mesh.vertexCount; v++) {
            int idx = reindexMap[v];
            if (idx < 0) continue;

            double px = mesh.posX[v], py = mesh.posY[v], pz = mesh.posZ[v];
            if (px < minX) minX = px; if (px > maxX) maxX = px;
            if (py < minY) minY = py; if (py > maxY) maxY = py;
            if (pz < minZ) minZ = pz; if (pz > maxZ) maxZ = pz;

            double nx = normalX[idx], ny = normalY[idx], nz = normalZ[idx];
            double nLen = Math.sqrt(nx * nx + ny * ny + nz * nz);
            if (nLen > 1e-12) {
                nx /= nLen; ny /= nLen; nz /= nLen;
            } else {
                nx = 0; ny = 1; nz = 0;
            }

            vertexBuffer.put((float) px);
            vertexBuffer.put((float) py);
            vertexBuffer.put((float) pz);
            vertexBuffer.put((float) nx);
            vertexBuffer.put((float) ny);
            vertexBuffer.put((float) nz);
            vertexBuffer.put(mesh.u[v]);
            vertexBuffer.put(mesh.v[v]);
        }

        if (frontCount == 0) {
            minX = minY = minZ = maxX = maxY = maxZ = 0.0;
        }

        // 3. Double-sided back faces (if enabled)
        if (doubleSided && activeTriangleCount > 0) {
            for (int v = 0; v < mesh.vertexCount; v++) {
                int idx = reindexMap[v];
                if (idx < 0) continue;
                double nx = -normalX[idx], ny = -normalY[idx], nz = -normalZ[idx];
                double nLen = Math.sqrt(nx * nx + ny * ny + nz * nz);
                if (nLen > 1e-12) {
                    nx /= nLen; ny /= nLen; nz /= nLen;
                } else {
                    nx = 0; ny = -1; nz = 0;
                }

                vertexBuffer.put((float) mesh.posX[v]);
                vertexBuffer.put((float) mesh.posY[v]);
                vertexBuffer.put((float) mesh.posZ[v]);
                vertexBuffer.put((float) nx);
                vertexBuffer.put((float) ny);
                vertexBuffer.put((float) nz);
                vertexBuffer.put(mesh.u[v]);
                vertexBuffer.put(mesh.v[v]);
            }
        }

        vertexBuffer.flip();
        poseRevision++;
        revision++;
    }

    /**
     * Updates the GPU buffers directly from raw interleaved vertex attribute arrays and indices.
     * Interleaves [Position(3), Normal(3), UV(2)] into the direct vertex buffer. Zero heap allocation.
     */
    public void updateRaw(float[] positions, float[] normals, float[] uvs, int vertCount, int[] indices, int idxCount) {
        stableVertexMapping = false;
        ensureCapacity(vertCount, idxCount / 3);
        vertexBuffer.clear();
        indexBuffer.clear();

        minX = Double.POSITIVE_INFINITY; minY = Double.POSITIVE_INFINITY; minZ = Double.POSITIVE_INFINITY;
        maxX = Double.NEGATIVE_INFINITY; maxY = Double.NEGATIVE_INFINITY; maxZ = Double.NEGATIVE_INFINITY;

        for (int v = 0; v < vertCount; v++) {
            int p3 = v * 3;
            float px = positions[p3], py = positions[p3 + 1], pz = positions[p3 + 2];
            if (px < minX) minX = px; if (px > maxX) maxX = px;
            if (py < minY) minY = py; if (py > maxY) maxY = py;
            if (pz < minZ) minZ = pz; if (pz > maxZ) maxZ = pz;

            vertexBuffer.put(px);
            vertexBuffer.put(py);
            vertexBuffer.put(pz);
            vertexBuffer.put(normals[p3]);
            vertexBuffer.put(normals[p3 + 1]);
            vertexBuffer.put(normals[p3 + 2]);
            int u2 = v * 2;
            vertexBuffer.put(uvs[u2]);
            vertexBuffer.put(uvs[u2 + 1]);
        }
        if (vertCount == 0) {
            minX = minY = minZ = maxX = maxY = maxZ = 0.0;
        }

        for (int i = 0; i < idxCount; i++) {
            indexBuffer.put(indices[i]);
        }

        activeVertexCount = vertCount;
        activeTriangleCount = idxCount / 3;

        vertexBuffer.flip();
        indexBuffer.flip();
        poseRevision++;
        topologyRevision++;
    }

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
     * Copies active triangle vertices into the destination array in unindexed interleaved format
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

    /** Tick-boundary history indexed by stable mesh vertex IDs, not compact triangle order. */
    public void captureVertexHistory(HalfEdgeMesh mesh, double[] history, boolean[] present) {
        if (!stableVertexMapping) throw new IllegalStateException("History requires a mesh update with stable vertex IDs");
        if (history.length < mesh.vertexCount * 6 || present.length < mesh.vertexCount)
            throw new IllegalArgumentException("Vertex history capacity is too small");
        Arrays.fill(present, false);
        for (int v = 0; v < mesh.vertexCount; v++) {
            int index = reindexMap[v];
            if (index < 0 || !mesh.vertexActive[v]) continue;
            present[v] = true;
            int h = v * 6, p = index * FLOATS_PER_VERTEX;
            history[h] = mesh.posX[v]; history[h+1] = mesh.posY[v]; history[h+2] = mesh.posZ[v];
            history[h+3] = vertexBuffer.get(p+3); history[h+4] = vertexBuffer.get(p+4); history[h+5] = vertexBuffer.get(p+5);
        }
    }

    /** Read-only presentation copy. Newly created vertex IDs use their current pose. */
    public int copyUnindexedVerticesInterpolated(double[] history, boolean[] present, double fraction, float[] destination) {
        if (!Double.isFinite(fraction)) throw new IllegalArgumentException("Finite interpolation fraction required");
        if (!stableVertexMapping) return copyUnindexedVertices(destination);
        if (history.length / 6 < present.length) throw new IllegalArgumentException("History must contain six values per vertex ID");
        int required = activeTriangleCount * 3 * FLOATS_PER_VERTEX;
        if (destination == null || destination.length < required) return -1;
        double t = Math.clamp(fraction, 0, 1);
        int frontCount = doubleSided ? activeVertexCount / 2 : activeVertexCount;
        for (int corner = 0; corner < activeTriangleCount * 3; corner++) {
            int index = indexBuffer.get(corner), source = sourceVertices[index % frontCount];
            int p = index * FLOATS_PER_VERTEX, o = corner * FLOATS_PER_VERTEX, h = source * 6;
            boolean blend = source < present.length && present[source];
            double f = blend ? t : 1;
            for (int axis = 0; axis < 3; axis++) {
                double current = vertexBuffer.get(p+axis);
                destination[o+axis] = (float)(f == 1 ? current : history[h+axis] + (current-history[h+axis])*f);
            }
            double sign = index < frontCount ? 1 : -1;
            double nx=vertexBuffer.get(p+3), ny=vertexBuffer.get(p+4), nz=vertexBuffer.get(p+5);
            if (f < 1) {
                nx=history[h+3]*sign+(nx-history[h+3]*sign)*f;
                ny=history[h+4]*sign+(ny-history[h+4]*sign)*f;
                nz=history[h+5]*sign+(nz-history[h+5]*sign)*f;
            }
            double length=Math.hypot(Math.hypot(nx,ny),nz);
            if(length<1e-12){nx=vertexBuffer.get(p+3);ny=vertexBuffer.get(p+4);nz=vertexBuffer.get(p+5);length=Math.hypot(Math.hypot(nx,ny),nz);}
            if(length<1e-12){nx=0;ny=sign;nz=0;length=1;}
            destination[o+3]=(float)(nx/length);destination[o+4]=(float)(ny/length);destination[o+5]=(float)(nz/length);
            destination[o+6]=vertexBuffer.get(p+6);destination[o+7]=vertexBuffer.get(p+7);
        }
        return required;
    }
}
