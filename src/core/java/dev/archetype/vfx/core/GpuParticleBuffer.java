package dev.archetype.vfx.core;

/**
 * High-performance Structure-of-Arrays (SoA) particle pool.
 * Pre-allocates flat primitive arrays up to a fixed upper capacity (default 65,536).
 * Performs O(1) swap-back removals and zero-heap allocation during active particle simulation.
 */
public class GpuParticleBuffer {

    public static final int DEFAULT_MAX_CAPACITY = 65536;

    public final int capacity;
    public int aliveCount;

    // Spatial & Kinematics (flat SoA)
    public final float[] posX;
    public final float[] posY;
    public final float[] posZ;
    public final float[] previousPosX;
    public final float[] previousPosY;
    public final float[] previousPosZ;
    public final float[] velX;
    public final float[] velY;
    public final float[] velZ;

    // Age & Lifetime
    public final float[] age;
    public final float[] previousAge;
    public final float[] lifetime;

    // Visual attributes evaluated from LUTs
    public final float[] size;
    public final float[] baseSize;
    public final float[] colorR;
    public final float[] colorG;
    public final float[] colorB;
    public final float[] colorA;
    public final float[] baseAlpha;
    public final float[] flipbookPosition;

    // Deterministic random seed and orientation per particle
    public final long[] seed;
    public final long[] spawnIndices;
    public final long[] phaseVisits;
    public final float[] rotation;
    public final int[] flowRoute;
    public final long[] flowBranchCount;

    public GpuParticleBuffer() {
        this(DEFAULT_MAX_CAPACITY);
    }

    public GpuParticleBuffer(int capacity) {
        if (capacity < 1 || capacity > DEFAULT_MAX_CAPACITY) {
            throw new IllegalArgumentException("Particle buffer capacity must be within [1, "
                    + DEFAULT_MAX_CAPACITY + "]");
        }
        this.capacity = capacity;
        this.aliveCount = 0;

        this.posX = new float[this.capacity];
        this.posY = new float[this.capacity];
        this.posZ = new float[this.capacity];
        this.previousPosX = new float[this.capacity];
        this.previousPosY = new float[this.capacity];
        this.previousPosZ = new float[this.capacity];
        this.velX = new float[this.capacity];
        this.velY = new float[this.capacity];
        this.velZ = new float[this.capacity];

        this.age = new float[this.capacity];
        this.previousAge = new float[this.capacity];
        this.lifetime = new float[this.capacity];

        this.size = new float[this.capacity];
        this.baseSize = new float[this.capacity];
        this.colorR = new float[this.capacity];
        this.colorG = new float[this.capacity];
        this.colorB = new float[this.capacity];
        this.colorA = new float[this.capacity];
        this.baseAlpha = new float[this.capacity];
        this.flipbookPosition = new float[this.capacity];

        this.seed = new long[this.capacity];
        this.spawnIndices = new long[this.capacity];
        this.phaseVisits = new long[this.capacity];
        this.rotation = new float[this.capacity];
        this.flowRoute=new int[this.capacity];this.flowBranchCount=new long[this.capacity];
    }

    /**
     * Spawns a particle into the pool with explicit lifecycle identity metadata.
     *
     * @return index of newly spawned particle, or -1 if the pool is full.
     */
    public int spawn(
            float x, float y, float z,
            float vx, float vy, float vz,
            float pLifetime, float pBaseSize,
            float r, float g, float b, float initialColorA, float baseAlpha,
            long pSeed,
            long spawnIndex, long phaseVisit
    ) {
        if (this.aliveCount >= this.capacity) {
            return -1;
        }

        int idx = this.aliveCount++;
        this.posX[idx] = x;
        this.posY[idx] = y;
        this.posZ[idx] = z;
        this.previousPosX[idx] = x;
        this.previousPosY[idx] = y;
        this.previousPosZ[idx] = z;

        this.velX[idx] = vx;
        this.velY[idx] = vy;
        this.velZ[idx] = vz;

        this.age[idx] = 0.0f;
        this.previousAge[idx] = 0.0f;
        this.lifetime[idx] = Math.max(0.001f, pLifetime);

        this.baseSize[idx] = pBaseSize;
        this.size[idx] = pBaseSize;

        this.colorR[idx] = r;
        this.colorG[idx] = g;
        this.colorB[idx] = b;
        this.colorA[idx] = initialColorA;
        this.baseAlpha[idx] = baseAlpha;

        this.seed[idx] = pSeed;
        this.spawnIndices[idx] = spawnIndex;
        this.phaseVisits[idx] = phaseVisit;
        this.flowRoute[idx]=-1;this.flowBranchCount[idx]=0;
        this.rotation[idx] = (float) (((pSeed & 0xFFFF) / 65535.0) * Math.PI * 2.0);
        return idx;
    }

