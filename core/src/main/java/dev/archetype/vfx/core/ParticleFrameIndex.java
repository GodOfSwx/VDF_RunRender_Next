package dev.archetype.vfx.core;

import java.util.Arrays;

/** Reusable particle identity index, independent of row order and platform particle objects. */
public final class ParticleFrameIndex {
    private final int capacity;
    private final int[] rows;
    private final String[] components;
    private final long[] spawns, visits;
    private final int mask;

    public ParticleFrameIndex(int capacity) {
        VdfLoader.require(capacity > 0 && capacity <= 1_048_576, "CORE_BUFFER_SIZE", "particleIndex.capacity",
                "Particle capacity must be between 1 and 1048576");
        this.capacity = capacity;
        int size = 1;
        while (size < capacity * 2) size <<= 1;
        rows = new int[size]; components = new String[size];
        spawns = new long[size]; visits = new long[size]; mask = size - 1;
        Arrays.fill(rows, -1);
    }

    /** Rebuild after changing the source frame. Null clears the index. */
    public void rebuild(CoreEffectInstance.ParticleFrameBuffer frame) { rebuildData(frame); }
    public void rebuildRenderFrame(ParticleRenderBuffer frame) { rebuildData(frame); }
    private void rebuildData(ParticleFrameData frame) {
        VdfLoader.require(frame == null || frame.count >= 0 && frame.count <= capacity,
                "CORE_BUFFER_SIZE", "particleIndex.frame", "Frame exceeds particle index capacity");
        Arrays.fill(rows, -1);
        Arrays.fill(components, null);
        if (frame == null) return;
        for (int row = 0; row < frame.count; row++) {
            String component = frame.componentIds[row];
            long spawn = frame.spawnIndices[row], visit = frame.phaseVisits[row];
            int slot = hash(component, spawn, visit) & mask;
            while (rows[slot] >= 0) slot = (slot + 1) & mask;
            components[slot] = component; spawns[slot] = spawn; visits[slot] = visit; rows[slot] = row;
        }
    }

    /** A reused spawn index in another component or phase visit is a different particle. */
    public int find(String component, long spawn, long visit) {
        if (component == null) return -1;
        int slot = hash(component, spawn, visit) & mask;
        while (rows[slot] >= 0) {
            if (components[slot].equals(component) && spawns[slot] == spawn && visits[slot] == visit) return rows[slot];
            slot = (slot + 1) & mask;
        }
        return -1;
    }

    private static int hash(String component, long spawn, long visit) {
        long value = spawn ^ Long.rotateLeft(visit, 23) ^ ((long) component.hashCode() * 0x9E3779B97F4A7C15L);
        value ^= value >>> 30; value *= 0xBF58476D1CE4E5B9L;
        value ^= value >>> 27; value *= 0x94D049BB133111EBL;
        value ^= value >>> 31;
        return (int) value;
    }
}
