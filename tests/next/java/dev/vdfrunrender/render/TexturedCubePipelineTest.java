package dev.vdfrunrender.render;

import dev.archetype.vfx.core.VdfLoader;
import dev.archetype.vfx.core.Model;
import dev.vdfrunrender.runtime.TransformAssembler;
import dev.vdfrunrender.runtime.FlightDocuments;
import dev.vdfrunrender.runtime.VdfDefinitionRegistry;
import dev.vdfrunrender.runtime.VdfMeshDebugOverlay;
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

class TexturedCubePipelineTest {
    @Test void opaqueCubeUsesTheComponentPipeline() { check("OPAQUE"); }
    @Test void alphaCubeUsesTheComponentPipeline() { check("ALPHA"); }
    @Test void additiveCubeUsesTheComponentPipeline() { check("ADDITIVE"); }

    @Test void bundledCubeExampleLoadsThroughTheNormalRegistry() {
        var id = net.minecraft.resources.ResourceLocation.parse("vdfrunrender:test/cube_texture");
        var file = net.minecraft.resources.ResourceLocation.parse("vdfrunrender:vdf/test/cube_texture.vdf.json");
        var parsed = VdfDefinitionRegistry.parse(Map.of(id, FlightDocuments.bundled(file)), 1);
        assertTrue(parsed.errors().isEmpty(), parsed.errors().toString());
        var definition = parsed.definitions().get(id);
        assertNotNull(definition);
        assertInstanceOf(Model.CubeGeometry.class, definition.geometries().get("cube").spec());
        assertEquals("vdfrunrender:textures/vfx/orb_surface.png", definition.materials().get("surface").spec().texture());
    }

    @Test void budgetPressureAdmitsWholeCubesWithTheOriginalPlan() {
        var json = com.google.gson.JsonParser.parseString(document("OPAQUE")).getAsJsonObject();
        var template = json.getAsJsonArray("components").get(0).getAsJsonObject();
        var components = new com.google.gson.JsonArray();
        var ids = new com.google.gson.JsonArray();
        for (int i = 0; i < 200; i++) {
            var component = template.deepCopy();
            component.addProperty("id", "cube_" + i);
            components.add(component);
            ids.add("cube_" + i);
        }
        json.add("components", components);
        json.getAsJsonObject("composition").getAsJsonArray("phases").get(0).getAsJsonObject().add("components", ids);
        var manager = new VdfRuntimeManager(4, 8192);
        int previousMode = VdfMeshDebugOverlay.getGlobalMode();
        try {
            var effect = manager.playDefinition(VdfLoader.load(json.toString()), new Vec3(0, 0, -8),
                    new Vec3(0, 0, 1), Map.of(), 47001L);
            manager.tick(0.05);
            effect.prepareRender(1);
            assertEquals(200, effect.current.count);
            for (boolean wire : new boolean[]{false, true}) {
                VdfMeshDebugOverlay.setGlobalMode(wire ? VdfMeshDebugOverlay.WIREFRAME : VdfMeshDebugOverlay.OFF);
                var quality = new RenderQuality();
                quality.budgets(4096, 4096);
                quality.prepare(manager.active(), Vec3.ZERO, 1, null, 0, 1);
                long reserved = quality.stats().reservedVertices();
                assertTrue(quality.stats().droppedCommands() > 0);
                var counter = new Counter();
                double[] matrix = new double[9];
                var view = new Matrix4f();
                int admitted = 0;
                for (int row = 0; row < effect.current.count; row++) {
                    if (!quality.component(effect, row)) continue;
                    admitted++;
                    effect.sampleComponent(row, 1);
                    var component = effect.definition().components().get(effect.current.ids[row]);
                    TransformAssembler.into(effect.sample, effect.pose.basis,
                            effect.core().orientationSpace(component) != Model.Space.WORLD, matrix);
                    effect.transformAttachmentBasis(matrix, 1);
                    TexturedCubeMesh.submit(counter, effect.sample, matrix, Vec3.ZERO, view, 64, 32, wire);
                }
                int cost = wire ? 48 : 24;
                assertEquals(4096 / cost, admitted);
                assertEquals((long) admitted * cost, reserved);
                assertEquals(reserved, counter.vertices);
            }
        } finally {
            VdfMeshDebugOverlay.setGlobalMode(previousMode);
            manager.stopAll();
        }
    }

