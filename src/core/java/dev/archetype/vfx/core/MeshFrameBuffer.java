package dev.archetype.vfx.core;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.Objects;

import static dev.archetype.vfx.core.validation.JsonValidation.require;

/**
 * Reusable, double-buffered presentation contract for dynamic V2 meshes (cloth, tubular rods, etc.).
 * Pure Core storage decoupling simulation solvers from runtime render consumers.
 * All positions and bounds are in local simulation coordinates.
 */
public final class MeshFrameBuffer {
    public static final int MAX_MESH_COMPONENTS = 32;
    public static final int MAX_VERTICES_PER_COMPONENT = 4096;
    public static final int MAX_TRIANGLES_PER_COMPONENT = 8192;
    public static final int FLOATS_PER_VERTEX = 8; // x, y, z, nx, ny, nz, u, v

    /**
     * Discrete published mesh snapshot for a single physical component.
     */
    public static final class Entry {
        private String componentId = "";
        private long phaseVisit;
        private double poseTime;
        private long poseRevision;
        private long topologyRevision;
        private int activeVertexCount;
        private int activeTriangleCount;

        private FloatBuffer vertexBuffer;
        private IntBuffer indexBuffer;
        private int vertexCapacity;
        private int indexCapacity;

        private double minX, minY, minZ;
        private double maxX, maxY, maxZ;
        private boolean doubleSided;
        private boolean cull = true;

        public Entry() {
            this(256, 512);
        }

        public Entry(int initialVertices, int initialTriangles) {
            ensureCapacity(initialVertices, initialTriangles);
        }

        public void ensureCapacity(int reqVerts, int reqTris) {
            require(reqVerts >= 0 && reqVerts <= MAX_VERTICES_PER_COMPONENT,
                    "CORE_MESH_CAPACITY", "vertices", "Vertex count exceeds admission limit (4096)");
            require(reqTris >= 0 && reqTris <= MAX_TRIANGLES_PER_COMPONENT,
                    "CORE_MESH_CAPACITY", "triangles", "Triangle count exceeds admission limit (8192)");

            int reqVertFloats = reqVerts * FLOATS_PER_VERTEX;
            int reqIndices = reqTris * 3;

            if (vertexBuffer == null || vertexCapacity < reqVertFloats) {
                vertexCapacity = Math.max(vertexCapacity * 2, reqVertFloats + 256);
                ByteBuffer bb = ByteBuffer.allocateDirect(vertexCapacity * 4).order(ByteOrder.nativeOrder());
                vertexBuffer = bb.asFloatBuffer();
            }

            if (indexBuffer == null || indexCapacity < reqIndices) {
                indexCapacity = Math.max(indexCapacity * 2, reqIndices + 256);
                ByteBuffer bb = ByteBuffer.allocateDirect(indexCapacity * 4).order(ByteOrder.nativeOrder());
                indexBuffer = bb.asIntBuffer();
            }
        }

        public String componentId() { return componentId; }
        public long phaseVisit() { return phaseVisit; }
        public double poseTime() { return poseTime; }
        public long poseRevision() { return poseRevision; }
        public long topologyRevision() { return topologyRevision; }
        public int activeVertexCount() { return activeVertexCount; }
        public int activeTriangleCount() { return activeTriangleCount; }
        public FloatBuffer vertexBuffer() { return vertexBuffer; }
        public IntBuffer indexBuffer() { return indexBuffer; }
        public double minX() { return minX; }
        public double minY() { return minY; }
        public double minZ() { return minZ; }
        public double maxX() { return maxX; }
        public double maxY() { return maxY; }
        public double maxZ() { return maxZ; }
        public boolean doubleSided() { return doubleSided; }
        public boolean cull() { return cull; }

        /** Absolute read without modifying buffer position or limit. */
        public float getVertexFloat(int index) {
            return vertexBuffer.get(index);
        }

        /** Absolute read without modifying buffer position or limit. */
        public int getIndex(int index) {
            return indexBuffer.get(index);
        }

        public void setMetadata(String componentId, long phaseVisit, double poseTime,
                                long poseRevision, long topologyRevision,
                                int activeVertexCount, int activeTriangleCount,
                                double minX, double minY, double minZ,
                                double maxX, double maxY, double maxZ,
                                boolean doubleSided, boolean cull) {
            this.componentId = Objects.requireNonNull(componentId, "componentId");
            this.phaseVisit = phaseVisit;
            this.poseTime = poseTime;
            this.poseRevision = poseRevision;
            this.topologyRevision = topologyRevision;
            this.activeVertexCount = activeVertexCount;
            this.activeTriangleCount = activeTriangleCount;
            this.minX = minX;
            this.minY = minY;
            this.minZ = minZ;
            this.maxX = maxX;
            this.maxY = maxY;
            this.maxZ = maxZ;
            this.doubleSided = doubleSided;
            this.cull = cull;
        }

        public void writeVertices(FloatBuffer source, int floatCount) {
            ensureCapacity(floatCount / FLOATS_PER_VERTEX, activeTriangleCount);
            for (int i = 0; i < floatCount; i++) {
                vertexBuffer.put(i, source.get(i));
            }
        }

        public void writeVertices(float[] source, int floatCount) {
            ensureCapacity(floatCount / FLOATS_PER_VERTEX, activeTriangleCount);
            for (int i = 0; i < floatCount; i++) {
                vertexBuffer.put(i, source[i]);
            }
        }

