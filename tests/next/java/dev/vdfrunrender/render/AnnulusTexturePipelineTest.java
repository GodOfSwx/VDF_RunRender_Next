package dev.vdfrunrender.render;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.archetype.vfx.core.CoreFrameInterpolator;
import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.VdfLoader;
import dev.vdfrunrender.runtime.TransformAssembler;
import dev.vdfrunrender.runtime.VdfInstance;
import dev.vdfrunrender.runtime.VdfMeshDebugOverlay;
import dev.vdfrunrender.runtime.VdfRuntimeManager;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Real manager -> Core sampling -> RenderQuality plan -> production textured-annulus submission.
 * Detail is always read from the SAME plan the backend would use; no plan internals are rewritten.
 */
class AnnulusTexturePipelineTest {
    private static final double[] POSE_QUARTER_TURN = {0,1,0, -1,0,0, 0,0,1};

    @Test void selectedDetailReservesAndEmitsExactlyAtNearAndFarDistancesForFillAndWire() {
        int saved = VdfMeshDebugOverlay.getGlobalMode();
        var manager = new VdfRuntimeManager(4, 8192);
        try {
            var effect = play(manager, annulusDocument(.3, 1.0));
            manager.tick(.05);
            effect.prepareRender(1);
            var renderer = new BasicGeometryRenderer();
            for (boolean wire : new boolean[]{false, true}) {
                VdfMeshDebugOverlay.setGlobalMode(wire ? VdfMeshDebugOverlay.WIREFRAME : VdfMeshDebugOverlay.OFF);
                int nearDetail = -1;
                for (Vec3 camera : new Vec3[]{new Vec3(0, 0, 4), new Vec3(0, 0, 100)}) {
                    var quality = new RenderQuality();
                    quality.prepare(List.of(effect), camera, 1, null, 0, 1);
                    assertTrue(quality.component(effect, 0));
                    int detail = quality.facets(effect, 0, 32);
                    assertTrue(detail >= 3 && detail <= 32, "planned detail must stay admissible");
                    var out = submit(renderer, effect, quality, camera, wire);
                    int expected = (wire ? 8 : 4) * detail;
                    assertEquals(expected, out.vertices, "8*S wire / 4*S fill from the selected detail");
                    assertEquals(out.vertices, quality.stats().reservedVertices(), "same-plan reservation");
                    assertEquals(wire ? 0 : out.vertices, out.uvs, "wire has no texture coordinates");
                    if (wire) assertEquals(0, out.uv2);
                    if (nearDetail < 0) nearDetail = detail;
                    else assertTrue(detail < nearDetail, "a far camera must select a reduced detail");
                }
            }
        } finally { VdfMeshDebugOverlay.setGlobalMode(saved); manager.stopAll(); }
    }

