package dev.vdfrunrender.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.archetype.vfx.core.CoreFrameInterpolator.ComponentSample;
import dev.archetype.vfx.core.Model.*;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

/** Local geometry submission boundary shared by the backend and CPU recording tests. */
final class BasicGeometryRenderer {
    private final ParametricBasicMeshCache cache;
    private final double[] position = new double[3];

    BasicGeometryRenderer() {
        this(new ParametricBasicMeshCache());
    }

    BasicGeometryRenderer(ParametricBasicMeshCache cache) {
        this.cache = java.util.Objects.requireNonNull(cache);
    }

    void clear() { cache.clear(); }

    void submit(VertexConsumer vertices, GeometrySpec shape, int detail, ComponentSample sample,
                double[] matrix, Vec3 camera, Matrix4f view, boolean wire) {
        if (sample.opacity <= 0 || sample.scaleX == 0 || sample.scaleY == 0 || sample.scaleZ == 0) return;
        var mesh = cache.get(shape, detail);
        int count = mesh != null ? mesh.vertexCount() : Math.toIntExact(ParametricBasicMesh.vertexCount(shape, detail));
        for (int quad = 0; quad < count; quad += 4) {
            for (int corner = 0; corner < 4; corner++) {
                emit(vertices, mesh, shape, detail, quad + corner, sample, matrix, camera, view);
                if (wire) emit(vertices, mesh, shape, detail, quad + (corner + 1) % 4, sample, matrix, camera, view);
            }
        }
    }

    private void emit(VertexConsumer out, ParametricBasicMesh mesh, GeometrySpec shape, int detail, int vertex,
                      ComponentSample sample, double[] matrix, Vec3 camera, Matrix4f view) {
        if (mesh != null) mesh.positionInto(vertex, sample.geomParam0, sample.geomParam1, position);
        else ParametricBasicMesh.positionInto(shape, detail, vertex, sample.geomParam0, sample.geomParam1, position);
        double x = position[0] * sample.scaleX, y = position[1] * sample.scaleY, z = position[2] * sample.scaleZ;
        float vx = (float) ((sample.x - camera.x) + matrix[0]*x + matrix[3]*y + matrix[6]*z);
        float vy = (float) ((sample.y - camera.y) + matrix[1]*x + matrix[4]*y + matrix[7]*z);
        float vz = (float) ((sample.z - camera.z) + matrix[2]*x + matrix[5]*y + matrix[8]*z);
        out.addVertex(view, vx, vy, vz).setColor((float) sample.colorR, (float) sample.colorG,
                (float) sample.colorB, Math.clamp((float) sample.opacity, 0, 1));
    }
}
