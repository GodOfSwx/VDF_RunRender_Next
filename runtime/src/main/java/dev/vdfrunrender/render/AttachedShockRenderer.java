package dev.vdfrunrender.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.archetype.vfx.core.wake.AerodynamicSnapshot;
import dev.archetype.vfx.core.wake.QuadricDomeMeshBuffer;
import dev.archetype.vfx.core.wake.ShockRegime;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

/**
 * High-performance, zero-allocation runtime renderer for attached supersonic shockwaves.
 *
 * Implements:
 * 1. Subsonic extinction: M <= 1.0 or SUBSONIC regime emits strictly 0 vertices.
 * 2. Attached Conical Shock:
 *    - When kappa = 0 (slender nose), renders a straight conical generatrix cone with half-angle beta.
 *    - Strictly prevents degenerate flat disk collapse.
 *    - Apex is knife-edge bright, body flares rearward opposite to motion.
 * 3. Detached Bow Shock:
 *    - Apex displaced forward along velocity vector by stand-off distance delta.
 *    - Renders hyperbolic bow shock using quadric profile with curvature kappa and eccentricity eps.
 * 4. Double-precision camera subtraction eliminating coordinate jitter at 500,000+ blocks.
 * 5. Full support for wireframe debug lines (PlaybackRenderTypes.WIRE) and solid triangles.
 * 6. Zero heap allocation during steady-state rendering (Iron Rule 3).
 */
public final class AttachedShockRenderer {

    public static final int DEFAULT_SECTORS = 16;
    public static final int DEFAULT_RINGS = 8;

    private final int sectors;
    private final int rings;
    private final double[] basis = new double[9];

    // Pre-allocated ring coordinate scratch arrays for straight cone generatrix:
    // ringX, ringY, ringZ in local space
    private final double[] ringCos;
    private final double[] ringSin;

    // Pre-allocated quadric dome buffer for detached bow shock
    private final QuadricDomeMeshBuffer bowMeshBuffer;
    private final QuadricDomeRenderer domeRenderer;
    private double cachedBowRc = -1.0;
    private double cachedBowEps = -1.0;
    private double cachedBowLen = -1.0;
    private int cachedBowRings = -1;
    private int cachedBowSectors = -1;
    private boolean bowMeshCached = false;
    private int bowMeshGenerationCount = 0;

    public int getBowMeshGenerationCount() {
        return bowMeshGenerationCount;
    }

    public AttachedShockRenderer() {
        this(DEFAULT_SECTORS, DEFAULT_RINGS);
    }

    public AttachedShockRenderer(int sectors, int rings) {
        if (sectors < 3) {
            throw new IllegalArgumentException("sectors must be >= 3, got: " + sectors);
        }
        if (rings < 2) {
            throw new IllegalArgumentException("rings must be >= 2, got: " + rings);
        }
        this.sectors = sectors;
        this.rings = rings;
        this.ringCos = new double[sectors];
        this.ringSin = new double[sectors];

        double step = (2.0 * Math.PI) / (double) sectors;
        for (int i = 0; i < sectors; i++) {
            double theta = (double) i * step;
            this.ringCos[i] = Math.cos(theta);
            this.ringSin[i] = Math.sin(theta);
        }

        this.bowMeshBuffer = new QuadricDomeMeshBuffer(Math.max(rings, 16), Math.max(sectors, 32));
        this.domeRenderer = new QuadricDomeRenderer();
    }

    public int getSectors() {
        return sectors;
    }

    public int getRings() {
        return rings;
    }

    /**
     * Renders the attached supersonic shockwave into the provided VertexConsumer.
     *
     * @param out target vertex consumer (e.g. PlaybackRenderTypes.WAKE_DOME_ALPHA or WIRE)
     * @param snapshot aerodynamic snapshot containing shock parameters
     * @param camera camera world position for double-precision subtraction
     * @param view view projection matrix
     * @param alphaScale overall alpha multiplier in [0, 1]
     * @param wire whether to render in wireframe debug lines
     */
    public void renderShock(VertexConsumer out, AerodynamicSnapshot snapshot,
                            Vec3 camera, Matrix4f view,
                            float alphaScale, boolean wire) {
        renderShock(out, snapshot, camera, view, alphaScale, wire, Double.NaN, Double.NaN, Double.NaN);
    }

