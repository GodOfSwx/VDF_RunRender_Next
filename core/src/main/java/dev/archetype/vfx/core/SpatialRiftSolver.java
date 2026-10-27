package dev.archetype.vfx.core;

import java.util.Arrays;

/**
 * Allocation-free geometric and artistic force-field model for Spatial Rift effects.
 * <p>
 * Evaluates:
 * 1. Rotation-Minimizing Frames (RMF) along 3D cutting trajectories with blade-normal alignment.
 * 2. C1-continuous opening, flutter and closing, including phase boundaries.
 * 3. Regularized suction force fields without 0/0 singularities on the rift axis.
 * 4. Post-collapse blast impulse dynamics.
 * 5. Allocation-free 3D parametric ribbon mesh buffers for direct rendering.
 * Mutable instances require a single owning simulation thread. This is a VFX
 * model, not a physical solution for a vacuum or a space-time discontinuity.
 * </p>
 */
public final class SpatialRiftSolver {

    public enum Phase {
        CLOSED,
        OPENING,
        HOLDING,
        COLLAPSING
    }

    private final int maxSamples;
    private int sampleCount;

    // Spline curve samples and arc lengths
    private final double[] positions;   // [maxSamples * 3]
    private final double[] tangents;    // [maxSamples * 3]
    private final double[] bladeNorms; // [maxSamples * 3] (RMF right: B)
    private final double[] openNorms;  // [maxSamples * 3] (RMF up: N, direction along which cut opens)
    private final double[] arcLengths; // [maxSamples]
    private final double[] halfWidths; // [maxSamples]

    // Ribbon mesh representation (2 vertices per sample: upper rim and lower rim)
    private final float[] meshPositions; // [maxSamples * 2 * 3]
    private final double[] aperturePositions; // Physical cutters must not read rounded render vertices.
    private final float[] meshNormals;   // [maxSamples * 2 * 3]
    private final float[] meshUvs;       // [maxSamples * 2 * 2]
    private final int[] meshIndices;     // [(maxSamples - 1) * 6]

    // Lifecycle parameters
    private double totalLength;
    private double maxWidth;
    private double tOpen;
    private double tHold;
    private double tTotal;
    private double blastDuration;

    // Force field parameters
    private double suctionRadius;
    private double suctionStrength;
    private double swirlStrength;
    private double blastStrength;
    private double blastRadius;
    private double maxAcceleration;
    private double regularizationEpsilon;

    // State
    private double currentTime;
    private double currentOpeningRatio; // w(t) in [0, 1 + overshoot]
    private Phase currentPhase;
    private double blastIntensity;

    public SpatialRiftSolver(int maxSamples) {
        if (maxSamples < 2) {
            throw new IllegalArgumentException("maxSamples must be at least 2");
        }
        this.maxSamples = maxSamples;
        this.sampleCount = 0;

        int capacity = Math.max(3, maxSamples); // Two input points gain an interior sample.
        this.positions = new double[capacity * 3];
        this.tangents = new double[capacity * 3];
        this.bladeNorms = new double[capacity * 3];
        this.openNorms = new double[capacity * 3];
        this.arcLengths = new double[capacity];
        this.halfWidths = new double[capacity];

        this.meshPositions = new float[capacity * 2 * 3];
        this.aperturePositions = new double[capacity * 2 * 3];
        this.meshNormals = new float[capacity * 2 * 3];
        this.meshUvs = new float[capacity * 2 * 2];
        this.meshIndices = new int[(capacity - 1) * 6];

        this.regularizationEpsilon = 1e-4;
        this.maxAcceleration = 200.0;
        this.currentPhase = Phase.CLOSED;
        this.currentOpeningRatio = 0.0;
    }

