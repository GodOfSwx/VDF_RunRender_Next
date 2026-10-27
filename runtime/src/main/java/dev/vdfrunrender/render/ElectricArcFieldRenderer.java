package dev.vdfrunrender.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.archetype.vfx.core.CoreFrameInterpolator.ComponentSample;
import dev.archetype.vfx.core.Model.ElectricArcFieldGeometry;
import dev.archetype.vfx.core.playback.ElectricArcBuffer;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

/**
 * Isolated renderer for ElectricArcField geometry.
 * Emits camera-facing polyline strips with dual-pass Core/Glow rendering in camera-relative coordinates.
 * Supports Junction Pinning LOD policy, zero-alpha padding to guarantee submitted == reserved,
 * signed non-uniform scale, collinear camera fallback, and real wireframe edges (8 vertices/quad/pass).
 */
public final class ElectricArcFieldRenderer {

    /** Shared production entry point; samples the instance's seed, visit and displayed age. */
    public static void sampleAndSubmit(ElectricArcFieldRenderer renderer, VertexConsumer vertices,
            dev.vdfrunrender.runtime.VdfInstance effect, int row, ElectricArcFieldGeometry spec,
            ComponentSample sample, double[] matrix, Vec3 camera, Matrix4f view,
            RenderQuality quality, boolean wire) {
        if (!quality.component(effect, row)) return;
        String componentId = effect.current.ids[row];
        var buffer = effect.getOrCreateElectricArcBuffer(componentId);
        dev.archetype.vfx.core.ElectricArcGenerator.generate(buffer, spec, sample.age,
                effect.core().particleRandomSeed(), effect.core().phaseVisit(), (long) componentId.hashCode());
        renderer.submit(vertices, buffer, spec, sample, matrix, camera, view,
                quality.facets(effect, row, 1), wire);
    }

    /**
     * Maximum number of quad slots reserved per arc for a given LOD stride.
     * S_total_LOD = (ceil(S / stride) + (stride > 1 ? 1 : 0)) + ceil(floor(S / 2) / stride)
     */
    public static int quadsPerArc(int segments, int stride) {
        if (segments <= 0) return 0;
        if (stride <= 0) stride = 1;
        int mainMax = (segments + stride - 1) / stride + (stride > 1 ? 1 : 0);
        int forkMax = ((segments / 2) + stride - 1) / stride;
        return mainMax + forkMax;
    }

    /**
     * Total vertices emitted for an entire ElectricArcField with arcCount arcs.
     * Each quad slot emits 2 passes (Outer Glow + Inner Core):
     * Non-wire: 2 passes * 4 vertices = 8 vertices per quad slot.
     * Wire: 2 passes * 8 vertices = 16 vertices per quad slot.
     * Guaranteed: submitted == reserved in all LOD and fork conditions.
     */
    public static long vertexCost(int arcCount, int segments, int stride, boolean wire) {
        if (arcCount <= 0 || segments <= 0) return 0L;
        int quads = quadsPerArc(segments, stride);
        long vertsPerQuad = wire ? 16L : 8L;
        return (long) arcCount * quads * vertsPerQuad;
    }

    /**
     * Convenience overload using ElectricArcFieldGeometry and ComponentSample.
     */
    public void submit(
            VertexConsumer vertices,
            ElectricArcBuffer buffer,
            ElectricArcFieldGeometry spec,
            ComponentSample sample,
            double[] componentMatrix,
            Vec3 camera,
            Matrix4f view,
            int stride,
            boolean wire
    ) {
        if (sample == null || spec == null) return;
        submit(
                vertices,
                buffer,
                sample.x, sample.y, sample.z,
                sample.scaleX, sample.scaleY, sample.scaleZ,
                (float) sample.colorR, (float) sample.colorG, (float) sample.colorB,
                (float) Math.clamp(sample.opacity, 0.0, 1.0),
                spec.width(), spec.glowWidth(), spec.coreRatio(),
                spec.segments(), spec.arcCount(),
                componentMatrix,
                camera,
                view,
                stride,
                wire
        );
    }