    /**
     * Renders the attached supersonic shockwave into the provided VertexConsumer with optional subtick apex.
     *
     * @param out target vertex consumer
     * @param snapshot aerodynamic snapshot containing shock parameters
     * @param camera camera world position for double-precision subtraction
     * @param view view projection matrix
     * @param alphaScale overall alpha multiplier in [0, 1]
     * @param wire whether to render in wireframe debug lines
     * @param subtickApexX optional subtick interpolated apex X (or NaN to use snapshot)
     * @param subtickApexY optional subtick interpolated apex Y
     * @param subtickApexZ optional subtick interpolated apex Z
     */
    public void renderShock(VertexConsumer out, AerodynamicSnapshot snapshot,
                            Vec3 camera, Matrix4f view,
                            float alphaScale, boolean wire,
                            double subtickApexX, double subtickApexY, double subtickApexZ) {
        renderShock(out, snapshot, camera, view, alphaScale, wire, subtickApexX, subtickApexY, subtickApexZ, this.sectors, this.rings);
    }

    public void renderShock(VertexConsumer out, AerodynamicSnapshot snapshot,
                            Vec3 camera, Matrix4f view,
                            float alphaScale, boolean wire,
                            double subtickApexX, double subtickApexY, double subtickApexZ,
                            int sectors, int rings) {
        if (snapshot == null || !snapshot.active || !snapshot.projectileAlive) {
            return;
        }

        // 1. Subsonic Extinction: No attached supersonic shock at M <= 1.0 or SUBSONIC regime
        if (snapshot.regime == ShockRegime.SUBSONIC || snapshot.mach <= 1.0 || alphaScale <= 0.0f) {
            return;
        }

        int activeSectors = Math.clamp(sectors, 3, 32);
        int activeRings = Math.clamp(rings, 2, 16);
        float clampedAlpha = Math.clamp(alphaScale, 0.0f, 1.0f);

        if (snapshot.regime == ShockRegime.ATTACHED_CONICAL) {
            renderAttachedConicalShock(out, snapshot, camera, view, clampedAlpha, wire, subtickApexX, subtickApexY, subtickApexZ, activeSectors);
        } else if (snapshot.regime == ShockRegime.DETACHED_BOW) {
            renderDetachedBowShock(out, snapshot, camera, view, clampedAlpha, wire, subtickApexX, subtickApexY, subtickApexZ, activeSectors, activeRings);
        }
    }

