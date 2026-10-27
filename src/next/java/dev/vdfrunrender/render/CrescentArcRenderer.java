package dev.vdfrunrender.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.archetype.vfx.core.wake.AerodynamicSnapshot;
import dev.archetype.vfx.core.wake.QuadricProfileMath;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

/**
 * High-performance, zero-allocation runtime renderer for world-anchored wake pulses
 * and broken crescent shock arcs.
 *
 * Implements:
 * 1. Frozen Birth State expansion: preserves birth base radius, Mach, and age across natural lifespan.
 * 2. Angular Masking (Crescent Arcs): modulates/clips azimuthal sectors via cos(m * theta + phi) > threshold
 *    to produce sharp, procedural broken crescent shock arcs without requiring custom GLSL shaders.
 * 3. In-place back-to-front depth sorting along camera forward look vector with zero heap allocations.
 * 4. Double-precision camera subtraction eliminating coordinate jitter at high coordinates.
 * 5. Full support for wireframe debug lines (PlaybackRenderTypes.WIRE) and translucent triangles.
 * 6. Zero heap allocation during steady-state rendering (Iron Rule 3).
 */
public final class CrescentArcRenderer {

    public static final int DEFAULT_RINGS = 6;
    public static final int DEFAULT_SECTORS = 16;
    public static final int MAX_PULSES = 64;

    private final int rings;
    private final int sectors;

    private final double[] ringCos;
    private final double[] ringSin;

    // Pre-allocated basis array [9]
    private final double[] basis = new double[9];

    // Pre-allocated depth sorting buffers
    private final int[] sortedSlots = new int[MAX_PULSES];
    private final double[] sortedDepths = new double[MAX_PULSES];
    private int sortedCount = 0;

    // Ping-pong ring scratch buffers: stride = 4 (0: x, 1: y, 2: z, 3: a)
    private final float[] ringScratch0;
    private final float[] ringScratch1;

    public CrescentArcRenderer() {
        this(DEFAULT_RINGS, DEFAULT_SECTORS);
    }

    public CrescentArcRenderer(int rings, int sectors) {
        if (rings < 2) {
            throw new IllegalArgumentException("rings must be >= 2, got: " + rings);
        }
        if (sectors < 3) {
            throw new IllegalArgumentException("sectors must be >= 3, got: " + sectors);
        }
        this.rings = rings;
        this.sectors = sectors;
        this.ringCos = new double[sectors];
        this.ringSin = new double[sectors];
        int scratchCap = Math.max(sectors, 32) * 4;
        this.ringScratch0 = new float[scratchCap];
        this.ringScratch1 = new float[scratchCap];

        double step = (2.0 * Math.PI) / (double) sectors;
        for (int i = 0; i < sectors; i++) {
            double theta = (double) i * step;
            this.ringCos[i] = Math.cos(theta);
            this.ringSin[i] = Math.sin(theta);
        }
    }

    public int getSectors() {
        return sectors;
    }

    public int getRings() {
        return rings;
    }

    /**
     * Sorts active pulses back-to-front along camera forward look vector with zero heap allocations.
     *
     * @param snapshot aerodynamic snapshot
     * @param cx camera world X
     * @param cy camera world Y
     * @param cz camera world Z
     * @param fx camera forward look vector X
     * @param fy camera forward look vector Y
     * @param fz camera forward look vector Z
     */
    public void sortBackToFront(AerodynamicSnapshot snapshot,
                                double cx, double cy, double cz,
                                double fx, double fy, double fz) {
        if (snapshot == null || snapshot.activePulseCount <= 0) {
            this.sortedCount = 0;
            return;
        }

        int count = Math.min(MAX_PULSES, snapshot.activePulseCount);
        this.sortedCount = count;

        double fLenSq = fx * fx + fy * fy + fz * fz;
        if (fLenSq > 1e-12) {
            double invFLen = 1.0 / Math.sqrt(fLenSq);
            fx *= invFLen;
            fy *= invFLen;
            fz *= invFLen;
        } else {
            fx = 0.0; fy = 0.0; fz = 1.0;
        }

        for (int i = 0; i < count; i++) {
            double dx = snapshot.pulsePosX[i] - cx;
            double dy = snapshot.pulsePosY[i] - cy;
            double dz = snapshot.pulsePosZ[i] - cz;
            sortedDepths[i] = dx * fx + dy * fy + dz * fz;
            sortedSlots[i] = i;
        }

        // Insertion sort descending by depth (farthest first)
        for (int i = 1; i < count; i++) {
            int keySlot = sortedSlots[i];
            double keyDepth = sortedDepths[i];
            int j = i - 1;
            while (j >= 0 && sortedDepths[j] < keyDepth) {
                sortedSlots[j + 1] = sortedSlots[j];
                sortedDepths[j + 1] = sortedDepths[j];
                j--;
            }
            sortedSlots[j + 1] = keySlot;
            sortedDepths[j + 1] = keyDepth;
        }
    }