    /**
     * Configures the spatial rift geometry along a sampled 3D cutting curve.
     *
     * @param curvePoints     Array of packed xyz coordinates of the cutting curve (length >= count * 3)
     * @param count           Input samples (2 <= count <= maxSamples); two points gain a midpoint
     * @param bladeNormX      X component of initial blade/cut normal
     * @param bladeNormY      Y component of initial blade/cut normal
     * @param bladeNormZ      Z component of initial blade/cut normal
     * @param maxWidth        Maximum half-width at the center of the rift
     * @param tOpen           Opening duration (seconds)
     * @param tHold           Absolute start of collapse in seconds (tHold >= tOpen)
     * @param tTotal          Absolute completion time (tTotal > tHold)
     * @param suctionRadius   Maximum outer influence radius for inward suction
     * @param suctionStrength Force acceleration scale for inward vacuum suction
     * @param swirlStrength   Vorticity/swirl acceleration scale around rift axis
     * @param blastStrength   Explosive radial blast acceleration scale upon collapse
     */
    public void configure(
            double[] curvePoints, int count,
            double bladeNormX, double bladeNormY, double bladeNormZ,
            double maxWidth,
            double tOpen, double tHold, double tTotal,
            double suctionRadius, double suctionStrength, double swirlStrength, double blastStrength) {

        if (count < 2 || count > maxSamples) {
            throw new IllegalArgumentException("count must be between 2 and " + maxSamples);
        }
        if (curvePoints == null || curvePoints.length < count * 3) {
            throw new IllegalArgumentException("curvePoints length must be at least count * 3");
        }
        finite(tOpen, "tOpen"); finite(tHold, "tHold"); finite(tTotal, "tTotal");
        finite(bladeNormX, "bladeNormX"); finite(bladeNormY, "bladeNormY"); finite(bladeNormZ, "bladeNormZ");
        finite(maxWidth, "maxWidth"); finite(suctionRadius, "suctionRadius");
        finite(suctionStrength, "suctionStrength"); finite(swirlStrength, "swirlStrength"); finite(blastStrength, "blastStrength");
        if (!(tOpen > 0 && tHold >= tOpen && tTotal > tHold)) {
            throw new IllegalArgumentException("Invalid lifecycle timing: require 0 < tOpen <= tHold < tTotal");
        }
        if (maxWidth < 0 || suctionRadius <= 0 || suctionStrength < 0 || blastStrength < 0) {
            throw new IllegalArgumentException("Widths/strengths must be nonnegative and radius positive");
        }
        double inputLength = 0.0;
        for (int i = 0; i < count * 3; i++) finite(curvePoints[i], "curvePoints");
        for (int i = 1; i < count; i++) {
            int p = (i - 1) * 3, c = i * 3;
            inputLength += Math.hypot(Math.hypot(curvePoints[c] - curvePoints[p], curvePoints[c + 1] - curvePoints[p + 1]), curvePoints[c + 2] - curvePoints[p + 2]);
        }
        if (!Double.isFinite(inputLength) || inputLength <= 1e-9) {
            throw new IllegalArgumentException("Rift trajectory must have finite nonzero length");
        }

        this.maxWidth = Math.max(0.0, maxWidth);
        this.tOpen = tOpen;
        this.tHold = tHold;
        this.tTotal = tTotal;
        this.blastDuration = Math.max(0.05, (tTotal - tHold) * 0.5);

        this.suctionRadius = Math.max(0.01, suctionRadius);
        this.suctionStrength = suctionStrength;
        this.swirlStrength = swirlStrength;
        this.blastStrength = blastStrength;
        this.blastRadius = this.suctionRadius * 0.8;

        // 1. Copy positions and compute arc lengths
        if (count == 2) {
            for (int axis = 0; axis < 3; axis++) {
                positions[axis] = curvePoints[axis];
                positions[axis + 3] = curvePoints[axis] + (curvePoints[axis + 3] - curvePoints[axis]) * 0.5;
                positions[axis + 6] = curvePoints[axis + 3];
            }
            count = 3;
        } else {
            System.arraycopy(curvePoints, 0, this.positions, 0, count * 3);
        }
        this.sampleCount = count;
        arcLengths[0] = 0.0;
        double accumulatedLength = 0.0;
        for (int i = 1; i < count; i++) {
            int p = (i - 1) * 3, c = i * 3;
            double dx = positions[c] - positions[p];
            double dy = positions[c + 1] - positions[p + 1];
            double dz = positions[c + 2] - positions[p + 2];
            accumulatedLength += Math.sqrt(dx * dx + dy * dy + dz * dz);
            arcLengths[i] = accumulatedLength;
        }
        this.totalLength = Math.max(1e-9, accumulatedLength);

        // 2. Compute smooth finite-difference tangents
        for (int i = 0; i < count; i++) {
            double tx, ty, tz;
            if (i == 0) {
                tx = positions[3] - positions[0];
                ty = positions[4] - positions[1];
                tz = positions[5] - positions[2];
            } else if (i == count - 1) {
                int p = (count - 2) * 3, c = (count - 1) * 3;
                tx = positions[c] - positions[p];
                ty = positions[c + 1] - positions[p + 1];
                tz = positions[c + 2] - positions[p + 2];
            } else {
                int p = (i - 1) * 3, n = (i + 1) * 3;
                tx = positions[n] - positions[p];
                ty = positions[n + 1] - positions[p + 1];
                tz = positions[n + 2] - positions[p + 2];
            }
            double tLen = Math.sqrt(tx * tx + ty * ty + tz * tz);
            if (tLen < 1e-12) {
                tx = 0; ty = 0; tz = 1;
            } else {
                tx /= tLen; ty /= tLen; tz /= tLen;
            }
            tangents[i * 3] = tx;
            tangents[i * 3 + 1] = ty;
            tangents[i * 3 + 2] = tz;
        }

        // 3. Setup initial seed blade normal orthogonal to initial tangent
        double bLen = Math.sqrt(bladeNormX * bladeNormX + bladeNormY * bladeNormY + bladeNormZ * bladeNormZ);
        if (bLen < 1e-12) {
            bladeNormX = 0; bladeNormY = 1; bladeNormZ = 0;
        } else {
            bladeNormX /= bLen; bladeNormY /= bLen; bladeNormZ /= bLen;
        }
        bladeNorms[0] = bladeNormX;
        bladeNorms[1] = bladeNormY;
        bladeNorms[2] = bladeNormZ;

        // 4. Build rotation-minimizing frame along the trajectory
        RotationMinimizingFrames.build(positions, tangents, bladeNorms, openNorms, count, false);

        // 5. Precompute elliptical spatial width profile W(s)
        for (int i = 0; i < count; i++) {
            double sNorm = arcLengths[i] / totalLength; // in [0, 1]
            sNorm = Math.clamp(sNorm, 0.0, 1.0);
            double profile = 2.0 * Math.sqrt(Math.max(0.0, sNorm * (1.0 - sNorm))); // 0 at ends, 1 at center
            halfWidths[i] = this.maxWidth * profile;
        }

        // 6. Pre-generate topology indices for ribbon mesh
        int triIdx = 0;
        for (int i = 0; i < count - 1; i++) {
            int topA = i * 2;
            int botA = topA + 1;
            int topB = (i + 1) * 2;
            int botB = topB + 1;

            meshIndices[triIdx++] = topA;
            meshIndices[triIdx++] = topB;
            meshIndices[triIdx++] = botA;

            meshIndices[triIdx++] = botA;
            meshIndices[triIdx++] = topB;
            meshIndices[triIdx++] = botB;
        }

        this.currentTime = 0.0;
        updateState(0.0);
    }