    private void renderAttachedConicalShock(VertexConsumer out, AerodynamicSnapshot snapshot,
                                           Vec3 camera, Matrix4f view,
                                           float alphaScale, boolean wire,
                                           double subtickApexX, double subtickApexY, double subtickApexZ,
                                           int sectors) {
        // Compute rearward orthonormal basis (local +Z points along -velocity)
        computeRearwardBasis(snapshot.shockDirX, snapshot.shockDirY, snapshot.shockDirZ, basis);

        // Camera-relative apex in double precision (use subtick apex if finite)
        double apexWorldX = Double.isFinite(subtickApexX) ? subtickApexX : snapshot.shockApexX;
        double apexWorldY = Double.isFinite(subtickApexY) ? subtickApexY : snapshot.shockApexY;
        double apexWorldZ = Double.isFinite(subtickApexZ) ? subtickApexZ : snapshot.shockApexZ;

        double ox = apexWorldX - camera.x;
        double oy = apexWorldY - camera.y;
        double oz = apexWorldZ - camera.z;

        // 1. Physical supersonic threshold check
        if (snapshot.mach <= 1.0) {
            return;
        }

        // 2. Safe geometric threshold for shock angle:
        // betaMax = 89.0 degrees (1.553343 rad).
        // If machAngle = asin(1 / M) > betaMax (which occurs when M < 1 / sin(89°) ≈ 1.0001523),
        // physical shock wave is vanishingly weak in the extreme transonic regime.
        // We early-exit without emitting mesh, preventing unphysical geometry or Java clamp exception.
        double machAngle = Math.asin(1.0 / Math.max(1.0, snapshot.mach));
        double betaMax = Math.toRadians(89.0);
        if (machAngle > betaMax) {
            return;
        }

        // 3. Shock wave half-angle beta clamp (guaranteed machAngle <= betaMax)
        double beta = snapshot.shockWaveAngleBeta;
        if (!Double.isFinite(beta) || beta < machAngle || beta > betaMax) {
            beta = machAngle;
        }
        beta = Math.clamp(beta, machAngle, betaMax);

        // 4. Transonic alpha attenuation: smoothly ramps from 0.0 at M=1.0 to 1.0 at M>=1.05.
        // At M = 1.0001523, factor ≈ 0.003, ensuring zero visual alpha pop at the mesh emergence threshold.
        float transonicFactor = (float) Math.clamp((snapshot.mach - 1.0) / 0.05, 0.0, 1.0);
        float effectiveAlpha = alphaScale * transonicFactor;
        if (effectiveAlpha <= 1e-4f) {
            return;
        }

        double sRadius = snapshot.visualScaleRadius > 0.0 ? snapshot.visualScaleRadius : 1.0;
        double sLength = snapshot.visualScaleLength > 0.0 ? snapshot.visualScaleLength : 1.0;
        float rimMul = (Float.isFinite(snapshot.visualRimBrightness) && snapshot.visualRimBrightness >= 0.0f) ? snapshot.visualRimBrightness : 1.0f;
        float sharpMul = (Float.isFinite(snapshot.visualEdgeSharpness) && snapshot.visualEdgeSharpness >= 0.0f) ? snapshot.visualEdgeSharpness : 1.0f;

        double rawRb = Math.clamp(snapshot.baseRadius, 0.05, 100.0);
        double physLen = Math.clamp(rawRb * 2.5 * Math.min(3.0, snapshot.mach), 0.4, 200.0);
        double shockLen = Math.clamp(physLen * sLength, 0.4, 200.0);
        double physBaseR = Math.clamp(physLen * Math.tan(beta), 0.01, 500.0);
        double baseRadius = Math.clamp(physBaseR * sRadius, 0.01, 500.0);

        // Apex vertex at local (0, 0, 0) -> camera-relative (ox, oy, oz)
        float apexVx = (float) ox;
        float apexVy = (float) oy;
        float apexVz = (float) oz;
        float apexAlpha = Math.clamp(0.95f * effectiveAlpha * rimMul * sharpMul, 0.0f, 1.0f);
        float bodyAlpha = Math.clamp(0.15f * effectiveAlpha * rimMul, 0.0f, 1.0f);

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

        // Emit triangle fan connecting apex to base ring
        for (int j = 0; j < sectors; j++) {
            int jNext = (j + 1) % sectors;

            double cos0, sin0, cos1, sin1;
            if (sectors == this.sectors) {
                cos0 = ringCos[j];
                sin0 = ringSin[j];
                cos1 = ringCos[jNext];
                sin1 = ringSin[jNext];
            } else {
                double t0 = (2.0 * Math.PI * j) / sectors;
                double t1 = (2.0 * Math.PI * jNext) / sectors;
                cos0 = Math.cos(t0);
                sin0 = Math.sin(t0);
                cos1 = Math.cos(t1);
                sin1 = Math.sin(t1);
            }

            // Local coordinates for base ring vertices
            double lx0 = cos0 * baseRadius;
            double ly0 = sin0 * baseRadius;
            double lz0 = shockLen;

            double lx1 = cos1 * baseRadius;
            double ly1 = sin1 * baseRadius;
            double lz1 = shockLen;

            // Transform to camera-relative world coordinates via basis
            float v0x = (float) (ox + basis[0] * lx0 + basis[3] * ly0 + basis[6] * lz0);
            float v0y = (float) (oy + basis[1] * lx0 + basis[4] * ly0 + basis[7] * lz0);
            float v0z = (float) (oz + basis[2] * lx0 + basis[5] * ly0 + basis[8] * lz0);

            float v1x = (float) (ox + basis[0] * lx1 + basis[3] * ly1 + basis[6] * lz1);
            float v1y = (float) (oy + basis[1] * lx1 + basis[4] * ly1 + basis[7] * lz1);
            float v1z = (float) (oz + basis[2] * lx1 + basis[5] * ly1 + basis[8] * lz1);

            if (!wire) {
                // Triangle: (Apex, V_{j+1}, V_j)
                out.addVertex(view, apexVx, apexVy, apexVz).setColor(apexR, apexG, apexB, apexAlpha);
                out.addVertex(view, v1x, v1y, v1z).setColor(bodyR, bodyG, bodyB, bodyAlpha);
                out.addVertex(view, v0x, v0y, v0z).setColor(bodyR, bodyG, bodyB, bodyAlpha);
            } else {
                // Wireframe: 3 lines per triangle (6 vertices)
                // Edge Apex -> V_1
                out.addVertex(view, apexVx, apexVy, apexVz).setColor(apexR, apexG, apexB, apexAlpha);
                out.addVertex(view, v1x, v1y, v1z).setColor(bodyR, bodyG, bodyB, bodyAlpha);

                // Edge V_1 -> V_0
                out.addVertex(view, v1x, v1y, v1z).setColor(bodyR, bodyG, bodyB, bodyAlpha);
                out.addVertex(view, v0x, v0y, v0z).setColor(bodyR, bodyG, bodyB, bodyAlpha);

                // Edge V_0 -> Apex
                out.addVertex(view, v0x, v0y, v0z).setColor(bodyR, bodyG, bodyB, bodyAlpha);
                out.addVertex(view, apexVx, apexVy, apexVz).setColor(apexR, apexG, apexB, apexAlpha);
            }
        }
    }

