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

    /**
     * Textured ordinary annulus. Positions and topology come from the SAME cache and
     * analytic fallback as the colored path; only UVs are added, from the raw local
     * in-plane coordinates before signed scale/basis. The image is a planar full-disk
     * mapping normalized around the outer radius (not an angular strip): the disk uses
     * the image's interior, so continuity — not arbitrary-artwork fidelity — holds.
     */
    void submitTextured(VertexConsumer vertices, AnnulusGeometry shape, int detail, ComponentSample sample,
                        double[] matrix, Vec3 camera, Matrix4f view, int width, int height, boolean wire) {
        if (sample.opacity <= 0 || sample.scaleX == 0 || sample.scaleY == 0 || sample.scaleZ == 0) return;
        var mesh = cache.get(shape, detail);
        int count = mesh != null ? mesh.vertexCount() : Math.toIntExact(ParametricBasicMesh.vertexCount(shape, detail));
        double outer = sample.geomParam1;
        // Core admits any finite inner <= outer. Normalizing by division per coordinate (rather
        // than multiplying by 1/(2*outer)) stays finite for sub-normal outer radii, where the
        // reciprocal would overflow and 0 * Infinity would turn a collapsed UV into NaN.
        float uInset = .5f / Math.max(1, width), vInset = .5f / Math.max(1, height);
        float uSpan = 1 - 2 * uInset, vSpan = 1 - 2 * vInset;
        GeometryPlane plane = shape.plane();
        for (int quad = 0; quad < count; quad += 4) {
            for (int corner = 0; corner < 4; corner++) {
                if (wire) {
                    emit(vertices, mesh, shape, detail, quad + corner, sample, matrix, camera, view);
                    emit(vertices, mesh, shape, detail, quad + (corner + 1) % 4, sample, matrix, camera, view);
                } else {
                    emitTextured(vertices, mesh, shape, detail, quad + corner, sample, matrix, camera, view,
                            plane, outer, 1.0, false, uInset, vInset, uSpan, vSpan);
                }
            }
        }
    }

    /**
     * Textured arc blade over the SAME fixed authored topology and cache as the colored path.
     * The UV is one planar projection of the local vertex (XY=(x,y), XZ=(x,axial,-y) so in-plane b=-z, YZ=(y,z)),
     * normalized around the outer envelope r + w/2, then half-texel inset. Wall and cap vertices
     * reuse the projected color of the body point they coincide with; thickness is therefore a
     * repeated rim color along depth, not an independent face unwrap (continuous, not
     * distortion-free). The taper, angular cutout and center hole remain actual geometry.
     */
    void submitTextured(VertexConsumer vertices, ArcBladeGeometry shape, int detail, ComponentSample sample,
                        double[] matrix, Vec3 camera, Matrix4f view, int width, int height, boolean wire) {
        submitTexturedRadial(vertices, shape, detail, sample, matrix, camera, view, width, height, wire);
    }

    /**
     * Textured ring shell over the SAME fixed authored topology and cache as the colored path.
     * It shares the arc blade's radial envelope projection: one planar projection of the local
     * vertex (XY=(x,y,z), XZ=(x,z,-y), YZ=(z,x,y)), normalized around r + w/2 and half-texel
     * inset. The authored height is baked into the cached mesh, so the curved profile and the
     * optional bottom cap/closed torus seams reuse the projected color of coincident points.
     * The hollow center and full 360-degree ring remain actual geometry, with no extra backfaces.
     */
    void submitTextured(VertexConsumer vertices, RingShellGeometry shape, int detail, ComponentSample sample,
                        double[] matrix, Vec3 camera, Matrix4f view, int width, int height, boolean wire) {
        submitTexturedRadial(vertices, shape, detail, sample, matrix, camera, view, width, height, wire);
    }

    /** Shared arc/shell radial-envelope projection; both callers use the same authored 2D topology. */
    private void submitTexturedRadial(VertexConsumer vertices, GeometrySpec shape, int detail, ComponentSample sample,
                                      double[] matrix, Vec3 camera, Matrix4f view, int width, int height, boolean wire) {
        if (sample.opacity <= 0 || sample.scaleX == 0 || sample.scaleY == 0 || sample.scaleZ == 0) return;
        var mesh = cache.get(shape, detail);
        int count = mesh != null ? mesh.vertexCount() : Math.toIntExact(ParametricBasicMesh.vertexCount(shape, detail));
        double radius = sample.geomParam0;
        double widthValue = sample.geomParam1;
        // Stable envelope normalization: (a/r) / (1 + .5*(w/r)) avoids both the overflowing
        // r + w/2 sum and the reciprocal of a tiny radius. Core admits r>0, w>0, w<2r.
        double envelopeFactor = radius > 0 ? 1.0 + .5 * (widthValue / radius) : 1.0;
        float uInset = .5f / Math.max(1, width), vInset = .5f / Math.max(1, height);
        float uSpan = 1 - 2 * uInset, vSpan = 1 - 2 * vInset;
        GeometryPlane plane = shape instanceof ArcBladeGeometry arc ? arc.plane() : ((RingShellGeometry) shape).plane();
        for (int quad = 0; quad < count; quad += 4) {
            for (int corner = 0; corner < 4; corner++) {
                if (wire) {
                    emit(vertices, mesh, shape, detail, quad + corner, sample, matrix, camera, view);
                    emit(vertices, mesh, shape, detail, quad + (corner + 1) % 4, sample, matrix, camera, view);
                } else {
                    emitTextured(vertices, mesh, shape, detail, quad + corner, sample, matrix, camera, view,
                            plane, radius, envelopeFactor, true, uInset, vInset, uSpan, vSpan);
                }
            }
        }
    }

    private void emitTextured(VertexConsumer out, ParametricBasicMesh mesh, GeometrySpec shape, int detail, int vertex,
                              ComponentSample sample, double[] matrix, Vec3 camera, Matrix4f view,
                              GeometryPlane plane, double radius, double envelopeFactor, boolean negateXzB,
                              float uInset, float vInset, float uSpan, float vSpan) {
        if (mesh != null) mesh.positionInto(vertex, sample.geomParam0, sample.geomParam1, position);
        else ParametricBasicMesh.positionInto(shape, detail, vertex, sample.geomParam0, sample.geomParam1, position);
        // Annulus keeps Core's XZ=(x,0,y) plane (zero axial); ARC_BLADE maps XZ=(x,axial,-y),
        // so the shared planar projection recovers each shape's actual in-plane (a,b).
        double a = plane == GeometryPlane.YZ ? position[1] : position[0];
        double b = plane == GeometryPlane.XY ? position[1]
                : plane == GeometryPlane.XZ ? (negateXzB ? -position[2] : position[2]) : position[2];
        // Clamp the normalized coordinate only: a subnormal radius can round its local position
        // past the ratio's 1.0, and the texel inset must stay inside the image.
        double uNormalized = radius > 0 ? Math.clamp(.5 + (a / radius) / envelopeFactor * .5, 0.0, 1.0) : .5;
        double vNormalized = radius > 0 ? Math.clamp(.5 - (b / radius) / envelopeFactor * .5, 0.0, 1.0) : .5;
        float u = uInset + (float) uNormalized * uSpan;
        float v = vInset + (float) vNormalized * vSpan;
        double x = position[0] * sample.scaleX, y = position[1] * sample.scaleY, z = position[2] * sample.scaleZ;
        float vx = (float) ((sample.x - camera.x) + matrix[0]*x + matrix[3]*y + matrix[6]*z);
        float vy = (float) ((sample.y - camera.y) + matrix[1]*x + matrix[4]*y + matrix[7]*z);
        float vz = (float) ((sample.z - camera.z) + matrix[2]*x + matrix[5]*y + matrix[8]*z);
        out.addVertex(view, vx, vy, vz).setColor((float) sample.colorR, (float) sample.colorG,
                (float) sample.colorB, Math.clamp((float) sample.opacity, 0, 1)).setUv(u, v).setUv2(240, 240);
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