    /**
     * Overload using ComponentSample with explicit geometry scalars.
     */
    public void submit(
            VertexConsumer vertices,
            ElectricArcBuffer buffer,
            ComponentSample sample,
            double width,
            double glowWidth,
            double coreRatio,
            int segments,
            int arcCount,
            double[] componentMatrix,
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
                width, glowWidth, coreRatio,
                segments, arcCount,
                componentMatrix,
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
            ElectricArcBuffer buffer,
            double compX, double compY, double compZ,
            double scaleX, double scaleY, double scaleZ,
            float compColorR, float compColorG, float compColorB,
            float compOpacity,
            double width,
            double glowWidth,
            double coreRatio,
            int segments,
            int arcCount,
            double[] componentMatrix,
            Vec3 camera,
            Matrix4f view,
            int stride,
            boolean wire
    ) {
        if (arcCount <= 0 || segments <= 0) return;
        if (stride <= 0) stride = 1;

        int totalQuadsPerArc = quadsPerArc(segments, stride);
        int mainMaxQuads = (segments + stride - 1) / stride + (stride > 1 ? 1 : 0);
        int forkMaxQuads = ((segments / 2) + stride - 1) / stride;

        // Camera origin
        double camX = camera != null ? camera.x : 0.0;
        double camY = camera != null ? camera.y : 0.0;
        double camZ = camera != null ? camera.z : 0.0;

        // Base camera-relative component origin
        double ox = compX - camX;
        double oy = compY - camY;
        double oz = compZ - camZ;

        // Max magnitude of scale for width expansion
        double scaleMax = Math.max(Math.abs(scaleX), Math.max(Math.abs(scaleY), Math.abs(scaleZ)));

        int stripIdx = 0;
        int arcsRendered = 0;

        if (buffer != null) {
            while (stripIdx < buffer.totalStrips && arcsRendered < arcCount) {
                if (buffer.isFork[stripIdx]) {
                    stripIdx++;
                    continue;
                }

                int mainStrip = stripIdx++;
                int forkStrip = -1;
                if (stripIdx < buffer.totalStrips && buffer.isFork[stripIdx]) {
                    forkStrip = stripIdx++;
                }

                renderArc(
                        vertices, buffer, mainStrip, forkStrip,
                        segments, stride, mainMaxQuads, forkMaxQuads,
                        ox, oy, oz, scaleX, scaleY, scaleZ, scaleMax,
                        compColorR, compColorG, compColorB, compOpacity,
                        width, glowWidth, coreRatio,
                        componentMatrix, view, wire
                );
                arcsRendered++;
            }
        }

        // Zero-alpha padding for any remaining unrendered arcs to guarantee submitted == reserved
        while (arcsRendered < arcCount) {
            emitPaddingQuads(vertices, view, totalQuadsPerArc, wire);
            arcsRendered++;
        }
    }

