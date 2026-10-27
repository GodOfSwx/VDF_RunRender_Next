package dev.archetype.vfx.core;

import dev.archetype.vfx.core.playback.ParticleFieldBuffer;

import java.util.List;

/**
 * Deterministic analytical sampler for Model.ParticleFieldGeometry.
 * Core-pure implementation: pure Java math, SplitMix64 PRNG, Hamilton tier allocation.
 */
public final class ParticleFieldSampler {

    public static final long SALT_COMP = 0x9E3779B97F4A7C15L;
    public static final long SALT_SEED = 0xD1B54A32D192ED03L;
    public static final long SALT_RADIAL = 0x11111111L;
    public static final long SALT_THETA = 0x22222222L;
    public static final long SALT_HEIGHT = 0x33333333L;
    public static final long SALT_SPEED = 0x44444444L;
    public static final long SALT_WOBBLE = 0x55555555L;
    public static final long SALT_TWINKLE = 0x66666666L;
    public static final long SALT_SIZE = 0x77777777L;
    public static final long SALT_SHUFFLE_SEED = 0x51F1E7L;
    public static final long SALT_SHUFFLE_STEP = 0xABCDEFL;

    private ParticleFieldSampler() {}

    public static long hash64(long x, long y, long seed) {
        long h = x * 0x9e3779b97f4a7c15L ^ y * 0xd1b54a32d192ed03L ^ seed;
        h = (h ^ (h >>> 30)) * 0xbf58476d1ce4e5b9L;
        h = (h ^ (h >>> 27)) * 0x94d049bb133111ebL;
        return h ^ (h >>> 31);
    }

    public static double toUnit(long h) {
        return (h >>> 11) * 0x1.0p-53;
    }

    public static double smoothstep(double edge0, double edge1, double x) {
        double t = Math.clamp((x - edge0) / (edge1 - edge0), 0.0, 1.0);
        return t * t * (3.0 - 2.0 * t);
    }

    /**
     * Clamps and projects a 2D horizontal vector for Meander trajectory.
     * When rNow < 1e-12, falls back to direction theta0 to preserve minRadius.
     */
    static void projectMeanderCylinder(
            double px, double pz, double minR, double maxR, double wobbleAmp, double theta0,
            double[] outXz
    ) {
        double rNow = Math.hypot(px, pz);
        if (rNow < 1e-12) {
            if (minR > 0.0) {
                outXz[0] = minR * Math.cos(theta0);
                outXz[1] = minR * Math.sin(theta0);
            } else {
                outXz[0] = 0.0;
                outXz[1] = 0.0;
            }
        } else {
            double rClamped = Math.clamp(rNow, minR, maxR + wobbleAmp);
            double factor = rClamped / rNow;
            outXz[0] = px * factor;
            outXz[1] = pz * factor;
        }
    }

