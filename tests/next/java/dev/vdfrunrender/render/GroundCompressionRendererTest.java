package dev.vdfrunrender.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.vdfrunrender.runtime.AirTunnelPlayback;
import dev.vdfrunrender.runtime.GroundCompressionPlayback;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class GroundCompressionRendererTest {
    @Test
    void opacityScaleMultipliesTheExistingDustAlphaAfterItsLegacyCap() {
        var renderer = new GroundCompressionRenderer();
        double[] opacityScales = {0.8, 1.0, 1.2};
        float[] expectedDustAlpha = {0.176f, 0.22f, 0.264f};

        for (int i = 0; i < opacityScales.length; i++) {
            var playback = flatGroundPlayback(opacityScales[i]);
            var out = new RecordingConsumer();
            renderer.render(playback, 0.20, out, Vec3.ZERO, new Matrix4f(), 1.0f, false);

            assertTrue(out.vertices.size() > 0, "ground output must render at opacity scale " + opacityScales[i]);
            assertEquals(expectedDustAlpha[i], out.maxAlphaForColor(
                    0.72f * 0.45f + 0.18f,
                    0.72f * 0.35f + 0.15f,
                    0.72f * 0.25f + 0.12f), 1e-6f,
                    "the legacy dust alpha peak .22 must be scaled after the cap");
        }
    }

    @Test
    void rendersCachedTroughRimDustAndClodsWithinItsDeclaredBudget() {
        var playback = flatGroundPlayback();
        var renderer = new GroundCompressionRenderer();
        var out = new RecordingConsumer();
        renderer.render(playback, 0.08, out, Vec3.ZERO, new Matrix4f(), 1.0f, false);

        assertTrue(playback.enabled());
        assertTrue(out.vertices.size() > 300, "the sampled path should render a connected terrain strip and debris");
        assertEquals(0, out.vertices.size() % 3, "filled output must consist of triangles");
        assertTrue(out.vertices.size() <= renderer.vertexCost(playback));
        assertTrue(out.minY > 64.0, "cosmetic geometry stays above voxel surfaces and obeys the normal depth test");
        assertTrue(out.maxY > 64.15, "debris should rise above the terrain surface");

        var bounds = new RenderBounds();
        renderer.accumulateBounds(playback, 0.08, bounds);
        assertFalse(bounds.isEmpty());
        assertTrue(bounds.minZ() <= 0.0);
        assertTrue(bounds.maxZ() > bounds.minZ() + 4.0,
                "bounds should cover the active part of the path at this effect age");
        assertTrue(bounds.maxY() > 64.0);
        for (float[] vertex : out.vertices) {
            assertTrue(vertex[0] >= bounds.minX() && vertex[0] <= bounds.maxX());
            assertTrue(vertex[1] >= bounds.minY() && vertex[1] <= bounds.maxY());
            assertTrue(vertex[2] >= bounds.minZ() && vertex[2] <= bounds.maxZ());
        }
    }

    @Test
    void renderingIsAFunctionOfTimelineAndDoesNotAdvanceOrAllocatePlaybackState() {
        var playback = flatGroundPlayback();
        var renderer = new GroundCompressionRenderer();
        var first = new RecordingConsumer();
        var repeated = new RecordingConsumer();
        renderer.render(playback, 0.12, first, Vec3.ZERO, new Matrix4f(), 1.0f, false);
        renderer.render(playback, 0.5, new RecordingConsumer(), Vec3.ZERO, new Matrix4f(), 1.0f, false);
        renderer.render(playback, 0.12, repeated, Vec3.ZERO, new Matrix4f(), 1.0f, false);
        assertEquals(first.vertices.size(), repeated.vertices.size());
        for (int i = 0; i < first.vertices.size(); i++) assertArrayEquals(first.vertices.get(i), repeated.vertices.get(i), 0.0f);

        var expired = new RecordingConsumer();
        renderer.render(playback, playback.endTime() + 0.01, expired, Vec3.ZERO, new Matrix4f(), 1.0f, false);
        assertTrue(expired.vertices.isEmpty());
    }

    @Test
    void cullingBoundsIncludeTheFutureEndpointOfAWideStationSegment() {
        var air = new AirTunnelPlayback(0.0, 64.5, 0.0, 0.0, 0.0, 1.0, 64.0, 75.0, 0.42);
        var playback = new GroundCompressionPlayback(air, 321L, (x, z, out) -> {
            out[0] = 64.0;
            out[1] = 0.45;
            out[2] = 0.35;
            out[3] = 0.25;
            return true;
        });
        double time = air.flightEndTime() - 0.01;
        var renderer = new GroundCompressionRenderer();
        var out = new RecordingConsumer();
        renderer.render(playback, time, out, Vec3.ZERO, new Matrix4f(), 1.0f, false);
        var bounds = new RenderBounds();
        renderer.accumulateBounds(playback, time, bounds);
        assertFalse(out.vertices.isEmpty());
        for (float[] vertex : out.vertices) {
            assertTrue(vertex[0] >= bounds.minX() && vertex[0] <= bounds.maxX());
            assertTrue(vertex[1] >= bounds.minY() && vertex[1] <= bounds.maxY());
            assertTrue(vertex[2] >= bounds.minZ() && vertex[2] <= bounds.maxZ());
        }
    }

    @Test
    void boundsEncloseTheRaisedRimAtTheMaximumSupportedRadius() {
        var air = new AirTunnelPlayback(0.0, 64.5, 0.0, 0.0, 0.0, 1.0, 4.0, 20.0, 2.0);
        var playback = new GroundCompressionPlayback(air, 321L, (x, z, out) -> {
            out[0] = 64.0;
            out[1] = 0.45;
            out[2] = 0.35;
            out[3] = 0.25;
            return true;
        });
        var renderer = new GroundCompressionRenderer();
        var out = new RecordingConsumer();
        renderer.render(playback, 0.10, out, Vec3.ZERO, new Matrix4f(), 1.0f, false);
        var bounds = new RenderBounds();
        renderer.accumulateBounds(playback, 0.10, bounds);
        assertTrue(out.maxY > 64.75, "the test must exercise the large-radius rim");
        for (float[] vertex : out.vertices) {
            assertTrue(vertex[0] >= bounds.minX() && vertex[0] <= bounds.maxX());
            assertTrue(vertex[1] >= bounds.minY() && vertex[1] <= bounds.maxY());
            assertTrue(vertex[2] >= bounds.minZ() && vertex[2] <= bounds.maxZ());
        }
    }

    @Test
    void zeroCostGeometryAndBoundsWhenExpiredOrZeroOpacity() {
        var renderer = new GroundCompressionRenderer();
        var playback = flatGroundPlayback();

        // 1. Time-aware vertexCost
        assertTrue(renderer.vertexCost(playback, 0.10) > 0);
        assertEquals(0, renderer.vertexCost(playback, playback.endTime()));
        assertEquals(0, renderer.vertexCost(playback, playback.endTime() + 1.0));

        // 2. Render and bounds when expired
        var outExpired = new RecordingConsumer();
        renderer.render(playback, playback.endTime(), outExpired, Vec3.ZERO, new Matrix4f(), 1.0f, false);
        assertTrue(outExpired.vertices.isEmpty());

        var boundsExpired = new RenderBounds();
        renderer.accumulateBounds(playback, playback.endTime(), boundsExpired);
        assertTrue(boundsExpired.isEmpty());

        // 3. Zero opacity
        var zeroOpacitySpec = new dev.archetype.vfx.core.AirTunnelSpec(
                8, 0.49 / 0.42, 0.74 / 0.42, 1.0, 1.0,
                2.0, 2.6, 0.02, 0.42, 0.19, 0.53,
                new dev.archetype.vfx.core.GroundCompressionSpec(true, 1.0, 1.0, 0.0, 2.50)
        );
        var airZero = new AirTunnelPlayback(0.0, 64.5, 0.0, 0.0, 0.0, 1.0, 12.0, 75.0, 0.42, zeroOpacitySpec);
        var playbackZero = new GroundCompressionPlayback(airZero, 123L, (x, z, out) -> {
            out[0] = 64.0;
            out[1] = out[2] = out[3] = 0.5;
            return true;
        });
        assertEquals(0, renderer.vertexCost(playbackZero));
        assertEquals(0, renderer.vertexCost(playbackZero, 0.10));

        var outZero = new RecordingConsumer();
        renderer.render(playbackZero, 0.10, outZero, Vec3.ZERO, new Matrix4f(), 1.0f, false);
        assertTrue(outZero.vertices.isEmpty());

        var boundsZero = new RenderBounds();
        renderer.accumulateBounds(playbackZero, 0.10, boundsZero);
        assertTrue(boundsZero.isEmpty());
    }

    @Test
    void reliefAndWidthScalingAffectVertexPositions() {
        var renderer = new GroundCompressionRenderer();

        // Standard
        var standard = flatGroundPlayback();
        var outStd = new RecordingConsumer();
        renderer.render(standard, 0.10, outStd, Vec3.ZERO, new Matrix4f(), 1.0f, false);

        // Heavy variant: width=1.5, relief=1.8
        var heavySpec = new dev.archetype.vfx.core.AirTunnelSpec(
                8, 0.49 / 0.42, 0.74 / 0.42, 1.0, 1.0,
                2.0, 2.6, 0.02, 0.42, 0.19, 0.53,
                new dev.archetype.vfx.core.GroundCompressionSpec(true, 1.5, 1.8, 1.0, 2.50)
        );
        var airHeavy = new AirTunnelPlayback(0.0, 64.5, 0.0, 0.0, 0.0, 1.0, 12.0, 75.0, 0.42, heavySpec);
        var playbackHeavy = new GroundCompressionPlayback(airHeavy, 321L, (x, z, out) -> {
            out[0] = 64.0;
            out[1] = 0.45;
            out[2] = 0.35;
            out[3] = 0.25;
            return true;
        });
        var outHeavy = new RecordingConsumer();
        renderer.render(playbackHeavy, 0.10, outHeavy, Vec3.ZERO, new Matrix4f(), 1.0f, false);

        // Heavy should have wider lateral footprint and higher peak relief
        assertTrue(playbackHeavy.width() > standard.width());
        assertTrue(outHeavy.maxY > outStd.maxY, "relief scale 1.8 should produce higher raised rim");

        // Bounds should properly enclose all heavy vertices
        var boundsHeavy = new RenderBounds();
        renderer.accumulateBounds(playbackHeavy, 0.10, boundsHeavy);
        for (float[] v : outHeavy.vertices) {
            assertTrue(v[0] >= boundsHeavy.minX() && v[0] <= boundsHeavy.maxX());
            assertTrue(v[1] >= boundsHeavy.minY() && v[1] <= boundsHeavy.maxY());
            assertTrue(v[2] >= boundsHeavy.minZ() && v[2] <= boundsHeavy.maxZ());
        }
    }

    @Test
    void hotPathZeroSteadyStateAllocation() {
        var renderer = new GroundCompressionRenderer();
        var standard = flatGroundPlayback();
        var heavySpec = new dev.archetype.vfx.core.AirTunnelSpec(
                8, 0.49 / 0.42, 0.74 / 0.42, 1.0, 1.0,
                2.0, 2.6, 0.02, 0.42, 0.19, 0.53,
                new dev.archetype.vfx.core.GroundCompressionSpec(true, 2.0, 2.0, 2.0, 10.0)
        );
        var airHeavy = new AirTunnelPlayback(0.0, 64.5, 0.0, 0.0, 0.0, 1.0, 12.0, 75.0, 0.42, heavySpec);
        var heavyPlayback = new GroundCompressionPlayback(airHeavy, 321L, (x, z, out) -> {
            out[0] = 64.0;
            out[1] = 0.45;
            out[2] = 0.35;
            out[3] = 0.25;
            return true;
        });

        var zeroOpacitySpec = new dev.archetype.vfx.core.AirTunnelSpec(
                8, 0.49 / 0.42, 0.74 / 0.42, 1.0, 1.0,
                2.0, 2.6, 0.02, 0.42, 0.19, 0.53,
                new dev.archetype.vfx.core.GroundCompressionSpec(true, 1.0, 1.0, 0.0, 2.50)
        );
        var airZero = new AirTunnelPlayback(0.0, 64.5, 0.0, 0.0, 0.0, 1.0, 12.0, 75.0, 0.42, zeroOpacitySpec);
        var zeroPlayback = new GroundCompressionPlayback(airZero, 123L, (x, z, out) -> {
            out[0] = 64.0;
            out[1] = out[2] = out[3] = 0.5;
            return true;
        });

        var consumer = new NoAllocConsumer();
        var bounds = new RenderBounds();
        var view = new Matrix4f();
        var camera = Vec3.ZERO;

        GroundCompressionPlayback[] testCases = {standard, heavyPlayback, zeroPlayback};
        double[] ages = {0.05, 0.12, 0.55, 1.50, 2.66, 3.50, 8.50, 12.0};
        assertTrue(standard.enabled());
        assertTrue(heavyPlayback.enabled());
        assertFalse(zeroPlayback.enabled());
        long standardSamplerCalls = standard.samplerCallCount();
        long heavySamplerCalls = heavyPlayback.samplerCallCount();
        long zeroOpacitySamplerCalls = zeroPlayback.samplerCallCount();
        assertTrue(standardSamplerCalls > 0 && heavySamplerCalls > 0,
                "enabled fixtures must report their real setup sampling");
        assertEquals(0L, zeroOpacitySamplerCalls, "invisible ground must skip terrain sampling");
        assertTrue(standardSamplerCalls >= 0 && heavySamplerCalls >= 0 && zeroOpacitySamplerCalls >= 0,
                "sampler counters are nonnegative");

        // Warmup: >= 10,000 iterations
        for (int iter = 0; iter < 10000; iter++) {
            for (var pb : testCases) {
                for (double age : ages) {
                    renderer.vertexCost(pb, age);
                    bounds.reset();
                    renderer.accumulateBounds(pb, age, bounds);
                    renderer.render(pb, age, consumer, camera, view, 1.0f, false);
                }
            }
        }

        // Measure: >= 10,000 iterations
        var managementBean = java.lang.management.ManagementFactory.getThreadMXBean();
        assertInstanceOf(com.sun.management.ThreadMXBean.class, managementBean,
                "allocation regression test requires the HotSpot per-thread allocation counter");
        var threadBean = (com.sun.management.ThreadMXBean) managementBean;
        assertTrue(threadBean.isThreadAllocatedMemorySupported(),
                "allocation regression test requires supported per-thread allocation measurement");
        if (!threadBean.isThreadAllocatedMemoryEnabled()) threadBean.setThreadAllocatedMemoryEnabled(true);
        assertTrue(threadBean.isThreadAllocatedMemoryEnabled(),
                "per-thread allocation measurement must be enabled before sampling");
        long threadId = Thread.currentThread().threadId();
        long allocatedBefore = threadBean.getThreadAllocatedBytes(threadId);
        assertTrue(allocatedBefore >= 0L, "initial allocation counter must be readable");

        for (int iter = 0; iter < 10000; iter++) {
            for (var pb : testCases) {
                for (double age : ages) {
                    renderer.vertexCost(pb, age);
                    bounds.reset();
                    renderer.accumulateBounds(pb, age, bounds);
                    renderer.render(pb, age, consumer, camera, view, 1.0f, false);
                }
            }
        }

        long allocatedAfter = threadBean.getThreadAllocatedBytes(threadId);
        assertTrue(allocatedAfter >= 0L, "final allocation counter must be readable");
        assertTrue(allocatedAfter >= allocatedBefore, "allocation counter must be monotonic");
        long totalAllocated = allocatedAfter - allocatedBefore;
        assertEquals(0L, totalAllocated, "Hot path render, bounds, and cost must allocate 0 bytes in steady state after warmup");
        assertEquals(standardSamplerCalls, standard.samplerCallCount(), "rendering must not sample terrain after setup");
        assertEquals(heavySamplerCalls, heavyPlayback.samplerCallCount(), "rendering must not sample terrain after setup");
        assertEquals(zeroOpacitySamplerCalls, zeroPlayback.samplerCallCount(), "invisible playback must remain unsampled");
    }

    private static final class NoAllocConsumer implements VertexConsumer {
        long vertexCount = 0;
        @Override public VertexConsumer addVertex(float x, float y, float z) { vertexCount++; return this; }
        @Override public VertexConsumer addVertex(Matrix4f matrix, float x, float y, float z) { vertexCount++; return this; }
        @Override public VertexConsumer setColor(int r, int g, int b, int a) { return this; }
        @Override public VertexConsumer setColor(float r, float g, float b, float a) { return this; }
        @Override public VertexConsumer setUv(float u, float v) { return this; }
        @Override public VertexConsumer setUv1(int u, int v) { return this; }
        @Override public VertexConsumer setUv2(int u, int v) { return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
    }

    private static GroundCompressionPlayback flatGroundPlayback() {
        var air = new AirTunnelPlayback(0.0, 64.5, 0.0, 0.0, 0.0, 1.0, 12.0, 75.0, 0.42);
        return new GroundCompressionPlayback(air, 321L, (x, z, out) -> {
            out[0] = 64.0;
            out[1] = 0.45;
            out[2] = 0.35;
            out[3] = 0.25;
            return true;
        });
    }

    private static GroundCompressionPlayback flatGroundPlayback(double opacityScale) {
        var ground = new dev.archetype.vfx.core.GroundCompressionSpec(true, 1.0, 1.0, opacityScale, 2.50);
        var airSpec = new dev.archetype.vfx.core.AirTunnelSpec(
                8, 0.49 / 0.42, 0.74 / 0.42, 1.0, 1.0,
                2.0, 2.6, 0.02, 0.42, 0.19, 0.53, ground);
        var air = new AirTunnelPlayback(0.0, 64.5, 0.0, 0.0, 0.0, 1.0, 12.0, 75.0, 0.42, airSpec);
        return new GroundCompressionPlayback(air, 321L, (x, z, out) -> {
            out[0] = 64.0;
            out[1] = 0.45;
            out[2] = 0.35;
            out[3] = 0.25;
            return true;
        });
    }

    private static final class RecordingConsumer implements VertexConsumer {
        final List<float[]> vertices = new ArrayList<>();
        final List<float[]> colors = new ArrayList<>();
        double minY = Double.POSITIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY;

        @Override public VertexConsumer addVertex(float x, float y, float z) { record(x, y, z); return this; }
        @Override public VertexConsumer addVertex(Matrix4f matrix, float x, float y, float z) { record(x, y, z); return this; }
        @Override public VertexConsumer setColor(int r, int g, int b, int a) {
            colors.set(colors.size() - 1, new float[]{r / 255.0f, g / 255.0f, b / 255.0f, a / 255.0f});
            return this;
        }
        @Override public VertexConsumer setColor(float r, float g, float b, float a) {
            colors.set(colors.size() - 1, new float[]{r, g, b, a});
            return this;
        }
        @Override public VertexConsumer setUv(float u, float v) { return this; }
        @Override public VertexConsumer setUv1(int u, int v) { return this; }
        @Override public VertexConsumer setUv2(int u, int v) { return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }

        private void record(float x, float y, float z) {
            vertices.add(new float[]{x, y, z});
            colors.add(new float[4]);
            minY = Math.min(minY, y);
            maxY = Math.max(maxY, y);
        }

        private float maxAlphaForColor(float red, float green, float blue) {
            float max = 0.0f;
            for (float[] color : colors) {
                if (Math.abs(color[0] - red) < 1e-5f
                        && Math.abs(color[1] - green) < 1e-5f
                        && Math.abs(color[2] - blue) < 1e-5f) {
                    max = Math.max(max, color[3]);
                }
            }
            return max;
        }
    }
}