    @Test void budgetPressureEmitsOnlyAdmittedRowsAtTheirOwnPlannedDetailWithinBudget() {
        int saved = VdfMeshDebugOverlay.getGlobalMode();
        var manager = new VdfRuntimeManager(8192, 8192);
        try {
            var json = annulusDocument(.3, 1.0);
            var template = json.getAsJsonArray("components").get(0).getAsJsonObject();
            var components = new JsonArray();
            var ids = new JsonArray();
            for (int i = 0; i < 300; i++) {
                var component = template.deepCopy();
                component.addProperty("id", "ring_" + i);
                components.add(component);
                ids.add("ring_" + i);
            }
            json.add("components", components);
            json.getAsJsonObject("composition").getAsJsonArray("phases").get(0).getAsJsonObject().add("components", ids);
            var effect = manager.playDefinition(VdfLoader.load(json.toString()), Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 499);
            manager.tick(.05);
            effect.prepareRender(1);
            for (boolean wire : new boolean[]{false, true}) {
                VdfMeshDebugOverlay.setGlobalMode(wire ? VdfMeshDebugOverlay.WIREFRAME : VdfMeshDebugOverlay.OFF);
                var quality = new RenderQuality();
                quality.budgets(4096, 4096);
                quality.prepare(manager.active(), Vec3.ZERO, 1, null, 0, 1);
                // Authored demand is 300*128 fill (300*256 wire), well over the 4096 budget,
                // so both admission and rejection must occur at their own reduced details.
                long demand = 300L * 32 * (wire ? 8 : 4);
                assertTrue(demand > 4096);
                assertTrue(quality.stats().droppedCommands() > 0);
                var out = new Points();
                var renderer = new BasicGeometryRenderer();
                int admitted = 0;
                for (int row = 0; row < effect.current.count; row++) {
                    long before = out.vertices;
                    // Mirror the backend loop: admission is gated BEFORE the geometry submit.
                    if (!quality.component(effect, row)) continue;
                    admitted++;
                    // Each row uses its OWN original plan entry; the planner may have reduced details.
                    submitRow(out, renderer, effect, row, quality.facets(effect, row, 32), Vec3.ZERO, wire);
                    assertEquals((long) (wire ? 8 : 4) * quality.facets(effect, row, 32), out.vertices - before);
                }
                assertTrue(admitted > 0 && admitted < effect.current.count, "pressure must admit some rows and drop others");
                assertEquals(out.vertices, quality.stats().reservedVertices(), "sum of admitted rows equals the untouched plan");
                assertTrue(out.vertices <= 4096);
                // The untouched plan is stable: a second backend-gated pass emits the same rows without re-prepare.
                var again = new Points();
                for (int row = 0; row < effect.current.count; row++) {
                    if (!quality.component(effect, row)) continue;
                    submitRow(again, renderer, effect, row, quality.facets(effect, row, 32), Vec3.ZERO, wire);
                }
                assertEquals(out.vertices, again.vertices);
                assertEquals(effect.current.count - admitted, quality.stats().droppedCommands(),
                        "every rejected row is counted as dropped");
            }
        } finally { VdfMeshDebugOverlay.setGlobalMode(saved); manager.stopAll(); }
    }

    @Test void runtimeRadiusChangesColapseBoundsAndRestoreParityWithTimeVaryingRotation() {
        int saved = VdfMeshDebugOverlay.getGlobalMode();
        VdfMeshDebugOverlay.setGlobalMode(VdfMeshDebugOverlay.OFF);
        var manager = new VdfRuntimeManager(4, 8192);
        try {
            var json = annulusDocument(.3, 1.0);
            json.add("parameters", JsonParser.parseString("""
                    {"inner":{"default":0.3,"min":0,"max":4,"mutability":"RUNTIME"},
                     "outer":{"default":1.0,"min":0,"max":4,"mutability":"RUNTIME"}}
                    """));
            var geometry = json.getAsJsonArray("geometries").get(0).getAsJsonObject();
            geometry.add("inner_radius", JsonParser.parseString("{\"parameter\":\"inner\"}"));
            geometry.add("outer_radius", JsonParser.parseString("{\"parameter\":\"outer\"}"));
            var component = json.getAsJsonArray("components").get(0).getAsJsonObject();
            component.add("drivers", JsonParser.parseString("""
                    [{"property":"transform.scale","clock":"ELEMENT_AGE","interpolation":"LINEAR",
                      "keys":[{"time":0,"value":[2,3,0.5]},{"time":20,"value":[2,3,0.5]}]},
                     {"property":"transform.rotation","clock":"ELEMENT_AGE","interpolation":"LINEAR",
                      "keys":[{"time":0,"value":[0,0,0]},{"time":20,"value":[0,0,1.5707963267948966]}]}]
                    """));
            var origin = new Vec3(30_000_000, 64, 30_000_000);
            var camera = new Vec3(30_000_002, 64, 30_000_005);
            var effect = manager.playDefinition(VdfLoader.load(json.toString()), origin, new Vec3(0, 0, 1), Map.of(), 499);
            System.arraycopy(POSE_QUARTER_TURN, 0, effect.pose.basis, 0, 9);
            manager.tick(.05);
            effect.prepareRender(1);
            var checkpoint = effect.core().checkpoint();
            var initial = submitAll(effect, camera);
            assertEquals(.3, effect.sample.geomParam0, 1e-9);
            assertEquals(1.0, effect.sample.geomParam1, 1e-9);
            assertWithinBounds(effect, initial, camera);

            effect.updateParameters(Map.of("inner", .6, "outer", 1.4));
            var changed = submitAll(effect, camera);
            assertEquals(.6, effect.sample.geomParam0, 1e-9, "runtime inner change is sampled");
            assertEquals(1.4, effect.sample.geomParam1, 1e-9, "runtime outer change is sampled");
            assertNotEquals(raw(initial), raw(changed), "radius change must move actual submitted vertices");
            assertWithinBounds(effect, changed, camera);

            for (int tick = 0; tick < 10; tick++) manager.tick(.05);
            effect.prepareRender(1);
            var advanced = submitAll(effect, camera);
            assertEquals(.6, effect.sample.geomParam0, 1e-9, "same parameters while time advances");
            assertEquals(1.4, effect.sample.geomParam1, 1e-9);
            assertNotEquals(raw(changed), raw(advanced),
                    "same parameters must still differ: the time-varying rotation moved the geometry");
            effect.restore(checkpoint);
            effect.prepareRender(1);
            var restored = submitAll(effect, camera);
            assertEquals(.3, effect.sample.geomParam0, 1e-9, "restore returns the saved radii");
            assertEquals(1.0, effect.sample.geomParam1, 1e-9);
            assertEquals(raw(initial), raw(restored), "restore reproduces the exact saved positions AND UVs");

            effect.updateParameters(Map.of("inner", .5, "outer", .9));
            assertEquals(raw(changed).size(), raw(submitAll(effect, camera)).size());
            effect.updateParameters(Map.of("inner", .3, "outer", 1.0));
            var reset = submitAll(effect, camera);
            assertEquals(raw(initial), raw(reset), "explicit parameter restore reproduces the saved geometry");
            assertWithinBounds(effect, reset, camera);
        } finally { VdfMeshDebugOverlay.setGlobalMode(saved); manager.stopAll(); }
    }

