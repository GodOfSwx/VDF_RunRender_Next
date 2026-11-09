package dev.vdfrunrender.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.archetype.vfx.core.CoreFrameInterpolator;
import dev.archetype.vfx.core.Model;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

/**
 * Textured DIRECTIONAL_HULL submission over the shared {@link BasicMeshes} hull mesh.
 *
 * <p>UV contract, in normalized mesh space before scale axes are applied:
 * <ul>
 *   <li>Side: U = (slice + (corner==1||corner==2 ? 1 : 0)) / facets, V = 1 - profileKey.time.
 *       Corners 0/1 sit on the lower ring's authored time and 2/3 on the upper ring's, so
 *       the seam at angle 2*pi shares its position with angle 0 but keeps U = 1 instead of 0.
 *       V follows the normalized profile time, not the START/CENTER pivot offset.</li>
 *   <li>Cap disk: U = .5 + capSign*normalizedX / (2*normalizedCapRadius),
 *       V = .5 - normalizedY / (2*normalizedCapRadius), with capSign -1 at the start
 *       (-Z) cap and +1 at the end (+Z) cap. A zero radius collapses to (.5,.5).</li>
 * </ul>
 * Both fill and wire keep the legacy quad topology, including the cap fans encoded as
 * quads with a repeated last corner; wire therefore keeps the degenerate cap edges.
 */
final class TexturedDirectionalHullMesh {
    private static final int STRIDE = 3;

    private TexturedDirectionalHullMesh() { }

    static void submit(VertexConsumer out, Model.DirectionalHullGeometry geometry, int facets,
                       CoreFrameInterpolator.ComponentSample sample, double[] matrix, Vec3 camera,
                       Matrix4f view, int textureWidth, int textureHeight, boolean wire) {
        if (sample.opacity <= 0 || sample.scaleX == 0 || sample.scaleY == 0 || sample.scaleZ == 0) return;
        float[] mesh = BasicMeshes.directionalHull(geometry, facets);
        var profile = geometry.profile();
        int sideQuads = (profile.size() - 1) * facets;
        int quads = sideQuads + 2 * facets;

        double determinant = matrix[0] * (matrix[4] * matrix[8] - matrix[7] * matrix[5])
                - matrix[3] * (matrix[1] * matrix[8] - matrix[7] * matrix[2])
                + matrix[6] * (matrix[1] * matrix[5] - matrix[4] * matrix[2]);
        boolean reverse = determinant * sample.scaleX * sample.scaleY * sample.scaleZ < 0;
        double ox = sample.x - camera.x, oy = sample.y - camera.y, oz = sample.z - camera.z;
        double sx = sample.geomParam1 * sample.scaleX;
        double sy = sample.geomParam1 * sample.scaleY;
        double sz = sample.geomParam0 * sample.scaleZ;
        float uInset = .5f / Math.max(1, textureWidth), vInset = .5f / Math.max(1, textureHeight);
        float uSpan = 1 - 2 * uInset, vSpan = 1 - 2 * vInset;
        float red = (float) sample.colorR, green = (float) sample.colorG, blue = (float) sample.colorB;
        float alpha = (float) Math.clamp(sample.opacity, 0, 1);

        for (int quad = 0; quad < quads; quad++) {
            int base = quad * 4 * STRIDE;
            if (wire) {
                for (int edge = 0; edge < 4; edge++) {
                    int next = (edge + 1) & 3;
                    int first = reverse ? (4 - edge) & 3 : edge;
                    int second = reverse ? (4 - next) & 3 : next;
                    emit(out, view, mesh, base + first * STRIDE, matrix, sx, sy, sz, ox, oy, oz,
                            red, green, blue, alpha, false, 0, 0);
                    emit(out, view, mesh, base + second * STRIDE, matrix, sx, sy, sz, ox, oy, oz,
                            red, green, blue, alpha, false, 0, 0);
                }
                continue;
            }
            int side = quad < sideQuads ? quad : -1;
            int cap = side < 0 ? (quad - sideQuads) / facets : -1;
            int slice = side < 0 ? (quad - sideQuads) % facets : side % facets;
            int ring = side < 0 ? 0 : side / facets;
            double lowerV = 0, upperV = 0, capRadius = 0;
            int capSign = 0;
            if (cap < 0) {
                lowerV = 1 - profile.get(ring).time();
                upperV = 1 - profile.get(ring + 1).time();
            } else {
                capSign = cap == 0 ? -1 : 1;
                capRadius = profile.get(cap == 0 ? 0 : profile.size() - 1).value();
            }
            for (int corner = 0; corner < 4; corner++) {
                int source = reverse ? (4 - corner) & 3 : corner;
                int at = base + source * STRIDE;
                double u, v;
                if (cap < 0) {
                    u = (slice + (source == 1 || source == 2 ? 1 : 0)) / (double) facets;
                    v = source < 2 ? lowerV : upperV;
                } else if (capRadius == 0) {
                    u = .5;
                    v = .5;
                } else {
                    u = .5 + capSign * mesh[at] / (2 * capRadius);
                    v = .5 - mesh[at + 1] / (2 * capRadius);
                }
                emit(out, view, mesh, at, matrix, sx, sy, sz, ox, oy, oz, red, green, blue, alpha,
                        true, uInset + (float) u * uSpan, vInset + (float) v * vSpan);
            }
        }
    }

    private static void emit(VertexConsumer out, Matrix4f view, float[] mesh, int at, double[] matrix,
                             double sx, double sy, double sz, double ox, double oy, double oz,
                             float red, float green, float blue, float alpha, boolean textured,
                             float u, float v) {
        double x = mesh[at] * sx, y = mesh[at + 1] * sy, z = mesh[at + 2] * sz;
        VertexConsumer vertex = out.addVertex(view,
                (float) (ox + matrix[0] * x + matrix[3] * y + matrix[6] * z),
                (float) (oy + matrix[1] * x + matrix[4] * y + matrix[7] * z),
                (float) (oz + matrix[2] * x + matrix[5] * y + matrix[8] * z))
                .setColor(red, green, blue, alpha);
        if (textured) vertex.setUv(u, v).setUv2(240, 240);
    }
}
