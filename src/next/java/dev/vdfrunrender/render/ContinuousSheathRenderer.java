package dev.vdfrunrender.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.archetype.vfx.core.wake.TrajectoryPolyline;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

/**
 * High-performance, zero-allocation runtime renderer for the continuous aerodynamic sheath.
 * Extrudes a smooth, camera-relative cylindrical ribbon/tube along the true trajectory polyline.
 *
 * Implements:
 * 1. Underflow protection: strictly 0 vertices emitted if polyline has < 2 points.
 * 2. Knife-edge alpha gradient: peak brightness at subtick head (u = 0), decaying smoothly to 0 at tail (u = 1).
 * 3. Double-precision camera-relative coordinates eliminating jitter at distant coordinates.
 * 4. Zero heap allocations in steady-state rendering loop (Iron Rule 3).
 * 5. Full support for solid triangles and wireframe debug lines.
 */
public final class ContinuousSheathRenderer {

    public static final int DEFAULT_SECTORS = 8;
    public static final int MAX_SUPPORTED_SECTORS = 32;

    private final int sectors;
    private final double[] ringCos;
    private final double[] ringSin;

    // Ping-pong ring coordinate buffers to avoid per-node heap allocation:
    // [0] = currRing, [1] = nextRing, each stores (x, y, z, alpha) for each sector
    // Stride = 4: offset = j * 4 (0: x, 1: y, 2: z, 3: a)
    private final float[] ringScratch0;
    private final float[] ringScratch1;

    // Scratch for normal basis [nx_x, nx_y, nx_z, ny_x, ny_y, ny_z]
    private final double[] basis = new double[6];

    public ContinuousSheathRenderer() {
        this(DEFAULT_SECTORS);
    }

