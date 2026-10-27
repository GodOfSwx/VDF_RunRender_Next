package dev.archetype.vfx.core;

import dev.archetype.vfx.core.Model.ElectricArcDistribution;
import dev.archetype.vfx.core.Model.ElectricArcFieldGeometry;
import dev.archetype.vfx.core.playback.ElectricArcBuffer;

/**
 * Pure Java deterministic generator for ElectricArcField geometry.
 * Complies with strict core boundaries: zero external dependencies,
 * targeted zero-allocation design during steady-state generation (pending formal profiling),
 * and bit-identical reproducibility.
 */
public final class ElectricArcGenerator {

    // Explicit salt constants
    public static final long SALT_BASE         = 0x517cc1b727220a95L;
    public static final long SALT_STRIKE       = 0x3b849b23f2f73042L;
    public static final long SALT_THETA        = 0x2222222222222222L;
    public static final long SALT_PHI          = 0x3333333333333333L;
    public static final long SALT_DIR          = 0x4444444444444444L;
    public static final long SALT_JITTER_1     = 0x5555555555555555L;
    public static final long SALT_JITTER_2     = 0x6666666666666666L;
    public static final long SALT_FORK_TRIG    = 0x7777777777777777L;
    public static final long SALT_FORK_POS     = 0x8888888888888888L;
    public static final long SALT_FORK_DIR     = 0x9999999999999999L;
    public static final long SALT_SPAN         = 0xaaaaaaaaaaaaaaaaL;
    public static final long SALT_CYL_Y0       = 0xbbbbbbbbbbbbbbbbL;
    public static final long SALT_CYL_Y1       = 0xccccccccccccccccL;
    public static final long SALT_CYL_DTHETA   = 0xddddddddddddddddL;

    private ElectricArcGenerator() {}

    /**
     * Package-private helper to compute an orthonormal basis (T, N1, N2) from a tangent vector.
     * When ||T|| < 1e-12, safely falls back to T = (0, 1, 0), N1 = (1, 0, 0), N2 = (0, 0, 1).
     *
     * @param tx x-component of tangent
     * @param ty y-component of tangent
     * @param tz z-component of tangent
     * @param outBasis 9-element double array: outBasis[0..2] = T, outBasis[3..5] = N1, outBasis[6..8] = N2
     */
    static void computeBasis(double tx, double ty, double tz, double[] outBasis) {
        double len = Math.sqrt(tx * tx + ty * ty + tz * tz);
        if (len < 1e-12) {
            outBasis[0] = 0.0; outBasis[1] = 1.0; outBasis[2] = 0.0;
            outBasis[3] = 1.0; outBasis[4] = 0.0; outBasis[5] = 0.0;
            outBasis[6] = 0.0; outBasis[7] = 0.0; outBasis[8] = 1.0;
            return;
        }
        tx /= len; ty /= len; tz /= len;
        outBasis[0] = tx; outBasis[1] = ty; outBasis[2] = tz;

        double ax = Math.abs(tx) < 0.8 ? 1.0 : 0.0;
        double ay = ax == 0.0 ? 1.0 : 0.0;
        double az = 0.0;

        // N1 = cross(T, A) / norm
        double n1x = ty * az - tz * ay;
        double n1y = tz * ax - tx * az;
        double n1z = tx * ay - ty * ax;
        double n1Len = Math.sqrt(n1x * n1x + n1y * n1y + n1z * n1z);
        if (n1Len < 1e-12) {
            n1x = 1.0; n1y = 0.0; n1z = 0.0;
        } else {
            n1x /= n1Len; n1y /= n1Len; n1z /= n1Len;
        }
        outBasis[3] = n1x; outBasis[4] = n1y; outBasis[5] = n1z;

        // N2 = cross(T, N1)
        double n2x = ty * n1z - tz * n1y;
        double n2y = tz * n1x - tx * n1z;
        double n2z = tx * n1y - ty * n1x;
        outBasis[6] = n2x; outBasis[7] = n2y; outBasis[8] = n2z;
    }

