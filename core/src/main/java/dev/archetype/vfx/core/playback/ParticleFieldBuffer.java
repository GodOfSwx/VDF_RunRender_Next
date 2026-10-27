package dev.archetype.vfx.core.playback;

import java.util.Arrays;

/**
 * Reusable Structure-of-Arrays (SOA) buffer for deterministic ParticleField samples.
 * Prevents heap allocation during steady-state sampling and rendering passes.
 */
public final class ParticleFieldBuffer {
    public int count;
    public double[] x = new double[0];
    public double[] y = new double[0];
    public double[] z = new double[0];
    public double[] size = new double[0];
    public double[] r = new double[0];
    public double[] g = new double[0];
    public double[] b = new double[0];
    public double[] alpha = new double[0];
    public int[] tierIndex = new int[0];

    // Reusable scratch for Hamilton tier allocation (max 16 tiers per schema)
    public final int[] tierAlloc = new int[16];
    public final double[] tierRemainders = new double[16];
    public final int[] tierOrder = new int[16];
    // Reusable scratch for 3D projections (zero-allocation)
    public final double[] scratchXyz = new double[3];

    public ParticleFieldBuffer() {}

    public ParticleFieldBuffer(int initialCapacity) {
        ensureCapacity(initialCapacity);
    }

    public void ensureCapacity(int capacity) {
        if (x.length >= capacity) return;
        int newCap = Math.max(capacity, Math.max(16, x.length * 2));
        x = Arrays.copyOf(x, newCap);
        y = Arrays.copyOf(y, newCap);
        z = Arrays.copyOf(z, newCap);
        size = Arrays.copyOf(size, newCap);
        r = Arrays.copyOf(r, newCap);
        g = Arrays.copyOf(g, newCap);
        b = Arrays.copyOf(b, newCap);
        alpha = Arrays.copyOf(alpha, newCap);
        tierIndex = Arrays.copyOf(tierIndex, newCap);
    }

    public void clear() {
        count = 0;
    }
}
