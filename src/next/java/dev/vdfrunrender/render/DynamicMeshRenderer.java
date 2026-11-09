package dev.vdfrunrender.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.archetype.vfx.core.MeshFrameBuffer;
import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.Model.Blend;
import dev.vdfrunrender.runtime.TextureResources;
import dev.vdfrunrender.runtime.VdfInstance;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

/**
 * High-performance vanilla renderer for dynamic V2 meshes (cloth and continuous tubular rods).
 * Interpolates positions and normals between previous and current MeshFrameBuffers,
 * transforms local coordinates to camera-relative coordinates using double precision,
 * caches interpolated presentation geometry per frame, and submits triangles to
 * vanilla POSITION_COLOR or beacon-beam shaders.
 * Zero heap allocation during steady-state rendering.
 */
public final class DynamicMeshRenderer {
    private static final int FLOATS_PER_VERTEX = 8; // cx, cy, cz, nx, ny, nz, u, v

    private static final class ComponentCache {
        long ownerId = Long.MIN_VALUE;
        String componentId = "";
        long cachedPhaseVisit = Long.MIN_VALUE;
        long cachedPoseRevision = -1;
        float cachedFraction = -1.0f;
        double cachedCamX = Double.NaN, cachedCamY = Double.NaN, cachedCamZ = Double.NaN;
        double cachedOriginX = Double.NaN, cachedOriginY = Double.NaN, cachedOriginZ = Double.NaN;
        int vertexCount = 0;
        final float[] vertices = new float[MeshFrameBuffer.MAX_VERTICES_PER_COMPONENT * FLOATS_PER_VERTEX];
        String cachedTextureRef = null;
        ResourceLocation cachedTextureLoc = null;

        ResourceLocation resolveTexture(String ref) {
            if (ref == null) return null;
            if (ref.equals(cachedTextureRef)) return cachedTextureLoc;
            cachedTextureRef = ref;
            cachedTextureLoc = TextureResources.location(ref);
            return cachedTextureLoc;
        }
    }

    private final ComponentCache[] caches = new ComponentCache[MeshFrameBuffer.MAX_MESH_COMPONENTS];

    public DynamicMeshRenderer() {
        for (int i = 0; i < caches.length; i++) {
            caches[i] = new ComponentCache();
        }
    }

    public void renderDynamicMeshes(VdfInstance instance, float partial, int pass,
                                   Vec3 camera, Matrix4f view,
                                   MultiBufferSource buffers,
                                   RenderQuality quality,
                                   boolean wire) {
        if (instance.isFinished() || instance.currentMesh == null || instance.currentMesh.isEmpty()) {
            return;
        }

        float fraction = instance.renderFraction(partial);
        var definition = instance.definition();
        int meshCount = instance.currentMesh.count();

        for (int m = 0; m < meshCount; m++) {
            MeshFrameBuffer.Entry curr = instance.currentMesh.entry(m);
            if (curr.activeTriangleCount() == 0 || curr.activeVertexCount() == 0) {
                continue;
            }

            String componentId = curr.componentId();
            var component = definition.components().get(componentId);
            if (component == null) continue;

            var material = definition.materials().get(component.material());
            if (material == null) continue;

            Blend blend = material.spec().blend();
            if (blend.ordinal() != pass) continue;

            // Reject ALPHA blend dynamic mesh as required by plan
            if (blend == Blend.ALPHA) {
                continue;
            }

            if (quality != null && !quality.dynamicMesh(instance, componentId)) {
                continue;
            }

            ResourceLocation texture = caches[m].resolveTexture(material.spec().texture());
            boolean cull = curr.cull();

            RenderType renderType = wire
                    ? PlaybackRenderTypes.WIRE
                    : PlaybackRenderTypes.dynamicMesh(blend, texture, cull);

            VertexConsumer consumer = buffers.getBuffer(renderType);
            renderComponent(consumer, instance, m, fraction, camera, view, wire);
        }
    }