    @Test void warmedTexturedSubmissionAllocatesNoHeapForCacheAndZeroBudgetFallback() {
        var bean = ManagementFactory.getThreadMXBean();
        Assumptions.assumeTrue(bean instanceof com.sun.management.ThreadMXBean);
        var memory = (com.sun.management.ThreadMXBean) bean;
        Assumptions.assumeTrue(memory.isThreadAllocatedMemorySupported());
        if (!memory.isThreadAllocatedMemoryEnabled()) memory.setThreadAllocatedMemoryEnabled(true);
        var shape = new Model.AnnulusGeometry(.3, 1, Model.GeometryPlane.XY);
        var sample = new CoreFrameInterpolator.ComponentSample();
        sample.geomParam0 = .3;
        sample.geomParam1 = 1;
        sample.scaleX = sample.scaleY = sample.scaleZ = sample.opacity = 1;
        double[] matrix = {1,0,0, 0,1,0, 0,0,1};
        var view = new Matrix4f();
        long thread = Thread.currentThread().threadId();
        for (var renderer : new BasicGeometryRenderer[]{
                new BasicGeometryRenderer(), new BasicGeometryRenderer(new ParametricBasicMeshCache(0, 0))}) {
            for (boolean wire : new boolean[]{false, true}) {
                var counter = new Counter();
                for (int i = 0; i < 20_000; i++)
                    renderer.submitTextured(counter, shape, 32, sample, matrix, Vec3.ZERO, view, 8, 4, wire);
                long oldVertices = counter.vertices, before = memory.getThreadAllocatedBytes(thread);
                for (int i = 0; i < 1_000; i++)
                    renderer.submitTextured(counter, shape, 32, sample, matrix, Vec3.ZERO, view, 8, 4, wire);
                long allocated = memory.getThreadAllocatedBytes(thread) - before;
                assertEquals(1_000L * 32 * (wire ? 8 : 4), counter.vertices - oldVertices);
                assertEquals(0, allocated, "warmed helper/cache lookup must not allocate");
            }
        }
    }

    private static VdfInstance play(VdfRuntimeManager manager, JsonObject document) {
        return manager.playDefinition(VdfLoader.load(document.toString()), Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 499);
    }

    private static JsonObject annulusDocument(double inner, double outer) {
        return JsonParser.parseString("""
                {"vdf_version":1,"id":"vdfrunrender:test/annulus_pipeline","parameters":{},"paths":[],
                 "geometries":[{"id":"ring","kind":"ANNULUS","inner_radius":%s,"outer_radius":%s,"plane":"XY"}],
                 "materials":[{"id":"surface","texture":"vdfrunrender:textures/vfx/orb_surface.png",
                   "color":[1,1,1,1],"blend":"OPAQUE","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"body","role":"CORE","geometry":"ring","material":"surface",
                   "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":20},"drivers":[]}],
                 "composition":{"initial_phase":"show","phases":[{"id":"show","components":["body"],
                   "completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """.formatted(inner, outer)).getAsJsonObject();
    }