    private void renderArc(
            VertexConsumer vertices,
            ElectricArcBuffer buffer,
            int mainStrip,
            int forkStrip,
            int segments,
            int stride,
            int mainMaxQuads,
            int forkMaxQuads,
            double ox, double oy, double oz,
            double scaleX, double scaleY, double scaleZ,
            double scaleMax,
            float compColorR, float compColorG, float compColorB,
            float compOpacity,
            double width,
            double glowWidth,
            double coreRatio,
            double[] componentMatrix,
            Matrix4f view,
            boolean wire
    ) {
        int mainStart = buffer.stripStartNode[mainStrip];
        int k_fork = -1;
        int forkStart = -1;
        int S_fork = segments / 2;

        if (forkStrip != -1) {
            forkStart = buffer.stripStartNode[forkStrip];
            int parentJunctionNode = buffer.parentNodeIndex[forkStrip];
            k_fork = parentJunctionNode - mainStart;
            if (k_fork < 1 || k_fork >= segments) {
                k_fork = -1; // Invalid junction, treat as unpinned
            }
        }

        int mainEmitted = 0;

        if (k_fork >= 1) {
            // Junction Pinning Policy: split main arc into [0 -> k_fork] and [k_fork -> segments]
            int sub1Count = (k_fork + stride - 1) / stride;
            int curr = 0;
            for (int i = 0; i < sub1Count; i++) {
                int next = Math.min(k_fork, (i + 1) * stride);
                emitQuadSegment(
                        vertices, buffer, mainStart + curr, mainStart + next,
                        ox, oy, oz, scaleX, scaleY, scaleZ, scaleMax,
                        compColorR, compColorG, compColorB, compOpacity,
                        width, glowWidth, coreRatio,
                        componentMatrix, view, wire
                );
                curr = next;
                mainEmitted++;
            }

            int sub2Count = (segments - k_fork + stride - 1) / stride;
            int curr2 = k_fork;
            for (int i = 0; i < sub2Count; i++) {
                int next = Math.min(segments, k_fork + (i + 1) * stride);
                emitQuadSegment(
                        vertices, buffer, mainStart + curr2, mainStart + next,
                        ox, oy, oz, scaleX, scaleY, scaleZ, scaleMax,
                        compColorR, compColorG, compColorB, compOpacity,
                        width, glowWidth, coreRatio,
                        componentMatrix, view, wire
                );
                curr2 = next;
                mainEmitted++;
            }
        } else {
            // Direct stride traversal
            int mainCount = (segments + stride - 1) / stride;
            int curr = 0;
            for (int i = 0; i < mainCount; i++) {
                int next = Math.min(segments, (i + 1) * stride);
                emitQuadSegment(
                        vertices, buffer, mainStart + curr, mainStart + next,
                        ox, oy, oz, scaleX, scaleY, scaleZ, scaleMax,
                        compColorR, compColorG, compColorB, compOpacity,
                        width, glowWidth, coreRatio,
                        componentMatrix, view, wire
                );
                curr = next;
                mainEmitted++;
            }
        }

        // Padding for main arc slot budget
        if (mainEmitted < mainMaxQuads) {
            emitPaddingQuads(vertices, view, mainMaxQuads - mainEmitted, wire);
        }

        // Render Fork Strip
        int forkEmitted = 0;
        if (forkStrip != -1 && forkStart >= 0 && S_fork >= 1) {
            int forkCount = (S_fork + stride - 1) / stride;
            int currF = 0;
            for (int i = 0; i < forkCount; i++) {
                int nextF = Math.min(S_fork, (i + 1) * stride);
                emitQuadSegment(
                        vertices, buffer, forkStart + currF, forkStart + nextF,
                        ox, oy, oz, scaleX, scaleY, scaleZ, scaleMax,
                        compColorR, compColorG, compColorB, compOpacity,
                        width, glowWidth, coreRatio,
                        componentMatrix, view, wire
                );
                currF = nextF;
                forkEmitted++;
            }
        }

        // Padding for fork arc slot budget
        if (forkEmitted < forkMaxQuads) {
            emitPaddingQuads(vertices, view, forkMaxQuads - forkEmitted, wire);
        }
    }