    public ContinuousSheathRenderer(int sectors) {
        if (sectors < 3) {
            throw new IllegalArgumentException("sectors must be >= 3, got: " + sectors);
        }
        if (sectors > MAX_SUPPORTED_SECTORS) {
            throw new IllegalArgumentException("sectors exceeds maximum supported: " + sectors);
        }
        this.sectors = sectors;
        this.ringCos = new double[sectors];
        this.ringSin = new double[sectors];
        int scratchCap = Math.max(sectors, MAX_SUPPORTED_SECTORS) * 4;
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

    /**
     * Renders continuous sheath into target VertexConsumer.
     *
     * @param out target vertex consumer
     * @param polyline extracted trajectory polyline
     * @param baseRadius projectile base radius Rb > 0
     * @param camera camera world position
     * @param view view projection matrix
     * @param alphaScale overall alpha multiplier in [0, 1]
     * @param wire whether to render as wireframe lines
     */
    public void renderSheath(VertexConsumer out, TrajectoryPolyline polyline,
                             double baseRadius, Vec3 camera, Matrix4f view,
                             float alphaScale, boolean wire) {
        renderSheath(out, polyline, baseRadius, camera, view, alphaScale, wire, Double.NaN, Double.NaN, Double.NaN);
    }

    /**
     * Renders continuous sheath into target VertexConsumer with optional subtick head attachment.
     *
     * @param out target vertex consumer
     * @param polyline extracted trajectory polyline
     * @param baseRadius projectile base radius Rb > 0
     * @param camera camera world position
     * @param view view projection matrix
     * @param alphaScale overall alpha multiplier in [0, 1]
     * @param wire whether to render as wireframe lines
     * @param subtickHeadX optional subtick interpolated head X (or NaN to use polyline node 0)
     * @param subtickHeadY optional subtick interpolated head Y
     * @param subtickHeadZ optional subtick interpolated head Z
     */
    public void renderSheath(VertexConsumer out, TrajectoryPolyline polyline,
                             double baseRadius, Vec3 camera, Matrix4f view,
                             float alphaScale, boolean wire,
                             double subtickHeadX, double subtickHeadY, double subtickHeadZ) {
        renderSheath(out, polyline, baseRadius, camera, view, alphaScale, wire, subtickHeadX, subtickHeadY, subtickHeadZ, this.sectors);
    }

    public void renderSheath(VertexConsumer out, TrajectoryPolyline polyline,
                             double baseRadius, Vec3 camera, Matrix4f view,
                             float alphaScale, boolean wire,
                             double subtickHeadX, double subtickHeadY, double subtickHeadZ,
                             int sectors) {
        renderSheath(out, polyline, baseRadius, camera, view, alphaScale, wire, subtickHeadX, subtickHeadY, subtickHeadZ, sectors, 0);
    }

    public void renderSheath(VertexConsumer out, TrajectoryPolyline polyline,
                             double baseRadius, Vec3 camera, Matrix4f view,
                             float alphaScale, boolean wire,
                             double subtickHeadX, double subtickHeadY, double subtickHeadZ,
                             int sectors, int presetOrdinal) {
        renderSheath(out, polyline, baseRadius, camera, view, alphaScale, wire, subtickHeadX, subtickHeadY, subtickHeadZ, sectors, presetOrdinal, 1.0f);
    }

    public void renderSheath(VertexConsumer out, TrajectoryPolyline polyline,
                             double baseRadius, Vec3 camera, Matrix4f view,
                             float alphaScale, boolean wire,
                             double subtickHeadX, double subtickHeadY, double subtickHeadZ,
                             int sectors, int presetOrdinal, float decayPower) {
        if (polyline == null || polyline.getPointCount() < 2 || alphaScale <= 0.0f || baseRadius <= 0.0) {
            return;
        }

        int activeSectors = Math.clamp(sectors, 3, MAX_SUPPORTED_SECTORS);
        int count = polyline.getPointCount();
        float clampedAlpha = Math.clamp(alphaScale, 0.0f, 1.0f);
        double clampedRadius = Math.clamp(baseRadius, 0.01, 100.0);

        float sheathR, sheathG, sheathB;
        switch (presetOrdinal) {
            case 2 -> { sheathR = 1.0f; sheathG = 0.50f; sheathB = 0.12f; } // HEAVY_KINETIC: fiery orange
            case 3 -> { sheathR = 0.08f; sheathG = 0.85f; sheathB = 1.0f; } // ANIME_STYLIZED: electric cyan
            default -> { sheathR = 0.95f; sheathG = 0.98f; sheathB = 1.0f; } // SUBTLE_REALISTIC / LEGACY: vapor white
        }

        float[] currRing = ringScratch0;
        float[] nextRing = ringScratch1;

        // Compute first ring (head node k = 0, attaching to subtick head if finite)
        computeRing(polyline, 0, clampedRadius, camera, clampedAlpha, currRing, subtickHeadX, subtickHeadY, subtickHeadZ, activeSectors, decayPower);

        // Extrude segments along polyline
        for (int k = 0; k < count - 1; k++) {
            // Compute next ring (node k + 1)
            computeRing(polyline, k + 1, clampedRadius, camera, clampedAlpha, nextRing, Double.NaN, Double.NaN, Double.NaN, activeSectors, decayPower);

            // Connect currRing and nextRing with quads
            for (int j = 0; j < activeSectors; j++) {
                int jNext = (j + 1) % activeSectors;

                int off0 = j * 4;
                int off0Next = jNext * 4;

                // Vertices of quad:
                // v00 = currRing[j]
                // v01 = currRing[jNext]
                // v10 = nextRing[j]
                // v11 = nextRing[jNext]
                float v00x = currRing[off0];
                float v00y = currRing[off0 + 1];
                float v00z = currRing[off0 + 2];
                float v00a = currRing[off0 + 3];

                float v01x = currRing[off0Next];
                float v01y = currRing[off0Next + 1];
                float v01z = currRing[off0Next + 2];
                float v01a = currRing[off0Next + 3];

                float v10x = nextRing[off0];
                float v10y = nextRing[off0 + 1];
                float v10z = nextRing[off0 + 2];
                float v10a = nextRing[off0 + 3];

                float v11x = nextRing[off0Next];
                float v11y = nextRing[off0Next + 1];
                float v11z = nextRing[off0Next + 2];
                float v11a = nextRing[off0Next + 3];

                if (!wire) {
                    // Triangle 1: (v00, v11, v10)
                    out.addVertex(view, v00x, v00y, v00z).setColor(sheathR, sheathG, sheathB, v00a);
                    out.addVertex(view, v11x, v11y, v11z).setColor(sheathR, sheathG, sheathB, v11a);
                    out.addVertex(view, v10x, v10y, v10z).setColor(sheathR, sheathG, sheathB, v10a);

                    // Triangle 2: (v00, v01, v11)
                    out.addVertex(view, v00x, v00y, v00z).setColor(sheathR, sheathG, sheathB, v00a);
                    out.addVertex(view, v01x, v01y, v01z).setColor(sheathR, sheathG, sheathB, v01a);
                    out.addVertex(view, v11x, v11y, v11z).setColor(sheathR, sheathG, sheathB, v11a);
                } else {
                    // Wireframe: 3 lines per triangle
                    // T1: Edge v00-v11
                    out.addVertex(view, v00x, v00y, v00z).setColor(sheathR, sheathG, sheathB, v00a);
                    out.addVertex(view, v11x, v11y, v11z).setColor(sheathR, sheathG, sheathB, v11a);
                    // Edge v11-v10
                    out.addVertex(view, v11x, v11y, v11z).setColor(sheathR, sheathG, sheathB, v11a);
                    out.addVertex(view, v10x, v10y, v10z).setColor(sheathR, sheathG, sheathB, v10a);
                    // Edge v10-v00
                    out.addVertex(view, v10x, v10y, v10z).setColor(sheathR, sheathG, sheathB, v10a);
                    out.addVertex(view, v00x, v00y, v00z).setColor(sheathR, sheathG, sheathB, v00a);

                    // T2: Edge v00-v01
                    out.addVertex(view, v00x, v00y, v00z).setColor(sheathR, sheathG, sheathB, v00a);
                    out.addVertex(view, v01x, v01y, v01z).setColor(sheathR, sheathG, sheathB, v01a);
                    // Edge v01-v11
                    out.addVertex(view, v01x, v01y, v01z).setColor(sheathR, sheathG, sheathB, v01a);
                    out.addVertex(view, v11x, v11y, v11z).setColor(sheathR, sheathG, sheathB, v11a);
                    // Edge v11-v00
                    out.addVertex(view, v11x, v11y, v11z).setColor(sheathR, sheathG, sheathB, v11a);
                    out.addVertex(view, v00x, v00y, v00z).setColor(sheathR, sheathG, sheathB, v00a);
                }
            }

            // Ping-pong buffer swap
            float[] temp = currRing;
            currRing = nextRing;
            nextRing = temp;
        }
    }

    private void computeRing(TrajectoryPolyline polyline, int nodeIndex, double baseRadius,
                             Vec3 camera, float alphaScale, float[] outRing,
                             double subtickHeadX, double subtickHeadY, double subtickHeadZ,
                             int sectors, float decayPower) {
        double px = (nodeIndex == 0 && Double.isFinite(subtickHeadX)) ? subtickHeadX : polyline.getPosX(nodeIndex);
        double py = (nodeIndex == 0 && Double.isFinite(subtickHeadY)) ? subtickHeadY : polyline.getPosY(nodeIndex);
        double pz = (nodeIndex == 0 && Double.isFinite(subtickHeadZ)) ? subtickHeadZ : polyline.getPosZ(nodeIndex);

        float u = polyline.getNormalizedU(nodeIndex);

        // Knife-edge alpha gradient: peak at head (u=0), decays to 0 at tail (u=1) governed by visualDecayPower
        float power = decayPower > 0.0f ? (1.5f * decayPower) : 1.5f;
        float decay = (float) Math.pow(Math.max(0.0, 1.0 - u), power);
        float alpha = alphaScale * decay;

        // Radius expands slightly from head to tail (sheath cavitation boundary)
        double r = baseRadius * (1.0 + 0.35 * u);

        // Tangent direction
        double tx = polyline.getDirX(nodeIndex);
        double ty = polyline.getDirY(nodeIndex);
        double tz = polyline.getDirZ(nodeIndex);

        computeNormalBasis(tx, ty, tz, basis);

        double nxX = basis[0], nxY = basis[1], nxZ = basis[2];
        double nyX = basis[3], nyY = basis[4], nyZ = basis[5];

        // Camera-relative origin in double precision
        double ox = px - camera.x;
        double oy = py - camera.y;
        double oz = pz - camera.z;

        for (int j = 0; j < sectors; j++) {
            double c, s;
            if (sectors == this.sectors) {
                c = ringCos[j];
                s = ringSin[j];
            } else {
                double theta = (2.0 * Math.PI * j) / sectors;
                c = Math.cos(theta);
                s = Math.sin(theta);
            }

            double vx = ox + r * (c * nxX + s * nyX);
            double vy = oy + r * (c * nxY + s * nyY);
            double vz = oz + r * (c * nxZ + s * nyZ);

            int off = j * 4;
            outRing[off] = (float) vx;
            outRing[off + 1] = (float) vy;
            outRing[off + 2] = (float) vz;
            outRing[off + 3] = alpha;
        }
    }

    private static void computeNormalBasis(double tx, double ty, double tz, double[] out) {
        double lenSq = tx * tx + ty * ty + tz * tz;
        if (lenSq < 1e-12) {
            tx = 0.0; ty = 0.0; tz = 1.0;
        } else {
            double invLen = 1.0 / Math.sqrt(lenSq);
            tx *= invLen;
            ty *= invLen;
            tz *= invLen;
        }

        // Choose reference up not parallel to tangent
        double ux = 0.0;
        double uy = 1.0;
        double uz = 0.0;
        if (Math.abs(ty) > 0.999) {
            ux = 1.0; uy = 0.0; uz = 0.0;
        }

        // nx = U x T
        double nxX = uy * tz - uz * ty;
        double nxY = uz * tx - ux * tz;
        double nxZ = ux * ty - uy * tx;
        double nxLen = Math.sqrt(nxX * nxX + nxY * nxY + nxZ * nxZ);
        double invNxLen = 1.0 / (nxLen > 1e-12 ? nxLen : 1.0);
        nxX *= invNxLen;
        nxY *= invNxLen;
        nxZ *= invNxLen;

        // ny = T x nx
        double nyX = ty * nxZ - tz * nxY;
        double nyY = tz * nxX - tx * nxZ;
        double nyZ = tx * nxY - ty * nxX;

        out[0] = nxX; out[1] = nxY; out[2] = nxZ;
        out[3] = nyX; out[4] = nyY; out[5] = nyZ;
    }
}