    public int getSortedPulseIndex(int rank) {
        if (rank < 0 || rank >= sortedCount) {
            return -1;
        }
        return sortedSlots[rank];
    }

    /**
     * Renders all active wake pulses into the target VertexConsumer.
     *
     * @param out target vertex consumer
     * @param snapshot aerodynamic snapshot
     * @param camera camera world position
     * @param view view projection matrix
     * @param alphaScale overall alpha multiplier in [0, 1]
     * @param applyMasking whether to apply angular masking to generate broken crescent arcs
     * @param wire whether to render as wireframe debug lines
     */
    public void renderPulses(VertexConsumer out, AerodynamicSnapshot snapshot,
                             Vec3 camera, Matrix4f view,
                             float alphaScale, boolean applyMasking, boolean wire) {
        renderPulses(out, snapshot, camera, view, alphaScale, applyMasking, wire, this.rings, this.sectors);
    }

    public void renderPulses(VertexConsumer out, AerodynamicSnapshot snapshot,
                             Vec3 camera, Matrix4f view,
                             float alphaScale, boolean applyMasking, boolean wire,
                             int rings, int sectors) {
        if (snapshot == null || snapshot.activePulseCount <= 0 || alphaScale <= 0.0f) {
            return;
        }

        int activeRings = Math.clamp(rings, 2, 16);
        int activeSectors = Math.clamp(sectors, 3, 32);

        int count = Math.min(MAX_PULSES, snapshot.activePulseCount);
        float clampedAlpha = Math.clamp(alphaScale, 0.0f, 1.0f);

        for (int i = 0; i < count; i++) {
            int slot = (sortedCount == count) ? sortedSlots[i] : i;
            renderSinglePulse(out, snapshot, slot, camera, view, clampedAlpha, applyMasking, wire, activeRings, activeSectors);
        }
    }

