package dev.vdfrunrender.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.archetype.vfx.core.CoreFrameInterpolator;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

/** Unit cube faces with a full, half-texel-inset image repeated on every face. */
final class TexturedCubeMesh {
    private static final int STRIDE = 5;
    // Each face is bottom-left, bottom-right, top-right, top-left as seen from outside.
    // UVs are (0,1), (1,1), (1,0), (0,0): U runs right and V decreases toward the top (0 at top).
    private static final float[] UNIT_XYZ_UV = {
            // +X
             .5f,-.5f, .5f, 0,1,   .5f,-.5f,-.5f, 1,1,   .5f, .5f,-.5f, 1,0,   .5f, .5f, .5f, 0,0,
            // -X
            -.5f,-.5f,-.5f, 0,1,  -.5f,-.5f, .5f, 1,1,  -.5f, .5f, .5f, 1,0,  -.5f, .5f,-.5f, 0,0,
            // +Y
            -.5f, .5f, .5f, 0,1,   .5f, .5f, .5f, 1,1,   .5f, .5f,-.5f, 1,0,  -.5f, .5f,-.5f, 0,0,
            // -Y
            -.5f,-.5f,-.5f, 0,1,   .5f,-.5f,-.5f, 1,1,   .5f,-.5f, .5f, 1,0,  -.5f,-.5f, .5f, 0,0,
            // +Z
            -.5f,-.5f, .5f, 0,1,   .5f,-.5f, .5f, 1,1,   .5f, .5f, .5f, 1,0,  -.5f, .5f, .5f, 0,0,
            // -Z
             .5f,-.5f,-.5f, 0,1,  -.5f,-.5f,-.5f, 1,1,  -.5f, .5f,-.5f, 1,0,   .5f, .5f,-.5f, 0,0
    };

    private TexturedCubeMesh() { }

    static void submit(VertexConsumer vertices, CoreFrameInterpolator.ComponentSample sample,
                       double[] matrix, Vec3 camera, Matrix4f view,
                       int textureWidth, int textureHeight, boolean wire) {
        double side = sample.geomParam0;
        if (sample.opacity <= 0 || side == 0 || sample.scaleX == 0 || sample.scaleY == 0 || sample.scaleZ == 0) return;

        double determinant = matrix[0] * (matrix[4] * matrix[8] - matrix[7] * matrix[5])
                - matrix[3] * (matrix[1] * matrix[8] - matrix[7] * matrix[2])
                + matrix[6] * (matrix[1] * matrix[5] - matrix[4] * matrix[2]);
        boolean reverse = determinant * sample.scaleX * sample.scaleY * sample.scaleZ < 0;
        double ox = sample.x - camera.x, oy = sample.y - camera.y, oz = sample.z - camera.z;
        float uInset = .5f / Math.max(1, textureWidth), vInset = .5f / Math.max(1, textureHeight);
        float uSpan = 1 - 2 * uInset, vSpan = 1 - 2 * vInset;
        float red = (float) sample.colorR, green = (float) sample.colorG, blue = (float) sample.colorB;
        float alpha = (float) Math.clamp(sample.opacity, 0, 1);

        for (int face = 0; face < 6; face++) {
            int faceAt = face * 4 * STRIDE;
            if (wire) {
                for (int edge = 0; edge < 4; edge++) {
                    int next = (edge + 1) & 3;
                    int first = reverse ? (4 - edge) & 3 : edge;
                    int second = reverse ? (4 - next) & 3 : next;
                    emit(vertices, sample, matrix, view, faceAt + first * STRIDE, side, ox, oy, oz,
                            red, green, blue, alpha, false, uInset, uSpan, vInset, vSpan);
                    emit(vertices, sample, matrix, view, faceAt + second * STRIDE, side, ox, oy, oz,
                            red, green, blue, alpha, false, uInset, uSpan, vInset, vSpan);
                }
            } else {
                for (int corner = 0; corner < 4; corner++) {
                    int sourceCorner = reverse ? (4 - corner) & 3 : corner;
                    emit(vertices, sample, matrix, view, faceAt + sourceCorner * STRIDE, side, ox, oy, oz,
                            red, green, blue, alpha, true, uInset, uSpan, vInset, vSpan);
                }
            }
        }
    }

    private static void emit(VertexConsumer vertices, CoreFrameInterpolator.ComponentSample sample,
                             double[] matrix, Matrix4f view, int at, double side,
                             double ox, double oy, double oz,
                             float red, float green, float blue, float alpha, boolean textured,
                             float uInset, float uSpan, float vInset, float vSpan) {
        double x = UNIT_XYZ_UV[at] * side * sample.scaleX;
        double y = UNIT_XYZ_UV[at + 1] * side * sample.scaleY;
        double z = UNIT_XYZ_UV[at + 2] * side * sample.scaleZ;
        VertexConsumer out = vertices.addVertex(view,
                (float) (ox + matrix[0] * x + matrix[3] * y + matrix[6] * z),
                (float) (oy + matrix[1] * x + matrix[4] * y + matrix[7] * z),
                (float) (oz + matrix[2] * x + matrix[5] * y + matrix[8] * z))
                .setColor(red, green, blue, alpha);
        if (textured) out.setUv(uInset + UNIT_XYZ_UV[at + 3] * uSpan,
                vInset + UNIT_XYZ_UV[at + 4] * vSpan).setUv2(240, 240);
    }
}
