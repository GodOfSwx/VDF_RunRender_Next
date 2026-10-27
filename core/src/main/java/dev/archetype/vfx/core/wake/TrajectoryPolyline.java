package dev.archetype.vfx.core.wake;

/**
 * Reusable, pre-allocated Structure-of-Arrays (SOA) container for extracted trajectory polylines.
 * Designed for zero-allocation reuse during continuous sheath extraction and rendering in hot paths.
 * Pure Java 21 engine simulation component residing strictly in :core (Iron Rule 1).
 */
public final class TrajectoryPolyline {

    public static final int DEFAULT_CAPACITY = 128;

    private final int capacity;
    private final double[] posX;
    private final double[] posY;
    private final double[] posZ;
    private final double[] time;
    private final float[] dirX;
    private final float[] dirY;
    private final float[] dirZ;
    private final double[] distanceAlongSheath; // 0.0 at head (newest), increasing toward tail
    private final float[] normalizedU;          // 0.0 at head, 1.0 at tail
    private int pointCount = 0;
    private double totalArcLength = 0.0;
    private boolean truncated = false;

    public TrajectoryPolyline() {
        this(DEFAULT_CAPACITY);
    }

    public TrajectoryPolyline(int capacity) {
        if (capacity < 2) {
            throw new IllegalArgumentException("Capacity must be at least 2, got: " + capacity);
        }
        this.capacity = capacity;
        this.posX = new double[capacity];
        this.posY = new double[capacity];
        this.posZ = new double[capacity];
        this.time = new double[capacity];
        this.dirX = new float[capacity];
        this.dirY = new float[capacity];
        this.dirZ = new float[capacity];
        this.distanceAlongSheath = new double[capacity];
        this.normalizedU = new float[capacity];
    }

    /**
     * Resets point count, total arc length, and truncation flag to zero without any heap allocation.
     */
    public void clear() {
        this.pointCount = 0;
        this.totalArcLength = 0.0;
        this.truncated = false;
    }

    /**
     * Appends a vertex to the polyline. If capacity is saturated, marks truncated = true and rejects further points.
     *
     * @param x world position X
     * @param y world position Y
     * @param z world position Z
     * @param t timestamp in seconds
     * @param dx normalized motion direction X
     * @param dy normalized motion direction Y
     * @param dz normalized motion direction Z
     * @param dist distance along sheath from head (>= 0.0)
     */
    public void addPoint(double x, double y, double z, double t,
                         float dx, float dy, float dz, double dist) {
        if (pointCount >= capacity) {
            this.truncated = true;
            return;
        }
        posX[pointCount] = x;
        posY[pointCount] = y;
        posZ[pointCount] = z;
        time[pointCount] = t;
        dirX[pointCount] = dx;
        dirY[pointCount] = dy;
        dirZ[pointCount] = dz;
        distanceAlongSheath[pointCount] = dist;
        pointCount++;
    }

    /**
     * Finalizes polyline geometry, computing normalized U coordinates in [0.0, 1.0].
     */
    public void finalizePolyline() {
        if (pointCount == 0) {
            this.totalArcLength = 0.0;
            return;
        }
        this.totalArcLength = distanceAlongSheath[pointCount - 1];
        double len = this.totalArcLength;
        for (int i = 0; i < pointCount; i++) {
            normalizedU[i] = len > 1e-9 ? (float) (distanceAlongSheath[i] / len) : 0.0f;
        }
    }

    public int getPointCount() {
        return pointCount;
    }

    public int getCapacity() {
        return capacity;
    }

    public double getTotalArcLength() {
        return totalArcLength;
    }

    public boolean isTruncated() {
        return truncated;
    }

    public void setTruncated(boolean truncated) {
        this.truncated = truncated;
    }

    public double getPosX(int index) {
        checkIndex(index);
        return posX[index];
    }

    public double getPosY(int index) {
        checkIndex(index);
        return posY[index];
    }

    public double getPosZ(int index) {
        checkIndex(index);
        return posZ[index];
    }

    public double getTime(int index) {
        checkIndex(index);
        return time[index];
    }

    public float getDirX(int index) {
        checkIndex(index);
        return dirX[index];
    }

    public float getDirY(int index) {
        checkIndex(index);
        return dirY[index];
    }

    public float getDirZ(int index) {
        checkIndex(index);
        return dirZ[index];
    }

    public double getDistanceAlongSheath(int index) {
        checkIndex(index);
        return distanceAlongSheath[index];
    }

    public float getNormalizedU(int index) {
        checkIndex(index);
        return normalizedU[index];
    }

    private void checkIndex(int index) {
        if (index < 0 || index >= pointCount) {
            throw new IndexOutOfBoundsException("Index " + index + " out of bounds for pointCount " + pointCount);
        }
    }

    /**
     * Copies all polyline state from source into this polyline with zero heap allocations.
     * Safely clamps to this polyline's capacity and sets truncated flag if source exceeds capacity.
     * When capacity saturation causes points to be truncated, recomputes totalArcLength from the
     * retained tail point and re-normalizes U coordinates to preserve geometric consistency.
     *
     * @param source the source polyline to copy from (if null, clears this polyline)
     */
    public void copyFrom(TrajectoryPolyline source) {
        if (source == null || source.pointCount == 0) {
            clear();
            return;
        }
        int countToCopy = Math.min(this.capacity, source.pointCount);
        this.pointCount = countToCopy;
        boolean wasClamped = source.pointCount > this.capacity;
        this.truncated = source.truncated || wasClamped;

        System.arraycopy(source.posX, 0, this.posX, 0, countToCopy);
        System.arraycopy(source.posY, 0, this.posY, 0, countToCopy);
        System.arraycopy(source.posZ, 0, this.posZ, 0, countToCopy);
        System.arraycopy(source.time, 0, this.time, 0, countToCopy);
        System.arraycopy(source.dirX, 0, this.dirX, 0, countToCopy);
        System.arraycopy(source.dirY, 0, this.dirY, 0, countToCopy);
        System.arraycopy(source.dirZ, 0, this.dirZ, 0, countToCopy);
        System.arraycopy(source.distanceAlongSheath, 0, this.distanceAlongSheath, 0, countToCopy);

        if (wasClamped) {
            this.totalArcLength = this.distanceAlongSheath[countToCopy - 1];
            double len = this.totalArcLength;
            for (int i = 0; i < countToCopy; i++) {
                this.normalizedU[i] = len > 1e-9 ? (float) (this.distanceAlongSheath[i] / len) : 0.0f;
            }
        } else {
            this.totalArcLength = source.totalArcLength;
            System.arraycopy(source.normalizedU, 0, this.normalizedU, 0, countToCopy);
        }
    }
}