    /**
     * Package-private production helper for computing a node along a spherical arc on a sphere of radius maxR.
     * Evaluates:
     *   P_base(u) = maxR * (d_start * cos(u * deltaTheta) + t * sin(u * deltaTheta))
     * When jitter != 0 and 0 < u < 1:
     *   Displaces along the binormal on the sphere surface: disp = jitter * sin(pi * u) * j1
     *   Reprojects strictly to radius maxR via a joint scale factor s = max(maxR, |disp|):
     *     v = (maxR / s) * n + (disp / s) * b_bin
     *     P_final = maxR * (v / ||v||)
     * Guaranteed to never divide by sin(deltaTheta); immune to overflow/underflow across all orders of magnitude.
     */
    static void computeSphericalArcPoint(
            double maxR,
            double dStartX, double dStartY, double dStartZ,
            double tx, double ty, double tz,
            double deltaTheta,
            double u,
            double jitter,
            double j1,
            double[] outX, double[] outY, double[] outZ, int index) {
        double cosAngle = Math.cos(u * deltaTheta);
        double sinAngle = Math.sin(u * deltaTheta);
        double nx = dStartX * cosAngle + tx * sinAngle;
        double ny = dStartY * cosAngle + ty * sinAngle;
        double nz = dStartZ * cosAngle + tz * sinAngle;
        double bx = maxR * nx;
        double by = maxR * ny;
        double bz = maxR * nz;

        if (jitter != 0.0 && u > 0.0 && u < 1.0) {
            double tkx = -dStartX * sinAngle + tx * cosAngle;
            double tky = -dStartY * sinAngle + ty * cosAngle;
            double tkz = -dStartZ * sinAngle + tz * cosAngle;

            double bx_bin = ny * tkz - nz * tky;
            double by_bin = nz * tkx - nx * tkz;
            double bz_bin = nx * tky - ny * tkx;
            double binLen = Math.sqrt(bx_bin * bx_bin + by_bin * by_bin + bz_bin * bz_bin);
            if (binLen > 0.0) {
                bx_bin /= binLen; by_bin /= binLen; bz_bin /= binLen;
            }

            double env = Math.sin(Math.PI * u);
            double disp = jitter * env * j1;

            double absDisp = Math.abs(disp);
            double s = Math.max(maxR, absDisp);
            if (s > 0.0) {
                double wRadial = maxR / s;
                double wJitter = disp / s;
                double vx = wRadial * nx + wJitter * bx_bin;
                double vy = wRadial * ny + wJitter * by_bin;
                double vz = wRadial * nz + wJitter * bz_bin;
                double vNorm = Math.sqrt(vx * vx + vy * vy + vz * vz);
                if (vNorm > 0.0) {
                    double invNorm = maxR / vNorm;
                    outX[index] = vx * invNorm;
                    outY[index] = vy * invNorm;
                    outZ[index] = vz * invNorm;
                    return;
                }
            }
        }
        outX[index] = bx;
        outY[index] = by;
        outZ[index] = bz;
    }