    /**
     * Steps simulation time forward by dt and updates ribbon geometry and force fields.
     */
    public void step(double dt) {
        if (dt <= 0 || !Double.isFinite(dt)) return;
        double nextTime = currentTime + dt;
        finite(nextTime, "time");
        currentTime = nextTime;
        updateState(currentTime);
    }

    /**
     * Evaluates lifecycle opening ratio and updates ribbon mesh buffer vertices.
     */
    public void setTime(double t) {
        finite(t, "time");
        this.currentTime = Math.max(0.0, t);
        updateState(currentTime);
    }

    private void updateState(double t) {
        if (sampleCount < 2) return;

        // Lifecycle evaluation
        if (t <= 0.0) {
            currentPhase = Phase.CLOSED;
            currentOpeningRatio = 0.0;
            blastIntensity = 0.0;
        } else if (t < tOpen) {
            currentPhase = Phase.OPENING;
            double tau = t / tOpen; // in (0, 1)
            // Underdamped vibration response starting at 0 with zero initial velocity
            double lambda = 1.6;
            double omega = Math.PI;
            double env = Math.exp(-lambda * tau);
            double osc = Math.cos(omega * tau) + (lambda / omega) * Math.sin(omega * tau);
            // Normalize the spring endpoint to 1; sin(pi*tau) makes both end slopes 0.
            currentOpeningRatio = Math.max(0.0, (1.0 - env * osc) / (1.0 + Math.exp(-lambda)));
            blastIntensity = 0.0;
        } else if (t < tHold) {
            currentPhase = Phase.HOLDING;
            // Stable hold with subtle flutter
            double holdU = (t - tOpen) / (tHold - tOpen);
            double window = Math.sin(Math.PI * holdU);
            double flutter = 0.03 * window * window * Math.sin(16.0 * Math.PI * (t - tOpen));
            currentOpeningRatio = 1.0 + flutter;
            blastIntensity = 0.0;
        } else if (t < tTotal) {
            currentPhase = Phase.COLLAPSING;
            double closeDuration = Math.max(1e-6, tTotal - tHold);
            double tauClose = (t - tHold) / closeDuration; // in [0, 1]
            // Late collapse with a short deceleration to zero terminal velocity.
            currentOpeningRatio = 1.0 - smooth(tauClose * tauClose);
            blastIntensity = 0.0;
        } else {
            currentPhase = Phase.CLOSED;
            currentOpeningRatio = 0.0;
            // Collapse blast window
            double blastAge = t - tTotal;
            if (blastAge <= blastDuration) {
                double u = blastAge / blastDuration;
                blastIntensity = 16.0 * u * u * (1.0 - u) * (1.0 - u);
            } else {
                blastIntensity = 0.0;
            }
        }

        // Update mesh vertex positions, normals, and UVs (0 heap allocation)
        for (int i = 0; i < sampleCount; i++) {
            int pIdx = i * 3;
            double cx = positions[pIdx];
            double cy = positions[pIdx + 1];
            double cz = positions[pIdx + 2];

            double nx = openNorms[pIdx];
            double ny = openNorms[pIdx + 1];
            double nz = openNorms[pIdx + 2];

            double bx = bladeNorms[pIdx];
            double by = bladeNorms[pIdx + 1];
            double bz = bladeNorms[pIdx + 2];

            double w = halfWidths[i] * currentOpeningRatio;

            // Upper rim: C + w * N
            int vTop = i * 2;
            int vTop3 = vTop * 3;
            aperturePositions[vTop3] = cx + w * nx;
            aperturePositions[vTop3 + 1] = cy + w * ny;
            aperturePositions[vTop3 + 2] = cz + w * nz;
            meshPositions[vTop3] = (float) aperturePositions[vTop3];
            meshPositions[vTop3 + 1] = (float) aperturePositions[vTop3 + 1];
            meshPositions[vTop3 + 2] = (float) aperturePositions[vTop3 + 2];

            meshNormals[vTop3] = (float) bx;
            meshNormals[vTop3 + 1] = (float) by;
            meshNormals[vTop3 + 2] = (float) bz;

            int vTop2 = vTop * 2;
            meshUvs[vTop2] = (float) (arcLengths[i] / totalLength);
            meshUvs[vTop2 + 1] = 1.0f;

            // Lower rim: C - w * N
            int vBot = vTop + 1;
            int vBot3 = vBot * 3;
            aperturePositions[vBot3] = cx - w * nx;
            aperturePositions[vBot3 + 1] = cy - w * ny;
            aperturePositions[vBot3 + 2] = cz - w * nz;
            meshPositions[vBot3] = (float) aperturePositions[vBot3];
            meshPositions[vBot3 + 1] = (float) aperturePositions[vBot3 + 1];
            meshPositions[vBot3 + 2] = (float) aperturePositions[vBot3 + 2];

            meshNormals[vBot3] = (float) bx;
            meshNormals[vBot3 + 1] = (float) by;
            meshNormals[vBot3 + 2] = (float) bz;

            int vBot2 = vBot * 2;
            meshUvs[vBot2] = (float) (arcLengths[i] / totalLength);
            meshUvs[vBot2 + 1] = 0.0f;
        }
        updateMeshNormals();
    }

