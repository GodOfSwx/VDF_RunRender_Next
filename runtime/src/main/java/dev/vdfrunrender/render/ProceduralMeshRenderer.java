package dev.vdfrunrender.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.vdfrunrender.runtime.ProceduralMeshData;
import dev.vdfrunrender.runtime.VdfInstance;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

import java.util.Objects;

/**
 * G6-E/F Phase 2: Standalone procedural mesh renderer.
 *
 * Designed for scalar and buffer reuse to prevent steady-state allocations during geometry submission
 * for both FILL (TRIANGLES) and WIRE (DEBUG_LINES) using standard vanilla Minecraft shaders. Transforms vertices using column-major rotation
 * matrix, per-axis scale, and camera-relative offset.
 */
public final class ProceduralMeshRenderer {

    /**
     * Color vertices count for quality planning (FILL mode: 3 vertices per triangle).
     */
    public long colorVertices(ProceduralMeshData mesh) {
        Objects.requireNonNull(mesh, "mesh");
        return mesh.triangleCount() * 3L;
    }

    /**
     * Wireframe vertices count for quality planning (WIRE mode: 3 edges * 2 vertices = 6 vertices per triangle).
     */
    public long wireVertices(ProceduralMeshData mesh) {
        Objects.requireNonNull(mesh, "mesh");
        return mesh.triangleCount() * 6L;
    }

    /**
     * Submits mesh geometry to the VertexConsumer according to backend conventions:
     * worldVertex = position - camera + M(column-major) * (sx, sy, sz per axis).
     *
     * In FILL mode: emits 3 vertices per triangle (0, 1, 2).
     * In WIRE mode: emits 3 edges per triangle: (0, 1), (1, 2), (2, 0) as 6 line vertices.
     */
    public void submit(VertexConsumer vertices, ProceduralMeshData mesh,
                       ComponentSampleView sample, double[] matrix, Vec3 camera, Matrix4f view, boolean wire) {
        Objects.requireNonNull(vertices, "vertices");
        Objects.requireNonNull(mesh, "mesh");
        Objects.requireNonNull(sample, "sample");
        Objects.requireNonNull(matrix, "matrix");
        Objects.requireNonNull(camera, "camera");
        Objects.requireNonNull(view, "view");

        float r = sample.colorR(), g = sample.colorG(), b = sample.colorB();
        float alpha = Math.clamp((float) sample.opacity(), 0.0f, 1.0f);
        double ox = sample.x() - camera.x;
        double oy = sample.y() - camera.y;
        double oz = sample.z() - camera.z;
        double sx = sample.scaleX(), sy = sample.scaleY(), sz = sample.scaleZ();
        int triangles = mesh.triangleCount();

        if (wire) {
            for (int t = 0; t < triangles; t++) {
                // Edge 0: corner 0 -> corner 1
                emit(vertices, view, matrix, mesh, t, 0, ox, oy, oz, sx, sy, sz, r, g, b, alpha);
                emit(vertices, view, matrix, mesh, t, 1, ox, oy, oz, sx, sy, sz, r, g, b, alpha);

                // Edge 1: corner 1 -> corner 2
                emit(vertices, view, matrix, mesh, t, 1, ox, oy, oz, sx, sy, sz, r, g, b, alpha);
                emit(vertices, view, matrix, mesh, t, 2, ox, oy, oz, sx, sy, sz, r, g, b, alpha);

                // Edge 2: corner 2 -> corner 0
                emit(vertices, view, matrix, mesh, t, 2, ox, oy, oz, sx, sy, sz, r, g, b, alpha);
                emit(vertices, view, matrix, mesh, t, 0, ox, oy, oz, sx, sy, sz, r, g, b, alpha);
            }
        } else {
            for (int t = 0; t < triangles; t++) {
                emit(vertices, view, matrix, mesh, t, 0, ox, oy, oz, sx, sy, sz, r, g, b, alpha);
                emit(vertices, view, matrix, mesh, t, 1, ox, oy, oz, sx, sy, sz, r, g, b, alpha);
                emit(vertices, view, matrix, mesh, t, 2, ox, oy, oz, sx, sy, sz, r, g, b, alpha);
            }
        }
    }

