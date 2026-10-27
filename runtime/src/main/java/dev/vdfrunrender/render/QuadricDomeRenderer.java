package dev.vdfrunrender.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.archetype.vfx.core.wake.QuadricDomeMeshBuffer;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

import java.nio.ByteBuffer;

/**
 * High-performance, zero-allocation runtime renderer for quadric shockwave domes.
 *
 * Implements:
 * 1. Double-precision camera-relative translation to eliminate vertex jitter at large coordinates.
 * 2. Right-handed orthonormal basis where local +Z points rearward (-v) opposite to projectile motion.
 * 3. Robust collinear direction handling without NaN or zero division.
 * 4. Geometry scaling (scaleRadius, scaleLength) and alpha modulation directly at submission,
 *    allowing pre-generated mesh reuse without per-frame buffer rebuilds.
 * 5. Full support for triangle transparency passes and wireframe debug overlay.
 * 6. Zero heap allocations during hot-path rendering.
 */
public final class QuadricDomeRenderer {

    // Pre-allocated basis scratch array [m0, m1, m2, m3, m4, m5, m6, m7, m8]
    // Columns: basis[0..2] = X_local, basis[3..5] = Y_local, basis[6..8] = Z_local
    private final double[] basis = new double[9];

    public QuadricDomeRenderer() {
    }

    /**
     * Renders a quadric dome into the provided VertexConsumer.
     *
     * @param out target vertex consumer (e.g. PlaybackRenderTypes.WAKE_DOME_ALPHA or PlaybackRenderTypes.WIRE)
     * @param mesh pre-allocated quadric dome mesh buffer
     * @param apexX world X coordinate of dome apex
     * @param apexY world Y coordinate of dome apex
     * @param apexZ world Z coordinate of dome apex
     * @param dirX forward travel direction X component
     * @param dirY forward travel direction Y component
     * @param dirZ forward travel direction Z component
     * @param scaleRadius dynamic radial scale factor
     * @param scaleLength dynamic axial scale factor
     * @param camera camera world position for double-precision relative transform
     * @param view view transformation matrix
     * @param alphaScale overall alpha multiplier in [0, 1]
     * @param wire whether to render as wireframe lines (DEBUG_LINES)
     */
    public void renderDome(VertexConsumer out, QuadricDomeMeshBuffer mesh,
                           double apexX, double apexY, double apexZ,
                           double dirX, double dirY, double dirZ,
                           double scaleRadius, double scaleLength,
                           Vec3 camera, Matrix4f view,
                           float alphaScale, boolean wire) {
        renderDome(out, mesh, apexX, apexY, apexZ, dirX, dirY, dirZ,
                scaleRadius, scaleLength, camera, view, alphaScale, wire,
                false, 1.0f, 1.0f, 1.0f, 1.0f, 1.0f);
    }

    /**
     * Renders a quadric dome into the provided VertexConsumer with decoupled appearance parameters.
     * Geometry is read from the mesh buffer while vertex colors and rim alpha modulation are applied dynamically
     * at submission time, eliminating cache thrashing between effects with identical geometry but different styles.
     */
    public void renderDome(VertexConsumer out, QuadricDomeMeshBuffer mesh,
                           double apexX, double apexY, double apexZ,
                           double dirX, double dirY, double dirZ,
                           double scaleRadius, double scaleLength,
                           Vec3 camera, Matrix4f view,
                           float alphaScale, boolean wire,
                           float bodyR, float bodyG, float bodyB,
                           float rimMul, float sharpMul) {
        renderDome(out, mesh, apexX, apexY, apexZ, dirX, dirY, dirZ,
                scaleRadius, scaleLength, camera, view, alphaScale, wire,
                true, bodyR, bodyG, bodyB, rimMul, sharpMul);
    }

    private void renderDome(VertexConsumer out, QuadricDomeMeshBuffer mesh,
                            double apexX, double apexY, double apexZ,
                            double dirX, double dirY, double dirZ,
                            double scaleRadius, double scaleLength,
                            Vec3 camera, Matrix4f view,
                            float alphaScale, boolean wire,
                            boolean overrideAppearance,
                            float bodyR, float bodyG, float bodyB,
                            float rimMul, float sharpMul) {
        if (alphaScale <= 0.0f || scaleRadius <= 0.0 || scaleLength <= 0.0) {
            return;
        }

        // 1. Compute right-handed orthonormal basis with local +Z pointing rearward (-dir)
        computeRearwardBasis(dirX, dirY, dirZ, basis);

        // 2. Camera-relative apex origin in double precision
        double ox = apexX - camera.x;
        double oy = apexY - camera.y;
        double oz = apexZ - camera.z;

        ByteBuffer bb = mesh.getByteBuffer();
        int[] indices = mesh.getIndexArray();
        int triCount = mesh.getTriangleCount();

        float clampedAlphaScale = Math.clamp(alphaScale, 0.0f, 1.0f);

        if (!wire) {
            // Standard Triangles Submission
            for (int t = 0; t < triCount; t++) {
                int baseIdx = t * 3;
                emitVertex(out, bb, indices[baseIdx], ox, oy, oz, basis, scaleRadius, scaleLength, view, clampedAlphaScale,
                        overrideAppearance, bodyR, bodyG, bodyB, rimMul, sharpMul);
                emitVertex(out, bb, indices[baseIdx + 1], ox, oy, oz, basis, scaleRadius, scaleLength, view, clampedAlphaScale,
                        overrideAppearance, bodyR, bodyG, bodyB, rimMul, sharpMul);
                emitVertex(out, bb, indices[baseIdx + 2], ox, oy, oz, basis, scaleRadius, scaleLength, view, clampedAlphaScale,
                        overrideAppearance, bodyR, bodyG, bodyB, rimMul, sharpMul);
            }
        } else {
            // Wireframe Lines Submission (3 line segments = 6 vertices per triangle)
            for (int t = 0; t < triCount; t++) {
                int baseIdx = t * 3;
                int i0 = indices[baseIdx];
                int i1 = indices[baseIdx + 1];
                int i2 = indices[baseIdx + 2];

                // Edge 0-1
                emitVertex(out, bb, i0, ox, oy, oz, basis, scaleRadius, scaleLength, view, clampedAlphaScale,
                        overrideAppearance, bodyR, bodyG, bodyB, rimMul, sharpMul);
                emitVertex(out, bb, i1, ox, oy, oz, basis, scaleRadius, scaleLength, view, clampedAlphaScale,
                        overrideAppearance, bodyR, bodyG, bodyB, rimMul, sharpMul);

                // Edge 1-2
                emitVertex(out, bb, i1, ox, oy, oz, basis, scaleRadius, scaleLength, view, clampedAlphaScale,
                        overrideAppearance, bodyR, bodyG, bodyB, rimMul, sharpMul);
                emitVertex(out, bb, i2, ox, oy, oz, basis, scaleRadius, scaleLength, view, clampedAlphaScale,
                        overrideAppearance, bodyR, bodyG, bodyB, rimMul, sharpMul);

                // Edge 2-0
                emitVertex(out, bb, i2, ox, oy, oz, basis, scaleRadius, scaleLength, view, clampedAlphaScale,
                        overrideAppearance, bodyR, bodyG, bodyB, rimMul, sharpMul);
                emitVertex(out, bb, i0, ox, oy, oz, basis, scaleRadius, scaleLength, view, clampedAlphaScale,
                        overrideAppearance, bodyR, bodyG, bodyB, rimMul, sharpMul);
            }
        }
    }