    private void renderDetachedBowShock(VertexConsumer out, AerodynamicSnapshot snapshot,
                                        Vec3 camera, Matrix4f view,
                                        float alphaScale, boolean wire,
                                        double subtickApexX, double subtickApexY, double subtickApexZ,
                                        int sectors, int rings) {
        double delta = Math.clamp(snapshot.shockDetachmentDelta, 0.0, 100.0);

        // Normalize direction
        double dx = snapshot.shockDirX;
        double dy = snapshot.shockDirY;
        double dz = snapshot.shockDirZ;
        double lenSq = dx * dx + dy * dy + dz * dz;
        if (lenSq > 1e-12) {
            double invLen = 1.0 / Math.sqrt(lenSq);
            dx *= invLen;
            dy *= invLen;
            dz *= invLen;
        } else {
            dx = 0.0; dy = 0.0; dz = 1.0;
        }

        double apexWorldX = Double.isFinite(subtickApexX) ? subtickApexX : snapshot.shockApexX;
        double apexWorldY = Double.isFinite(subtickApexY) ? subtickApexY : snapshot.shockApexY;
        double apexWorldZ = Double.isFinite(subtickApexZ) ? subtickApexZ : snapshot.shockApexZ;

        // Displace bow apex forward along velocity by stand-off delta
        double bowApexX = apexWorldX + delta * dx;
        double bowApexY = apexWorldY + delta * dy;
        double bowApexZ = apexWorldZ + delta * dz;

        double kappa = snapshot.shockKappa;
        double eps = snapshot.shockEccentricity;
        double rc = kappa > 1e-6 ? (1.0 / kappa) : 1.2;
        rc = Math.clamp(rc, 0.05, 100.0);
        if (!Double.isFinite(eps) || eps < 0.0) eps = 1.1;
        eps = Math.clamp(eps, 0.0, 10.0);

        double sRadius = snapshot.visualScaleRadius > 0.0 ? snapshot.visualScaleRadius : 1.0;
        double sLength = snapshot.visualScaleLength > 0.0 ? snapshot.visualScaleLength : 1.0;
        float rimMul = (Float.isFinite(snapshot.visualRimBrightness) && snapshot.visualRimBrightness >= 0.0f) ? snapshot.visualRimBrightness : 1.0f;
        float sharpMul = (Float.isFinite(snapshot.visualEdgeSharpness) && snapshot.visualEdgeSharpness >= 0.0f) ? snapshot.visualEdgeSharpness : 1.0f;

        double rawRb = Math.clamp(snapshot.baseRadius, 0.05, 100.0);
        double physLen = Math.clamp(rawRb * 2.0, 0.5, 200.0);
        double physRimW = physLen * 0.3;

        float bodyR, bodyG, bodyB;
        switch (snapshot.stylePresetOrdinal) {
            case 2 -> { bodyR = 1.0f; bodyG = 0.50f; bodyB = 0.12f; } // HEAVY_KINETIC: fiery orange
            case 3 -> { bodyR = 0.08f; bodyG = 0.85f; bodyB = 1.0f; } // ANIME_STYLIZED: electric cyan
            default -> { bodyR = 0.90f; bodyG = 0.95f; bodyB = 1.0f; } // SUBTLE_REALISTIC / LEGACY: vapor white
        }

        // Check cache for mesh buffer - strictly physical geometry parameters (zero thrashing across presets/effects/scales)
        if (!bowMeshCached || cachedBowRings != rings || cachedBowSectors != sectors
                || Math.abs(cachedBowRc - rc) > 1e-4 || Math.abs(cachedBowEps - eps) > 1e-4 || Math.abs(cachedBowLen - physLen) > 1e-4) {
            bowMeshBuffer.generateMesh(rc, eps, physLen, physRimW, rings, sectors,
                    1.0f, 1.0f, 1.0f, 0.0f, 1.0f);
            cachedBowRc = rc;
            cachedBowEps = eps;
            cachedBowLen = physLen;
            cachedBowRings = rings;
            cachedBowSectors = sectors;
            bowMeshCached = true;
            bowMeshGenerationCount++;
        }

        double visLen = computeDetachedBowLength(snapshot);
        double effectiveSLength = (physLen > 1e-6 && Double.isFinite(visLen)) ? (visLen / physLen) : sLength;

        domeRenderer.renderDome(out, bowMeshBuffer, bowApexX, bowApexY, bowApexZ,
                dx, dy, dz, sRadius, effectiveSLength, camera, view, alphaScale, wire,
                bodyR, bodyG, bodyB, rimMul, sharpMul);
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

    public static double computeDetachedBowPhysicalLength(AerodynamicSnapshot snapshot) {
        double rawRb = Math.clamp(snapshot.baseRadius, 0.05, 100.0);
        return Math.clamp(rawRb * 2.0, 0.5, 200.0);
    }

    public static double computeDetachedBowLength(AerodynamicSnapshot snapshot) {
        double sLength = snapshot.visualScaleLength > 0.0 ? snapshot.visualScaleLength : 1.0;
        double physLen = computeDetachedBowPhysicalLength(snapshot);
        return physLen * sLength;
    }

    public static double computeDetachedBowRadius(AerodynamicSnapshot snapshot) {
        double sRadius = snapshot.visualScaleRadius > 0.0 ? snapshot.visualScaleRadius : 1.0;
        double rawRb = Math.clamp(snapshot.baseRadius, 0.05, 100.0);
        return Math.clamp(rawRb * sRadius, 0.1, 100.0);
    }

    public static double computeConicalShockLength(AerodynamicSnapshot snapshot) {
        double sLength = snapshot.visualScaleLength > 0.0 ? snapshot.visualScaleLength : 1.0;
        double rawRb = Math.clamp(snapshot.baseRadius, 0.05, 100.0);
        double physLen = Math.clamp(rawRb * 2.5 * Math.min(3.0, snapshot.mach), 0.4, 200.0);
        return Math.clamp(physLen * sLength, 0.4, 200.0);
    }

    public static double computeConicalShockBaseRadius(AerodynamicSnapshot snapshot) {
        double sRadius = snapshot.visualScaleRadius > 0.0 ? snapshot.visualScaleRadius : 1.0;
        double machAngle = Math.asin(1.0 / Math.max(1.0, snapshot.mach));
        double betaMax = Math.toRadians(89.0);
        double beta = snapshot.shockWaveAngleBeta;
        if (!Double.isFinite(beta) || beta < machAngle || beta > betaMax) {
            beta = machAngle;
        }
        beta = Math.clamp(beta, machAngle, betaMax);
        double rawRb = Math.clamp(snapshot.baseRadius, 0.05, 100.0);
        double physLen = Math.clamp(rawRb * 2.5 * Math.min(3.0, snapshot.mach), 0.4, 200.0);
        double physBaseR = Math.clamp(physLen * Math.tan(beta), 0.01, 500.0);
        return Math.clamp(physBaseR * sRadius, 0.01, 500.0);
    }
}