        public void writeIndices(IntBuffer source, int indexCount) {
            ensureCapacity(activeVertexCount, indexCount / 3);
            for (int i = 0; i < indexCount; i++) {
                indexBuffer.put(i, source.get(i));
            }
        }

        public void writeIndices(int[] source, int indexCount) {
            ensureCapacity(activeVertexCount, indexCount / 3);
            for (int i = 0; i < indexCount; i++) {
                indexBuffer.put(i, source[i]);
            }
        }

        public void copyFrom(Entry other) {
            this.componentId = other.componentId;
            this.phaseVisit = other.phaseVisit;
            this.poseTime = other.poseTime;
            this.poseRevision = other.poseRevision;
            this.topologyRevision = other.topologyRevision;
            this.activeVertexCount = other.activeVertexCount;
            this.activeTriangleCount = other.activeTriangleCount;
            this.minX = other.minX;
            this.minY = other.minY;
            this.minZ = other.minZ;
            this.maxX = other.maxX;
            this.maxY = other.maxY;
            this.maxZ = other.maxZ;
            this.doubleSided = other.doubleSided;
            this.cull = other.cull;

            ensureCapacity(other.activeVertexCount, other.activeTriangleCount);
            int floatCount = other.activeVertexCount * FLOATS_PER_VERTEX;
            for (int i = 0; i < floatCount; i++) {
                this.vertexBuffer.put(i, other.vertexBuffer.get(i));
            }
            int indexCount = other.activeTriangleCount * 3;
            for (int i = 0; i < indexCount; i++) {
                this.indexBuffer.put(i, other.indexBuffer.get(i));
            }
        }

        public void clear() {
            componentId = "";
            phaseVisit = 0;
            poseTime = 0.0;
            poseRevision = 0;
            topologyRevision = 0;
            activeVertexCount = 0;
            activeTriangleCount = 0;
            minX = minY = minZ = maxX = maxY = maxZ = 0.0;
            doubleSided = false;
            cull = true;
        }
    }

    public int count;
    public double effectTime;
    private final Entry[] entries;

    public MeshFrameBuffer() {
        this(MAX_MESH_COMPONENTS);
    }

    public MeshFrameBuffer(int capacity) {
        require(capacity >= 0 && capacity <= MAX_MESH_COMPONENTS,
                "CORE_MESH_FRAME", "capacity", "Capacity must be within [0, 32]");
        this.entries = new Entry[capacity];
        for (int i = 0; i < capacity; i++) {
            this.entries[i] = new Entry();
        }
    }

    public MeshFrameBuffer(Model.Definition definition) {
        Objects.requireNonNull(definition, "definition");
        int meshCount = 0;
        for (var c : definition.components().values()) {
            var geom = definition.geometries().get(c.geometry());
            if (geom != null && (geom.spec() instanceof Model.ClothGeometry || geom.spec() instanceof Model.RodGeometry)) {
                meshCount++;
            }
        }
        require(meshCount <= MAX_MESH_COMPONENTS, "CORE_MESH_FRAME", "meshCount", "Mesh component limit (32) exceeded");
        int cap = Math.max(1, meshCount);
        this.entries = new Entry[cap];
        for (int i = 0; i < cap; i++) {
            this.entries[i] = new Entry();
        }
    }

    public int count() { return count; }

    /**
     * Number of mesh entries this buffer reserved, between 1 and 32.
     *
     * <p>Exposed so callers and tests can see the allocation decision: a buffer sized to a
     * definition's mesh component count reserves that many entries instead of the maximum 32, and
     * each entry costs 16 KiB of direct memory once its arrays are allocated.
     */
    public int capacity() { return entries.length; }

    public Entry entry(int index) {
        if (index < 0 || index >= count) {
            throw new IndexOutOfBoundsException("Mesh entry index " + index + " out of bounds [0, " + count + ")");
        }
        return entries[index];
    }

    public Entry find(String componentId) {
        if (componentId == null) return null;
        for (int i = 0; i < count; i++) {
            if (componentId.equals(entries[i].componentId)) return entries[i];
        }
        return null;
    }

    public Entry getOrCreate(String componentId) {
        Objects.requireNonNull(componentId, "componentId");
        for (int i = 0; i < count; i++) {
            if (componentId.equals(entries[i].componentId)) return entries[i];
        }
        require(count < entries.length, "CORE_MESH_FRAME", "capacity", "MeshFrameBuffer entry capacity exceeded");
        Entry entry = entries[count++];
        entry.clear();
        entry.componentId = componentId;
        return entry;
    }

    public void clear() {
        for (int i = 0; i < count; i++) {
            entries[i].clear();
        }
        count = 0;
        effectTime = 0.0;
    }

    public void copyFrom(MeshFrameBuffer source) {
        Objects.requireNonNull(source, "source");
        require(source.count <= this.entries.length,
                "CORE_MESH_FRAME", "capacity", "Destination buffer cannot hold source entries");
        this.count = source.count;
        this.effectTime = source.effectTime;
        for (int i = 0; i < source.count; i++) {
            this.entries[i].copyFrom(source.entries[i]);
        }
    }

    public boolean isEmpty() {
        return count == 0;
    }
}