    private static void emit(VertexConsumer vertices, Matrix4f view, double[] matrix, ProceduralMeshData mesh,
                             int triangle, int corner,
                             double ox, double oy, double oz,
                             double sx, double sy, double sz,
                             float r, float g, float b, float alpha) {
        double px = mesh.positionX(triangle, corner) * sx;
        double py = mesh.positionY(triangle, corner) * sy;
        double pz = mesh.positionZ(triangle, corner) * sz;

        float vx = (float) (ox + matrix[0] * px + matrix[3] * py + matrix[6] * pz);
        float vy = (float) (oy + matrix[1] * px + matrix[4] * py + matrix[7] * pz);
        float vz = (float) (oz + matrix[2] * px + matrix[5] * py + matrix[8] * pz);

        vertices.addVertex(view, vx, vy, vz).setColor(r, g, b, alpha);
    }

    /**
     * Projects the 8 local AABB corners of the mesh into the destination RenderBounds.
     * Evaluated zero-alloc with scalar loop.
     */
    public void boundsInto(RenderBounds bounds, ProceduralMeshData mesh,
                           Vec3 position, double[] matrix, double sx, double sy, double sz) {
        Objects.requireNonNull(position, "position");
        boundsInto(bounds, mesh, position.x, position.y, position.z, matrix, sx, sy, sz);
    }

    /**
     * Projects the 8 local AABB corners of the mesh into the destination RenderBounds using scalar position.
     * Evaluated zero-alloc with scalar loop without allocating Vec3 in render loop.
     */
    public static void boundsInto(RenderBounds bounds, ProceduralMeshData mesh,
                                  double posX, double posY, double posZ, double[] matrix, double sx, double sy, double sz) {
        Objects.requireNonNull(bounds, "bounds");
        Objects.requireNonNull(mesh, "mesh");
        Objects.requireNonNull(matrix, "matrix");

        for (int i = 0; i < 8; i++) {
            double lx = (i & 1) == 0 ? mesh.minX() : mesh.maxX();
            double ly = (i & 2) == 0 ? mesh.minY() : mesh.maxY();
            double lz = (i & 4) == 0 ? mesh.minZ() : mesh.maxZ();
            double px = lx * sx, py = ly * sy, pz = lz * sz;
            bounds.include(
                    posX + matrix[0] * px + matrix[3] * py + matrix[6] * pz,
                    posY + matrix[1] * px + matrix[4] * py + matrix[7] * pz,
                    posZ + matrix[2] * px + matrix[5] * py + matrix[8] * pz,
                    0, 0, 0
            );
        }
    }

    /**
     * Shared dispatch between BasicRenderBackend and regression tests.
     * Evaluates quality admission for the component row:
     * - If admitted: queries pinned procedural mesh and submits its geometry, returning true.
     * - If rejected by quality or unpinned: emits 0 vertices and returns false.
     */
    public static boolean sampleAndSubmit(ProceduralMeshRenderer renderer,
                                          VertexConsumer consumer,
                                          VdfInstance e,
                                          int row,
                                          ComponentSampleView sampleView,
                                          double[] matrix,
                                          Vec3 cameraPosition,
                                          Matrix4f view,
                                          RenderQuality quality,
                                          boolean wire) {
        if (!quality.component(e, row)) return false;
        var d = e.definition();
        var component = d.components().get(e.current.ids[row]);
        var pinned = e.pinnedProceduralMesh(component.geometry());
        if (pinned == null) return false;
        renderer.submit(consumer, pinned.payload(), sampleView, matrix, cameraPosition, view, wire);
        return true;
    }

    /**
     * Component sample view for reading position, scale, color, and opacity.
     */
    public interface ComponentSampleView {
        double x(); double y(); double z();
        double scaleX(); double scaleY(); double scaleZ();
        float colorR(); float colorG(); float colorB(); double opacity();
    }
}