    private static Points submitAll(VdfInstance effect, Vec3 camera) {
        var quality = new RenderQuality();
        quality.prepare(List.of(effect), camera, 1, null, 0, 1);
        assertTrue(quality.component(effect, 0));
        var out = new Points();
        submitRow(out, new BasicGeometryRenderer(), effect, 0, quality.facets(effect, 0, 32), camera, false);
        assertEquals(out.vertices, quality.stats().reservedVertices());
        return out;
    }

    private static Points submit(BasicGeometryRenderer renderer, VdfInstance effect, RenderQuality quality,
                                 Vec3 camera, boolean wire) {
        var out = new Points();
        submitRow(out, renderer, effect, 0, quality.facets(effect, 0, 32), camera, wire);
        return out;
    }

    private static void submitRow(VertexConsumer out, BasicGeometryRenderer renderer, VdfInstance effect, int row,
                                  int detail, Vec3 camera, boolean wire) {
        effect.sampleComponent(row, 1);
        var component = effect.definition().components().get(effect.current.ids[row]);
        var shape = (Model.AnnulusGeometry) effect.definition().geometries().get(component.geometry()).spec();
        double[] matrix = new double[9];
        TransformAssembler.into(effect.sample, effect.pose.basis,
                effect.core().orientationSpace(component) != Model.Space.WORLD, matrix);
        effect.transformAttachmentBasis(matrix, 1);
        renderer.submitTextured(out, shape, detail, effect.sample, matrix, camera, new Matrix4f(), 8, 4, wire);
    }

    private static void assertWithinBounds(VdfInstance effect, Points points, Vec3 camera) {
        var bounds = new RenderBounds();
        bounds.sample(effect, 1);
        assertFalse(bounds.isUnknown());
        assertFalse(bounds.isEmpty());
        for (float[] p : points.positions) {
            double x = p[0] + camera.x, y = p[1] + camera.y, z = p[2] + camera.z;
            assertTrue(x >= bounds.minX() - 1e-5 && x <= bounds.maxX() + 1e-5, "x within bounds");
            assertTrue(y >= bounds.minY() - 1e-5 && y <= bounds.maxY() + 1e-5, "y within bounds");
            assertTrue(z >= bounds.minZ() - 1e-5 && z <= bounds.maxZ() + 1e-5, "z within bounds");
        }
    }

    /** Positions plus, when textured, the per-vertex UVs — the feature under test. */
    private static List<Integer> raw(Points points) {
        var values = new ArrayList<Integer>(points.positions.size() * 5);
        for (int i = 0; i < points.positions.size(); i++) {
            for (float value : points.positions.get(i)) values.add(Float.floatToRawIntBits(value));
            if (i < points.uvValues.size())
                for (float value : points.uvValues.get(i)) values.add(Float.floatToRawIntBits(value));
        }
        return values;
    }

    private static class Counter implements VertexConsumer {
        long vertices;

        @Override public VertexConsumer addVertex(float x, float y, float z) { vertices++; return this; }
        @Override public VertexConsumer setColor(float r, float g, float b, float a) { return this; }
        @Override public VertexConsumer setColor(int r, int g, int b, int a) { return this; }
        @Override public VertexConsumer setUv(float u, float v) { return this; }
        @Override public VertexConsumer setUv1(int u, int v) { return this; }
        @Override public VertexConsumer setUv2(int u, int v) { return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
    }

    private static final class Points extends Counter {
        final List<float[]> positions = new ArrayList<>();
        final List<float[]> uvValues = new ArrayList<>();
        int uvs, uv2;

        @Override public VertexConsumer addVertex(float x, float y, float z) {
            super.addVertex(x, y, z);
            positions.add(new float[]{x, y, z});
            return this;
        }
        @Override public VertexConsumer setUv(float u, float v) {
            assertTrue(Float.isFinite(u) && Float.isFinite(v), "textured UV must stay finite");
            uvs++;
            uvValues.add(new float[]{u, v});
            return this;
        }
        @Override public VertexConsumer setUv2(int u, int v) { uv2++; return this; }
    }
}