    public void renderComponent(VertexConsumer consumer, VdfInstance instance, int meshIndex,
                               float fraction, Vec3 camera, Matrix4f view, boolean wire) {
        if (instance.isFinished() || instance.currentMesh == null || meshIndex < 0 || meshIndex >= instance.currentMesh.count()) {
            return;
        }

        MeshFrameBuffer.Entry curr = instance.currentMesh.entry(meshIndex);
        if (curr.activeTriangleCount() == 0 || curr.activeVertexCount() == 0) {
            return;
        }

        String componentId = curr.componentId();
        var definition = instance.definition();
        var component = definition.components().get(componentId);
        if (component == null) return;

        var material = definition.materials().get(component.material());
        if (material == null) return;

        // Sample component opacity / color drivers
        int componentRow = -1;
        for (int r = 0; r < instance.current.count; r++) {
            if (componentId.equals(instance.current.ids[r])) {
                componentRow = r;
                break;
            }
        }

        float r = 1.0f, g = 1.0f, b = 1.0f, a = 1.0f;
        if (material.spec().color() != null) {
            r = (float) material.spec().color().red();
            g = (float) material.spec().color().green();
            b = (float) material.spec().color().blue();
            a = (float) material.spec().color().alpha();
        }

        if (componentRow >= 0) {
            instance.sampleComponent(componentRow, fraction);
            var s = instance.sample;
            if (s.opacity <= 0) return;
            r *= (float) s.colorR;
            g *= (float) s.colorG;
            b *= (float) s.colorB;
            a *= (float) s.opacity;
        }

        a = Math.clamp(a, 0.0f, 1.0f);
        if (a <= 0) return;

        Vec3 origin = instance.placementPosition(fraction);
        MeshFrameBuffer.Entry prev = (instance.previousMesh != null)
                ? instance.previousMesh.find(componentId)
                : null;

        ComponentCache cache = caches[meshIndex];
        if (cache.ownerId != instance.renderOwnerId()
                || !componentId.equals(cache.componentId)
                || cache.cachedPhaseVisit != curr.phaseVisit()
                || cache.cachedPoseRevision != curr.poseRevision()
                || cache.cachedFraction != fraction
                || cache.cachedCamX != camera.x || cache.cachedCamY != camera.y || cache.cachedCamZ != camera.z
                || cache.cachedOriginX != origin.x || cache.cachedOriginY != origin.y || cache.cachedOriginZ != origin.z) {

            interpolateAndTransform(curr, prev, fraction, origin, camera, cache);
            cache.ownerId = instance.renderOwnerId();
            cache.componentId = componentId;
            cache.cachedPhaseVisit = curr.phaseVisit();
            cache.cachedPoseRevision = curr.poseRevision();
            cache.cachedFraction = fraction;
            cache.cachedCamX = camera.x; cache.cachedCamY = camera.y; cache.cachedCamZ = camera.z;
            cache.cachedOriginX = origin.x; cache.cachedOriginY = origin.y; cache.cachedOriginZ = origin.z;
        }

        ResourceLocation texture = caches[meshIndex].resolveTexture(material.spec().texture());
        submitTriangles(consumer, view, curr, cache.vertices, r, g, b, a, texture != null, wire);
    }