    private void updateMeshNormals() {
        Arrays.fill(meshNormals, 0, activeVertexCount() * 3, 0.0f);
        for (int i = 0; i < activeIndexCount(); i += 3) {
            int a = meshIndices[i] * 3, b = meshIndices[i + 1] * 3, c = meshIndices[i + 2] * 3;
            double ux = meshPositions[b] - meshPositions[a], uy = meshPositions[b + 1] - meshPositions[a + 1], uz = meshPositions[b + 2] - meshPositions[a + 2];
            double vx = meshPositions[c] - meshPositions[a], vy = meshPositions[c + 1] - meshPositions[a + 1], vz = meshPositions[c + 2] - meshPositions[a + 2];
            float nx = (float) (uy * vz - uz * vy), ny = (float) (uz * vx - ux * vz), nz = (float) (ux * vy - uy * vx);
            meshNormals[a] += nx; meshNormals[a + 1] += ny; meshNormals[a + 2] += nz;
            meshNormals[b] += nx; meshNormals[b + 1] += ny; meshNormals[b + 2] += nz;
            meshNormals[c] += nx; meshNormals[c + 1] += ny; meshNormals[c + 2] += nz;
        }
        for (int i = 0; i < activeVertexCount(); i++) {
            int v = i * 3, frame = (i / 2) * 3;
            double len = Math.hypot(Math.hypot(meshNormals[v], meshNormals[v + 1]), meshNormals[v + 2]);
            if (len > 1e-12) {
                meshNormals[v] /= (float) len; meshNormals[v + 1] /= (float) len; meshNormals[v + 2] /= (float) len;
            } else {
                meshNormals[v] = (float) bladeNorms[frame]; meshNormals[v + 1] = (float) bladeNorms[frame + 1]; meshNormals[v + 2] = (float) bladeNorms[frame + 2];
            }
        }
    }

