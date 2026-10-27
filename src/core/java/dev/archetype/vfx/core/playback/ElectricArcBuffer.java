package dev.archetype.vfx.core.playback;

import java.util.Arrays;

/**
 * Reusable Structure-of-Arrays (SOA) buffer for deterministic ElectricArcField samples.
 * Designed to minimize heap allocation during steady-state generation and rendering passes (pending formal profiling).
 */
public final class ElectricArcBuffer {
    public int totalNodes;
    public int totalStrips;

    // Node coordinates and attributes
    public double[] x = new double[0];
    public double[] y = new double[0];
    public double[] z = new double[0];
    public double[] tx = new double[0];
    public double[] ty = new double[0];
    public double[] tz = new double[0];
    public double[] width = new double[0];
    public double[] alpha = new double[0];

    // Strip metadata (polylines)
    public int[] stripStartNode = new int[0];
    public int[] stripNodeCount = new int[0];
    public boolean[] isFork = new boolean[0];
    public int[] parentNodeIndex = new int[0]; // Junction node index on parent arc if fork, -1 if main arc

    // Reusable scratch for 3D vector calculations
    public final double[] scratchVec = new double[3];
    public final double[] scratchBasis = new double[9];

    public ElectricArcBuffer() {}

    public ElectricArcBuffer(int initialNodes, int initialStrips) {
        ensureCapacity(initialNodes, initialStrips);
    }

    public void ensureCapacity(int nodeCapacity, int stripCapacity) {
        if (x.length < nodeCapacity) {
            int newCap = Math.max(nodeCapacity, Math.max(16, x.length * 2));
            x = Arrays.copyOf(x, newCap);
            y = Arrays.copyOf(y, newCap);
            z = Arrays.copyOf(z, newCap);
            tx = Arrays.copyOf(tx, newCap);
            ty = Arrays.copyOf(ty, newCap);
            tz = Arrays.copyOf(tz, newCap);
            width = Arrays.copyOf(width, newCap);
            alpha = Arrays.copyOf(alpha, newCap);
        }
        if (stripStartNode.length < stripCapacity) {
            int newCap = Math.max(stripCapacity, Math.max(8, stripStartNode.length * 2));
            stripStartNode = Arrays.copyOf(stripStartNode, newCap);
            stripNodeCount = Arrays.copyOf(stripNodeCount, newCap);
            isFork = Arrays.copyOf(isFork, newCap);
            parentNodeIndex = Arrays.copyOf(parentNodeIndex, newCap);
        }
    }

    public void clear() {
        totalNodes = 0;
        totalStrips = 0;
    }
}
