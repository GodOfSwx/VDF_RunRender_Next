package dev.vdfrunrender.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.archetype.vfx.core.CoreFrameInterpolator;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

/**
 * Textured cone over the shared unit mesh. Body and base use the same X/Z disk
 * projection so duplicated edge vertices share UVs, including the apex and rim.
 * The image's square corners are unused; this is continuous, not distortion-free.
 */
final class TexturedConeMesh {
    private static final int STRIDE = 3;

    private TexturedConeMesh() { }

    static void submit(VertexConsumer out, int facets, CoreFrameInterpolator.ComponentSample sample,
                       double[] matrix, Vec3 camera, Matrix4f view, int width, int height, boolean wire) {
        if (sample.opacity <= 0 || sample.scaleX == 0 || sample.scaleY == 0 || sample.scaleZ == 0) return;
        float[] mesh = BasicMeshes.cone(facets);
        double determinant = matrix[0] * (matrix[4] * matrix[8] - matrix[7] * matrix[5])
                - matrix[3] * (matrix[1] * matrix[8] - matrix[7] * matrix[2])
                + matrix[6] * (matrix[1] * matrix[5] - matrix[4] * matrix[2]);
        boolean reverse = determinant * sample.scaleX * sample.scaleY * sample.scaleZ < 0;
        double ox = sample.x - camera.x, oy = sample.y - camera.y, oz = sample.z - camera.z;
        double sx = sample.geomParam0 * sample.scaleX;
        double sy = sample.geomParam1 * sample.scaleY;
        double sz = sample.geomParam0 * sample.scaleZ;
        float uInset = .5f / Math.max(1, width), vInset = .5f / Math.max(1, height);
        float uSpan = 1 - 2 * uInset, vSpan = 1 - 2 * vInset;
        float red = (float) sample.colorR, green = (float) sample.colorG, blue = (float) sample.colorB;
        float alpha = (float) Math.clamp(sample.opacity, 0, 1);

        int quads = facets * 2;
        for (int quad = 0; quad < quads; quad++) {
            int base = quad * 4 * STRIDE;
            if (wire) {
                for (int edge = 0; edge < 4; edge++) {
                    int next = (edge + 1) & 3;
                    int first = reverse ? (4 - edge) & 3 : edge;
                    int second = reverse ? (4 - next) & 3 : next;
                    emitWire(out, view, mesh, base + first * STRIDE, matrix, sx, sy, sz, ox, oy, oz,
                            red, green, blue, alpha);
                    emitWire(out, view, mesh, base + second * STRIDE, matrix, sx, sy, sz, ox, oy, oz,
                            red, green, blue, alpha);
                }
                continue;
            }
            for (int corner = 0; corner < 4; corner++) {
                int source = reverse ? (4 - corner) & 3 : corner;
                int at = base + source * STRIDE;
                double u = .5 + .5 * mesh[at];
                double v = .5 - .5 * mesh[at + 2];
                emitTextured(out, view, mesh, at, matrix, sx, sy, sz, ox, oy, oz,
                        red, green, blue, alpha, uInset + (float) u * uSpan, vInset + (float) v * vSpan);
            }
        }
    }

    private static void emitTextured(VertexConsumer out, Matrix4f view, float[] mesh, int at, double[] matrix,
                                     double sx, double sy, double sz, double ox, double oy, double oz,
                                     float red, float green, float blue, float alpha, float u, float v) {
        double x = mesh[at] * sx, y = mesh[at + 1] * sy, z = mesh[at + 2] * sz;
        out.addVertex(view,
                (float) (ox + matrix[0] * x + matrix[3] * y + matrix[6] * z),
                (float) (oy + matrix[1] * x + matrix[4] * y + matrix[7] * z),
                (float) (oz + matrix[2] * x + matrix[5] * y + matrix[8] * z))
                .setColor(red, green, blue, alpha).setUv(u, v).setUv2(240, 240);
    }

    private static void emitWire(VertexConsumer out, Matrix4f view, float[] mesh, int at, double[] matrix,
                                 double sx, double sy, double sz, double ox, double oy, double oz,
                                 float red, float green, float blue, float alpha) {
        double x = mesh[at] * sx, y = mesh[at + 1] * sy, z = mesh[at + 2] * sz;
        out.addVertex(view,
                (float) (ox + matrix[0] * x + matrix[3] * y + matrix[6] * z),
                (float) (oy + matrix[1] * x + matrix[4] * y + matrix[7] * z),
                (float) (oz + matrix[2] * x + matrix[5] * y + matrix[8] * z))
                .setColor(red, green, blue, alpha);
    }
}