    /**
     * Evaluates total acceleration on a particle/entity at position (px, py, pz).
     * Output vector is written into out[0..2]. Zero heap allocations.
     *
     * @param px  Query point X
     * @param py  Query point Y
     * @param pz  Query point Z
     * @param out Array of length at least 3 to receive acceleration [ax, ay, az]
     */
    public void sampleAcceleration(double px, double py, double pz, double[] out) {
        output(out); finite(px, "px"); finite(py, "py"); finite(pz, "pz");
        out[0] = 0.0;
        out[1] = 0.0;
        out[2] = 0.0;

        if (sampleCount < 2 || (currentOpeningRatio <= 1e-6 && blastIntensity <= 1e-6)) {
            return;
        }

        // 1. Find closest point on the piecewise-linear spline trajectory
        double bestDistSq = Double.POSITIVE_INFINITY;
        double qx = 0, qy = 0, qz = 0;
        double tx = 0, ty = 0, tz = 1;

        for (int i = 0; i < sampleCount - 1; i++) {
            int pA = i * 3, pB = (i + 1) * 3;
            double ax = positions[pA], ay = positions[pA + 1], az = positions[pA + 2];
            double bx = positions[pB], by = positions[pB + 1], bz = positions[pB + 2];

            double segX = bx - ax, segY = by - ay, segZ = bz - az;
            double segLenSq = segX * segX + segY * segY + segZ * segZ;
            if (segLenSq < 1e-18) continue;

            double u = ((px - ax) * segX + (py - ay) * segY + (pz - az) * segZ) / segLenSq;
            u = Math.clamp(u, 0.0, 1.0);

            double cx = ax + u * segX;
            double cy = ay + u * segY;
            double cz = az + u * segZ;

            double dx = px - cx, dy = py - cy, dz = pz - cz;
            double dSq = dx * dx + dy * dy + dz * dz;

            if (dSq < bestDistSq) {
                bestDistSq = dSq;
                qx = cx; qy = cy; qz = cz;

                // Interpolated tangent
                double tAx = tangents[pA], tAy = tangents[pA + 1], tAz = tangents[pA + 2];
                double tBx = tangents[pB], tBy = tangents[pB + 1], tBz = tangents[pB + 2];
                tx = (1.0 - u) * tAx + u * tBx;
                ty = (1.0 - u) * tAy + u * tBy;
                tz = (1.0 - u) * tAz + u * tBz;
            }
        }

        if (!Double.isFinite(bestDistSq)) return;

        double r = Math.sqrt(bestDistSq);
        double maxEffectRadius = Math.max(suctionRadius, blastRadius);
        if (r > maxEffectRadius) return;

        double dx = px - qx;
        double dy = py - qy;
        double dz = pz - qz;

        double tLen = Math.sqrt(tx * tx + ty * ty + tz * tz);
        if (tLen > 1e-12) {
            tx /= tLen; ty /= tLen; tz /= tLen;
        }

        double ax = 0.0, ay = 0.0, az = 0.0;

        // 2. Regularized Inward Vacuum Suction
        if (currentOpeningRatio > 1e-6 && r < suctionRadius) {
            double eps2 = regularizationEpsilon * regularizationEpsilon;
            double denom = bestDistSq + eps2; // Regularized denominator: strictly > 0, zero singularity eliminated
            double falloff = 1.0 - r / suctionRadius;
            falloff *= falloff;

            double suctionCoeff = -suctionStrength * currentOpeningRatio * (falloff / denom);
            ax += suctionCoeff * dx;
            ay += suctionCoeff * dy;
            az += suctionCoeff * dz;

            // Swirl / vorticity: T x d
            if (swirlStrength != 0.0) {
                double swirlX = ty * dz - tz * dy;
                double swirlY = tz * dx - tx * dz;
                double swirlZ = tx * dy - ty * dx;
                double swirlCoeff = swirlStrength * currentOpeningRatio * (falloff / denom);
                ax += swirlCoeff * swirlX;
                ay += swirlCoeff * swirlY;
                az += swirlCoeff * swirlZ;
            }
        }

        // 3. Post-Collapse Blast Impulse
        if (blastIntensity > 1e-6 && r < blastRadius) {
            double sigma = blastRadius * 0.35;
            double gauss = Math.exp(-bestDistSq / (2.0 * sigma * sigma));
            double invR = 1.0 / Math.sqrt(bestDistSq + regularizationEpsilon * regularizationEpsilon);
            double blastCoeff = blastStrength * blastIntensity * gauss * invR;

            ax += blastCoeff * dx;
            ay += blastCoeff * dy;
            az += blastCoeff * dz;
        }

        // 4. Maximum acceleration clamp
        double aMag = Math.sqrt(ax * ax + ay * ay + az * az);
        if (aMag > maxAcceleration) {
            double invMag = maxAcceleration / aMag;
            ax *= invMag;
            ay *= invMag;
            az *= invMag;
        }

        out[0] = ax;
        out[1] = ay;
        out[2] = az;
    }