    private void emitQuadSegment(
            VertexConsumer vertices,
            ElectricArcBuffer buffer,
            int nodeA,
            int nodeB,
            double ox, double oy, double oz,
            double scaleX, double scaleY, double scaleZ,
            double scaleMax,
            float compColorR, float compColorG, float compColorB,
            float compOpacity,
            double defaultWidth,
            double glowWidth,
            double coreRatio,
            double[] componentMatrix,
            Matrix4f view,
            boolean wire
    ) {
        // Node A in camera-relative coordinates
        double pxA = buffer.x[nodeA] * scaleX;
        double pyA = buffer.y[nodeA] * scaleY;
        double pzA = buffer.z[nodeA] * scaleZ;
        double wxA, wyA, wzA;
        if (componentMatrix != null && componentMatrix.length >= 9) {
            wxA = componentMatrix[0] * pxA + componentMatrix[3] * pyA + componentMatrix[6] * pzA;
            wyA = componentMatrix[1] * pxA + componentMatrix[4] * pyA + componentMatrix[7] * pzA;
            wzA = componentMatrix[2] * pxA + componentMatrix[5] * pyA + componentMatrix[8] * pzA;
        } else {
            wxA = pxA; wyA = pyA; wzA = pzA;
        }
        double cxA = ox + wxA;
        double cyA = oy + wyA;
        double czA = oz + wzA;

        // Node B in camera-relative coordinates
        double pxB = buffer.x[nodeB] * scaleX;
        double pyB = buffer.y[nodeB] * scaleY;
        double pzB = buffer.z[nodeB] * scaleZ;
        double wxB, wyB, wzB;
        if (componentMatrix != null && componentMatrix.length >= 9) {
            wxB = componentMatrix[0] * pxB + componentMatrix[3] * pyB + componentMatrix[6] * pzB;
            wyB = componentMatrix[1] * pxB + componentMatrix[4] * pyB + componentMatrix[7] * pzB;
            wzB = componentMatrix[2] * pxB + componentMatrix[5] * pyB + componentMatrix[8] * pzB;
        } else {
            wxB = pxB; wyB = pyB; wzB = pzB;
        }
        double cxB = ox + wxB;
        double cyB = oy + wyB;
        double czB = oz + wzB;

        // Unit tangent vector along segment
        double tx = cxB - cxA;
        double ty = cyB - cyA;
        double tz = czB - czA;
        double tLen = Math.sqrt(tx * tx + ty * ty + tz * tz);
        if (tLen < 1e-12) {
            tx = 0.0; ty = 1.0; tz = 0.0;
        } else {
            tx /= tLen; ty /= tLen; tz /= tLen;
        }

        // Vector from segment midpoint to camera (camera is at 0, 0, 0 in camera-relative coordinates)
        double mx = (cxA + cxB) * 0.5;
        double my = (cyA + cyB) * 0.5;
        double mz = (czA + czB) * 0.5;
        double vx = -mx;
        double vy = -my;
        double vz = -mz;

        // Side vector facing camera: S = T x V
        double sx = ty * vz - tz * vy;
        double sy = tz * vx - tx * vz;
        double sz = tx * vy - ty * vx;
        double sLen = Math.sqrt(sx * sx + sy * sy + sz * sz);

        if (sLen < 1e-8) {
            // Camera is collinear with tangent or at midpoint: fallback to deterministic orthogonal vector
            double ax = Math.abs(tx) < 0.8 ? 1.0 : 0.0;
            double ay = ax == 0.0 ? 1.0 : 0.0;
            double dot = tx * ax + ty * ay;
            sx = ax - tx * dot;
            sy = ay - ty * dot;
            sz = -tz * dot;
            sLen = Math.sqrt(sx * sx + sy * sy + sz * sz);
            if (sLen < 1e-12) {
                sx = 1.0; sy = 0.0; sz = 0.0; sLen = 1.0;
            }
        }
        sx /= sLen; sy /= sLen; sz /= sLen;

        // Base width and alpha
        double segWidth = (buffer.width[nodeA] + buffer.width[nodeB]) * 0.5;
        if (segWidth <= 0.0) segWidth = defaultWidth;
        double baseAlpha = (buffer.alpha[nodeA] + buffer.alpha[nodeB]) * 0.5;
        float clampedOpacity = (float) Math.clamp(compOpacity, 0.0, 1.0);

        // 1. Pass 1: Outer Glow Strip
        float glowW = (float) (segWidth * glowWidth * scaleMax);
        float glowHalfW = glowW * 0.5f;

        float g0x = (float) (cxA - sx * glowHalfW);
        float g0y = (float) (cyA - sy * glowHalfW);
        float g0z = (float) (czA - sz * glowHalfW);

        float g1x = (float) (cxA + sx * glowHalfW);
        float g1y = (float) (cyA + sy * glowHalfW);
        float g1z = (float) (czA + sz * glowHalfW);

        float g2x = (float) (cxB + sx * glowHalfW);
        float g2y = (float) (cyB + sy * glowHalfW);
        float g2z = (float) (czB + sz * glowHalfW);

        float g3x = (float) (cxB - sx * glowHalfW);
        float g3y = (float) (cyB - sy * glowHalfW);
        float g3z = (float) (czB - sz * glowHalfW);

        float alphaGlow = (float) Math.clamp(clampedOpacity * baseAlpha * (1.0 - 0.5 * coreRatio), 0.0, 1.0);
        emitQuadVertices(
                vertices, view,
                g0x, g0y, g0z,
                g1x, g1y, g1z,
                g2x, g2y, g2z,
                g3x, g3y, g3z,
                compColorR, compColorG, compColorB, alphaGlow,
                wire
        );

        // 2. Pass 2: Inner Bright Core Strip
        float coreW = (float) (segWidth * coreRatio * scaleMax);
        float coreHalfW = coreW * 0.5f;

        float c0x = (float) (cxA - sx * coreHalfW);
        float c0y = (float) (cyA - sy * coreHalfW);
        float c0z = (float) (czA - sz * coreHalfW);

        float c1x = (float) (cxA + sx * coreHalfW);
        float c1y = (float) (cyA + sy * coreHalfW);
        float c1z = (float) (czA + sz * coreHalfW);

        float c2x = (float) (cxB + sx * coreHalfW);
        float c2y = (float) (cyB + sy * coreHalfW);
        float c2z = (float) (czB + sz * coreHalfW);

        float c3x = (float) (cxB - sx * coreHalfW);
        float c3y = (float) (cyB - sy * coreHalfW);
        float c3z = (float) (czB - sz * coreHalfW);

        float rCore = (1.0f + compColorR) * 0.5f;
        float gCore = (1.0f + compColorG) * 0.5f;
        float bCore = (1.0f + compColorB) * 0.5f;
        float alphaCore = (float) Math.clamp(clampedOpacity * baseAlpha * 1.0, 0.0, 1.0);

        emitQuadVertices(
                vertices, view,
                c0x, c0y, c0z,
                c1x, c1y, c1z,
                c2x, c2y, c2z,
                c3x, c3y, c3z,
                rCore, gCore, bCore, alphaCore,
                wire
        );
    }