    /**
     * Clamps and projects a 3D spherical vector for Meander trajectory.
     * Handles:
     * 1. 3D vector zero fallback along (theta0, py) to preserve minRadius.
     * 2. Y-axis singularity fallback (rHoriz < 1e-12 but rAdj > 0) along theta0 to preserve spherical shell radius.
     */
    static void projectMeanderSphere(
            double px, double py, double pz,
            double minR, double maxR, double wobbleAmp,
            double yBot, double yTop,
            double theta0,
            double[] outXyz
    ) {
        double rNow = Math.sqrt(px * px + py * py + pz * pz);
        double pPrimeX, pPrimeY, pPrimeZ, rTarget;
        if (rNow < 1e-12) {
            if (minR > 0.0) {
                double zDir = Math.clamp(py / Math.max(1e-9, maxR), -1.0, 1.0);
                double rXy = Math.sqrt(Math.max(0.0, 1.0 - zDir * zDir));
                pPrimeX = rXy * Math.cos(theta0) * minR;
                pPrimeY = zDir * minR;
                pPrimeZ = rXy * Math.sin(theta0) * minR;
                rTarget = minR;
            } else {
                pPrimeX = 0.0;
                pPrimeY = 0.0;
                pPrimeZ = 0.0;
                rTarget = 0.0;
            }
        } else {
            double rClamped = Math.clamp(rNow, minR, maxR + wobbleAmp);
            double factor = rClamped / rNow;
            pPrimeX = px * factor;
            pPrimeY = py * factor;
            pPrimeZ = pz * factor;
            rTarget = rClamped;
        }
        double y = Math.clamp(pPrimeY, yBot, yTop);
        double rAdj = Math.sqrt(Math.max(0.0, rTarget * rTarget - y * y));
        double rHoriz = Math.hypot(pPrimeX, pPrimeZ);
        double x, z;
        if (rHoriz < 1e-12) {
            x = rAdj * Math.cos(theta0);
            z = rAdj * Math.sin(theta0);
        } else {
            x = pPrimeX * (rAdj / rHoriz);
            z = pPrimeZ * (rAdj / rHoriz);
        }
        outXyz[0] = x;
        outXyz[1] = y;
        outXyz[2] = z;
    }