    /**
     * Evaluates optical distortion displacement vector for screen refraction at point (px, py, pz).
     * Output displacement vector is written into out[0..2].
     */
    public void sampleDistortion(double px, double py, double pz, double[] out) {
        output(out); finite(px, "px"); finite(py, "py"); finite(pz, "pz");
        out[0] = 0.0;
        out[1] = 0.0;
        out[2] = 0.0;

        if (sampleCount < 2 || currentOpeningRatio <= 1e-6) return;

        double bestDistSq = Double.POSITIVE_INFINITY;
        int bestIdx = 0;
        double bestU = 0.0;
        for (int i = 0; i < sampleCount - 1; i++) {
            int pIdx = i * 3, b = pIdx + 3;
            double sx = positions[b] - positions[pIdx], sy = positions[b + 1] - positions[pIdx + 1], sz = positions[b + 2] - positions[pIdx + 2];
            double len2 = sx * sx + sy * sy + sz * sz;
            if (len2 <= 1e-18) continue;
            double u = Math.clamp(((px - positions[pIdx]) * sx + (py - positions[pIdx + 1]) * sy + (pz - positions[pIdx + 2]) * sz) / len2, 0.0, 1.0);
            double dx = px - (positions[pIdx] + u * sx);
            double dy = py - (positions[pIdx + 1] + u * sy);
            double dz = pz - (positions[pIdx + 2] + u * sz);
            double dSq = dx * dx + dy * dy + dz * dz;
            if (dSq < bestDistSq) {
                bestDistSq = dSq;
                bestIdx = i;
                bestU = u;
            }
        }

        double r = Math.sqrt(bestDistSq);
        if (!Double.isFinite(bestDistSq)) return;
        double s = (arcLengths[bestIdx] + bestU * (arcLengths[bestIdx + 1] - arcLengths[bestIdx])) / totalLength;
        double width = maxWidth * 2.0 * Math.sqrt(Math.max(0.0, s * (1.0 - s)));
        double maxDistortDist = width * currentOpeningRatio * 3.5;
        if (r > maxDistortDist || maxDistortDist <= 1e-6) return;

        double falloff = 1.0 - bestDistSq / (maxDistortDist * maxDistortDist);
        falloff = falloff * falloff * falloff;
        double strength = currentOpeningRatio * falloff;

        int bIdx = bestIdx * 3;
        double bx = (1.0 - bestU) * bladeNorms[bIdx] + bestU * bladeNorms[bIdx + 3];
        double by = (1.0 - bestU) * bladeNorms[bIdx + 1] + bestU * bladeNorms[bIdx + 4];
        double bz = (1.0 - bestU) * bladeNorms[bIdx + 2] + bestU * bladeNorms[bIdx + 5];
        double len = Math.hypot(Math.hypot(bx, by), bz);
        if (len <= 1e-12) { bx = bladeNorms[bIdx]; by = bladeNorms[bIdx + 1]; bz = bladeNorms[bIdx + 2]; len = 1.0; }
        out[0] = bx / len * strength;
        out[1] = by / len * strength;
        out[2] = bz / len * strength;
    }

