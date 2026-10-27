package dev.vdfrunrender.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.archetype.vfx.core.CoreFrameInterpolator.ComponentSample;
import dev.archetype.vfx.core.playback.ParticleFieldBuffer;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

/**
 * Isolated renderer for ParticleField geometry.
 * Emits camera-facing billboard quads in camera-relative coordinates.
 * Supports signed scale, LOD strides, wireframe edges (8 vertices/quad),
 * and zero-alpha emission policy to guarantee submitted == reserved.
 */
public final class ParticleFieldRenderer {

    /**
     * Stride based on quality tier (LOD0 -> 1, LOD1 -> 2, LOD2+ -> 4).
     */
    public static int strideForTier(int tier) {
        if (tier <= 0) return 1;
        if (tier == 1) return 2;
        return 4;
    }

    /**
     * Production sampling and submission bridge used by BasicRenderBackend.
     * Takes real instance state (seed, phaseVisit, componentId, age),
     * queries the stride determined by RenderQuality, and emits billboard quads.
     */
    public static void sampleAndSubmit(
            ParticleFieldRenderer renderer,
            VertexConsumer vertices,
            dev.vdfrunrender.runtime.VdfInstance e,
            int row,
            dev.archetype.vfx.core.Model.ParticleFieldGeometry field,
            ComponentSample s,
            double[] matrix,
            double[] cameraBasis,
            Vec3 camera,
            Matrix4f view,
            RenderQuality quality,
            boolean wire
    ) {
        String componentId = e.definition().components().get(e.current.ids[row]).id();
        var buffer = e.getOrCreateParticleFieldBuffer(componentId, field.numParticles());
        dev.archetype.vfx.core.ParticleFieldSampler.sample(
                field, e.core().particleRandomSeed(), e.core().phaseVisit(),
                (long) componentId.hashCode(), s.age, buffer
        );
        int stride = quality.facets(e, row, 1);
        renderer.submit(vertices, buffer, s, matrix, cameraBasis, camera, view, stride, wire);
    }

    /**
     * Number of particles emitted for a given LOD stride.
     * Guaranteed ceil(N / stride).
     */
    public static int countLOD(int numParticles, int stride) {
        if (stride <= 0) stride = 1;
        return (numParticles + stride - 1) / stride;
    }

    /**
     * Vertex cost for quality reservation.
     * Quads = countLOD(numParticles, stride).
     * Color vertices = quads * 4. Wireframe vertices = quads * 8.
     */
    public static long vertexCost(int numParticles, int stride, boolean wire) {
        int count = countLOD(numParticles, stride);
        return (long) count * (wire ? 8L : 4L);
    }

    /**
     * Submit particle quads using ComponentSample.
     */
    public void submit(
            VertexConsumer vertices,
            ParticleFieldBuffer buffer,
            ComponentSample sample,
            double[] componentMatrix,
            double[] cameraBasis,
            Vec3 camera,
            Matrix4f view,
            int stride,
            boolean wire
    ) {
        if (sample == null) return;
        submit(
                vertices,
                buffer,
                sample.x, sample.y, sample.z,
                sample.scaleX, sample.scaleY, sample.scaleZ,
                (float) sample.colorR, (float) sample.colorG, (float) sample.colorB,
                (float) Math.clamp(sample.opacity, 0.0, 1.0),
                componentMatrix,
                cameraBasis,
                camera,
                view,
                stride,
                wire
        );
    }

