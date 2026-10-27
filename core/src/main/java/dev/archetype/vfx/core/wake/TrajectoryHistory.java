package dev.archetype.vfx.core.wake;

import java.util.Arrays;

/**
 * Independent, high-performance Structure-of-Arrays (SOA) circular ring buffer recording
 * physical projectile trajectory with sub-tick resolution and extracting continuous sheaths
 * strictly based on physical arc length.
 * Pure Java 21 engine simulation component residing strictly in :core (Iron Rule 1).
 *
 * Implements:
 * 1. Independent trajectory recording decoupled from wake pulse slots.
 * 2. Continuous sheath extraction controlled strictly by physical arc length (L_sheath).
 * 3. Sub-segment fractional tail interpolation when L_sheath falls within a recorded segment.
 * 4. High Mach sub-tick resolution preserving short sheaths (L_sheath << v * dt) from a single tick.
 * 5. Discontinuity and teleport clipping terminating sheath polyline before teleport gaps.
 * 6. Deterministic checkpoint & rewind state restoration with full configuration, array, and timeline validation.
 * 7. Zero heap allocation in steady-state hot paths (Iron Rule 3).
 */
public final class TrajectoryHistory {

    public static final int DEFAULT_CAPACITY = 64;
    public static final double DEFAULT_TELEPORT_THRESHOLD = 50.0;

    private final int capacity;
    private final double teleportThreshold;

    private int sampleCount = 0;
    private int headIndex = -1;
    private double totalAccumulatedArcLength = 0.0;

    // Pre-allocated Structure-of-Arrays (SOA) ring buffer
    private final double[] posX;
    private final double[] posY;
    private final double[] posZ;
    private final double[] time;
    private final float[] dirX;
    private final float[] dirY;
    private final float[] dirZ;
    private final double[] speed;
    private final double[] cumulativeArcLength;
    private final boolean[] isDiscontinuity;

    public TrajectoryHistory() {
        this(DEFAULT_CAPACITY, DEFAULT_TELEPORT_THRESHOLD);
    }

    public TrajectoryHistory(int capacity, double teleportThreshold) {
        if (capacity < 2) {
            throw new IllegalArgumentException("Capacity must be at least 2, got: " + capacity);
        }
        if (!Double.isFinite(teleportThreshold) || teleportThreshold < 0.0) {
            throw new IllegalArgumentException("teleportThreshold must be finite and >= 0, got: " + teleportThreshold);
        }
        this.capacity = capacity;
        this.teleportThreshold = teleportThreshold;

        this.posX = new double[capacity];
        this.posY = new double[capacity];
        this.posZ = new double[capacity];
        this.time = new double[capacity];
        this.dirX = new float[capacity];
        this.dirY = new float[capacity];
        this.dirZ = new float[capacity];
        this.speed = new double[capacity];
        this.cumulativeArcLength = new double[capacity];
        this.isDiscontinuity = new boolean[capacity];
    }

    /**
     * Records a single trajectory sample point.
     *
     * @param t timestamp in seconds (finite, non-negative, non-decreasing)
     * @param x world position X (finite)
     * @param y world position Y (finite)
     * @param z world position Z (finite)
     */
    public void recordSample(double t, double x, double y, double z) {
        if (!Double.isFinite(t) || t < 0.0) {
            throw new IllegalArgumentException("Timestamp must be finite and >= 0, got: " + t);
        }
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
            throw new IllegalArgumentException("Coordinates must be finite numbers");
        }
        if (sampleCount > 0 && t < time[headIndex]) {
            throw new IllegalArgumentException("Timestamp must be non-decreasing, got: " + t
                    + " < previous head timestamp: " + time[headIndex]);
        }