    private void renderSinglePulse(VertexConsumer out, AerodynamicSnapshot snapshot, int slot,
                                   Vec3 camera, Matrix4f view, float alphaScale,
                                   boolean applyMasking, boolean wire,
                                   int rings, int sectors) {
        float maxLife = snapshot.pulseMaxLifetime[slot];
        if (maxLife <= 1e-4) return;

        float age = snapshot.pulseAge[slot];
        float relAge = Math.clamp(age / maxLife, 0.0f, 1.0f);
        if (relAge >= 1.0f) return;

        double sRadius = snapshot.visualScaleRadius > 0.0 ? snapshot.visualScaleRadius : 1.0;
        double sLength = snapshot.visualScaleLength > 0.0 ? snapshot.visualScaleLength : 1.0;
        float rimMul = (Float.isFinite(snapshot.visualRimBrightness) && snapshot.visualRimBrightness >= 0.0f) ? snapshot.visualRimBrightness : 1.0f;
        float sharpMul = (Float.isFinite(snapshot.visualEdgeSharpness) && snapshot.visualEdgeSharpness >= 0.0f) ? snapshot.visualEdgeSharpness : 1.0f;

        // Natural alpha fade over lifetime governed by visualDecayPower
        float decayPower = snapshot.visualDecayPower > 0.0f ? snapshot.visualDecayPower : 1.0f;
        float decay = (float) Math.pow(Math.max(0.0, 1.0 - relAge), decayPower);
        float pulseAlpha = Math.clamp(alphaScale * decay * rimMul, 0.0f, 1.0f);
        if (pulseAlpha <= 1e-4f) return;

        double rawBirthRb = Math.max(0.05, (double) snapshot.pulseBaseRadius[slot]);
        double physMaxRadius = rawBirthRb * (1.0 + 1.5 * relAge);
        double physLength = Math.max(0.4, rawBirthRb * 2.5) * (1.0 + 0.5 * relAge);

        double kappa = Math.max(0.0, (double) snapshot.pulseCurvatureKappa[slot]);
        double eps = Math.max(0.0, (double) snapshot.pulseEccentricity[slot]);
        double rc = kappa > 1e-6 ? (1.0 / kappa) : 1.2;

        double px = snapshot.pulsePosX[slot];
        double py = snapshot.pulsePosY[slot];
        double pz = snapshot.pulsePosZ[slot];

        float dirX = snapshot.pulseDirX[slot];
        float dirY = snapshot.pulseDirY[slot];
        float dirZ = snapshot.pulseDirZ[slot];

        computeRearwardBasis(dirX, dirY, dirZ, basis);

        // Camera-relative origin in double precision
        double ox = px - camera.x;
        double oy = py - camera.y;
        double oz = pz - camera.z;

        // Angular masking phase
        long seq = snapshot.pulseBirthSequenceId[slot];
        double phase = (seq * 1.6180339887) % (2.0 * Math.PI);

        // Apex vertex at local (0, 0, 0)
        float apexX = (float) ox;
        float apexY = (float) oy;
        float apexZ = (float) oz;
        float apexAlpha = Math.clamp(pulseAlpha * 0.95f * sharpMul, 0.0f, 1.0f);

        float bodyR, bodyG, bodyB;
        float apexR, apexG, apexB;
        switch (snapshot.stylePresetOrdinal) {
            case 2 -> { // HEAVY_KINETIC: Incandescent fiery plasma
                apexR = 1.0f; apexG = 0.92f; apexB = 0.50f;
                bodyR = 1.0f; bodyG = 0.45f; bodyB = 0.10f;
            }
            case 3 -> { // ANIME_STYLIZED: Electric neon cyan blade
                apexR = 0.85f; apexG = 1.0f; apexB = 1.0f;
                bodyR = 0.08f; bodyG = 0.85f; bodyB = 1.0f;
            }
            default -> { // SUBTLE_REALISTIC / LEGACY: Atmospheric vapor white
                apexR = 1.0f; apexG = 1.0f; apexB = 1.0f;
                bodyR = 0.90f; bodyG = 0.95f; bodyB = 1.0f;
            }
        }

        float[] currRing = ringScratch0;
        float[] nextRing = ringScratch1;

        // 1. Apex fan (ring 0 to 1)
        computePulseRing(1, rings, physLength, rc, eps, physMaxRadius, sRadius, sLength,
                ox, oy, oz, basis, pulseAlpha, currRing, sectors);

        for (int j = 0; j < sectors; j++) {
            if (applyMasking && isSectorMasked(j, phase, sectors)) {
                continue;
            }

            int jNext = (j + 1) % sectors;
            if (applyMasking && isSectorMasked(jNext, phase, sectors)) {
                continue;
            }

            int off0 = j * 4;
            int off1 = jNext * 4;

            float v0x = currRing[off0];
            float v0y = currRing[off0 + 1];
            float v0z = currRing[off0 + 2];
            float v0a = currRing[off0 + 3];

            float v1x = currRing[off1];
            float v1y = currRing[off1 + 1];
            float v1z = currRing[off1 + 2];
            float v1a = currRing[off1 + 3];

            if (!wire) {
                // Triangle Apex Fan: (Apex, V_{j+1}, V_j)
                out.addVertex(view, apexX, apexY, apexZ).setColor(apexR, apexG, apexB, apexAlpha);
                out.addVertex(view, v1x, v1y, v1z).setColor(bodyR, bodyG, bodyB, v1a);
                out.addVertex(view, v0x, v0y, v0z).setColor(bodyR, bodyG, bodyB, v0a);
            } else {
                out.addVertex(view, apexX, apexY, apexZ).setColor(apexR, apexG, apexB, apexAlpha);
                out.addVertex(view, v1x, v1y, v1z).setColor(bodyR, bodyG, bodyB, v1a);

                out.addVertex(view, v1x, v1y, v1z).setColor(bodyR, bodyG, bodyB, v1a);
                out.addVertex(view, v0x, v0y, v0z).setColor(bodyR, bodyG, bodyB, v0a);

                out.addVertex(view, v0x, v0y, v0z).setColor(bodyR, bodyG, bodyB, v0a);
                out.addVertex(view, apexX, apexY, apexZ).setColor(apexR, apexG, apexB, apexAlpha);
            }
        }

        // 2. Body rings
        for (int r = 1; r < rings; r++) {
            computePulseRing(r + 1, rings, physLength, rc, eps, physMaxRadius, sRadius, sLength,
                    ox, oy, oz, basis, pulseAlpha, nextRing, sectors);

            for (int j = 0; j < sectors; j++) {
                if (applyMasking && isSectorMasked(j, phase, sectors)) {
                    continue;
                }

                int jNext = (j + 1) % sectors;
                if (applyMasking && isSectorMasked(jNext, phase, sectors)) {
                    continue;
                }

                int off0 = j * 4;
                int off1 = jNext * 4;

                float v00x = currRing[off0];
                float v00y = currRing[off0 + 1];
                float v00z = currRing[off0 + 2];
                float v00a = currRing[off0 + 3];

                float v01x = currRing[off1];
                float v01y = currRing[off1 + 1];
                float v01z = currRing[off1 + 2];
                float v01a = currRing[off1 + 3];

                float v10x = nextRing[off0];
                float v10y = nextRing[off0 + 1];
                float v10z = nextRing[off0 + 2];
                float v10a = nextRing[off0 + 3];

                float v11x = nextRing[off1];
                float v11y = nextRing[off1 + 1];
                float v11z = nextRing[off1 + 2];
                float v11a = nextRing[off1 + 3];

                if (!wire) {
                    // Triangle 1: (v00, v11, v10)
                    out.addVertex(view, v00x, v00y, v00z).setColor(bodyR, bodyG, bodyB, v00a);
                    out.addVertex(view, v11x, v11y, v11z).setColor(bodyR, bodyG, bodyB, v11a);
                    out.addVertex(view, v10x, v10y, v10z).setColor(bodyR, bodyG, bodyB, v10a);

                    // Triangle 2: (v00, v01, v11)
                    out.addVertex(view, v00x, v00y, v00z).setColor(bodyR, bodyG, bodyB, v00a);
                    out.addVertex(view, v01x, v01y, v01z).setColor(bodyR, bodyG, bodyB, v01a);
                    out.addVertex(view, v11x, v11y, v11z).setColor(bodyR, bodyG, bodyB, v11a);
                } else {
                    // Wireframe lines
                    out.addVertex(view, v00x, v00y, v00z).setColor(bodyR, bodyG, bodyB, v00a);
                    out.addVertex(view, v11x, v11y, v11z).setColor(bodyR, bodyG, bodyB, v11a);

                    out.addVertex(view, v11x, v11y, v11z).setColor(bodyR, bodyG, bodyB, v11a);
                    out.addVertex(view, v10x, v10y, v10z).setColor(bodyR, bodyG, bodyB, v10a);

                    out.addVertex(view, v10x, v10y, v10z).setColor(bodyR, bodyG, bodyB, v10a);
                    out.addVertex(view, v00x, v00y, v00z).setColor(bodyR, bodyG, bodyB, v00a);

                    out.addVertex(view, v00x, v00y, v00z).setColor(bodyR, bodyG, bodyB, v00a);
                    out.addVertex(view, v01x, v01y, v01z).setColor(bodyR, bodyG, bodyB, v01a);

                    out.addVertex(view, v01x, v01y, v01z).setColor(bodyR, bodyG, bodyB, v01a);
                    out.addVertex(view, v11x, v11y, v11z).setColor(bodyR, bodyG, bodyB, v11a);

                    out.addVertex(view, v11x, v11y, v11z).setColor(bodyR, bodyG, bodyB, v11a);
                    out.addVertex(view, v00x, v00y, v00z).setColor(bodyR, bodyG, bodyB, v00a);
                }
            }

            float[] temp = currRing;
            currRing = nextRing;
            nextRing = temp;
        }
    }