    /** Measures the warmed geometry helper only, not RenderType, texture upload or GL draws. */
    @Test void warmedCubeSubmissionAllocatesNoHeapForFillAndWire() {
        var bean = ManagementFactory.getThreadMXBean();
        Assumptions.assumeTrue(bean instanceof com.sun.management.ThreadMXBean);
        var memory = (com.sun.management.ThreadMXBean) bean;
        Assumptions.assumeTrue(memory.isThreadAllocatedMemorySupported());
        if (!memory.isThreadAllocatedMemoryEnabled()) memory.setThreadAllocatedMemoryEnabled(true);
        var sample = new dev.archetype.vfx.core.CoreFrameInterpolator.ComponentSample();
        sample.geomParam0 = 2;
        sample.scaleX = sample.scaleY = sample.scaleZ = 1;
        sample.colorR = sample.colorG = sample.colorB = sample.opacity = 1;
        double[] matrix = {1, 0, 0, 0, 1, 0, 0, 0, 1};
        var counter = new Counter();
        var view = new Matrix4f();
        long thread = Thread.currentThread().threadId();
        for (boolean wire : new boolean[]{false, true}) {
            for (int i = 0; i < 20_000; i++) TexturedCubeMesh.submit(counter, sample, matrix, Vec3.ZERO, view, 64, 32, wire);
            long verticesBefore = counter.vertices;
            long before = memory.getThreadAllocatedBytes(thread);
            for (int i = 0; i < 1_000; i++) TexturedCubeMesh.submit(counter, sample, matrix, Vec3.ZERO, view, 64, 32, wire);
            long allocated = memory.getThreadAllocatedBytes(thread) - before;
            assertEquals(1_000L * (wire ? 48 : 24), counter.vertices - verticesBefore);
            assertEquals(0, allocated, "prepared cube geometry helper steady state");
        }
    }