        if (sampleCount == 0) {
            headIndex = 0;
            posX[0] = x;
            posY[0] = y;
            posZ[0] = z;
            time[0] = t;
            dirX[0] = 1.0f;
            dirY[0] = 0.0f;
            dirZ[0] = 0.0f;
            speed[0] = 0.0;
            cumulativeArcLength[0] = 0.0;
            isDiscontinuity[0] = false;
            sampleCount = 1;
            totalAccumulatedArcLength = 0.0;
            return;
        }

        int prevIndex = headIndex;
        double dx = x - posX[prevIndex];
        double dy = y - posY[prevIndex];
        double dz = z - posZ[prevIndex];
        double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);

        double dt = t - time[prevIndex];
        double currentSpeed = dt > 1e-9 ? (dist / dt) : 0.0;
        boolean jump = dist > teleportThreshold;

        float nx = dist > 1e-9 ? (float) (dx / dist) : dirX[prevIndex];
        float ny = dist > 1e-9 ? (float) (dy / dist) : dirY[prevIndex];
        float nz = dist > 1e-9 ? (float) (dz / dist) : dirZ[prevIndex];

        headIndex = (headIndex + 1) % capacity;
        if (sampleCount < capacity) {
            sampleCount++;
        }

        totalAccumulatedArcLength += dist;

        posX[headIndex] = x;
        posY[headIndex] = y;
        posZ[headIndex] = z;
        time[headIndex] = t;
        dirX[headIndex] = nx;
        dirY[headIndex] = ny;
        dirZ[headIndex] = nz;
        speed[headIndex] = currentSpeed;
        cumulativeArcLength[headIndex] = totalAccumulatedArcLength;
        isDiscontinuity[headIndex] = jump;
    }

    /**
     * Records a physical motion segment with explicit start and end coordinates and timestamps.
     * Accurately supports sub-tick segment streaming and high-speed motion.
     *
     * @param x0 segment start X
     * @param y0 segment start Y
     * @param z0 segment start Z
     * @param x1 segment end X
     * @param y1 segment end Y
     * @param z1 segment end Z
     * @param tStart start timestamp
     * @param tEnd end timestamp (>= tStart)
     */
    public void recordSegment(double x0, double y0, double z0,
                              double x1, double y1, double z1,
                              double tStart, double tEnd) {
        if (!Double.isFinite(tStart) || tStart < 0.0) {
            throw new IllegalArgumentException("tStart must be finite and >= 0, got: " + tStart);
        }
        if (!Double.isFinite(tEnd) || tEnd < tStart) {
            throw new IllegalArgumentException("tEnd must be finite and >= tStart (" + tStart + "), got: " + tEnd);
        }
        if (sampleCount > 0 && tStart < time[headIndex]) {
            if (time[headIndex] - tStart <= 1e-9) {
                tStart = time[headIndex];
            } else {
                throw new IllegalArgumentException("tStart must be non-decreasing, got: " + tStart
                        + " < previous head timestamp: " + time[headIndex]);
            }
        }
        if (sampleCount == 0) {
            recordSample(tStart, x0, y0, z0);
        } else {
            double headX = posX[headIndex];
            double headY = posY[headIndex];
            double headZ = posZ[headIndex];
            double dToStart = Math.hypot(Math.hypot(x0 - headX, y0 - headY), z0 - headZ);
            double dtToStart = tStart - time[headIndex];
            if (dToStart > 1e-6 || dtToStart > 1e-6) {
                recordSample(tStart, x0, y0, z0);
            }
        }
        recordSample(tEnd, x1, y1, z1);
    }

    /**
     * Extracts a continuous sheath polyline starting from current projectile head (newest sample)
     * and tracing backwards along the true trajectory until the requested physical arc length
     * (targetArcLength) is satisfied or a discontinuity is encountered.
     *
     * If targetArcLength falls within a recorded segment, the tail vertex is interpolated
     * with high precision to match the exact arc length.
     *
     * @param targetArcLength desired physical sheath arc length in meters (> 0.0)
     * @param out reusable pre-allocated polyline buffer
     * @return number of vertices extracted into polyline buffer
     */
    /**
     * Calculates continuous sheath length according to the approved formula:
     * L_sheath = 15 * (2 * Rb) * ln(1 + M).
     *
     * Returns 0.0 if mach <= 1.0 (subsonic flow produces no supersonic shock sheath)
     * or if baseRadius <= 0.
     *
     * @param baseRadius projectile base radius Rb > 0
     * @param mach Mach number
     * @return physical sheath arc length in meters
     */
    public static double computeSheathLength(double baseRadius, double mach) {
        if (!Double.isFinite(baseRadius) || baseRadius <= 0.0 || !Double.isFinite(mach) || mach <= 1.0) {
            return 0.0;
        }
        return 15.0 * (2.0 * baseRadius) * Math.log(1.0 + mach);
    }

    /**
     * Extracts a continuous sheath polyline starting from current recorded projectile head
     * and tracing backwards along the true trajectory until targetArcLength is satisfied.
     *
     * @param targetArcLength desired physical sheath arc length in meters (> 0.0)
     * @param out reusable pre-allocated polyline buffer
     * @return number of vertices extracted into polyline buffer
     */
    public int extractSheathPolyline(double targetArcLength, TrajectoryPolyline out) {
        if (sampleCount == 0) {
            if (out != null) out.clear();
            return 0;
        }
        return extractSheathPolylineWithHead(targetArcLength,
                posX[headIndex], posY[headIndex], posZ[headIndex], time[headIndex],
                dirX[headIndex], dirY[headIndex], dirZ[headIndex],
                out);
    }

    /**
     * Extracts a continuous sheath polyline starting from an explicitly supplied head position
     * (e.g. subtick render position interpolated between simulation ticks) and tracing backwards
     * along the recorded trajectory until targetArcLength is satisfied or a discontinuity is encountered.
     *
     * Pure zero-allocation query; does NOT mutate or modify the recorded history ring buffer.
     *
     * @param targetArcLength desired physical sheath arc length in meters (> 0.0)
     * @param headX world position X of current projectile head (subtick interpolated)
     * @param headY world position Y of current projectile head
     * @param headZ world position Z of current projectile head
     * @param headTime timestamp of current projectile head
     * @param out reusable pre-allocated polyline buffer
     * @return number of vertices extracted into polyline buffer
     */
    public int extractSheathPolylineWithHead(double targetArcLength,
                                            double headX, double headY, double headZ, double headTime,
                                            TrajectoryPolyline out) {
        float hdx = headIndex >= 0 ? dirX[headIndex] : 1.0f;
        float hdy = headIndex >= 0 ? dirY[headIndex] : 0.0f;
        float hdz = headIndex >= 0 ? dirZ[headIndex] : 0.0f;
        return extractSheathPolylineWithHead(targetArcLength, headX, headY, headZ, headTime, hdx, hdy, hdz, out);
    }

    /**
     * Maps logical sample index k in [0, sampleCount - 1] (0 = oldest, sampleCount - 1 = newest)
     * to physical circular buffer index.
     */
    private int slot(int k) {
        return (headIndex - (sampleCount - 1 - k) + capacity) % capacity;
    }

    /**
     * Extracts a continuous sheath polyline starting from an explicitly supplied head position and direction
     * (e.g. subtick render position interpolated between simulation ticks) and tracing backwards
     * along the recorded trajectory until targetArcLength is satisfied or a discontinuity is encountered.
     *
     * @param targetArcLength desired physical sheath arc length in meters (> 0.0)
     * @param headX world position X of current projectile head (subtick interpolated)
     * @param headY world position Y of current projectile head
     * @param headZ world position Z of current projectile head
     * @param headTime timestamp of current projectile head
     * @param headDirX normalized forward motion direction X of head
     * @param headDirY normalized forward motion direction Y of head
     * @param headDirZ normalized forward motion direction Z of head
     * @param out reusable pre-allocated polyline buffer
     * @return number of vertices extracted into polyline buffer
     */
    public int extractSheathPolylineWithHead(double targetArcLength,
                                            double headX, double headY, double headZ, double headTime,
                                            float headDirX, float headDirY, float headDirZ,
                                            TrajectoryPolyline out) {
        if (out == null) {
            throw new IllegalArgumentException("Output polyline buffer cannot be null");
        }
        out.clear();

        if (sampleCount == 0) {
            return 0;
        }

        if (targetArcLength <= 1e-9) {
            out.addPoint(headX, headY, headZ, headTime, headDirX, headDirY, headDirZ, 0.0);
            out.finalizePolyline();
            return out.getPointCount();
        }

        // Vertex 0: Head (subtick render position, distance = 0.0)
        out.addPoint(headX, headY, headZ, headTime, headDirX, headDirY, headDirZ, 0.0);

        double accumulatedDist = 0.0;

        // If sampleCount == 1: only 1 recorded sample
        if (sampleCount == 1) {
            if (headTime < time[headIndex]) {
                out.finalizePolyline();
                return out.getPointCount();
            }
            double dx = headX - posX[headIndex];
            double dy = headY - posY[headIndex];
            double dz = headZ - posZ[headIndex];
            double dToSample = Math.sqrt(dx * dx + dy * dy + dz * dz);

            if (dToSample > 1e-6) {
                if (targetArcLength <= dToSample) {
                    double alpha = (dToSample - targetArcLength) / dToSample;
                    double tailX = posX[headIndex] + alpha * dx;
                    double tailY = posY[headIndex] + alpha * dy;
                    double tailZ = posZ[headIndex] + alpha * dz;
                    double tailT = time[headIndex] + alpha * (headTime - time[headIndex]);
                    out.addPoint(tailX, tailY, tailZ, tailT, headDirX, headDirY, headDirZ, targetArcLength);
                } else {
                    out.addPoint(posX[headIndex], posY[headIndex], posZ[headIndex], time[headIndex],
                            dirX[headIndex], dirY[headIndex], dirZ[headIndex], dToSample);
                }
            }
            out.finalizePolyline();
            return out.getPointCount();
        }

        // We have at least 2 samples: slot(0) is oldest, slot(sampleCount - 1) is headIndex
        int newestSlot = headIndex;
        int currLogical = -1;

        if (headTime >= time[newestSlot]) {
            double dx = headX - posX[newestSlot];
            double dy = headY - posY[newestSlot];
            double dz = headZ - posZ[newestSlot];
            double dHeadToNewest = Math.sqrt(dx * dx + dy * dy + dz * dz);

            if (dHeadToNewest <= 1e-6) {
                currLogical = sampleCount - 1;
            } else {
                if (accumulatedDist + dHeadToNewest <= targetArcLength + 1e-9) {
                    accumulatedDist += dHeadToNewest;
                    out.addPoint(posX[newestSlot], posY[newestSlot], posZ[newestSlot], time[newestSlot],
                            dirX[newestSlot], dirY[newestSlot], dirZ[newestSlot], accumulatedDist);
                    if (Math.abs(accumulatedDist - targetArcLength) <= 1e-9) {
                        out.finalizePolyline();
                        return out.getPointCount();
                    }
                    currLogical = sampleCount - 1;
                } else {
                    double remDist = targetArcLength - accumulatedDist;
                    double alpha = dHeadToNewest > 1e-9 ? ((dHeadToNewest - remDist) / dHeadToNewest) : 1.0;
                    if (alpha < 0.0) alpha = 0.0;
                    if (alpha > 1.0) alpha = 1.0;

                    double tailX = posX[newestSlot] + alpha * dx;
                    double tailY = posY[newestSlot] + alpha * dy;
                    double tailZ = posZ[newestSlot] + alpha * dz;
                    double tailTime = time[newestSlot] + alpha * (headTime - time[newestSlot]);

                    out.addPoint(tailX, tailY, tailZ, tailTime,
                            headDirX, headDirY, headDirZ, targetArcLength);
                    out.finalizePolyline();
                    return out.getPointCount();
                }
            }
        } else if (headTime < time[slot(0)]) {
            // Head is older than oldest recorded history
            out.finalizePolyline();
            return out.getPointCount();
        } else {
            // headTime is within [ time[slot(0)], time[newestSlot] )
            // Find segment k*-1 -> k* containing headTime
            int kStar = -1;
            for (int k = sampleCount - 1; k >= 1; k--) {
                if (headTime >= time[slot(k - 1)]) {
                    kStar = k;
                    break;
                }
            }

            if (kStar < 1) {
                out.finalizePolyline();
                return out.getPointCount();
            }

            int prevSlot = slot(kStar - 1);
            int currSlot = slot(kStar);

            if (isDiscontinuity[currSlot]) {
                // Cannot bridge backwards across teleport gap
                out.finalizePolyline();
                return out.getPointCount();
            }

            double dx = headX - posX[prevSlot];
            double dy = headY - posY[prevSlot];
            double dz = headZ - posZ[prevSlot];
            double dHeadToPrev = Math.sqrt(dx * dx + dy * dy + dz * dz);

            if (dHeadToPrev <= 1e-6) {
                currLogical = kStar - 1;
            } else {
                if (accumulatedDist + dHeadToPrev <= targetArcLength + 1e-9) {
                    accumulatedDist += dHeadToPrev;
                    out.addPoint(posX[prevSlot], posY[prevSlot], posZ[prevSlot], time[prevSlot],
                            dirX[prevSlot], dirY[prevSlot], dirZ[prevSlot], accumulatedDist);
                    if (Math.abs(accumulatedDist - targetArcLength) <= 1e-9) {
                        out.finalizePolyline();
                        return out.getPointCount();
                    }
                    currLogical = kStar - 1;
                } else {
                    double remDist = targetArcLength - accumulatedDist;
                    double alpha = dHeadToPrev > 1e-9 ? ((dHeadToPrev - remDist) / dHeadToPrev) : 1.0;
                    if (alpha < 0.0) alpha = 0.0;
                    if (alpha > 1.0) alpha = 1.0;

                    double tailX = posX[prevSlot] + alpha * dx;
                    double tailY = posY[prevSlot] + alpha * dy;
                    double tailZ = posZ[prevSlot] + alpha * dz;
                    double tailTime = time[prevSlot] + alpha * (headTime - time[prevSlot]);

                    out.addPoint(tailX, tailY, tailZ, tailTime,
                            headDirX, headDirY, headDirZ, targetArcLength);
                    out.finalizePolyline();
                    return out.getPointCount();
                }
            }
        }

        // Bounded backward traversal loop: strictly currLogical down to 1
        for (int m = currLogical; m >= 1; m--) {
            int cSlot = slot(m);
            int pSlot = slot(m - 1);

            if (isDiscontinuity[cSlot]) {
                break;
            }

            double dx = posX[cSlot] - posX[pSlot];
            double dy = posY[cSlot] - posY[pSlot];
            double dz = posZ[cSlot] - posZ[pSlot];
            double segLen = Math.sqrt(dx * dx + dy * dy + dz * dz);

            if (accumulatedDist + segLen <= targetArcLength + 1e-9) {
                accumulatedDist += segLen;
                out.addPoint(posX[pSlot], posY[pSlot], posZ[pSlot], time[pSlot],
                        dirX[pSlot], dirY[pSlot], dirZ[pSlot], accumulatedDist);

                if (Math.abs(accumulatedDist - targetArcLength) <= 1e-9) {
                    break;
                }
            } else {
                double remDist = targetArcLength - accumulatedDist;
                double alpha = segLen > 1e-9 ? ((segLen - remDist) / segLen) : 1.0;
                if (alpha < 0.0) alpha = 0.0;
                if (alpha > 1.0) alpha = 1.0;

                double tailX = posX[pSlot] + alpha * dx;
                double tailY = posY[pSlot] + alpha * dy;
                double tailZ = posZ[pSlot] + alpha * dz;
                double tailTime = time[pSlot] + alpha * (time[cSlot] - time[pSlot]);

                out.addPoint(tailX, tailY, tailZ, tailTime,
                        dirX[cSlot], dirY[cSlot], dirZ[cSlot], targetArcLength);
                break;
            }
        }

        out.finalizePolyline();
        return out.getPointCount();
    }

    /**
     * Resets the trajectory history to empty state with zero heap allocations.
     */
    public void clear() {
        this.sampleCount = 0;
        this.headIndex = -1;
        this.totalAccumulatedArcLength = 0.0;
        Arrays.fill(this.posX, 0.0);
        Arrays.fill(this.posY, 0.0);
        Arrays.fill(this.posZ, 0.0);
        Arrays.fill(this.time, 0.0);
        Arrays.fill(this.dirX, 0.0f);
        Arrays.fill(this.dirY, 0.0f);
        Arrays.fill(this.dirZ, 0.0f);
        Arrays.fill(this.speed, 0.0);
        Arrays.fill(this.cumulativeArcLength, 0.0);
        Arrays.fill(this.isDiscontinuity, false);
    }

    public int getCapacity() {
        return capacity;
    }

    public double getTeleportThreshold() {
        return teleportThreshold;
    }

    public int getSampleCount() {
        return sampleCount;
    }

    public int getHeadIndex() {
        return headIndex;
    }

    public double getTotalAccumulatedArcLength() {
        return totalAccumulatedArcLength;
    }

    public double getHeadPosX() {
        checkNotEmpty();
        return posX[headIndex];
    }

    public double getHeadPosY() {
        checkNotEmpty();
        return posY[headIndex];
    }

    public double getHeadPosZ() {
        checkNotEmpty();
        return posZ[headIndex];
    }

    public double getHeadTime() {
        checkNotEmpty();
        return time[headIndex];
    }

    public float getHeadDirX() {
        checkNotEmpty();
        return dirX[headIndex];
    }

    public float getHeadDirY() {
        checkNotEmpty();
        return dirY[headIndex];
    }

    public float getHeadDirZ() {
        checkNotEmpty();
        return dirZ[headIndex];
    }

    public double getHeadSpeed() {
        checkNotEmpty();
        return speed[headIndex];
    }

    private void checkNotEmpty() {
        if (sampleCount == 0) {
            throw new IllegalStateException("TrajectoryHistory is empty");
        }
    }

    /**
     * Checkpoint record capturing bitwise-exact state of TrajectoryHistory for deterministic rewind.
     */
    public record Checkpoint(
            int capacity,
            double teleportThreshold,
            int sampleCount,
            int headIndex,
            double totalAccumulatedArcLength,
            double[] posX,
            double[] posY,
            double[] posZ,
            double[] time,
            float[] dirX,
            float[] dirY,
            float[] dirZ,
            double[] speed,
            double[] cumulativeArcLength,
            boolean[] isDiscontinuity
    ) {
        public Checkpoint {
            if (capacity < 2 || sampleCount < 0 || sampleCount > capacity) {
                throw new IllegalArgumentException("Invalid history state bounds");
            }
            if (sampleCount == 0) {
                if (headIndex != -1) {
                    throw new IllegalArgumentException("Invalid checkpoint headIndex for empty history: " + headIndex);
                }
            } else {
                if (headIndex < 0 || headIndex >= capacity) {
                    throw new IllegalArgumentException("Invalid checkpoint headIndex: " + headIndex);
                }
            }
            if (posX == null || posY == null || posZ == null || time == null ||
                dirX == null || dirY == null || dirZ == null || speed == null ||
                cumulativeArcLength == null || isDiscontinuity == null ||
                posX.length != capacity || posY.length != capacity || posZ.length != capacity ||
                time.length != capacity || dirX.length != capacity || dirY.length != capacity ||
                dirZ.length != capacity || speed.length != capacity ||
                cumulativeArcLength.length != capacity || isDiscontinuity.length != capacity) {
                throw new IllegalArgumentException("Array lengths must match capacity");
            }
            posX = posX.clone();
            posY = posY.clone();
            posZ = posZ.clone();
            time = time.clone();
            dirX = dirX.clone();
            dirY = dirY.clone();
            dirZ = dirZ.clone();
            speed = speed.clone();
            cumulativeArcLength = cumulativeArcLength.clone();
            isDiscontinuity = isDiscontinuity.clone();
        }

        @Override public double[] posX() { return posX.clone(); }
        @Override public double[] posY() { return posY.clone(); }
        @Override public double[] posZ() { return posZ.clone(); }
        @Override public double[] time() { return time.clone(); }
        @Override public float[] dirX() { return dirX.clone(); }
        @Override public float[] dirY() { return dirY.clone(); }
        @Override public float[] dirZ() { return dirZ.clone(); }
        @Override public double[] speed() { return speed.clone(); }
        @Override public double[] cumulativeArcLength() { return cumulativeArcLength.clone(); }
        @Override public boolean[] isDiscontinuity() { return isDiscontinuity.clone(); }
    }

    /**
     * Captures a snapshot of current trajectory history state.
     */
    public Checkpoint createCheckpoint() {
        return new Checkpoint(
                this.capacity,
                this.teleportThreshold,
                this.sampleCount,
                this.headIndex,
                this.totalAccumulatedArcLength,
                this.posX,
                this.posY,
                this.posZ,
                this.time,
                this.dirX,
                this.dirY,
                this.dirZ,
                this.speed,
                this.cumulativeArcLength,
                this.isDiscontinuity
        );
    }

    /**
     * Restores state exactly from a checkpoint with zero heap allocations.
     * Enforces strict validation of configuration and bounds.
     */
    public void restoreCheckpoint(Checkpoint cp) {
        if (cp == null) {
            throw new IllegalArgumentException("Checkpoint cannot be null");
        }
        if (cp.capacity() != this.capacity) {
            throw new IllegalArgumentException("Incompatible capacity: checkpoint has " + cp.capacity() + ", history has " + this.capacity);
        }
        if (Double.compare(cp.teleportThreshold(), this.teleportThreshold) != 0) {
            throw new IllegalArgumentException("Incompatible teleportThreshold: checkpoint has " + cp.teleportThreshold() + ", history has " + this.teleportThreshold);
        }
        if (cp.sampleCount() < 0 || cp.sampleCount() > this.capacity) {
            throw new IllegalArgumentException("Invalid checkpoint sampleCount: " + cp.sampleCount());
        }
        if (cp.sampleCount() == 0) {
            if (cp.headIndex() != -1) {
                throw new IllegalArgumentException("Invalid checkpoint headIndex for empty history: " + cp.headIndex());
            }
        } else {
            if (cp.headIndex() < 0 || cp.headIndex() >= this.capacity) {
                throw new IllegalArgumentException("Invalid checkpoint headIndex: " + cp.headIndex());
            }
        }
        if (!Double.isFinite(cp.totalAccumulatedArcLength()) || cp.totalAccumulatedArcLength() < 0.0) {
            throw new IllegalArgumentException("Invalid checkpoint totalAccumulatedArcLength: " + cp.totalAccumulatedArcLength());
        }
        if (cp.posX.length != this.capacity || cp.posY.length != this.capacity || cp.posZ.length != this.capacity
                || cp.time.length != this.capacity || cp.dirX.length != this.capacity || cp.dirY.length != this.capacity
                || cp.dirZ.length != this.capacity || cp.speed.length != this.capacity
                || cp.cumulativeArcLength.length != this.capacity || cp.isDiscontinuity.length != this.capacity) {
            throw new IllegalArgumentException("Invalid checkpoint array dimensions");
        }

        // Validate samples in logical ring buffer order
        if (cp.sampleCount() > 0) {
            for (int k = 0; k < cp.sampleCount(); k++) {
                int idx = (cp.headIndex() - (cp.sampleCount() - 1 - k) + this.capacity) % this.capacity;
                if (!Double.isFinite(cp.posX[idx]) || !Double.isFinite(cp.posY[idx]) || !Double.isFinite(cp.posZ[idx])) {
                    throw new IllegalArgumentException("Trajectory history position must be finite at logical index " + k);
                }
                if (!Double.isFinite(cp.time[idx]) || cp.time[idx] < 0.0) {
                    throw new IllegalArgumentException("Trajectory history time must be finite and non-negative at logical index " + k);
                }
                if (!Double.isFinite(cp.speed[idx]) || cp.speed[idx] < 0.0) {
                    throw new IllegalArgumentException("Trajectory history speed must be non-negative at logical index " + k);
                }
                if (!Double.isFinite(cp.cumulativeArcLength[idx]) || cp.cumulativeArcLength[idx] < 0.0) {
                    throw new IllegalArgumentException("Trajectory history arc length must be non-negative at logical index " + k);
                }
                if (!Float.isFinite(cp.dirX[idx]) || !Float.isFinite(cp.dirY[idx]) || !Float.isFinite(cp.dirZ[idx])) {
                    throw new IllegalArgumentException("Trajectory history direction must be finite at logical index " + k);
                }
                float dirLenSq = cp.dirX[idx] * cp.dirX[idx] + cp.dirY[idx] * cp.dirY[idx] + cp.dirZ[idx] * cp.dirZ[idx];
                if (dirLenSq > 1e-6f && Math.abs(dirLenSq - 1.0f) > 0.05f) {
                    throw new IllegalArgumentException("Trajectory history direction must be unit length at logical index " + k);
                }
                if (k > 0) {
                    int prevIdx = (cp.headIndex() - (cp.sampleCount() - 1 - (k - 1)) + this.capacity) % this.capacity;
                    if (cp.time[idx] < cp.time[prevIdx] - 1e-6) {
                        throw new IllegalArgumentException("Trajectory history time must be non-decreasing at logical index " + k);
                    }
                    if (cp.cumulativeArcLength[idx] < cp.cumulativeArcLength[prevIdx] - 1e-6) {
                        throw new IllegalArgumentException("Trajectory history arc length must be non-decreasing at logical index " + k);
                    }
                }
            }
        }

        this.sampleCount = cp.sampleCount();
        this.headIndex = cp.headIndex();
        this.totalAccumulatedArcLength = cp.totalAccumulatedArcLength();

        System.arraycopy(cp.posX, 0, this.posX, 0, capacity);
        System.arraycopy(cp.posY, 0, this.posY, 0, capacity);
        System.arraycopy(cp.posZ, 0, this.posZ, 0, capacity);
        System.arraycopy(cp.time, 0, this.time, 0, capacity);
        System.arraycopy(cp.dirX, 0, this.dirX, 0, capacity);
        System.arraycopy(cp.dirY, 0, this.dirY, 0, capacity);
        System.arraycopy(cp.dirZ, 0, this.dirZ, 0, capacity);
        System.arraycopy(cp.speed, 0, this.speed, 0, capacity);
        System.arraycopy(cp.cumulativeArcLength, 0, this.cumulativeArcLength, 0, capacity);
        System.arraycopy(cp.isDiscontinuity, 0, this.isDiscontinuity, 0, capacity);
    }
}