    private boolean isSectorMasked(int sector, double phase, int sectors) {
        double theta = (2.0 * Math.PI * (double) sector) / (double) sectors;
        // Two-lobe angular mask: cos(2 * theta + phase)
        double mask = Math.cos(2.0 * theta + phase);
        return mask < -0.1;
    }

    private void computePulseRing(int ringIndex, int totalRings, double physLength,
                                  double rc, double eps, double physMaxRadius,
                                  double sRadius, double sLength,
                                  double ox, double oy, double oz,
                                  double[] basis, float pulseAlpha, float[] outRing,
                                  int sectors) {
        double u = (double) ringIndex / (double) totalRings;
        double zPhys = u * physLength;
        double quadricR = QuadricProfileMath.radiusAt(zPhys, rc, eps);
        double rPhys = Math.min(physMaxRadius, quadricR > 1e-4 ? quadricR : u * physMaxRadius);
        double r = rPhys * sRadius;
        double z = zPhys * sLength;

        // Body alpha gradient: knife-edge bright at rim (u ~ 1), transparent at body
        float a = pulseAlpha * (float) (0.15 + 0.85 * Math.pow(u, 2.0));

        boolean useDefault = (sectors == this.sectors);
        for (int j = 0; j < sectors; j++) {
            double c = useDefault ? ringCos[j] : Math.cos((2.0 * Math.PI * j) / sectors);
            double s = useDefault ? ringSin[j] : Math.sin((2.0 * Math.PI * j) / sectors);
            double lx = c * r;
            double ly = s * r;
            double lz = z;

            float vx = (float) (ox + basis[0] * lx + basis[3] * ly + basis[6] * lz);
            float vy = (float) (oy + basis[1] * lx + basis[4] * ly + basis[7] * lz);
            float vz = (float) (oz + basis[2] * lx + basis[5] * ly + basis[8] * lz);

            int off = j * 4;
            outRing[off] = vx;
            outRing[off + 1] = vy;
            outRing[off + 2] = vz;
            outRing[off + 3] = a;
        }
    }