    private static double smooth(double u) {
        u = Math.clamp(u, 0.0, 1.0);
        return u * u * u * (10.0 + u * (-15.0 + 6.0 * u));
    }
    private static void finite(double value, String name) {
        if (!Double.isFinite(value)) throw new IllegalArgumentException(name + " must be finite");
    }
    private static void output(double[] out) {
        if (out == null || out.length < 3) throw new IllegalArgumentException("output requires three components");
    }

    // --- Accessors for zero-allocation rendering integration ---

    public int sampleCount() { return sampleCount; }
    public double currentOpeningRatio() { return currentOpeningRatio; }
    public Phase currentPhase() { return currentPhase; }
    public double blastIntensity() { return blastIntensity; }
    public double totalLength() { return totalLength; }
    public double currentTime() { return currentTime; }

    public float[] meshPositions() { return meshPositions; }
    public double suctionRadius() { return suctionRadius; }
    public double blastRadius() { return blastRadius; }
    /** Read-only packed xyz view, updated by setTime; upper/lower rims match mesh vertex order. */
    public double[] aperturePositions() { return aperturePositions; }
    public float[] meshNormals() { return meshNormals; }
    public float[] meshUvs() { return meshUvs; }
    public int[] meshIndices() { return meshIndices; }
    public int activeVertexCount() { return sampleCount * 2; }
    public int activeIndexCount() { return Math.max(0, sampleCount - 1) * 6; }
}