    /**
     * Generates all electric arcs and forks deterministically into the reusable ElectricArcBuffer.
     */
    public static void generate(
            ElectricArcBuffer out,
            ElectricArcFieldGeometry spec,
            double ageSeconds,
            long particleRandomSeed,
            long phaseVisit,
            long componentHash
    ) {
        out.clear();
        int arcCount = spec.arcCount();
        int S = spec.segments();
        int S_fork = S / 2;
        int maxNodesPerArc = (S + 1) + (S_fork > 0 ? (S_fork + 1) : 0);
        int maxStrips = arcCount * 2;
        out.ensureCapacity(arcCount * maxNodesPerArc, maxStrips);

        long arcBaseSeed = ParticleFieldSampler.hash64(
                particleRandomSeed ^ spec.seed(),
                componentHash ^ phaseVisit,
                SALT_BASE
        );

        double f = spec.pulseFrequency();
        long k_pulse = f > 0 ? (long) Math.floor(ageSeconds * f) : 0L;
        double tau = f > 0 ? (ageSeconds * f - Math.floor(ageSeconds * f)) : 0.0;
        double intensity = f > 0 ? Math.sin(Math.PI * tau) : 1.0;

        double minR = spec.minRadius();
        double maxR = spec.maxRadius();
        double jitter = spec.jitter();
        double width = spec.width();
        boolean surfaceFollow = spec.surfaceFollow();
        ElectricArcDistribution dist = spec.distribution();

        double[] basis = out.scratchBasis;

        for (int arcIdx = 0; arcIdx < arcCount; arcIdx++) {
            long strikeSeed = ParticleFieldSampler.hash64(arcBaseSeed ^ k_pulse, (long) arcIdx, SALT_STRIKE);

            int mainStartNode = out.totalNodes;
            int mainNodeCount = S + 1;

            if (dist == ElectricArcDistribution.SPHERE && surfaceFollow) {
                // Sphere Surface Follow: great-circle arc on sphere surface of radius maxR
                double u_theta = ParticleFieldSampler.toUnit(ParticleFieldSampler.hash64(strikeSeed, 1L, SALT_THETA));
                double u_phi = ParticleFieldSampler.toUnit(ParticleFieldSampler.hash64(strikeSeed, 2L, SALT_PHI));
                double theta = 2.0 * Math.PI * u_theta;
                double cosPhi = 2.0 * u_phi - 1.0;
                double sinPhi = Math.sqrt(Math.max(0.0, 1.0 - cosPhi * cosPhi));
                double d_startX = sinPhi * Math.cos(theta);
                double d_startY = cosPhi;
                double d_startZ = sinPhi * Math.sin(theta);

                // Tangent vector on sphere surface at d_start
                double ax = Math.abs(d_startX) < 0.8 ? 1.0 : 0.0;
                double ay = ax == 0.0 ? 1.0 : 0.0;
                double az = 0.0;
                double e1x = d_startY * az - d_startZ * ay;
                double e1y = d_startZ * ax - d_startX * az;
                double e1z = d_startX * ay - d_startY * ax;
                double e1Len = Math.sqrt(e1x * e1x + e1y * e1y + e1z * e1z);
                e1x /= e1Len; e1y /= e1Len; e1z /= e1Len;

                double e2x = d_startY * e1z - d_startZ * e1y;
                double e2y = d_startZ * e1x - d_startX * e1z;
                double e2z = d_startX * e1y - d_startY * e1x;

                double u_dir = ParticleFieldSampler.toUnit(ParticleFieldSampler.hash64(strikeSeed, 3L, SALT_DIR));
                double psi = 2.0 * Math.PI * u_dir;
                double tx = e1x * Math.cos(psi) + e2x * Math.sin(psi);
                double ty = e1y * Math.cos(psi) + e2y * Math.sin(psi);
                double tz = e1z * Math.cos(psi) + e2z * Math.sin(psi);

                double u_span = ParticleFieldSampler.toUnit(ParticleFieldSampler.hash64(strikeSeed, 4L, SALT_SPAN));
                double deltaTheta = spec.surfaceSpan() * (0.5 + 0.5 * u_span);

                for (int k = 0; k <= S; k++) {
                    double u = (double) k / S;
                    double u_j1 = (k > 0 && k < S) ? ParticleFieldSampler.toUnit(ParticleFieldSampler.hash64(strikeSeed, 100L + 2L * k - 1L, SALT_JITTER_1)) : 0.5;
                    double j1 = 2.0 * u_j1 - 1.0;
                    computeSphericalArcPoint(
                            maxR,
                            d_startX, d_startY, d_startZ,
                            tx, ty, tz,
                            deltaTheta,
                            u,
                            (k > 0 && k < S) ? jitter : 0.0,
                            j1,
                            out.x, out.y, out.z, mainStartNode + k
                    );
                    out.width[mainStartNode + k] = width;
                    out.alpha[mainStartNode + k] = intensity;
                }
            } else {
                // 3D Chord Distributions: SPHERE (radial), CYLINDER, CONE
                double p0x, p0y, p0z;
                double pEndx, pEndy, pEndz;

                if (dist == ElectricArcDistribution.SPHERE) {
                    double u_theta = ParticleFieldSampler.toUnit(ParticleFieldSampler.hash64(strikeSeed, 1L, SALT_THETA));
                    double u_phi = ParticleFieldSampler.toUnit(ParticleFieldSampler.hash64(strikeSeed, 2L, SALT_PHI));
                    double theta = 2.0 * Math.PI * u_theta;
                    double cosPhi = 2.0 * u_phi - 1.0;
                    double sinPhi = Math.sqrt(Math.max(0.0, 1.0 - cosPhi * cosPhi));
                    double dx = sinPhi * Math.cos(theta);
                    double dy = cosPhi;
                    double dz = sinPhi * Math.sin(theta);
                    p0x = minR * dx; p0y = minR * dy; p0z = minR * dz;
                    pEndx = maxR * dx; pEndy = maxR * dy; pEndz = maxR * dz;
                } else if (dist == ElectricArcDistribution.CYLINDER) {
                    double u_theta = ParticleFieldSampler.toUnit(ParticleFieldSampler.hash64(strikeSeed, 1L, SALT_THETA));
                    double theta0 = 2.0 * Math.PI * u_theta;
                    double u_y0 = ParticleFieldSampler.toUnit(ParticleFieldSampler.hash64(strikeSeed, 10L, SALT_CYL_Y0));
                    double y0 = maxR * (2.0 * u_y0 - 1.0);
                    p0x = minR * Math.cos(theta0); p0y = y0; p0z = minR * Math.sin(theta0);

                    double u_dtheta = ParticleFieldSampler.toUnit(ParticleFieldSampler.hash64(strikeSeed, 12L, SALT_CYL_DTHETA));
                    double deltaTheta = (2.0 * u_dtheta - 1.0) * 0.5;
                    double theta1 = theta0 + deltaTheta;
                    double u_y1 = ParticleFieldSampler.toUnit(ParticleFieldSampler.hash64(strikeSeed, 11L, SALT_CYL_Y1));
                    double y1 = Math.clamp(y0 + maxR * (2.0 * u_y1 - 1.0), -maxR, maxR);
                    pEndx = maxR * Math.cos(theta1); pEndy = y1; pEndz = maxR * Math.sin(theta1);
                } else { // CONE
                    double u_theta = ParticleFieldSampler.toUnit(ParticleFieldSampler.hash64(strikeSeed, 1L, SALT_THETA));
                    double theta0 = 2.0 * Math.PI * u_theta;
                    p0x = minR * Math.cos(theta0); p0y = -minR; p0z = minR * Math.sin(theta0);
                    pEndx = maxR * Math.cos(theta0); pEndy = -maxR; pEndz = maxR * Math.sin(theta0);
                }

                computeBasis(pEndx - p0x, pEndy - p0y, pEndz - p0z, basis);
                double n1x = basis[3], n1y = basis[4], n1z = basis[5];
                double n2x = basis[6], n2y = basis[7], n2z = basis[8];

                for (int k = 0; k <= S; k++) {
                    double u = (double) k / S;
                    double bx = p0x + u * (pEndx - p0x);
                    double by = p0y + u * (pEndy - p0y);
                    double bz = p0z + u * (pEndz - p0z);

                    if (k > 0 && k < S) {
                        double u_j1 = ParticleFieldSampler.toUnit(ParticleFieldSampler.hash64(strikeSeed, 100L + 2L * k - 1L, SALT_JITTER_1));
                        double u_j2 = ParticleFieldSampler.toUnit(ParticleFieldSampler.hash64(strikeSeed, 100L + 2L * k, SALT_JITTER_2));
                        double j1 = 2.0 * u_j1 - 1.0;
                        double j2 = 2.0 * u_j2 - 1.0;
                        double env = Math.sin(Math.PI * u);
                        double dispX = jitter * env * (j1 * n1x + j2 * n2x);
                        double dispY = jitter * env * (j1 * n1y + j2 * n2y);
                        double dispZ = jitter * env * (j1 * n1z + j2 * n2z);
                        out.x[mainStartNode + k] = bx + dispX;
                        out.y[mainStartNode + k] = by + dispY;
                        out.z[mainStartNode + k] = bz + dispZ;
                    } else {
                        out.x[mainStartNode + k] = bx;
                        out.y[mainStartNode + k] = by;
                        out.z[mainStartNode + k] = bz;
                    }
                    out.width[mainStartNode + k] = width;
                    out.alpha[mainStartNode + k] = intensity;
                }
            }

            // Compute tangents along the main strip
            computeTangents(out, mainStartNode, mainNodeCount);

            // Register main strip
            int stripIdx = out.totalStrips++;
            out.stripStartNode[stripIdx] = mainStartNode;
            out.stripNodeCount[stripIdx] = mainNodeCount;
            out.isFork[stripIdx] = false;
            out.parentNodeIndex[stripIdx] = -1;
            out.totalNodes += mainNodeCount;

            // Fork Generation
            if (S_fork >= 1 && spec.forkChance() > 0) {
                double u_trig = ParticleFieldSampler.toUnit(ParticleFieldSampler.hash64(strikeSeed, 300L, SALT_FORK_TRIG));
                if (u_trig < spec.forkChance()) {
                    int k_fork;
                    if (S == 2) {
                        k_fork = 1;
                    } else if (S == 3) {
                        double u_pos = ParticleFieldSampler.toUnit(ParticleFieldSampler.hash64(strikeSeed, 301L, SALT_FORK_POS));
                        k_fork = 1 + (int) Math.floor(2.0 * u_pos);
                    } else {
                        int k_min = Math.max(1, (int) Math.floor(0.25 * S));
                        int k_max = Math.min(S - 1, (int) Math.floor(0.75 * S));
                        double u_pos = ParticleFieldSampler.toUnit(ParticleFieldSampler.hash64(strikeSeed, 301L, SALT_FORK_POS));
                        k_fork = k_min + (int) Math.floor((k_max - k_min + 1) * u_pos);
                    }

                    int forkStartNode = out.totalNodes;
                    int forkNodeCount = S_fork + 1;
                    int parentJunctionNode = mainStartNode + k_fork;

                    // Root of fork connects exactly to parent node
                    out.x[forkStartNode] = out.x[parentJunctionNode];
                    out.y[forkStartNode] = out.y[parentJunctionNode];
                    out.z[forkStartNode] = out.z[parentJunctionNode];
                    out.width[forkStartNode] = width * 0.6;
                    out.alpha[forkStartNode] = intensity;

                    double u_fdir = ParticleFieldSampler.toUnit(ParticleFieldSampler.hash64(strikeSeed, 302L, SALT_FORK_DIR));

                    if (dist == ElectricArcDistribution.SPHERE && surfaceFollow) {
                        // Fork on Sphere Surface
                        double qx = out.x[parentJunctionNode];
                        double qy = out.y[parentJunctionNode];
                        double qz = out.z[parentJunctionNode];
                        double qLen = Math.sqrt(qx * qx + qy * qy + qz * qz);
                        double nx = qx / qLen, ny = qy / qLen, nz = qz / qLen;

                        double ax = Math.abs(nx) < 0.8 ? 1.0 : 0.0;
                        double ay = ax == 0.0 ? 1.0 : 0.0;
                        double az = 0.0;
                        double e1x = ny * az - nz * ay;
                        double e1y = nz * ax - nx * az;
                        double e1z = nx * ay - ny * ax;
                        double e1Len = Math.sqrt(e1x * e1x + e1y * e1y + e1z * e1z);
                        e1x /= e1Len; e1y /= e1Len; e1z /= e1Len;

                        double e2x = ny * e1z - nz * e1y;
                        double e2y = nz * e1x - nx * e1z;
                        double e2z = nx * e1y - ny * e1x;

                        double phi_fork = 2.0 * Math.PI * u_fdir;
                        double tfx = e1x * Math.cos(phi_fork) + e2x * Math.sin(phi_fork);
                        double tfy = e1y * Math.cos(phi_fork) + e2y * Math.sin(phi_fork);
                        double tfz = e1z * Math.cos(phi_fork) + e2z * Math.sin(phi_fork);

                        double u_span = ParticleFieldSampler.toUnit(ParticleFieldSampler.hash64(strikeSeed, 4L, SALT_SPAN));
                        double deltaThetaFork = 0.5 * spec.surfaceSpan() * (0.5 + 0.5 * u_span);

                        for (int m = 1; m <= S_fork; m++) {
                            double u = (double) m / S_fork;
                            double u_fj1 = ParticleFieldSampler.toUnit(ParticleFieldSampler.hash64(strikeSeed, 400L + 2L * m - 1L, SALT_JITTER_1));
                            double j1 = 2.0 * u_fj1 - 1.0;
                            computeSphericalArcPoint(
                                    maxR,
                                    nx, ny, nz,
                                    tfx, tfy, tfz,
                                    deltaThetaFork,
                                    u,
                                    (0.5 * jitter),
                                    j1,
                                    out.x, out.y, out.z, forkStartNode + m
                            );
                            out.width[forkStartNode + m] = width * 0.6;
                            out.alpha[forkStartNode + m] = intensity;
                        }
                    } else {
                        // 3D Chord Fork
                        double tmainX = out.tx[parentJunctionNode];
                        double tmainY = out.ty[parentJunctionNode];
                        double tmainZ = out.tz[parentJunctionNode];
                        computeBasis(tmainX, tmainY, tmainZ, basis);
                        double n1x = basis[3], n1y = basis[4], n1z = basis[5];
                        double n2x = basis[6], n2y = basis[7], n2z = basis[8];

                        double phi_fork = 2.0 * Math.PI * u_fdir;
                        double nforkX = n1x * Math.cos(phi_fork) + n2x * Math.sin(phi_fork);
                        double nforkY = n1y * Math.cos(phi_fork) + n2y * Math.sin(phi_fork);
                        double nforkZ = n1z * Math.cos(phi_fork) + n2z * Math.sin(phi_fork);

                        double dforkX = tmainX * 0.7071067811865476 + nforkX * 0.7071067811865476;
                        double dforkY = tmainY * 0.7071067811865476 + nforkY * 0.7071067811865476;
                        double dforkZ = tmainZ * 0.7071067811865476 + nforkZ * 0.7071067811865476;

                        double mainChordLen = Math.sqrt(
                                (out.x[mainStartNode + S] - out.x[mainStartNode]) * (out.x[mainStartNode + S] - out.x[mainStartNode]) +
                                (out.y[mainStartNode + S] - out.y[mainStartNode]) * (out.y[mainStartNode + S] - out.y[mainStartNode]) +
                                (out.z[mainStartNode + S] - out.z[mainStartNode]) * (out.z[mainStartNode + S] - out.z[mainStartNode])
                        );
                        double forkLen = 0.5 * mainChordLen;

                        computeBasis(dforkX, dforkY, dforkZ, basis);
                        double fn1x = basis[3], fn1y = basis[4], fn1z = basis[5];
                        double fn2x = basis[6], fn2y = basis[7], fn2z = basis[8];

                        double rootX = out.x[forkStartNode];
                        double rootY = out.y[forkStartNode];
                        double rootZ = out.z[forkStartNode];

                        for (int m = 1; m <= S_fork; m++) {
                            double u = (double) m / S_fork;
                            double bx = rootX + u * forkLen * dforkX;
                            double by = rootY + u * forkLen * dforkY;
                            double bz = rootZ + u * forkLen * dforkZ;

                            double u_fj1 = ParticleFieldSampler.toUnit(ParticleFieldSampler.hash64(strikeSeed, 400L + 2L * m - 1L, SALT_JITTER_1));
                            double u_fj2 = ParticleFieldSampler.toUnit(ParticleFieldSampler.hash64(strikeSeed, 400L + 2L * m, SALT_JITTER_2));
                            double j1 = 2.0 * u_fj1 - 1.0;
                            double j2 = 2.0 * u_fj2 - 1.0;
                            double env = Math.sin(Math.PI * u);
                            double dispX = (0.5 * jitter) * env * (j1 * fn1x + j2 * fn2x);
                            double dispY = (0.5 * jitter) * env * (j1 * fn1y + j2 * fn2y);
                            double dispZ = (0.5 * jitter) * env * (j1 * fn1z + j2 * fn2z);

                            out.x[forkStartNode + m] = bx + dispX;
                            out.y[forkStartNode + m] = by + dispY;
                            out.z[forkStartNode + m] = bz + dispZ;
                            out.width[forkStartNode + m] = width * 0.6;
                            out.alpha[forkStartNode + m] = intensity;
                        }
                    }

                    // Compute tangents for fork strip
                    computeTangents(out, forkStartNode, forkNodeCount);

                    int forkStripIdx = out.totalStrips++;
                    out.stripStartNode[forkStripIdx] = forkStartNode;
                    out.stripNodeCount[forkStripIdx] = forkNodeCount;
                    out.isFork[forkStripIdx] = true;
                    out.parentNodeIndex[forkStripIdx] = parentJunctionNode;
                    out.totalNodes += forkNodeCount;
                }
            }
        }
    }

