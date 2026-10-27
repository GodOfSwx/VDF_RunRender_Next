package dev.archetype.vfx.core;

/**
 * Deterministic density sampler and pseudo-random offset generator for volume fields.
 */
public final class VolumeDensity {

    public static final long SEED_XOR_SALT = 0x564F4C554D455F31L;

    private VolumeDensity() {}

    /**
     * Derives a deterministic 64-bit seed for volume field PRNG offsets.
     * Reuses ParticleFieldSampler.hash64 and incorporates component ID, phase visit,
     * and particle random seed.
     */
    public static long deriveSeed(int componentHashCode, long phaseVisit, long particleRandomSeed) {
        return ParticleFieldSampler.hash64((long) componentHashCode, phaseVisit, particleRandomSeed ^ SEED_XOR_SALT);
    }

    /**
     * Computes deterministic noise coordinate offsets in [0, 256) from seedV.
     * Writes [offsetX, offsetY, offsetZ] into outOffsets at offset.
     */
    public static void computeOffsets(long seedV, double[] outOffsets, int offset) {
        if (outOffsets == null || offset < 0 || offset + 3 > outOffsets.length) {
            throw new IllegalArgumentException("Invalid output array or offset");
        }
        outOffsets[offset] = 256.0 * ParticleFieldSampler.toUnit(ParticleFieldSampler.hash64(seedV, 1L, 0x58L));
        outOffsets[offset + 1] = 256.0 * ParticleFieldSampler.toUnit(ParticleFieldSampler.hash64(seedV, 2L, 0x59L));
        outOffsets[offset + 2] = 256.0 * ParticleFieldSampler.toUnit(ParticleFieldSampler.hash64(seedV, 3L, 0x5AL));
    }

    /**
     * Multiplies sample opacity, vertical falloffs, and noise factor:
     * factor = 0.75 + 0.25 * clamp(noise, -1, 1)
     * rho = sampleOpacity * bottomFalloff * topFalloff * factor
     */
    public static double combineDensity(double sampleOpacity, double bottomFalloff, double topFalloff, float noise) {
        if (!Double.isFinite(sampleOpacity) || sampleOpacity < 0.0 || sampleOpacity > 1.0) {
            throw new IllegalArgumentException("sampleOpacity must be in [0, 1]");
        }
        if (!Double.isFinite(bottomFalloff) || bottomFalloff < 0.0 || bottomFalloff > 1.0) {
            throw new IllegalArgumentException("bottomFalloff must be in [0, 1]");
        }
        if (!Double.isFinite(topFalloff) || topFalloff < 0.0 || topFalloff > 1.0) {
            throw new IllegalArgumentException("topFalloff must be in [0, 1]");
        }
        if (!Float.isFinite(noise)) {
            throw new IllegalArgumentException("noise must be finite");
        }

        float n = Math.clamp(noise, -1.0f, 1.0f);
        double factor = 0.75 + 0.25 * n;
        return sampleOpacity * bottomFalloff * topFalloff * factor;
    }

    /**
     * Samples local volume density at (localX, localY, localZ).
     * Returns 0.0 outside support or inside hollow cavity.
     */
    public static double sampleDensity(
            Model.VolumeFieldShape shape,
            double localX, double localY, double localZ,
            double radius, double height, double hollow,
            double sampleOpacity,
            double baseFalloff, double topFalloff,
            double noiseScale,
            double offsetX, double offsetY, double offsetZ
    ) {
        if (shape == null || shape == Model.VolumeFieldShape.CAPSULE
                || shape == Model.VolumeFieldShape.CONE
                || shape == Model.VolumeFieldShape.AURA_SHELL) {
            throw new IllegalArgumentException("Unsupported or null volume shape: " + shape);
        }
        if (!Double.isFinite(localX) || !Double.isFinite(localY) || !Double.isFinite(localZ)) {
            throw new IllegalArgumentException("Local coordinates must be finite");
        }
        if (!Double.isFinite(radius) || radius <= 0.0) {
            throw new IllegalArgumentException("radius must be positive and finite");
        }
        if (!Double.isFinite(height) || height <= 0.0) {
            throw new IllegalArgumentException("height must be positive and finite");
        }
        if (!Double.isFinite(hollow) || hollow < 0.0 || hollow >= 1.0) {
            throw new IllegalArgumentException("hollow must be in [0, 1)");
        }
        if (!Double.isFinite(sampleOpacity) || sampleOpacity < 0.0 || sampleOpacity > 1.0) {
            throw new IllegalArgumentException("sampleOpacity must be in [0, 1]");
        }
        if (!Double.isFinite(baseFalloff) || baseFalloff < 0.0 || baseFalloff > 1.0) {
            throw new IllegalArgumentException("baseFalloff must be in [0, 1]");
        }
        if (!Double.isFinite(topFalloff) || topFalloff < 0.0 || topFalloff > 1.0) {
            throw new IllegalArgumentException("topFalloff must be in [0, 1]");
        }
        if (!Double.isFinite(noiseScale) || noiseScale <= 0.0) {
            throw new IllegalArgumentException("noiseScale must be positive and finite");
        }
        if (!Double.isFinite(offsetX) || !Double.isFinite(offsetY) || !Double.isFinite(offsetZ)) {
            throw new IllegalArgumentException("Offsets must be finite");
        }

        double qx = localX / radius;
        double qy = 2.0 * localY / height;
        double qz = localZ / radius;

        if (shape == Model.VolumeFieldShape.SPHERE) {
            double qsq = qx * qx + qy * qy + qz * qz;
            if (qsq > 1.0) {
                return 0.0;
            }
            if (hollow > 0.0 && qsq < hollow * hollow) {
                return 0.0;
            }
        } else if (shape == Model.VolumeFieldShape.CYLINDER) {
            double qRadialSq = qx * qx + qz * qz;
            if (qRadialSq > 1.0 || Math.abs(qy) > 1.0) {
                return 0.0;
            }
            if (hollow > 0.0 && qRadialSq < hollow * hollow) {
                return 0.0;
            }
        }

        double v = (localY + 0.5 * height) / height;

        double bottom = (baseFalloff <= 0.0) ? 1.0 : ParticleFieldSampler.smoothstep(0.0, 1.0, v / baseFalloff);
        double top = (topFalloff <= 0.0) ? 1.0 : ParticleFieldSampler.smoothstep(0.0, 1.0, (1.0 - v) / topFalloff);

        float sx = (float) (noiseScale * qx + offsetX);
        float sy = (float) (noiseScale * qy + offsetY);
        float sz = (float) (noiseScale * qz + offsetZ);
        float noise = ParticleCurlNoise.sampleScalar(sx, sy, sz);

        return combineDensity(sampleOpacity, bottom, top, noise);
    }
}