    private void interpolateAndTransform(MeshFrameBuffer.Entry curr, MeshFrameBuffer.Entry prev,
                                         float fraction, Vec3 origin, Vec3 camera, ComponentCache cache) {
        int vCount = curr.activeVertexCount();
        cache.vertexCount = vCount;
        float[] out = cache.vertices;

        boolean canInterpolate = (prev != null && prev.activeVertexCount() == vCount
                && prev.topologyRevision() == curr.topologyRevision()
                // Vertex counts and local topology numbers can repeat across a phase
                // re-entry (self-looping phases reinitialize the body), so the visit
                // identity is part of the compatibility contract: interpolating a
                // previous-visit pose into the new visit would blend two bodies.
                && prev.phaseVisit() == curr.phaseVisit());

        double f = (double) fraction;
        double oneMinusF = 1.0 - f;

        for (int v = 0; v < vCount; v++) {
            int base = v * FLOATS_PER_VERTEX;
            double lx, ly, lz;
            float nx, ny, nz;

            if (canInterpolate) {
                lx = oneMinusF * prev.getVertexFloat(base) + f * curr.getVertexFloat(base);
                ly = oneMinusF * prev.getVertexFloat(base + 1) + f * curr.getVertexFloat(base + 1);
                lz = oneMinusF * prev.getVertexFloat(base + 2) + f * curr.getVertexFloat(base + 2);
                nx = (float) (oneMinusF * prev.getVertexFloat(base + 3) + f * curr.getVertexFloat(base + 3));
                ny = (float) (oneMinusF * prev.getVertexFloat(base + 4) + f * curr.getVertexFloat(base + 4));
                nz = (float) (oneMinusF * prev.getVertexFloat(base + 5) + f * curr.getVertexFloat(base + 5));
            } else {
                lx = curr.getVertexFloat(base);
                ly = curr.getVertexFloat(base + 1);
                lz = curr.getVertexFloat(base + 2);
                nx = curr.getVertexFloat(base + 3);
                ny = curr.getVertexFloat(base + 4);
                nz = curr.getVertexFloat(base + 5);
            }

            // High precision camera-relative translation
            float cx = (float) (origin.x + lx - camera.x);
            float cy = (float) (origin.y + ly - camera.y);
            float cz = (float) (origin.z + lz - camera.z);

            out[base] = cx;
            out[base + 1] = cy;
            out[base + 2] = cz;
            out[base + 3] = nx;
            out[base + 4] = ny;
            out[base + 5] = nz;
            out[base + 6] = curr.getVertexFloat(base + 6); // u
            out[base + 7] = curr.getVertexFloat(base + 7); // v
        }
    }

    private void submitTriangles(VertexConsumer consumer, Matrix4f view,
                                 MeshFrameBuffer.Entry entry, float[] vertices,
                                 float r, float g, float b, float a,
                                 boolean textured, boolean wire) {
        int triCount = entry.activeTriangleCount();

        for (int t = 0; t < triCount; t++) {
            int i0 = entry.getIndex(t * 3);
            int i1 = entry.getIndex(t * 3 + 1);
            int i2 = entry.getIndex(t * 3 + 2);

            int b0 = i0 * FLOATS_PER_VERTEX;
            int b1 = i1 * FLOATS_PER_VERTEX;
            int b2 = i2 * FLOATS_PER_VERTEX;

            float x0 = vertices[b0], y0 = vertices[b0 + 1], z0 = vertices[b0 + 2];
            float x1 = vertices[b1], y1 = vertices[b1 + 1], z1 = vertices[b1 + 2];
            float x2 = vertices[b2], y2 = vertices[b2 + 1], z2 = vertices[b2 + 2];

            if (wire) {
                // DEBUG_LINES: submit 3 edges (6 vertices)
                consumer.addVertex(view, x0, y0, z0).setColor(r, g, b, a);
                consumer.addVertex(view, x1, y1, z1).setColor(r, g, b, a);

                consumer.addVertex(view, x1, y1, z1).setColor(r, g, b, a);
                consumer.addVertex(view, x2, y2, z2).setColor(r, g, b, a);

                consumer.addVertex(view, x2, y2, z2).setColor(r, g, b, a);
                consumer.addVertex(view, x0, y0, z0).setColor(r, g, b, a);
            } else if (textured) {
                // POSITION_COLOR_TEX_LIGHTMAP: submit 3 corners
                consumer.addVertex(view, x0, y0, z0).setColor(r, g, b, a)
                        .setUv(vertices[b0 + 6], vertices[b0 + 7]).setUv2(240, 240);
                consumer.addVertex(view, x1, y1, z1).setColor(r, g, b, a)
                        .setUv(vertices[b1 + 6], vertices[b1 + 7]).setUv2(240, 240);
                consumer.addVertex(view, x2, y2, z2).setColor(r, g, b, a)
                        .setUv(vertices[b2 + 6], vertices[b2 + 7]).setUv2(240, 240);
            } else {
                // POSITION_COLOR: submit 3 corners
                consumer.addVertex(view, x0, y0, z0).setColor(r, g, b, a);
                consumer.addVertex(view, x1, y1, z1).setColor(r, g, b, a);
                consumer.addVertex(view, x2, y2, z2).setColor(r, g, b, a);
            }
        }
    }
}