    private static void computeTangents(ElectricArcBuffer out, int startNode, int count) {
        if (count < 2) {
            if (count == 1) {
                out.tx[startNode] = 0.0;
                out.ty[startNode] = 1.0;
                out.tz[startNode] = 0.0;
            }
            return;
        }

        // Forward difference for first node
        double dx = out.x[startNode + 1] - out.x[startNode];
        double dy = out.y[startNode + 1] - out.y[startNode];
        double dz = out.z[startNode + 1] - out.z[startNode];
        double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 1e-12) { dx = 0; dy = 1; dz = 0; len = 1; }
        out.tx[startNode] = dx / len;
        out.ty[startNode] = dy / len;
        out.tz[startNode] = dz / len;

        // Central difference for internal nodes
        for (int i = 1; i < count - 1; i++) {
            int at = startNode + i;
            dx = out.x[at + 1] - out.x[at - 1];
            dy = out.y[at + 1] - out.y[at - 1];
            dz = out.z[at + 1] - out.z[at - 1];
            len = Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (len < 1e-12) { dx = out.tx[at - 1]; dy = out.ty[at - 1]; dz = out.tz[at - 1]; len = 1; }
            out.tx[at] = dx / len;
            out.ty[at] = dy / len;
            out.tz[at] = dz / len;
        }

        // Backward difference for last node
        int last = startNode + count - 1;
        dx = out.x[last] - out.x[last - 1];
        dy = out.y[last] - out.y[last - 1];
        dz = out.z[last] - out.z[last - 1];
        len = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len < 1e-12) { dx = 0; dy = 1; dz = 0; len = 1; }
        out.tx[last] = dx / len;
        out.ty[last] = dy / len;
        out.tz[last] = dz / len;
    }
}
