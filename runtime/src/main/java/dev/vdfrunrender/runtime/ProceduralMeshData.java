package dev.vdfrunrender.runtime;

import dev.archetype.vfx.core.Bounds3;
import dev.archetype.vfx.core.ConformingTetrahedronMesher;

import java.util.Arrays;
import java.util.Objects;

/**
 * G6-E/F Phase 2: Immutable procedural mesh payload.
 *
 * Internal vertex array is defensively copied on construction and never directly exposed.
 * Accessors provide read-only scalar views for position, normal, UV, and local AABB bounds.
 */
public final class ProceduralMeshData {

    private final float[] vertices; // 8 floats per vertex: x, y, z, nx, ny, nz, u, v
    private final int vertexCount;
    private final int triangleCount;
    private final double minX, minY, minZ;
    private final double maxX, maxY, maxZ;

    public ProceduralMeshData(float[] vertices, int triangleCount, Bounds3 bounds) {
        Objects.requireNonNull(vertices, "vertices");
        Objects.requireNonNull(bounds, "bounds");
        if (triangleCount < 0) {
            throw new IllegalArgumentException("Triangle count cannot be negative: " + triangleCount);
        }
        int expectedFloats = triangleCount * 3 * ConformingTetrahedronMesher.FLOATS_PER_VERTEX;
        if (vertices.length < expectedFloats) {
            throw new IllegalArgumentException("Vertex array length " + vertices.length + " is smaller than required " + expectedFloats);
        }
        this.vertices = Arrays.copyOf(vertices, expectedFloats);
        this.triangleCount = triangleCount;
        this.vertexCount = triangleCount * 3;
        this.minX = bounds.minX;
        this.minY = bounds.minY;
        this.minZ = bounds.minZ;
        this.maxX = bounds.maxX;
        this.maxY = bounds.maxY;
        this.maxZ = bounds.maxZ;
    }

    public static ProceduralMeshData fromMeshResult(ConformingTetrahedronMesher.MeshResult result) {
        Objects.requireNonNull(result, "result");
        return new ProceduralMeshData(result.vertices, result.triangleCount, result.bounds);
    }

    /**
     * Fixture payload for testing: produces a sequence of unit triangles along the X-axis.
     */
    public static ProceduralMeshData fixtureMesh(int triangles) {
        if (triangles < 0) throw new IllegalArgumentException("triangles cannot be negative");
        float[] v = new float[triangles * 3 * ConformingTetrahedronMesher.FLOATS_PER_VERTEX];
        Bounds3 bounds = new Bounds3();
        for (int t = 0; t < triangles; t++) {
            float x0 = t;
            float x1 = t + 1.0f;
            int base = t * 3 * ConformingTetrahedronMesher.FLOATS_PER_VERTEX;

            // Vertex 0: (x0, 0, 0)
            v[base] = x0; v[base + 1] = 0; v[base + 2] = 0;
            v[base + 3] = 0; v[base + 4] = 0; v[base + 5] = 1.0f; // Normal Z+

            // Vertex 1: (x1, 0, 0)
            v[base + 8] = x1; v[base + 9] = 0; v[base + 10] = 0;
            v[base + 11] = 0; v[base + 12] = 0; v[base + 13] = 1.0f;

            // Vertex 2: (x0, 1, 0)
            v[base + 16] = x0; v[base + 17] = 1; v[base + 18] = 0;
            v[base + 19] = 0; v[base + 20] = 0; v[base + 21] = 1.0f;

            bounds.include(x0, 0, 0);
            bounds.include(x1, 0, 0);
            bounds.include(x0, 1, 0);
        }
        return new ProceduralMeshData(v, triangles, bounds);
    }

    public int triangleCount() {
        return triangleCount;
    }

    public int vertexCount() {
        return vertexCount;
    }

    public float positionX(int triangleIndex, int corner) {
        return vertices[(triangleIndex * 3 + corner) * ConformingTetrahedronMesher.FLOATS_PER_VERTEX];
    }

    public float positionY(int triangleIndex, int corner) {
        return vertices[(triangleIndex * 3 + corner) * ConformingTetrahedronMesher.FLOATS_PER_VERTEX + 1];
    }

    public float positionZ(int triangleIndex, int corner) {
        return vertices[(triangleIndex * 3 + corner) * ConformingTetrahedronMesher.FLOATS_PER_VERTEX + 2];
    }

    public float normalX(int triangleIndex, int corner) {
        return vertices[(triangleIndex * 3 + corner) * ConformingTetrahedronMesher.FLOATS_PER_VERTEX + 3];
    }

    public float normalY(int triangleIndex, int corner) {
        return vertices[(triangleIndex * 3 + corner) * ConformingTetrahedronMesher.FLOATS_PER_VERTEX + 4];
    }

    public float normalZ(int triangleIndex, int corner) {
        return vertices[(triangleIndex * 3 + corner) * ConformingTetrahedronMesher.FLOATS_PER_VERTEX + 5];
    }

    public float u(int triangleIndex, int corner) {
        return vertices[(triangleIndex * 3 + corner) * ConformingTetrahedronMesher.FLOATS_PER_VERTEX + 6];
    }

    public float v(int triangleIndex, int corner) {
        return vertices[(triangleIndex * 3 + corner) * ConformingTetrahedronMesher.FLOATS_PER_VERTEX + 7];
    }

    public double minX() { return minX; }
    public double minY() { return minY; }
    public double minZ() { return minZ; }
    public double maxX() { return maxX; }
    public double maxY() { return maxY; }
    public double maxZ() { return maxZ; }

    /**
     * Byte size of the raw vertex data float array.
     * Does not represent the total JVM object header and reference heap footprint.
     */
    public long byteSize() {
        return (long) vertices.length * Float.BYTES;
    }
}