    /**
     * Core submission method with explicit scalars.
     */
    public void submit(
            VertexConsumer vertices,
            ParticleFieldBuffer buffer,
            double compX, double compY, double compZ,
            double scaleX, double scaleY, double scaleZ,
            float compColorR, float compColorG, float compColorB,
            float compOpacity,
            double[] componentMatrix,
            double[] cameraBasis,
            Vec3 camera,
            Matrix4f view,
            int stride,
            boolean wire
    ) {
        if (buffer == null || buffer.count <= 0) return;
        if (stride <= 0) stride = 1;

        // Camera origin
        double camX = camera != null ? camera.x : 0.0;
        double camY = camera != null ? camera.y : 0.0;
        double camZ = camera != null ? camera.z : 0.0;

        // Base camera-relative component origin
        double ox = compX - camX;
        double oy = compY - camY;
        double oz = compZ - camZ;

        // Camera-facing basis vectors: Right = (c0, c1, c2), Up = (c3, c4, c5)
        double rx = cameraBasis != null && cameraBasis.length >= 3 ? cameraBasis[0] : 1.0;
        double ry = cameraBasis != null && cameraBasis.length >= 3 ? cameraBasis[1] : 0.0;
        double rz = cameraBasis != null && cameraBasis.length >= 3 ? cameraBasis[2] : 0.0;

        double ux = cameraBasis != null && cameraBasis.length >= 6 ? cameraBasis[3] : 0.0;
        double uy = cameraBasis != null && cameraBasis.length >= 6 ? cameraBasis[4] : 1.0;
        double uz = cameraBasis != null && cameraBasis.length >= 6 ? cameraBasis[5] : 0.0;

        // Signed scale & max magnitude for particle size
        double scaleMax = Math.max(Math.abs(scaleX), Math.max(Math.abs(scaleY), Math.abs(scaleZ)));

        int n = buffer.count;
        for (int i = 0; i < n; i += stride) {
            // 1. Transform particle center by signed component scale and component orientation matrix
            double px = buffer.x[i] * scaleX;
            double py = buffer.y[i] * scaleY;
            double pz = buffer.z[i] * scaleZ;

            double wx, wy, wz;
            if (componentMatrix != null && componentMatrix.length >= 9) {
                wx = componentMatrix[0] * px + componentMatrix[3] * py + componentMatrix[6] * pz;
                wy = componentMatrix[1] * px + componentMatrix[4] * py + componentMatrix[7] * pz;
                wz = componentMatrix[2] * px + componentMatrix[5] * py + componentMatrix[8] * pz;
            } else {
                wx = px;
                wy = py;
                wz = pz;
            }

            // Particle center in camera-relative coordinates
            double cx = ox + wx;
            double cy = oy + wy;
            double cz = oz + wz;

            // 2. Billboard half-size
            double size = buffer.size[i] * scaleMax;
            double hs = 0.5 * size;

            // 3. Color and opacity blending
            float r = (float) (buffer.r[i] * compColorR);
            float g = (float) (buffer.g[i] * compColorG);
            float b = (float) (buffer.b[i] * compColorB);
            float alpha = Math.clamp((float) (buffer.alpha[i] * compOpacity), 0.0f, 1.0f);

            // 4. Compute the 4 billboard corners (counter-clockwise)
            // c0: bottom-left (-hs, -hs)
            float c0x = (float) (cx - hs * rx - hs * ux);
            float c0y = (float) (cy - hs * ry - hs * uy);
            float c0z = (float) (cz - hs * rz - hs * uz);

            // c1: bottom-right (+hs, -hs)
            float c1x = (float) (cx + hs * rx - hs * ux);
            float c1y = (float) (cy + hs * ry - hs * uy);
            float c1z = (float) (cz + hs * rz - hs * uz);

            // c2: top-right (+hs, +hs)
            float c2x = (float) (cx + hs * rx + hs * ux);
            float c2y = (float) (cy + hs * ry + hs * uy);
            float c2z = (float) (cz + hs * rz + hs * uz);

            // c3: top-left (-hs, +hs)
            float c3x = (float) (cx - hs * rx + hs * ux);
            float c3y = (float) (cy - hs * ry + hs * uy);
            float c3z = (float) (cz - hs * rz + hs * uz);

            // 5. Emit vertices
            if (wire) {
                // 4 real edges (8 vertices per quad)
                // Edge 0: c0 -> c1
                emitVertex(vertices, view, c0x, c0y, c0z, r, g, b, alpha);
                emitVertex(vertices, view, c1x, c1y, c1z, r, g, b, alpha);
                // Edge 1: c1 -> c2
                emitVertex(vertices, view, c1x, c1y, c1z, r, g, b, alpha);
                emitVertex(vertices, view, c2x, c2y, c2z, r, g, b, alpha);
                // Edge 2: c2 -> c3
                emitVertex(vertices, view, c2x, c2y, c2z, r, g, b, alpha);
                emitVertex(vertices, view, c3x, c3y, c3z, r, g, b, alpha);
                // Edge 3: c3 -> c0
                emitVertex(vertices, view, c3x, c3y, c3z, r, g, b, alpha);
                emitVertex(vertices, view, c0x, c0y, c0z, r, g, b, alpha);
            } else {
                // Quad: c0, c1, c2, c3 (4 vertices)
                emitVertex(vertices, view, c0x, c0y, c0z, r, g, b, alpha);
                emitVertex(vertices, view, c1x, c1y, c1z, r, g, b, alpha);
                emitVertex(vertices, view, c2x, c2y, c2z, r, g, b, alpha);
                emitVertex(vertices, view, c3x, c3y, c3z, r, g, b, alpha);
            }
        }
    }

    private static void emitVertex(VertexConsumer out, Matrix4f view, float x, float y, float z,
                                   float r, float g, float b, float a) {
        if (view != null) {
            out.addVertex(view, x, y, z).setColor(r, g, b, a);
        } else {
            out.addVertex(x, y, z).setColor(r, g, b, a);
        }
    }
}
