package dev.vdfrunrender.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.vdfrunrender.runtime.CustomMeshResources;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

/**
 * G6-A CUSTOM_MESH renderer (review A3-2: khớp đúng quy ước transform của
 * backend — column-major matrix[0/3/6] cho X, addVertex(view,...) theo
 * camera-relative offset, per-axis scale sx/sy/sz; wire phát cạnh thật).
 *
 * Mọi dữ liệu đến từ CollectedMesh immutable (mảng nội bộ không phơi ra) —
 * renderer chỉ đọc qua accessors. Bounds zero-alloc: 8 corner duyệt bằng
 * scalar, không mảng tạm.
 */
public final class CustomMeshRenderer {

    /** Colored-vertex count cho quality planning (provider tham số — cùng
     *  mô hình spline đã nghiệm thu; không ThreadLocal). */
    public long colorVertices(CustomMeshResources.CollectedMesh mesh) {
        return (long) mesh.quadCount() * 4;
    }

    /** Wire count: mỗi cạnh (corner-pair) 2 vertex — cùng contract spline. */
    public long wireVertices(CustomMeshResources.CollectedMesh mesh) {
        return colorVertices(mesh) * 2;
    }

    /**
     * Submit theo quy ước backend: worldVertex = position − camera +
     * M(column-major)×(sx,sy,sz theo trục); addVertex(view, ...) áp view.
     * Wire phát cạnh thật (0,1),(1,2),(2,3),(3,0) — mỗi quad 8 vertex,
     * khớp wireVertices.
     */
    public void submit(VertexConsumer vertices, CustomMeshResources.CollectedMesh mesh,
                       ComponentSampleView sample, double[] matrix, Vec3 camera, Matrix4f view, boolean wire) {
        float r = sample.colorR(), g = sample.colorG(), b = sample.colorB();
        float alpha = Math.clamp((float) sample.opacity(), 0, 1);
        double ox = sample.x() - camera.x, oy = sample.y() - camera.y, oz = sample.z() - camera.z;
        double sx = sample.scaleX(), sy = sample.scaleY(), sz = sample.scaleZ();
        int quads = mesh.quadCount();
        if (wire) {
            for (int q = 0; q < quads; q++) {
                for (int e = 0; e < 4; e++) {
                    int a = q * 4 + e, c = q * 4 + (e + 1) % 4;
                    emit(vertices, view, matrix, mesh, a, ox, oy, oz, sx, sy, sz, r, g, b, alpha);
                    emit(vertices, view, matrix, mesh, c, ox, oy, oz, sx, sy, sz, r, g, b, alpha);
                }
            }
        } else {
            for (int v = 0, n = quads * 4; v < n; v++) {
                emit(vertices, view, matrix, mesh, v, ox, oy, oz, sx, sy, sz, r, g, b, alpha);
            }
        }
    }

    private static void emit(VertexConsumer vertices, Matrix4f view, double[] matrix, CustomMeshResources.CollectedMesh mesh,
                             int v, double ox, double oy, double oz,
                             double sx, double sy, double sz, float r, float g, float b, float alpha) {
        int q = v >> 2, c = v & 3;
        double px = mesh.positionX(q, c) * sx, py = mesh.positionY(q, c) * sy, pz = mesh.positionZ(q, c) * sz;
        float vx = (float) (ox + matrix[0] * px + matrix[3] * py + matrix[6] * pz);
        float vy = (float) (oy + matrix[1] * px + matrix[4] * py + matrix[7] * pz);
        float vz = (float) (oz + matrix[2] * px + matrix[5] * py + matrix[8] * pz);
        vertices.addVertex(view, vx, vy, vz).setColor(r, g, b, alpha);
    }

    /**
     * World bounds: 8 corner AABB local — zero-alloc (scalar loop, không mảng
     * tạm; review A3-4), transform đúng column-major quy ước backend.
     */
    public void boundsInto(RenderBounds bounds, CustomMeshResources.CollectedMesh mesh,
                           Vec3 position, double[] matrix, double sx, double sy, double sz) {
        for (int i = 0; i < 8; i++) {
            double lx = (i & 1) == 0 ? mesh.minX() : mesh.maxX();
            double ly = (i & 2) == 0 ? mesh.minY() : mesh.maxY();
            double lz = (i & 4) == 0 ? mesh.minZ() : mesh.maxZ();
            double px = lx * sx, py = ly * sy, pz = lz * sz;
            bounds.include(position.x + matrix[0] * px + matrix[3] * py + matrix[6] * pz,
                    position.y + matrix[1] * px + matrix[4] * py + matrix[7] * pz,
                    position.z + matrix[2] * px + matrix[5] * py + matrix[8] * pz, 0, 0, 0);
        }
    }

    /** View nhỏ của sample cho submit (đọc per-axis scale + camera-relative
     *  position + màu) — trung chuyển với ComponentSample của Core, không
     *  copy mảng. */
    public interface ComponentSampleView {
        double x(); double y(); double z();
        double scaleX(); double scaleY(); double scaleZ();
        float colorR(); float colorG(); float colorB(); double opacity();
    }
}
