package dev.vdfrunrender.render;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.archetype.vfx.core.CoreFrameInterpolator;
import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.VdfLoader;
import dev.vdfrunrender.runtime.*;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class TexturedConePipelineTest {
    @Test void blendsLodAndRotatedBoundsAgreeWithSubmissionAtLargeWorldCoordinates() {
        int saved = VdfMeshDebugOverlay.getGlobalMode();
        var camera = new Vec3(30_000_000, 63, 30_000_000);
        try {
            for (String blend : new String[]{"OPAQUE", "ALPHA", "ADDITIVE"}) {
                for (int distance : new int[]{8, 24, 48}) {
                    var manager = new VdfRuntimeManager(4, 8192);
                    try {
                        var json = document();
                        json.getAsJsonArray("materials").get(0).getAsJsonObject().addProperty("blend", blend);
                        var component = json.getAsJsonArray("components").get(0).getAsJsonObject();
                        component.add("orientation_frame", JsonParser.parseString("{\"space\":\"LOCAL\"}"));
                        component.add("drivers", JsonParser.parseString("""
                                [{"property":"transform.scale","clock":"ELEMENT_AGE","interpolation":"LINEAR",
                                  "keys":[{"time":0,"value":[2,3,0.5]},{"time":20,"value":[2,3,0.5]}]}]
                                """));
                        var effect = manager.playDefinition(VdfLoader.load(json.toString()),
                                new Vec3(camera.x + .25, 64, camera.z - distance), new Vec3(0, 0, 1), Map.of(), 499);
                        manager.tick(.05);
                        double[] rotation = {0,1,0, -1,0,0, 0,0,1};
                        System.arraycopy(rotation, 0, effect.pose.basis, 0, 9);
                        for (boolean wire : new boolean[]{false, true}) {
                            VdfMeshDebugOverlay.setGlobalMode(wire ? VdfMeshDebugOverlay.WIREFRAME : VdfMeshDebugOverlay.OFF);
                            for (float fraction : new float[]{0, .5f, 1}) {
                                var quality = new RenderQuality();
                                quality.prepare(manager.active(), camera, fraction, null, 0, 1);
                                int expected = distance == 8 ? 16 : distance == 24 ? 12 : 8;
                                assertEquals(expected, quality.facets(effect, 0, 16));
                                effect.sampleComponent(0, fraction);
                                double[] matrix = matrix(effect, fraction);
                                assertEquals(0, matrix[0], 1e-12);
                                assertEquals(1, matrix[1], 1e-12);
                                assertEquals(-1, matrix[3], 1e-12);
                                var out = new Points();
                                TexturedConeMesh.submit(out, expected, effect.sample, matrix, camera, new Matrix4f(), 64, 32, wire);
                                assertEquals(expected * (wire ? 16 : 8), out.vertices);
                                assertEquals(quality.stats().reservedVertices(), out.vertices);
                                assertEquals(wire ? 0 : out.vertices, out.uvs);
                                var bounds = new RenderBounds();
                                bounds.sample(effect, fraction);
                                assertFalse(bounds.isEmpty());
                                assertFalse(bounds.isUnknown());
                                for (float[] p : out.positions) {
                                    assertTrue(p[0] + camera.x >= bounds.minX - 1e-5 && p[0] + camera.x <= bounds.maxX + 1e-5);
                                    assertTrue(p[1] + camera.y >= bounds.minY - 1e-5 && p[1] + camera.y <= bounds.maxY + 1e-5);
                                    assertTrue(p[2] + camera.z >= bounds.minZ - 1e-5 && p[2] + camera.z <= bounds.maxZ + 1e-5);
                                }
                            }
                        }
                    } finally { manager.stopAll(); }
                }
            }
        } finally { VdfMeshDebugOverlay.setGlobalMode(saved); }
    }

    @Test void budgetPressureUsesEachAdmittedRowsActualDetail() {
        var json = document();
        var template = json.getAsJsonArray("components").get(0).getAsJsonObject();
        var components = new com.google.gson.JsonArray();
        var ids = new com.google.gson.JsonArray();
        for (int i = 0; i < 100; i++) {
            var component = template.deepCopy();
            component.addProperty("id", "cone_" + i);
            components.add(component); ids.add("cone_" + i);
        }
        json.add("components", components);
        json.getAsJsonObject("composition").getAsJsonArray("phases").get(0).getAsJsonObject().add("components", ids);
        var manager = new VdfRuntimeManager(4, 8192);
        int saved = VdfMeshDebugOverlay.getGlobalMode();
        try {
            var effect = manager.playDefinition(VdfLoader.load(json.toString()), new Vec3(0, 0, -8), new Vec3(0, 0, 1), Map.of(), 499);
            manager.tick(.05);
            assertEquals(100, effect.current.count);
            for (boolean wire : new boolean[]{false, true}) {
                VdfMeshDebugOverlay.setGlobalMode(wire ? VdfMeshDebugOverlay.WIREFRAME : VdfMeshDebugOverlay.OFF);
                var quality = new RenderQuality(); quality.budgets(4096, 4096);
                quality.prepare(manager.active(), Vec3.ZERO, 1, null, 0, 1);
                assertTrue(quality.stats().droppedCommands() > 0);
                var counter = new Counter(); var view = new Matrix4f();
                for (int row = 0; row < effect.current.count; row++) {
                    if (!quality.component(effect, row)) continue;
                    effect.sampleComponent(row, 1);
                    var component = effect.definition().components().get(effect.current.ids[row]);
                    double[] matrix = new double[9];
                    TransformAssembler.into(effect.sample, effect.pose.basis, effect.core().orientationSpace(component) != Model.Space.WORLD, matrix);
                    effect.transformAttachmentBasis(matrix, 1);
                    long before = counter.vertices;
                    int detail = quality.facets(effect, row, 16);
                    TexturedConeMesh.submit(counter, detail, effect.sample, matrix, Vec3.ZERO, view, 64, 32, wire);
                    assertEquals(detail * (wire ? 16 : 8), counter.vertices - before);
                }
                assertTrue(counter.vertices > 0 && counter.vertices <= 4096);
                assertEquals(quality.stats().reservedVertices(), counter.vertices);
            }
        } finally { VdfMeshDebugOverlay.setGlobalMode(saved); manager.stopAll(); }
    }

    @Test void parameterUpdatesUseCurrentRadiusAndHeightWithoutRebuildingTopology() {
        var json = document();
        json.add("parameters", JsonParser.parseString("""
                {"rad":{"default":0.5,"min":0,"max":4,"mutability":"RUNTIME"},
                 "h":{"default":2,"min":0,"max":10,"mutability":"RUNTIME"}}
                """));
        var geometry = json.getAsJsonArray("geometries").get(0).getAsJsonObject();
        geometry.add("radius", JsonParser.parseString("{\"parameter\":\"rad\"}"));
        geometry.add("height", JsonParser.parseString("{\"parameter\":\"h\"}"));
        var manager = new VdfRuntimeManager(4, 8192);
        int saved = VdfMeshDebugOverlay.getGlobalMode();
        VdfMeshDebugOverlay.setGlobalMode(VdfMeshDebugOverlay.OFF);
        try {
            var effect = manager.playDefinition(VdfLoader.load(json.toString()), Vec3.ZERO, new Vec3(0,0,1), Map.of(), 499);
            manager.tick(.05);
            var mesh = BasicMeshes.cone(16);
            effect.updateParameters(Map.of("rad", .75, "h", 6d));
            effect.sampleComponent(0, 1);
            var out = new Points();
            TexturedConeMesh.submit(out, 16, effect.sample, matrix(effect, 1), Vec3.ZERO, new Matrix4f(), 64, 32, false);
            assertEquals(3, out.positions.stream().mapToDouble(p -> p[1]).max().orElseThrow(), 1e-6);
            assertEquals(-3, out.positions.stream().mapToDouble(p -> p[1]).min().orElseThrow(), 1e-6);
            assertEquals(.75, out.positions.stream().mapToDouble(p -> Math.hypot(p[0], p[2])).max().orElseThrow(), 1e-6);
            assertSame(mesh, BasicMeshes.cone(16));
            effect.updateParameters(Map.of("rad", 0d, "h", 0d));
            effect.sampleComponent(0, 1);
            var collapsed = new Points();
            TexturedConeMesh.submit(collapsed, 16, effect.sample, matrix(effect, 1), Vec3.ZERO, new Matrix4f(), 64, 32, false);
            assertEquals(128, collapsed.vertices);
            for (float[] p : collapsed.positions) assertArrayEquals(new float[3], p, 0);
        } finally { VdfMeshDebugOverlay.setGlobalMode(saved); manager.stopAll(); }
    }

    /** Measures only warmed CPU helper/cache lookup, including the maximum authored detail. */
    @Test void warmedConeSubmissionAllocatesNoHeapAt128FacetsForFillAndWire() {
        var bean = ManagementFactory.getThreadMXBean();
        Assumptions.assumeTrue(bean instanceof com.sun.management.ThreadMXBean);
        var memory = (com.sun.management.ThreadMXBean) bean;
        Assumptions.assumeTrue(memory.isThreadAllocatedMemorySupported());
        if (!memory.isThreadAllocatedMemoryEnabled()) memory.setThreadAllocatedMemoryEnabled(true);
        var sample = new CoreFrameInterpolator.ComponentSample();
        sample.geomParam0 = .5; sample.geomParam1 = 2;
        sample.scaleX = sample.scaleY = sample.scaleZ = sample.opacity = 1;
        double[] matrix = {1,0,0, 0,1,0, 0,0,1};
        var counter = new Counter(); var view = new Matrix4f();
        long thread = Thread.currentThread().threadId();
        for (boolean wire : new boolean[]{false, true}) {
            for (int i = 0; i < 20_000; i++) TexturedConeMesh.submit(counter, 128, sample, matrix, Vec3.ZERO, view, 64, 32, wire);
            long oldVertices = counter.vertices, before = memory.getThreadAllocatedBytes(thread);
            for (int i = 0; i < 1_000; i++) TexturedConeMesh.submit(counter, 128, sample, matrix, Vec3.ZERO, view, 64, 32, wire);
            long allocated = memory.getThreadAllocatedBytes(thread) - before;
            assertEquals(1_000L * 128 * (wire ? 16 : 8), counter.vertices - oldVertices);
            assertEquals(0, allocated);
        }
    }

    @Test void bundledExampleLoadsThroughTheNormalRegistry() {
        var id = ResourceLocation.parse("vdfrunrender:test/cone_texture");
        var parsed = VdfDefinitionRegistry.parse(Map.of(id, document().toString()), 1);
        assertTrue(parsed.errors().isEmpty(), parsed.errors().toString());
        assertNotNull(parsed.definitions().get(id));
    }

    private static JsonObject document() {
        return JsonParser.parseString(FlightDocuments.bundled(ResourceLocation.parse(
                "vdfrunrender:vdf/test/cone_texture.vdf.json"))).getAsJsonObject();
    }

    private static double[] matrix(VdfInstance effect, float fraction) {
        var component = effect.definition().components().get(effect.current.ids[0]);
        double[] matrix = new double[9];
        TransformAssembler.into(effect.sample, effect.pose.basis, effect.core().orientationSpace(component) != Model.Space.WORLD, matrix);
        effect.transformAttachmentBasis(matrix, fraction);
        return matrix;
    }

    private static class Counter implements VertexConsumer {
        long vertices; int uvs;
        @Override public VertexConsumer addVertex(float x,float y,float z) { vertices++; return this; }
        @Override public VertexConsumer setColor(int r,int g,int b,int a) { return this; }
        @Override public VertexConsumer setUv(float u,float v) { assertTrue(Float.isFinite(u) && Float.isFinite(v)); uvs++; return this; }
        @Override public VertexConsumer setUv1(int u,int v) { return this; }
        @Override public VertexConsumer setUv2(int u,int v) { return this; }
        @Override public VertexConsumer setNormal(float x,float y,float z) { return this; }
    }
    private static final class Points extends Counter {
        final ArrayList<float[]> positions = new ArrayList<>();
        @Override public VertexConsumer addVertex(float x,float y,float z) { super.addVertex(x,y,z); positions.add(new float[]{x,y,z}); return this; }
    }
}
