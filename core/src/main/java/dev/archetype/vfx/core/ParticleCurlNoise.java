package dev.archetype.vfx.core;

/**
 * Deterministic, zero-allocation 3D divergence-free curl noise evaluator.
 * Evaluates the vector curl of a 3D potential field: v = curl(Psi) = (dPsi_z/dy - dPsi_y/dz, dPsi_x/dz - dPsi_z/dx, dPsi_y/dx - dPsi_x/dy).
 * Because divergence of curl is identically zero (div(curl(Psi)) = 0), this produces fluid-like,
 * solenoidal turbulence where particles never artificially collapse into sinks or explode from sources.
 */
public final class ParticleCurlNoise {

    private static final float EPSILON = 0.005f;
    private static final float INV_2_EPSILON = 1.0f / (2.0f * EPSILON);

    // Coordinate offsets for 3 independent scalar potential fields (Psi_x, Psi_y, Psi_z)
    private static final float O_YX = 31.416f;
    private static final float O_YY = 47.153f;
    private static final float O_YZ = 59.265f;

    private static final float O_ZX = 71.828f;
    private static final float O_ZY = 83.145f;
    private static final float O_ZZ = 97.618f;

    // Classic Perlin/Simplex permutation table
    private static final int[] PERM = new int[512];
    private static final float[] GRAD3 = {
            1, 1, 0,  -1, 1, 0,  1,-1, 0,  -1,-1, 0,
            1, 0, 1,  -1, 0, 1,  1, 0,-1,  -1, 0,-1,
            0, 1, 1,   0,-1, 1,  0, 1,-1,   0,-1,-1
    };

    static {
        int[] p = {
                151,160,137,91,90,15,131,13,201,95,96,53,194,233,7,225,140,36,103,30,69,142,
                8,99,37,240,21,10,23,190,6,148,247,120,234,75,0,26,197,62,94,252,219,203,117,
                35,11,32,57,177,33,88,237,149,56,87,174,20,125,136,171,168,68,175,74,165,71,
                134,139,48,27,166,77,146,158,231,83,111,229,122,60,211,133,230,220,105,92,41,
                55,46,245,40,244,102,143,54,65,25,63,161,1,216,80,73,209,76,132,187,208,89,
                18,169,200,196,135,130,116,188,159,86,164,100,109,198,173,186,3,64,52,217,226,
                250,124,123,5,202,38,147,118,126,255,82,85,212,207,206,59,227,47,16,58,17,182,
                189,28,42,223,183,170,213,119,248,152,2,44,154,163,70,221,153,101,155,167,43,
                172,9,129,22,39,253,19,98,108,110,79,113,224,232,178,185,112,104,218,246,97,
                228,251,34,242,193,238,210,144,12,191,179,162,241,81,51,145,235,249,14,239,
                107,49,192,214,31,181,199,106,157,184,84,204,176,115,121,50,45,127,4,150,254,
                138,236,205,93,222,114,67,29,24,72,243,141,128,195,78,66,215,61,156,180
        };
        for (int i = 0; i < 256; i++) {
            PERM[i] = p[i];
            PERM[256 + i] = p[i];
        }
    }

    private ParticleCurlNoise() {}