    /**
     * Samples the particle field at timeSeconds into out buffer.
     * Steady-state zero allocation: reuses arrays in out.
     */
    public static void sample(
            Model.ParticleFieldGeometry geometry,
            long particleRandomSeed,
            long phaseVisit,
            long componentHash,
            double timeSeconds,
            ParticleFieldBuffer out
    ) {
        int n = geometry.numParticles();
        out.ensureCapacity(n);
        out.count = n;

        List<Model.ParticleTier> tiers = geometry.tiers();
        int tierCount = tiers.size();

        // 1. Hamilton allocation & Fisher-Yates shuffle
        long step1 = hash64(componentHash, phaseVisit, SALT_COMP);
        if (tierCount == 0) {
            for (int i = 0; i < n; i++) {
                out.tierIndex[i] = 0;
            }
        } else {
            double totalRatio = 0.0;
            for (int k = 0; k < tierCount; k++) {
                totalRatio += tiers.get(k).ratio();
            }
            if (totalRatio <= 0.0) totalRatio = 1.0;

            int allocatedSum = 0;
            for (int k = 0; k < tierCount; k++) {
                double exact = (n * tiers.get(k).ratio()) / totalRatio;
                int base = (int) Math.floor(exact);
                out.tierAlloc[k] = base;
                out.tierRemainders[k] = exact - base;
                out.tierOrder[k] = k;
                allocatedSum += base;
            }

            int remainderSlots = n - allocatedSum;
            // Exact insertion sort for tierOrder by remainder descending, tie-break strictly by smaller index k
            for (int i = 1; i < tierCount; i++) {
                int key = out.tierOrder[i];
                double remKey = out.tierRemainders[key];
                int j = i - 1;
                while (j >= 0) {
                    int other = out.tierOrder[j];
                    double remOther = out.tierRemainders[other];
                    int cmp = Double.compare(remKey, remOther);
                    boolean keyGreater = (cmp > 0) || (cmp == 0 && key < other);
                    if (keyGreater) {
                        out.tierOrder[j + 1] = out.tierOrder[j];
                        j--;
                    } else {
                        break;
                    }
                }
                out.tierOrder[j + 1] = key;
            }

            for (int r = 0; r < remainderSlots; r++) {
                out.tierAlloc[out.tierOrder[r]]++;
            }

            int cursor = 0;
            for (int k = 0; k < tierCount; k++) {
                int countK = out.tierAlloc[k];
                for (int c = 0; c < countK; c++) {
                    out.tierIndex[cursor++] = k;
                }
            }

            // Fisher-Yates deterministic shuffle
            long seed0_0 = hash64(particleRandomSeed ^ step1, 0L, SALT_SEED);
            long seedShuf = hash64(seed0_0, SALT_SHUFFLE_SEED, SALT_COMP);
            for (int j = n - 1; j > 0; j--) {
                long hj = hash64(seedShuf, (long) j, SALT_SHUFFLE_STEP);
                int swapIdx = (int) (toUnit(hj) * (j + 1));
                int temp = out.tierIndex[j];
                out.tierIndex[j] = out.tierIndex[swapIdx];
                out.tierIndex[swapIdx] = temp;
            }
        }

        // Geometry parameters
        double minR = geometry.minRadius();
        double maxR = geometry.maxRadius();
        double minH = geometry.minHeight();
        double maxH = geometry.maxHeight();
        double deltaH = maxH - minH;
        double speedMin = geometry.speedMin();
        double speedMax = geometry.speedMax();
        double speedDelta = speedMax - speedMin;
        double wobbleFreq = geometry.wobbleFrequency();
        double wobbleAmp = geometry.wobbleAmplitude();
        Model.ParticleShape shape = geometry.shape();
        Model.ParticleTrajectory traj = geometry.trajectory();

        // 2. Sample individual particles
        for (int i = 0; i < n; i++) {
            long seed0 = hash64(particleRandomSeed ^ step1, (long) i, SALT_SEED);
            double u_r = toUnit(hash64(seed0, 1L, SALT_RADIAL));
            double u_theta = toUnit(hash64(seed0, 2L, SALT_THETA));
            double u_h = toUnit(hash64(seed0, 3L, SALT_HEIGHT));
            double u_v = toUnit(hash64(seed0, 4L, SALT_SPEED));
            double u_phi = toUnit(hash64(seed0, 5L, SALT_WOBBLE));
            double u_twinkle = toUnit(hash64(seed0, 6L, SALT_TWINKLE));
            double u_size = toUnit(hash64(seed0, 7L, SALT_SIZE));

            double vi = speedMin + u_v * speedDelta;
            double theta0 = u_theta * (2.0 * Math.PI);
            double phi_i = u_phi * (2.0 * Math.PI);

            double x = 0.0;
            double y = 0.0;
            double z = 0.0;
            double envelope = 1.0;

            if (shape == Model.ParticleShape.CYLINDER) {
                double r0 = (minR == maxR) ? minR : Math.sqrt(minR * minR + u_r * (maxR * maxR - minR * minR));
                double y0 = minH + u_h * deltaH;
                double envY;
                if (deltaH <= 0.0) {
                    y = minH;
                    envY = 1.0;
                } else if (vi == 0.0) {
                    y = y0;
                    envY = 1.0;
                } else {
                    double offsetY = (y0 - minH) + vi * timeSeconds;
                    y = minH + (offsetY - deltaH * Math.floor(offsetY / deltaH));
                    double relY = (y - minH) / deltaH;
                    envY = smoothstep(0.0, 0.1, relY) * (1.0 - smoothstep(0.9, 1.0, relY));
                }

                if (traj == Model.ParticleTrajectory.VERTICAL_SURGE) {
                    double r = Math.max(0.0, r0 + wobbleAmp * Math.sin(2.0 * Math.PI * wobbleFreq * timeSeconds + phi_i));
                    x = r * Math.cos(theta0);
                    z = r * Math.sin(theta0);
                    envelope = envY;
                } else if (traj == Model.ParticleTrajectory.SPIRAL_UP) {
                    double r = Math.max(0.0, r0 + wobbleAmp * Math.sin(2.0 * Math.PI * wobbleFreq * timeSeconds + phi_i));
                    double omega = vi / Math.max(0.1, r0);
                    double theta = theta0 + omega * timeSeconds;
                    x = r * Math.cos(theta);
                    z = r * Math.sin(theta);
                    envelope = envY;
                } else { // MEANDER
                    double x0 = r0 * Math.cos(theta0);
                    double z0 = r0 * Math.sin(theta0);
                    double aDrift = 0.25 * (maxR - minR);
                    double aDriftY = 0.25 * deltaH;
                    double dx = aDrift * Math.sin(0.7 * vi * timeSeconds + phi_i) + wobbleAmp * Math.cos(2.0 * Math.PI * wobbleFreq * timeSeconds + phi_i);
                    double dz = aDrift * Math.cos(0.9 * vi * timeSeconds + phi_i) + wobbleAmp * Math.sin(2.0 * Math.PI * wobbleFreq * timeSeconds + phi_i);
                    double dy = (deltaH > 0.0) ? aDriftY * Math.sin(1.1 * vi * timeSeconds + phi_i) + wobbleAmp * Math.sin(2.0 * Math.PI * wobbleFreq * timeSeconds + phi_i) : 0.0;
                    y = Math.clamp(y0 + dy, minH, maxH);
                    double px = x0 + dx;
                    double pz = z0 + dz;
                    projectMeanderCylinder(px, pz, minR, maxR, wobbleAmp, theta0, out.scratchXyz);
                    x = out.scratchXyz[0];
                    z = out.scratchXyz[1];
                    envelope = 1.0;
                }
            } else if (shape == Model.ParticleShape.SPHERE) {
                double Ri = (minR == maxR) ? minR : StrictMath.cbrt(minR * minR * minR + u_r * (maxR * maxR * maxR - minR * minR * minR));
                double yBot = Math.max(-Ri, minH);
                double yTop = Math.min(Ri, maxH);

                if (yBot > yTop) {
                    x = 0.0;
                    y = minH;
                    z = 0.0;
                    envelope = 0.0;
                } else {
                    double deltaHSph = yTop - yBot;
                    if (traj == Model.ParticleTrajectory.VERTICAL_SURGE || traj == Model.ParticleTrajectory.SPIRAL_UP) {
                        double y0 = (deltaHSph <= 0.0) ? yBot : yBot + u_h * deltaHSph;
                        double envY;
                        if (deltaHSph <= 0.0) {
                            y = yBot;
                            envY = 1.0;
                        } else if (vi == 0.0) {
                            y = y0;
                            envY = 1.0;
                        } else {
                            double offsetY = (y0 - yBot) + vi * timeSeconds;
                            y = yBot + (offsetY - deltaHSph * Math.floor(offsetY / deltaHSph));
                            double relY = (y - yBot) / deltaHSph;
                            envY = smoothstep(0.0, 0.1, relY) * (1.0 - smoothstep(0.9, 1.0, relY));
                        }
                        double rCross = Math.sqrt(Math.max(0.0, Ri * Ri - y * y));
                        double r = Math.max(0.0, rCross + wobbleAmp * Math.sin(2.0 * Math.PI * wobbleFreq * timeSeconds + phi_i));

                        if (traj == Model.ParticleTrajectory.VERTICAL_SURGE) {
                            x = r * Math.cos(theta0);
                            z = r * Math.sin(theta0);
                        } else {
                            double omega = vi / Math.max(0.1, Ri);
                            double theta = theta0 + omega * timeSeconds;
                            x = r * Math.cos(theta);
                            z = r * Math.sin(theta);
                        }
                        envelope = envY;
                    } else { // MEANDER
                        double y0 = (deltaHSph <= 0.0) ? yBot : yBot + u_h * deltaHSph;
                        double r0 = Math.sqrt(Math.max(0.0, Ri * Ri - y0 * y0));
                        double x0 = r0 * Math.cos(theta0);
                        double z0 = r0 * Math.sin(theta0);
                        double aDrift = 0.25 * (maxR - minR);
                        double dx = aDrift * Math.sin(0.7 * vi * timeSeconds + phi_i) + wobbleAmp * Math.cos(2.0 * Math.PI * wobbleFreq * timeSeconds + phi_i);
                        double dz = aDrift * Math.cos(0.9 * vi * timeSeconds + phi_i) + wobbleAmp * Math.sin(2.0 * Math.PI * wobbleFreq * timeSeconds + phi_i);
                        double dy = (deltaHSph > 0.0) ? aDrift * Math.sin(1.1 * vi * timeSeconds + phi_i) + wobbleAmp * Math.sin(2.0 * Math.PI * wobbleFreq * timeSeconds + phi_i) : 0.0;
                        double px = x0 + dx;
                        double py = y0 + dy;
                        double pz = z0 + dz;
                        projectMeanderSphere(px, py, pz, minR, maxR, wobbleAmp, yBot, yTop, theta0, out.scratchXyz);
                        x = out.scratchXyz[0];
                        y = out.scratchXyz[1];
                        z = out.scratchXyz[2];
                        envelope = 1.0;
                    }
                }
            } else { // DISC
                if (deltaH > 0.0) {
                    // Thick disc behaves like CYLINDER
                    double r0 = (minR == maxR) ? minR : Math.sqrt(minR * minR + u_r * (maxR * maxR - minR * minR));
                    double y0 = minH + u_h * deltaH;
                    double envY;
                    if (vi == 0.0) {
                        y = y0;
                        envY = 1.0;
                    } else {
                        double offsetY = (y0 - minH) + vi * timeSeconds;
                        y = minH + (offsetY - deltaH * Math.floor(offsetY / deltaH));
                        double relY = (y - minH) / deltaH;
                        envY = smoothstep(0.0, 0.1, relY) * (1.0 - smoothstep(0.9, 1.0, relY));
                    }

                    if (traj == Model.ParticleTrajectory.VERTICAL_SURGE) {
                        double r = Math.max(0.0, r0 + wobbleAmp * Math.sin(2.0 * Math.PI * wobbleFreq * timeSeconds + phi_i));
                        x = r * Math.cos(theta0);
                        z = r * Math.sin(theta0);
                        envelope = envY;
                    } else if (traj == Model.ParticleTrajectory.SPIRAL_UP) {
                        double r = Math.max(0.0, r0 + wobbleAmp * Math.sin(2.0 * Math.PI * wobbleFreq * timeSeconds + phi_i));
                        double omega = vi / Math.max(0.1, r0);
                        double theta = theta0 + omega * timeSeconds;
                        x = r * Math.cos(theta);
                        z = r * Math.sin(theta);
                        envelope = envY;
                    } else { // MEANDER
                        double x0 = r0 * Math.cos(theta0);
                        double z0 = r0 * Math.sin(theta0);
                        double aDrift = 0.25 * (maxR - minR);
                        double aDriftY = 0.25 * deltaH;
                        double dx = aDrift * Math.sin(0.7 * vi * timeSeconds + phi_i) + wobbleAmp * Math.cos(2.0 * Math.PI * wobbleFreq * timeSeconds + phi_i);
                        double dz = aDrift * Math.cos(0.9 * vi * timeSeconds + phi_i) + wobbleAmp * Math.sin(2.0 * Math.PI * wobbleFreq * timeSeconds + phi_i);
                        double dy = aDriftY * Math.sin(1.1 * vi * timeSeconds + phi_i) + wobbleAmp * Math.sin(2.0 * Math.PI * wobbleFreq * timeSeconds + phi_i);
                        y = Math.clamp(y0 + dy, minH, maxH);
                        double px = x0 + dx;
                        double pz = z0 + dz;
                        projectMeanderCylinder(px, pz, minR, maxR, wobbleAmp, theta0, out.scratchXyz);
                        x = out.scratchXyz[0];
                        z = out.scratchXyz[1];
                        envelope = 1.0;
                    }
                } else {
                    // 2D flat disc (deltaH <= 0.0)
                    y = minH;
                    if (traj == Model.ParticleTrajectory.VERTICAL_SURGE) {
                        double r0 = (minR == maxR) ? minR : Math.sqrt(minR * minR + u_r * (maxR * maxR - minR * minR));
                        double r = Math.max(0.0, r0 + wobbleAmp * Math.sin(2.0 * Math.PI * wobbleFreq * timeSeconds + phi_i));
                        x = r * Math.cos(theta0);
                        z = r * Math.sin(theta0);
                        envelope = 1.0;
                    } else if (traj == Model.ParticleTrajectory.SPIRAL_UP) {
                        double deltaR = maxR - minR;
                        double r0 = minR + u_r * deltaR;
                        double r, theta, envR;
                        if (deltaR <= 0.0) {
                            r = minR;
                            theta = theta0 + (vi / Math.max(0.1, minR)) * timeSeconds;
                            envR = 1.0;
                        } else if (vi == 0.0) {
                            r = r0;
                            theta = theta0;
                            envR = 1.0;
                        } else {
                            double offsetR = (r0 - minR) + vi * timeSeconds;
                            r = minR + (offsetR - deltaR * Math.floor(offsetR / deltaR));
                            double relR = (r - minR) / deltaR;
                            envR = smoothstep(0.0, 0.1, relR) * (1.0 - smoothstep(0.9, 1.0, relR));
                            theta = theta0 + (vi / Math.max(0.1, r)) * timeSeconds;
                        }
                        x = r * Math.cos(theta);
                        z = r * Math.sin(theta);
                        envelope = envR;
                    } else { // MEANDER
                        double r0 = (minR == maxR) ? minR : Math.sqrt(minR * minR + u_r * (maxR * maxR - minR * minR));
                        double x0 = r0 * Math.cos(theta0);
                        double z0 = r0 * Math.sin(theta0);
                        double aDrift = 0.25 * (maxR - minR);
                        double dx = aDrift * Math.sin(0.7 * vi * timeSeconds + phi_i) + wobbleAmp * Math.cos(2.0 * Math.PI * wobbleFreq * timeSeconds + phi_i);
                        double dz = aDrift * Math.cos(0.9 * vi * timeSeconds + phi_i) + wobbleAmp * Math.sin(2.0 * Math.PI * wobbleFreq * timeSeconds + phi_i);
                        double px = x0 + dx;
                        double pz = z0 + dz;
                        projectMeanderCylinder(px, pz, minR, maxR, wobbleAmp, theta0, out.scratchXyz);
                        x = out.scratchXyz[0];
                        z = out.scratchXyz[1];
                        envelope = 1.0;
                    }
                }
            }

            // Tier properties (size, color, opacity, twinkle)
            int k = out.tierIndex[i];
            double size, rVal, gVal, bVal, alpha;
            if (tierCount == 0) {
                size = 0.05;
                rVal = 1.0;
                gVal = 1.0;
                bVal = 1.0;
                alpha = envelope;
            } else {
                Model.ParticleTier tier = tiers.get(k);
                size = Math.max(0.0001, tier.baseSize() + (2.0 * u_size - 1.0) * tier.sizeVariance());
                rVal = tier.r();
                gVal = tier.g();
                bVal = tier.b();
                double twinkle;
                if (tier.twinkleSpeed() <= 0.0) {
                    twinkle = 1.0;
                } else {
                    double thetaTwinkle = u_twinkle * (2.0 * Math.PI);
                    twinkle = 0.5 + 0.5 * Math.sin(2.0 * Math.PI * tier.twinkleSpeed() * timeSeconds + thetaTwinkle);
                }
                alpha = Math.clamp(tier.opacity() * envelope * twinkle, 0.0, 1.0);
            }

            out.x[i] = x;
            out.y[i] = y;
            out.z[i] = z;
            out.size[i] = size;
            out.r[i] = rVal;
            out.g[i] = gVal;
            out.b[i] = bVal;
            out.alpha[i] = alpha;
        }
    }
}
