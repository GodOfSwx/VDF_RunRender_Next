package dev.vdfrunrender.render;

import dev.archetype.vfx.core.VdfLoader;
import dev.archetype.vfx.core.Model;
import dev.vdfrunrender.runtime.TransformAssembler;
import dev.vdfrunrender.runtime.VdfMeshDebugOverlay;
import dev.vdfrunrender.runtime.VdfInstance;
import dev.vdfrunrender.runtime.FlightDocuments;
import dev.vdfrunrender.runtime.VdfDefinitionRegistry;
import dev.vdfrunrender.runtime.VdfRuntimeManager;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Assumptions;

import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class TexturedHullPipelineTest {
    @Test void opaqueHullUsesTheComponentPipeline() { check("OPAQUE"); }
    @Test void alphaHullUsesTheComponentPipeline() { check("ALPHA"); }
    @Test void additiveHullUsesTheComponentPipeline() { check("ADDITIVE"); }

    @Test void budgetPressureUsesEachRowsActualPlannedDetail() {
        var json = com.google.gson.JsonParser.parseString(document("OPAQUE")).getAsJsonObject();
        var template = json.getAsJsonArray("components").get(0).getAsJsonObject();
        var components = new com.google.gson.JsonArray();
        var ids = new com.google.gson.JsonArray();
        for (int i = 0; i < 100; i++) {
            var component = template.deepCopy();
            component.addProperty("id", "hull_" + i);
            components.add(component);
            ids.add("hull_" + i);
        }
        json.add("components", components);
        json.getAsJsonObject("composition").getAsJsonArray("phases").get(0).getAsJsonObject().add("components", ids);
        var manager = new VdfRuntimeManager(4, 8192);
        int savedMode = VdfMeshDebugOverlay.getGlobalMode();
        try {
            var definition = VdfLoader.load(json.toString());
            var effect = manager.playDefinition(definition, new Vec3(0, 0, -8), new Vec3(0, 0, 1), Map.of(), 47001L);
            manager.tick(0.05);
            effect.prepareRender(1);
            assertEquals(100, effect.current.count);
            var geometry = (Model.DirectionalHullGeometry) definition.geometries().get("g").spec();
            for (boolean wire : new boolean[]{false, true}) {
                VdfMeshDebugOverlay.setGlobalMode(wire ? VdfMeshDebugOverlay.WIREFRAME : VdfMeshDebugOverlay.OFF);
                var quality = new RenderQuality();
                quality.budgets(4096, 4096);
                quality.prepare(manager.active(), Vec3.ZERO, 1, null, 0, 1);
                long reserved = quality.stats().reservedVertices();
                assertTrue(reserved > 0 && reserved <= 4096);
                assertTrue(quality.stats().droppedCommands() > 0);
                var counter = new Counter();
                var view = new Matrix4f();
                int admitted = 0;
                for (int row = 0; row < effect.current.count; row++) {
                    if (!quality.component(effect, row)) continue;
                    admitted++;
                    effect.sampleComponent(row, 1);
                    var component = definition.components().get(effect.current.ids[row]);
                    double[] matrix = new double[9];
                    TransformAssembler.into(effect.sample, effect.pose.basis,
                            effect.core().orientationSpace(component) != Model.Space.WORLD, matrix);
                    effect.transformAttachmentBasis(matrix, 1);
                    long before = counter.vertices;
                    int facets = quality.facets(effect, row, geometry.facets());
                    TexturedDirectionalHullMesh.submit(counter, geometry, facets, effect.sample, matrix, Vec3.ZERO, view, 64, 32, wire);
                    assertEquals(4L * facets * (wire ? 8 : 4), counter.vertices - before);
                }
                assertTrue(admitted > 0 && admitted < 100);
                assertEquals(reserved, counter.vertices);
            }
        } finally {
            VdfMeshDebugOverlay.setGlobalMode(savedMode);
            manager.stopAll();
        }
    }

    @Test void bundledHullExampleLoadsThroughTheNormalRegistry() {
        var id = net.minecraft.resources.ResourceLocation.parse("vdfrunrender:test/directional_hull_texture");
        var file = net.minecraft.resources.ResourceLocation.parse("vdfrunrender:vdf/test/directional_hull_texture.vdf.json");
        var parsed = VdfDefinitionRegistry.parse(Map.of(id, FlightDocuments.bundled(file)), 1);
        assertTrue(parsed.errors().isEmpty(), parsed.errors().toString());
        assertNotNull(parsed.definitions().get(id));
        assertInstanceOf(Model.DirectionalHullGeometry.class, parsed.definitions().get(id).geometries().get("hull").spec());
    }

    private static void check(String blend) {
        int savedMode = VdfMeshDebugOverlay.getGlobalMode();
        var camera = new Vec3(30_000_000, 63, 30_000_000);
        try {
            for (String pivot : new String[]{"START", "CENTER"}) {
                for (int distance : new int[]{8, 24, 48}) {
                    var manager = new VdfRuntimeManager(4, 8192);
                    try {
                        var definition = VdfLoader.load(document(blend).replace("\"START\"", "\"" + pivot + "\""));
                        var effect = manager.playDefinition(definition,
                                new Vec3(30_000_000.25, 64, 30_000_000 - distance),
                                new Vec3(0, 0, 1), Map.of(), 47001L);
                        manager.tick(0.05);
                        effect.prepareRender(1);
                        double[] rotation = {0, 0, -1, 0, 1, 0, 1, 0, 0};
                        System.arraycopy(rotation, 0, effect.pose.basis, 0, 9);
                        assertEquals(1, manager.activeCount());
                        var geometry = (Model.DirectionalHullGeometry) definition.geometries().get("g").spec();
                        for (boolean wire : new boolean[]{false, true}) {
                            VdfMeshDebugOverlay.setGlobalMode(wire ? VdfMeshDebugOverlay.WIREFRAME : VdfMeshDebugOverlay.OFF);
                            for (float fraction : new float[]{0, 0.5f, 1}) {
                                var quality = new RenderQuality();
                                quality.prepare(manager.active(), camera, fraction, null, 0, 1);
                                int expectedDetail = distance == 8 ? 16 : distance == 24 ? 12 : 8;
                                assertEquals(expectedDetail, quality.facets(effect, 0, 16));
                                var bounds = new RenderBounds();
                                bounds.sample(effect, fraction);
                                assertFalse(bounds.isEmpty());
                                assertFalse(bounds.isUnknown());
                                var out = submit(effect, geometry, quality, fraction, camera, wire);
                                // Three profile rings: two bands and two cap fans, each F quads.
                                assertEquals(4 * expectedDetail * (wire ? 8 : 4), out.positions.size());
                                assertEquals(quality.stats().reservedVertices(), out.positions.size());
                                assertEquals(wire ? 0 : out.positions.size(), out.uvCount);
                                for (float[] vertex : out.positions) {
                                    assertTrue(vertex[0] + camera.x >= bounds.minX - 1e-5 && vertex[0] + camera.x <= bounds.maxX + 1e-5);
                                    assertTrue(vertex[1] + camera.y >= bounds.minY - 1e-5 && vertex[1] + camera.y <= bounds.maxY + 1e-5);
                                    assertTrue(vertex[2] + camera.z >= bounds.minZ - 1e-5 && vertex[2] + camera.z <= bounds.maxZ + 1e-5);
                                }
                            }
                        }
                    } finally { manager.stopAll(); }
                }
            }
        } finally { VdfMeshDebugOverlay.setGlobalMode(savedMode); }
    }

    @Test void parameterUpdatesUseCurrentDimensionsWithoutReplacingTheTemplate() {
        var source = document("OPAQUE")
                .replace("\"parameters\":{}", "\"parameters\":{\"len\":{\"default\":4,\"min\":0,\"max\":20,\"mutability\":\"RUNTIME\"},\"rad\":{\"default\":0.5,\"min\":0,\"max\":4,\"mutability\":\"RUNTIME\"}}")
                .replace("\"length\":4", "\"length\":{\"parameter\":\"len\"}")
                .replace("\"radial_scale\":0.5", "\"radial_scale\":{\"parameter\":\"rad\"}");
        var manager = new VdfRuntimeManager(4, 8192);
        int savedMode = VdfMeshDebugOverlay.getGlobalMode();
        VdfMeshDebugOverlay.setGlobalMode(VdfMeshDebugOverlay.OFF);
        try {
            var json = com.google.gson.JsonParser.parseString(source).getAsJsonObject();
            json.getAsJsonArray("components").get(0).getAsJsonObject().add("drivers", new com.google.gson.JsonArray());
            var definition = VdfLoader.load(json.toString());
            var effect = manager.playDefinition(definition, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 47001L);
            manager.tick(0.05);
            var geometry = (Model.DirectionalHullGeometry) definition.geometries().get("g").spec();
            var template = BasicMeshes.directionalHull(geometry, 16);
            effect.updateParameters(Map.of("len", 8d, "rad", 0.25d));
            effect.prepareRender(1);
            var quality = new RenderQuality();
            quality.prepare(manager.active(), Vec3.ZERO, 1, null, 0, 1);
            var out = submit(effect, geometry, quality, 1, Vec3.ZERO, false);
            assertEquals(8, out.positions.stream().mapToDouble(p -> p[2]).max().orElseThrow(), 1e-6);
            assertEquals(0.25, out.positions.stream().mapToDouble(p -> Math.hypot(p[0], p[1])).max().orElseThrow(), 1e-6);
            assertSame(template, BasicMeshes.directionalHull(geometry, 16));
            effect.updateParameters(Map.of("len", 0d, "rad", 0d));
            effect.prepareRender(1);
            quality.prepare(manager.active(), Vec3.ZERO, 1, null, 0, 1);
            var collapsed = submit(effect, geometry, quality, 1, Vec3.ZERO, false);
            assertEquals(quality.stats().reservedVertices(), collapsed.positions.size());
            for (float[] vertex : collapsed.positions) assertArrayEquals(new float[3], vertex, 0);
        } finally {
            VdfMeshDebugOverlay.setGlobalMode(savedMode);
            manager.stopAll();
        }
    }

    /** This measures only the warmed CPU geometry helper using a nonallocating consumer. */
    @Test void warmedHullSubmissionAllocatesNoHeapForFillAndWire() {
        var bean = ManagementFactory.getThreadMXBean();
        Assumptions.assumeTrue(bean instanceof com.sun.management.ThreadMXBean);
        var memory = (com.sun.management.ThreadMXBean) bean;
        Assumptions.assumeTrue(memory.isThreadAllocatedMemorySupported());
        if (!memory.isThreadAllocatedMemoryEnabled()) memory.setThreadAllocatedMemoryEnabled(true);
        var definition = VdfLoader.load(document("OPAQUE"));
        var geometry = (Model.DirectionalHullGeometry) definition.geometries().get("g").spec();
        var sample = new dev.archetype.vfx.core.CoreFrameInterpolator.ComponentSample();
        sample.geomParam0 = 4; sample.geomParam1 = 0.5;
        sample.scaleX = sample.scaleY = sample.scaleZ = 1;
        sample.colorR = sample.colorG = sample.colorB = sample.opacity = 1;
        double[] matrix = {1, 0, 0, 0, 1, 0, 0, 0, 1};
        var view = new Matrix4f();
        var counter = new Counter();
        long thread = Thread.currentThread().threadId();
        for (boolean wire : new boolean[]{false, true}) {
            for (int i = 0; i < 20_000; i++) TexturedDirectionalHullMesh.submit(counter, geometry, 16, sample, matrix, Vec3.ZERO, view, 64, 32, wire);
            long verticesBefore = counter.vertices;
            long before = memory.getThreadAllocatedBytes(thread);
            for (int i = 0; i < 1_000; i++) TexturedDirectionalHullMesh.submit(counter, geometry, 16, sample, matrix, Vec3.ZERO, view, 64, 32, wire);
            long allocated = memory.getThreadAllocatedBytes(thread) - before;
            assertEquals(1_000L * 4 * 16 * (wire ? 8 : 4), counter.vertices - verticesBefore);
            assertEquals(0, allocated);
        }
    }

    private static Points submit(VdfInstance effect, Model.DirectionalHullGeometry geometry, RenderQuality quality,
                                 float fraction, Vec3 camera, boolean wire) {
        assertTrue(quality.component(effect, 0));
        effect.sampleComponent(0, fraction);
        var component = effect.definition().components().get(effect.current.ids[0]);
        double[] matrix = new double[9];
        TransformAssembler.into(effect.sample, effect.pose.basis,
                effect.core().orientationSpace(component) != Model.Space.WORLD, matrix);
        effect.transformAttachmentBasis(matrix, fraction);
        if (camera.x != 0) {
            assertEquals(0, matrix[0], 1e-12);
            assertEquals(-1, matrix[2], 1e-12);
            assertEquals(1, matrix[6], 1e-12);
        }
        var out = new Points();
        TexturedDirectionalHullMesh.submit(out, geometry, quality.facets(effect, 0, geometry.facets()),
                effect.sample, matrix, camera, new Matrix4f(), 64, 32, wire);
        return out;
    }

    private static String document(String blend) {
        return """
                {"vdf_version":1,"id":"test:hull_texture_pipeline","parameters":{},"paths":[],
                 "geometries":[{"id":"g","kind":"DIRECTIONAL_HULL","length":4,"radial_scale":0.5,
                   "facets":16,"profile":[{"time":0,"value":0.25},{"time":0.4,"value":1},{"time":1,"value":0.5}],"pivot":"START"}],
                 "materials":[{"id":"m","texture":"vdfrunrender:textures/vfx/orb_surface.png",
                   "color":[0.2,0.6,0.9,0.7],"blend":"%s","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"hull","role":"CORE","geometry":"g","material":"m","orientation_frame":{"space":"LOCAL"},
                   "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":2},
                   "drivers":[{"property":"transform.scale","clock":"ELEMENT_AGE","interpolation":"LINEAR",
                     "keys":[{"time":0,"value":[2,1,3]},{"time":2,"value":[2,1,3]}]}]}],
                 "composition":{"initial_phase":"p","phases":[{"id":"p","components":["hull"],
                   "completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """.formatted(blend);
    }

    private static class Counter implements VertexConsumer {
        long vertices;
        @Override public VertexConsumer addVertex(float x, float y, float z) { vertices++; return this; }
        @Override public VertexConsumer setColor(int r, int g, int b, int a) { return this; }
        @Override public VertexConsumer setUv(float u, float v) { return this; }
        @Override public VertexConsumer setUv1(int u, int v) { return this; }
        @Override public VertexConsumer setUv2(int u, int v) { return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
    }

    private static final class Points extends Counter {
        final List<float[]> positions = new ArrayList<>();
        int uvCount;
        @Override public VertexConsumer addVertex(float x, float y, float z) { super.addVertex(x, y, z); positions.add(new float[]{x, y, z}); return this; }
        @Override public VertexConsumer setUv(float u, float v) { assertTrue(Float.isFinite(u) && Float.isFinite(v)); uvCount++; return this; }
        @Override public VertexConsumer setUv2(int u, int v) { assertEquals(240, u); assertEquals(240, v); return this; }
    }
}