    private static void emitVertex(VertexConsumer out, ByteBuffer bb, int vertexIndex,
                                   double ox, double oy, double oz,
                                   double[] m, double scaleRadius, double scaleLength,
                                   Matrix4f view, float alphaScale,
                                   boolean overrideAppearance,
                                   float bodyR, float bodyG, float bodyB,
                                   float rimMul, float sharpMul) {
        int offset = vertexIndex * QuadricDomeMeshBuffer.BYTES_PER_VERTEX;
        double lx = bb.getFloat(offset) * scaleRadius;
        double ly = bb.getFloat(offset + 4) * scaleRadius;
        double lz = bb.getFloat(offset + 8) * scaleLength;

        float vx = (float) (ox + m[0] * lx + m[3] * ly + m[6] * lz);
        float vy = (float) (oy + m[1] * lx + m[4] * ly + m[7] * lz);
        float vz = (float) (oz + m[2] * lx + m[5] * ly + m[8] * lz);

        if (!overrideAppearance) {
            float r = Byte.toUnsignedInt(bb.get(offset + 12)) / 255.0f;
            float g = Byte.toUnsignedInt(bb.get(offset + 13)) / 255.0f;
            float b = Byte.toUnsignedInt(bb.get(offset + 14)) / 255.0f;
            float a = (Byte.toUnsignedInt(bb.get(offset + 15)) / 255.0f) * alphaScale;
            out.addVertex(view, vx, vy, vz).setColor(r, g, b, Math.clamp(a, 0.0f, 1.0f));
        } else {
            float u = Byte.toUnsignedInt(bb.get(offset + 15)) / 255.0f;
            float a = Math.clamp((0.15f * rimMul + u * (0.95f * rimMul * sharpMul - 0.15f * rimMul)) * alphaScale, 0.0f, 1.0f);
            out.addVertex(view, vx, vy, vz).setColor(bodyR, bodyG, bodyB, a);
        }
    }

    /**
     * Computes an orthonormal basis [X_local, Y_local, Z_local] where:
     * - Z_local = -normalize(dir) (points rearward, opposite to projectile velocity)
     * - X_local and Y_local are orthogonal and unit length, forming a right-handed system.
     */
    private static void computeRearwardBasis(double dirX, double dirY, double dirZ, double[] out) {
        double lenSq = dirX * dirX + dirY * dirY + dirZ * dirZ;
        double invLen;
        if (lenSq < 1e-12) {
            // Fallback for near-zero velocity: default forward is +Z, rearward is -Z
            dirX = 0.0;
            dirY = 0.0;
            dirZ = 1.0;
            invLen = 1.0;
        } else {
            invLen = 1.0 / Math.sqrt(lenSq);
        }

        // Local +Z points rearward (opposite to forward motion)
        double zx = -dirX * invLen;
        double zy = -dirY * invLen;
        double zz = -dirZ * invLen;

        // Choose reference up vector not collinear with Z_local
        double ux = 0.0;
        double uy = 1.0;
        double uz = 0.0;
        if (Math.abs(zy) > 0.999) {
            ux = 1.0;
            uy = 0.0;
            uz = 0.0;
        }

        // X_local = U x Z_local
        double xx = uy * zz - uz * zy;
        double xy = uz * zx - ux * zz;
        double xz = ux * zy - uy * zx;

        double xLen = Math.sqrt(xx * xx + xy * xy + xz * xz);
        double invXLen = 1.0 / xLen;
        xx *= invXLen;
        xy *= invXLen;
        xz *= invXLen;

        // Y_local = Z_local x X_local (already unit length and right-handed)
        double yx = zy * xz - zz * xy;
        double yy = zz * xx - zx * xz;
        double yz = zx * xy - zy * xx;

        out[0] = xx; out[1] = xy; out[2] = xz;
        out[3] = yx; out[4] = yy; out[5] = yz;
        out[6] = zx; out[7] = zy; out[8] = zz;
    }
}