    private static void emitQuadVertices(
            VertexConsumer out, Matrix4f view,
            float x0, float y0, float z0,
            float x1, float y1, float z1,
            float x2, float y2, float z2,
            float x3, float y3, float z3,
            float r, float g, float b, float a,
            boolean wire
    ) {
        if (wire) {
            // 4 real edges (8 vertices per pass)
            // Edge 0: c0 -> c1
            emitVertex(out, view, x0, y0, z0, r, g, b, a);
            emitVertex(out, view, x1, y1, z1, r, g, b, a);
            // Edge 1: c1 -> c2
            emitVertex(out, view, x1, y1, z1, r, g, b, a);
            emitVertex(out, view, x2, y2, z2, r, g, b, a);
            // Edge 2: c2 -> c3
            emitVertex(out, view, x2, y2, z2, r, g, b, a);
            emitVertex(out, view, x3, y3, z3, r, g, b, a);
            // Edge 3: c3 -> c0
            emitVertex(out, view, x3, y3, z3, r, g, b, a);
            emitVertex(out, view, x0, y0, z0, r, g, b, a);
        } else {
            // Counter-clockwise quad (4 vertices per pass)
            emitVertex(out, view, x0, y0, z0, r, g, b, a);
            emitVertex(out, view, x1, y1, z1, r, g, b, a);
            emitVertex(out, view, x2, y2, z2, r, g, b, a);
            emitVertex(out, view, x3, y3, z3, r, g, b, a);
        }
    }

    private static void emitPaddingQuads(VertexConsumer out, Matrix4f view, int quadCount, boolean wire) {
        for (int q = 0; q < quadCount; q++) {
            // Glow pass padding (alpha = 0)
            emitQuadVertices(out, view, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, wire);
            // Core pass padding (alpha = 0)
            emitQuadVertices(out, view, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, wire);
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