    /**
     * Evaluates divergence-free 3D curl velocity at the given position and time.
     * Writes (vx, vy, vz) into out[offset..offset+2]. Allocates ZERO objects on heap.
     */
    public static void evaluate(float x, float y, float z, float time, float scale, float strength, float[] out, int offset) {
        if (out == null || offset + 2 >= out.length || strength <= 0.00001f) {
            if (out != null && offset + 2 < out.length) {
                out[offset] = 0.0f;
                out[offset + 1] = 0.0f;
                out[offset + 2] = 0.0f;
            }
            return;
        }

        float sx = x * scale;
        float sy = y * scale;
        float sz = z * scale + time;

        // Central differences:
        // vx = dPsi_z/dy - dPsi_y/dz
        float dPz_dy = (sampleScalar(sx + O_ZX, sy + O_ZY + EPSILON, sz + O_ZZ) - sampleScalar(sx + O_ZX, sy + O_ZY - EPSILON, sz + O_ZZ)) * INV_2_EPSILON;
        float dPy_dz = (sampleScalar(sx + O_YX, sy + O_YY, sz + O_YZ + EPSILON) - sampleScalar(sx + O_YX, sy + O_YY, sz + O_YZ - EPSILON)) * INV_2_EPSILON;
        float vx = (dPz_dy - dPy_dz) * strength;

        // vy = dPsi_x/dz - dPsi_z/dx
        float dPx_dz = (sampleScalar(sx, sy, sz + EPSILON) - sampleScalar(sx, sy, sz - EPSILON)) * INV_2_EPSILON;
        float dPz_dx = (sampleScalar(sx + O_ZX + EPSILON, sy + O_ZY, sz + O_ZZ) - sampleScalar(sx + O_ZX - EPSILON, sy + O_ZY, sz + O_ZZ)) * INV_2_EPSILON;
        float vy = (dPx_dz - dPz_dx) * strength;

        // vz = dPsi_y/dx - dPsi_x/dy
        float dPy_dx = (sampleScalar(sx + O_YX + EPSILON, sy + O_YY, sz + O_YZ) - sampleScalar(sx + O_YX - EPSILON, sy + O_YY, sz + O_YZ)) * INV_2_EPSILON;
        float dPx_dy = (sampleScalar(sx, sy + EPSILON, sz) - sampleScalar(sx, sy - EPSILON, sz)) * INV_2_EPSILON;
        float vz = (dPy_dx - dPx_dy) * strength;

        out[offset] = vx;
        out[offset + 1] = vy;
        out[offset + 2] = vz;
    }

    /**
     * Standard smooth Simplex/Perlin 3D scalar evaluation.
     */
    public static float sampleScalar(float x, float y, float z) {
        int X = (int) Math.floor(x) & 255;
        int Y = (int) Math.floor(y) & 255;
        int Z = (int) Math.floor(z) & 255;

        float fx = x - (float) Math.floor(x);
        float fy = y - (float) Math.floor(y);
        float fz = z - (float) Math.floor(z);

        // Quintic Hermite interpolant: 6t^5 - 15t^4 + 10t^3
        float u = fx * fx * fx * (fx * (fx * 6.0f - 15.0f) + 10.0f);
        float v = fy * fy * fy * (fy * (fy * 6.0f - 15.0f) + 10.0f);
        float w = fz * fz * fz * (fz * (fz * 6.0f - 15.0f) + 10.0f);

        int A = PERM[X] + Y, AA = PERM[A] + Z, AB = PERM[A + 1] + Z;
        int B = PERM[X + 1] + Y, BA = PERM[B] + Z, BB = PERM[B + 1] + Z;

        float c000 = grad(PERM[AA], fx, fy, fz);
        float c100 = grad(PERM[BA], fx - 1.0f, fy, fz);
        float c010 = grad(PERM[AB], fx, fy - 1.0f, fz);
        float c110 = grad(PERM[BB], fx - 1.0f, fy - 1.0f, fz);
        float c001 = grad(PERM[AA + 1], fx, fy, fz - 1.0f);
        float c101 = grad(PERM[BA + 1], fx - 1.0f, fy, fz - 1.0f);
        float c011 = grad(PERM[AB + 1], fx, fy - 1.0f, fz - 1.0f);
        float c111 = grad(PERM[BB + 1], fx - 1.0f, fy - 1.0f, fz - 1.0f);

        float l00 = c000 + u * (c100 - c000);
        float l10 = c010 + u * (c110 - c010);
        float l01 = c001 + u * (c101 - c001);
        float l11 = c011 + u * (c111 - c011);

        float m0 = l00 + v * (l10 - l00);
        float m1 = l01 + v * (l11 - l01);

        return m0 + w * (m1 - m0);
    }

    private static float grad(int hash, float x, float y, float z) {
        int h = hash % 12;
        int gIdx = h * 3;
        return GRAD3[gIdx] * x + GRAD3[gIdx + 1] * y + GRAD3[gIdx + 2] * z;
    }
}