    private static void check(String blend) {
        var definition = VdfLoader.load(document(blend));
        var manager = new VdfRuntimeManager(4, 8192);
        int previousMode = VdfMeshDebugOverlay.getGlobalMode();
        var camera = new Vec3(30_000_000, 63, 30_000_000);
        try {
            var effect = manager.playDefinition(definition, new Vec3(30_000_000.25, 64, 30_000_000.5),
                    new Vec3(0, 0, 1), Map.of(), 47001L);
            manager.tick(0.05);
            double[] rotation = {0, 0, -1, 0, 1, 0, 1, 0, 0};
            System.arraycopy(rotation, 0, effect.pose.basis, 0, 9);
            assertEquals(1, manager.activeCount());
            assertEquals(1, effect.current.count);
            for (boolean wire : new boolean[]{false, true}) {
                VdfMeshDebugOverlay.setGlobalMode(wire ? VdfMeshDebugOverlay.WIREFRAME : VdfMeshDebugOverlay.OFF);
                for (float fraction : new float[]{0, 0.5f, 1}) {
                    var quality = new RenderQuality();
                    quality.prepare(manager.active(), camera, fraction, null, 0, 1);
                    assertTrue(quality.component(effect, 0));
                    var bounds = new RenderBounds();
                    bounds.sample(effect, fraction);
                    assertFalse(bounds.isUnknown());
                    assertFalse(bounds.isEmpty());
                    effect.sampleComponent(0, fraction);
                    assertEquals(2, effect.sample.geomParam0, 1e-12);
                    assertEquals(2, effect.sample.scaleX, 1e-12);
                    assertEquals(1, effect.sample.scaleY, 1e-12);
                    assertEquals(3, effect.sample.scaleZ, 1e-12);
                    var component = definition.components().get(effect.current.ids[0]);
                    double[] matrix = new double[9];
                    TransformAssembler.into(effect.sample, effect.pose.basis,
                            effect.core().orientationSpace(component) != Model.Space.WORLD, matrix);
                    effect.transformAttachmentBasis(matrix, fraction);
                    assertEquals(0, matrix[0], 1e-12);
                    assertEquals(-1, matrix[2], 1e-12);
                    assertEquals(1, matrix[6], 1e-12);
                    var out = new Points();
                    TexturedCubeMesh.submit(out, effect.sample, matrix, camera, new Matrix4f(), 64, 32, wire);
                    assertEquals(wire ? 48 : 24, out.positions.size());
                    assertEquals(quality.stats().reservedVertices(), out.positions.size());
                    assertEquals(wire ? 0 : 24, out.uvCount);
                    for (float[] point : out.positions) {
                        double x = point[0] + camera.x, y = point[1] + camera.y, z = point[2] + camera.z;
                        assertTrue(x >= bounds.minX - 1e-5 && x <= bounds.maxX + 1e-5);
                        assertTrue(y >= bounds.minY - 1e-5 && y <= bounds.maxY + 1e-5);
                        assertTrue(z >= bounds.minZ - 1e-5 && z <= bounds.maxZ + 1e-5);
                    }
                    for (int axis = 0; axis < 3; axis++) {
                        double min = Double.POSITIVE_INFINITY, max = Double.NEGATIVE_INFINITY;
                        for (float[] point : out.positions) {
                            double world = point[axis] + (axis == 0 ? camera.x : axis == 1 ? camera.y : camera.z);
                            min = Math.min(min, world);
                            max = Math.max(max, world);
                        }
                        assertEquals(axis == 0 ? bounds.minX : axis == 1 ? bounds.minY : bounds.minZ, min, 1e-5);
                        assertEquals(axis == 0 ? bounds.maxX : axis == 1 ? bounds.maxY : bounds.maxZ, max, 1e-5);
                    }
                }
            }
        } finally {
            VdfMeshDebugOverlay.setGlobalMode(previousMode);
            manager.stopAll();
        }
    }

    private static String document(String blend) {
        return """
                {"vdf_version":1,"id":"test:cube_texture_pipeline","parameters":{},"paths":[],
                 "geometries":[{"id":"g","kind":"CUBE","size":2}],
                 "materials":[{"id":"m","texture":"vdfrunrender:textures/vfx/orb_surface.png",
                   "color":[0.2,0.6,0.9,0.7],"blend":"%s","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"cube","role":"CORE","geometry":"g","material":"m","orientation_frame":{"space":"LOCAL"},
                   "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":2},
                   "drivers":[{"property":"transform.scale","clock":"ELEMENT_AGE","interpolation":"LINEAR",
                     "keys":[{"time":0,"value":[2,1,3]},{"time":2,"value":[2,1,3]}]}]}],
                 "composition":{"initial_phase":"p","phases":[{"id":"p","components":["cube"],
                   "completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """.formatted(blend);
    }

    private static final class Points implements VertexConsumer {
        final List<float[]> positions = new ArrayList<>();
        int uvCount;
        @Override public VertexConsumer addVertex(float x, float y, float z) { positions.add(new float[]{x, y, z}); return this; }
        @Override public VertexConsumer setColor(int r, int g, int b, int a) { return this; }
        @Override public VertexConsumer setUv(float u, float v) { uvCount++; return this; }
        @Override public VertexConsumer setUv1(int u, int v) { return this; }
        @Override public VertexConsumer setUv2(int u, int v) { assertEquals(240, u); assertEquals(240, v); return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
    }

    private static final class Counter implements VertexConsumer {
        long vertices;
        @Override public VertexConsumer addVertex(float x, float y, float z) { vertices++; return this; }
        @Override public VertexConsumer setColor(int r, int g, int b, int a) { return this; }
        @Override public VertexConsumer setUv(float u, float v) { return this; }
        @Override public VertexConsumer setUv1(int u, int v) { return this; }
        @Override public VertexConsumer setUv2(int u, int v) { return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
    }
}
