package dev.vdfrunrender.render;

import java.util.HashMap;
import java.util.Map;

/** Slow diagnostic connectivity metrics for an unindexed triangle-list fluid mesh. */
public final class FluidSurfaceProbeGeometry {
    private static final int FLOATS_PER_VERTEX = 8;
    private static final double POSITION_QUANTIZATION = 10_000.0;

    private FluidSurfaceProbeGeometry() {}

    public record Connectivity(int components, double largestShare) {}

    /**
     * Returns the share of emitted triangles in the largest vertex-connected surface component.
     * Positions are quantized to 1e-4 world units to join duplicate interpolated edge vertices.
     */
    public static double largestConnectedShare(float[] vertices, int vertexCount) {
        return connectivity(vertices, vertexCount).largestShare();
    }

    public static Connectivity connectivity(float[] vertices, int vertexCount) {
        if (vertices == null) throw new IllegalArgumentException("Fluid mesh vertices are required");
        if (vertexCount < 0 || vertexCount % 3 != 0 || vertexCount * FLOATS_PER_VERTEX > vertices.length) {
            throw new IllegalArgumentException("Fluid mesh must be an eight-float-per-vertex triangle list");
        }
        int triangleCount = vertexCount / 3;
        if (triangleCount == 0) return new Connectivity(0, 0);

        int[] parents = new int[triangleCount];
        int[] sizes = new int[triangleCount];
        Map<VertexKey, Integer> owners = new HashMap<>(triangleCount * 2);
        for (int triangle = 0; triangle < triangleCount; triangle++) {
            parents[triangle] = triangle;
            sizes[triangle] = 1;
            for (int corner = 0; corner < 3; corner++) {
                int offset = (triangle * 3 + corner) * FLOATS_PER_VERTEX;
                VertexKey key = new VertexKey(Math.round(vertices[offset] * POSITION_QUANTIZATION),
                        Math.round(vertices[offset + 1] * POSITION_QUANTIZATION),
                        Math.round(vertices[offset + 2] * POSITION_QUANTIZATION));
                Integer previousOwner = owners.putIfAbsent(key, triangle);
                if (previousOwner != null) union(parents, sizes, triangle, previousOwner);
            }
        }

        int largest = 0, components = 0;
        for (int triangle = 0; triangle < triangleCount; triangle++) {
            if (find(parents, triangle) == triangle) {
                components++;
                largest = Math.max(largest, sizes[triangle]);
            }
        }
        return new Connectivity(components, largest / (double) triangleCount);
    }

    private record VertexKey(long x, long y, long z) {}

    private static int find(int[] parents, int triangle) {
        int root = triangle;
        while (parents[root] != root) root = parents[root];
        while (parents[triangle] != triangle) {
            int next = parents[triangle];
            parents[triangle] = root;
            triangle = next;
        }
        return root;
    }

    private static void union(int[] parents, int[] sizes, int first, int second) {
        int a = find(parents, first), b = find(parents, second);
        if (a == b) return;
        if (sizes[a] < sizes[b]) { int swap = a; a = b; b = swap; }
        parents[b] = a;
        sizes[a] += sizes[b];
    }
}