    /**
     * Spawns a particle into the pool (legacy overload defaulting metadata to 0).
     *
     * @return index of newly spawned particle, or -1 if the pool is full.
     */
    public int spawn(
            float x, float y, float z,
            float vx, float vy, float vz,
            float pLifetime, float pBaseSize,
            float r, float g, float b, float initialColorA, float baseAlpha,
            long pSeed
    ) {
        return spawn(x, y, z, vx, vy, vz, pLifetime, pBaseSize, r, g, b, initialColorA, baseAlpha, pSeed, 0L, 0L);
    }

    public int spawn(
            float x, float y, float z,
            float vx, float vy, float vz,
            float pLifetime, float pBaseSize,
            float r, float g, float b, float a,
            long pSeed
    ) {
        return spawn(x, y, z, vx, vy, vz, pLifetime, pBaseSize, r, g, b, a, 1.0f, pSeed);
    }

    /**
     * Removes particle at index in O(1) time by swapping the last alive particle into this slot.
     */
    public void remove(int index) {
        if (index < 0 || index >= this.aliveCount) {
            return;
        }
        int last = --this.aliveCount;
        if (index != last) {
            this.posX[index] = this.posX[last];
            this.posY[index] = this.posY[last];
            this.posZ[index] = this.posZ[last];
            this.previousPosX[index] = this.previousPosX[last];
            this.previousPosY[index] = this.previousPosY[last];
            this.previousPosZ[index] = this.previousPosZ[last];

            this.velX[index] = this.velX[last];
            this.velY[index] = this.velY[last];
            this.velZ[index] = this.velZ[last];

            this.age[index] = this.age[last];
            this.previousAge[index] = this.previousAge[last];
            this.lifetime[index] = this.lifetime[last];

            this.baseSize[index] = this.baseSize[last];
            this.size[index] = this.size[last];

            this.colorR[index] = this.colorR[last];
            this.colorG[index] = this.colorG[last];
            this.colorB[index] = this.colorB[last];
            this.colorA[index] = this.colorA[last];
            this.baseAlpha[index] = this.baseAlpha[last];
            this.flipbookPosition[index] = this.flipbookPosition[last];

            this.seed[index] = this.seed[last];
            this.spawnIndices[index] = this.spawnIndices[last];
            this.phaseVisits[index] = this.phaseVisits[last];
            this.flowRoute[index]=this.flowRoute[last];this.flowBranchCount[index]=this.flowBranchCount[last];
            this.rotation[index] = this.rotation[last];
        }
    }

    public void copyFrom(GpuParticleBuffer src) {
        if (src == null) {
            throw new IllegalArgumentException("src buffer cannot be null");
        }
        int count = src.aliveCount;
        if (count > this.capacity) {
            throw new IllegalStateException("src aliveCount exceeds target buffer capacity: " + count + " > " + this.capacity);
        }
        this.aliveCount = count;
        if (count == 0) {
            return;
        }
        System.arraycopy(src.posX, 0, this.posX, 0, count);
        System.arraycopy(src.posY, 0, this.posY, 0, count);
        System.arraycopy(src.posZ, 0, this.posZ, 0, count);
        System.arraycopy(src.previousPosX, 0, this.previousPosX, 0, count);
        System.arraycopy(src.previousPosY, 0, this.previousPosY, 0, count);
        System.arraycopy(src.previousPosZ, 0, this.previousPosZ, 0, count);
        System.arraycopy(src.velX, 0, this.velX, 0, count);
        System.arraycopy(src.velY, 0, this.velY, 0, count);
        System.arraycopy(src.velZ, 0, this.velZ, 0, count);
        System.arraycopy(src.age, 0, this.age, 0, count);
        System.arraycopy(src.previousAge, 0, this.previousAge, 0, count);
        System.arraycopy(src.lifetime, 0, this.lifetime, 0, count);
        System.arraycopy(src.size, 0, this.size, 0, count);
        System.arraycopy(src.baseSize, 0, this.baseSize, 0, count);
        System.arraycopy(src.colorR, 0, this.colorR, 0, count);
        System.arraycopy(src.colorG, 0, this.colorG, 0, count);
        System.arraycopy(src.colorB, 0, this.colorB, 0, count);
        System.arraycopy(src.colorA, 0, this.colorA, 0, count);
        System.arraycopy(src.baseAlpha, 0, this.baseAlpha, 0, count);
        System.arraycopy(src.flipbookPosition, 0, this.flipbookPosition, 0, count);
        System.arraycopy(src.seed, 0, this.seed, 0, count);
        System.arraycopy(src.spawnIndices, 0, this.spawnIndices, 0, count);
        System.arraycopy(src.phaseVisits, 0, this.phaseVisits, 0, count);
        System.arraycopy(src.flowRoute, 0, this.flowRoute, 0, count);
        System.arraycopy(src.flowBranchCount, 0, this.flowBranchCount, 0, count);
        System.arraycopy(src.rotation, 0, this.rotation, 0, count);
    }

    public void clear() {
        this.aliveCount = 0;
    }
}