    private static void computeRearwardBasis(double dirX, double dirY, double dirZ, double[] out) {
        double lenSq = dirX * dirX + dirY * dirY + dirZ * dirZ;
        double invLen;
        if (lenSq < 1e-12) {
            dirX = 0.0; dirY = 0.0; dirZ = 1.0;
            invLen = 1.0;
        } else {
            invLen = 1.0 / Math.sqrt(lenSq);
        }

        // Local +Z points rearward (-dir)
        double zx = -dirX * invLen;
        double zy = -dirY * invLen;
        double zz = -dirZ * invLen;

        double ux = 0.0;
        double uy = 1.0;
        double uz = 0.0;
        if (Math.abs(zy) > 0.999) {
            ux = 1.0; uy = 0.0; uz = 0.0;
        }

        // X_local = U x Z_local
        double xx = uy * zz - uz * zy;
        double xy = uz * zx - ux * zz;
        double xz = ux * zy - uy * zx;

        double xLen = Math.sqrt(xx * xx + xy * xy + xz * xz);
        double invXLen = 1.0 / (xLen > 1e-12 ? xLen : 1.0);
        xx *= invXLen;
        xy *= invXLen;
        xz *= invXLen;

        // Y_local = Z_local x X_local
        double yx = zy * xz - zz * xy;
        double yy = zz * xx - zx * xz;
        double yz = zx * xy - zy * xx;

        out[0] = xx; out[1] = xy; out[2] = xz;
        out[3] = yx; out[4] = yy; out[5] = yz;
        out[6] = zx; out[7] = zy; out[8] = zz;
    }
}
