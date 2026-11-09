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
 * Real manager -> Core sampling -> RenderQuality plan -> production textured arc-blade submission.
 * The authored 2D topology is FIXED, so the quality plan always falls back to detail 0 and never
 * reduces one dimension. All counts below are hand-derived from S, B, thickness and taper caps.
 */
class ArcBladeTexturePipelineTest {
    private static final double[] POSE_QUARTER_TURN = {0,1,0, -1,0,0, 0,0,1};
    private static final int SOLID_QUADS = 2 * 32 * 4 + 2 * 32 + 4 * 2; // thickness-0.2 fixture: 328 quads
    private static final int SOLID_FILL = SOLID_QUADS * 4;              // 1312
    private static final int SOLID_WIRE = SOLID_QUADS * 8;              // 2624

    @Test void fixedAuthoredTopologyReservesAndEmitsExactlyAtNearAndFarForFillAndWire() {
        int saved = VdfMeshDebugOverlay.getGlobalMode();
        var manager = new VdfRuntimeManager(4, 8192);
        try {
            var effect = play(manager, bladeDocument(1, 1, 32, 4, 0, 0, .2, 180));
            manager.tick(.05);
            effect.prepareRender(1);
            for (boolean wire : new boolean[]{false, true}) {
                VdfMeshDebugOverlay.setGlobalMode(wire ? VdfMeshDebugOverlay.WIREFRAME : VdfMeshDebugOverlay.OFF);
                for (Vec3 camera : new Vec3[]{new Vec3(0, 0, 8), new Vec3(0, 0, 96)}) {
                    var quality = new RenderQuality();
                    quality.prepare(List.of(effect), camera, 1, null, 0, 1);
                    assertTrue(quality.component(effect, 0));
                    assertEquals(0, quality.facets(effect, 0, 0), "fixed 2D topology keeps detail 0 at any distance");
                    var out = submitRow(new Points(), new BasicGeometryRenderer(), effect, 0, camera, wire);
                    assertEquals(wire ? SOLID_WIRE : SOLID_FILL, out.vertices, "literal 8Q wire / 4Q fill");
                    assertEquals(out.vertices, quality.stats().reservedVertices(), "same-plan reservation");
                    assertEquals(wire ? 0 : out.vertices, out.uvs, "wire emits no texture coordinates");
                }
            }
        } finally { VdfMeshDebugOverlay.setGlobalMode(saved); manager.stopAll(); }
    }

    @Test void pressureAdmitsWholeFixedCostRowsAndRejectsTheRestWithoutHelperMemory() {
        int saved = VdfMeshDebugOverlay.getGlobalMode();
        var manager = new VdfRuntimeManager(8192, 8192);
        try {
            var effect = play(manager, repeatedBlades(4));
            manager.tick(.05);
            effect.prepareRender(1);
            for (boolean wire : new boolean[]{false, true}) {
                VdfMeshDebugOverlay.setGlobalMode(wire ? VdfMeshDebugOverlay.WIREFRAME : VdfMeshDebugOverlay.OFF);
                long perRow = wire ? SOLID_WIRE : SOLID_FILL;
                assertTrue(4 * perRow > 4096, "the four authored rows must exceed the budget before prepare");
                var quality = new RenderQuality();
                quality.budgets(4096, 4096);
                quality.prepare(manager.active(), Vec3.ZERO, 1, null, 0, 1);
                var out = new Points();
                var renderer = new BasicGeometryRenderer();
                int admitted = 0;
                for (int row = 0; row < effect.current.count; row++) {
                    // The backend gates admission BEFORE the geometry helper; mirror that order.
                    if (!quality.component(effect, row)) continue;
                    admitted++;
                    long before = out.vertices;
                    submitRow(out, renderer, effect, row, Vec3.ZERO, wire);
                    assertEquals(perRow, out.vertices - before, "each admitted fixed-cost row emits exactly its demand");
                }
                // Fixed cost means the exact fit is deterministic: 3*1312=3936 fill, 1*2624=2624 wire.
                assertEquals(wire ? 1 : 3, admitted, "fixed-cost admission count under 4096");
                assertTrue(quality.stats().droppedCommands() > 0);
                assertEquals(4 - admitted, quality.stats().droppedCommands(), "every rejected row is a dropped command");
                assertEquals(out.vertices, quality.stats().reservedVertices(), "sum equals the untouched plan");
                assertTrue(out.vertices <= 4096);
            }
        } finally { VdfMeshDebugOverlay.setGlobalMode(saved); manager.stopAll(); }
    }

    @Test void oversizedFixedTopologyIsRejectedWholeWithNoFacetReductionOrPartialDraw() {
        int saved = VdfMeshDebugOverlay.getGlobalMode();
        var manager = new VdfRuntimeManager(4, 8192);
        try {
            var effect = play(manager, bladeDocument(1, 1, 128, 8, 0, 0, .2, 180));
            manager.tick(.05);
            effect.prepareRender(1);
            var shape = (Model.ArcBladeGeometry) effect.definition().geometries().get("blade").spec();
            assertEquals(128, shape.arcSegments());
            assertEquals(8, shape.widthSegments());
            int quads = 2 * 128 * 8 + 2 * 128 + 8 * 2; // 2320
            assertTrue(quads * 4L > 4096, "authored fill demand 9280 must exceed the budget");
            assertTrue(quads * 8L > 4096, "authored wire demand 18560 must exceed the budget");
            for (boolean wire : new boolean[]{false, true}) {
                VdfMeshDebugOverlay.setGlobalMode(wire ? VdfMeshDebugOverlay.WIREFRAME : VdfMeshDebugOverlay.OFF);
                var quality = new RenderQuality();
                quality.budgets(4096, 4096);
                quality.prepare(manager.active(), Vec3.ZERO, 1, null, 0, 1);
                assertFalse(quality.component(effect, 0), "fixed oversized component is rejected whole");
                assertEquals(0, quality.facets(effect, 0, 0), "no facet reduction is even attempted");
                assertEquals(0, quality.stats().reservedVertices());
                assertEquals(1, quality.stats().droppedCommands());
                var out = new Points();
                // Mirror the backend: a rejected row is skipped BEFORE the geometry helper.
                if (quality.component(effect, 0))
                    submitRow(out, new BasicGeometryRenderer(), effect, 0, Vec3.ZERO, wire);
                assertEquals(0, out.vertices, "rejected rows never reach the helper");
            }
        } finally { VdfMeshDebugOverlay.setGlobalMode(saved); manager.stopAll(); }
    }

    @Test void runtimeRadiusWidthChangesReachVerticesAndRestoreReproducesPositionsAndUvs() {
        int saved = VdfMeshDebugOverlay.getGlobalMode();
        VdfMeshDebugOverlay.setGlobalMode(VdfMeshDebugOverlay.OFF);
        var manager = new VdfRuntimeManager(4, 8192);
        try {
            var json = bladeDocument(1, 1, 32, 1, 0, 0, .2, 180);
            json.add("parameters", JsonParser.parseString("""
                    {"r":{"default":1,"min":0.05,"max":4,"mutability":"RUNTIME"},
                     "w":{"default":1,"min":0.01,"max":4,"mutability":"RUNTIME"}}
                    """));
            var geometry = json.getAsJsonArray("geometries").get(0).getAsJsonObject();
            geometry.addProperty("start_angle_degrees", -90);
            geometry.add("centerline_radius", JsonParser.parseString("{\"parameter\":\"r\"}"));
            geometry.add("width", JsonParser.parseString("{\"parameter\":\"w\"}"));
            var component = json.getAsJsonArray("components").get(0).getAsJsonObject();
            component.add("orientation_frame", JsonParser.parseString("{\"space\":\"LOCAL\"}"));
            component.add("drivers", JsonParser.parseString("""
                    [{"property":"transform.scale","clock":"ELEMENT_AGE","interpolation":"LINEAR",
                      "keys":[{"time":0,"value":[2,3,0.5]},{"time":20,"value":[2,3,0.5]}]},
                     {"property":"transform.rotation","clock":"ELEMENT_AGE","interpolation":"LINEAR",
                      "keys":[{"time":0,"value":[0,0,0]},{"time":2,"value":[0,0,0]},
                              {"time":4,"value":[0,0,1.5707963267948966]}]}]
                    """));
            var origin = new Vec3(30_000_000.25, 64, 30_000_000.5);
            var camera = new Vec3(30_000_000, 63, 30_000_000);
            var effect = manager.playDefinition(VdfLoader.load(json.toString()), origin, new Vec3(0, 0, 1), Map.of(), 499);
            System.arraycopy(POSE_QUARTER_TURN, 0, effect.pose.basis, 0, 9);
            manager.tick(.05);
            effect.prepareRender(1);
            var checkpoint = effect.core().checkpoint();
            var initial = submitRow(new Points(), new BasicGeometryRenderer(), effect, 0, camera, false);
            assertEquals(1, effect.sample.geomParam0, 1e-9);
            assertEquals(1, effect.sample.geomParam1, 1e-9);
            // Rotation driver plateaus until t=2, so at t=.05 the basis is the authored pose only.
            // Hand-derived first front corner: start -90, outer radial r+w/2=1.5, z=thickness/2=.1.
            // Scaled by (2,3,.5) => (0,-4.5,.05); pose Y90 {0,1,0, -1,0,0, 0,0,1} => (4.5,0,.05);
            // plus origin-camera offset (.25,1,.5) => camera-relative (4.75,1,.55).
            assertArrayEquals(new float[]{4.75f, 1f, .55f}, initial.positions.getFirst(), 1e-5f,
                    "plateau pose gives a literal first relative vertex");
            assertWithinBounds(effect, initial, camera);

            effect.updateParameters(Map.of("r", 1.4, "w", .6));
            var changed = submitRow(new Points(), new BasicGeometryRenderer(), effect, 0, camera, false);
            assertEquals(1.4, effect.sample.geomParam0, 1e-9, "runtime radius is sampled");
            assertEquals(.6, effect.sample.geomParam1, 1e-9, "runtime width is sampled");
            assertTrue(changed.vertices == initial.vertices, "fixed topology keeps the same count");
            assertNotEquals(raw(initial), raw(changed), "radius/width change moves positions and UVs");
            assertWithinBounds(effect, changed, camera);

            // Advance time with SAME parameters: only the time-varying rotation may move geometry.
            // The rotation driver holds 0 until t=2 and reaches pi/2 at t=4, so tick well past 4.
            for (int tick = 0; tick < 80; tick++) manager.tick(.05);
            effect.prepareRender(1);
            assertTrue(effect.core().effectTimeSeconds() > 4.0, "time advanced beyond the rotation plateau");
            var advanced = submitRow(new Points(), new BasicGeometryRenderer(), effect, 0, camera, false);
            assertEquals(1.4, effect.sample.geomParam0, 1e-9);
            assertEquals(.6, effect.sample.geomParam1, 1e-9);
            assertNotEquals(raw(changed), raw(advanced), "same parameters, time-varying rotation moved geometry");

            effect.restore(checkpoint);
            effect.prepareRender(1);
            var restored = submitRow(new Points(), new BasicGeometryRenderer(), effect, 0, camera, false);
            assertEquals(1, effect.sample.geomParam0, 1e-9, "restore returns saved radii");
            assertEquals(1, effect.sample.geomParam1, 1e-9);
            assertEquals(raw(initial), raw(restored), "restore reproduces exact saved positions AND UV bits");
        } finally { VdfMeshDebugOverlay.setGlobalMode(saved); manager.stopAll(); }
    }

    @Test void warmedTexturedSubmissionAllocatesNoHeapForFlatAndThickCacheAndFallback() {
        var bean = ManagementFactory.getThreadMXBean();
        Assumptions.assumeTrue(bean instanceof com.sun.management.ThreadMXBean);
        var memory = (com.sun.management.ThreadMXBean) bean;
        Assumptions.assumeTrue(memory.isThreadAllocatedMemorySupported());
        if (!memory.isThreadAllocatedMemoryEnabled()) memory.setThreadAllocatedMemoryEnabled(true);
        var flat = new Model.ArcBladeGeometry(1, 1, -90, 180, 32, 4, 0, 0, 0, Model.GeometryPlane.XY);
        var thick = new Model.ArcBladeGeometry(1, 1, -90, 180, 32, 4, 0, 0, .2, Model.GeometryPlane.XY);
        var sample = new CoreFrameInterpolator.ComponentSample();
        sample.geomParam0 = 1;
        sample.geomParam1 = 1;
        sample.scaleX = sample.scaleY = sample.scaleZ = sample.opacity = 1;
        double[] matrix = {1,0,0, 0,1,0, 0,0,1};
        var view = new Matrix4f();
        long thread = Thread.currentThread().threadId();
        for (var shape : new Model.ArcBladeGeometry[]{flat, thick}) {
            // Flat: a single band per width segment => S*B = 128 quads (no walls/caps).
            // Thick: 2*S*B body faces + 2*S walls + B*2 caps = 328 quads.
            int quads = shape.thickness() > 0 ? 2 * 32 * 4 + 2 * 32 + 4 * 2 : 32 * 4;
            for (var renderer : new BasicGeometryRenderer[]{
                    new BasicGeometryRenderer(), new BasicGeometryRenderer(new ParametricBasicMeshCache(0, 0))}) {
                for (boolean wire : new boolean[]{false, true}) {
                    var counter = new Counter();
                    for (int i = 0; i < 20_000; i++)
                        renderer.submitTextured(counter, shape, 0, sample, matrix, Vec3.ZERO, view, 8, 4, wire);
                    long oldVertices = counter.vertices, before = memory.getThreadAllocatedBytes(thread);
                    for (int i = 0; i < 1_000; i++)
                        renderer.submitTextured(counter, shape, 0, sample, matrix, Vec3.ZERO, view, 8, 4, wire);
                    long allocated = memory.getThreadAllocatedBytes(thread) - before;
                    assertEquals(1_000L * quads * (wire ? 8 : 4), counter.vertices - oldVertices);
                    assertEquals(0, allocated, "warmed helper/cache lookup must not allocate");
                }
            }
        }
    }

    private static VdfInstance play(VdfRuntimeManager manager, JsonObject document) {
        return manager.playDefinition(VdfLoader.load(document.toString()), Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 499);
    }

    private static JsonObject bladeDocument(double radius, double width, int segments, int widthSegments,
                                           double taperStart, double taperEnd, double thickness, double sweep) {
        return JsonParser.parseString("""
                {"vdf_version":1,"id":"vdfrunrender:test/arc_blade_pipeline","parameters":{},"paths":[],
                 "geometries":[{"id":"blade","kind":"ARC_BLADE","centerline_radius":%s,"width":%s,
                   "start_angle_degrees":-90,"arc_angle_degrees":%s,"arc_segments":%s,"width_segments":%s,
                   "taper_start":%s,"taper_end":%s,"thickness":%s,"plane":"XY"}],
                 "materials":[{"id":"surface","texture":"vdfrunrender:textures/vfx/orb_surface.png",
                   "color":[1,1,1,1],"blend":"OPAQUE","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"body","role":"CORE","geometry":"blade","material":"surface",
                   "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":20},"drivers":[]}],
                 "composition":{"initial_phase":"show","phases":[{"id":"show","components":["body"],
                   "completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """.formatted(radius, width, sweep, segments, widthSegments, taperStart, taperEnd, thickness)).getAsJsonObject();
    }

    private static JsonObject repeatedBlades(int count) {
        var json = bladeDocument(1, 1, 32, 4, 0, 0, .2, 180);
        var template = json.getAsJsonArray("components").get(0).getAsJsonObject();
        var components = new JsonArray();
        var ids = new JsonArray();
        for (int i = 0; i < count; i++) {
            var component = template.deepCopy();
            component.addProperty("id", "blade_" + i);
            components.add(component);
            ids.add("blade_" + i);
        }
        json.add("components", components);
        json.getAsJsonObject("composition").getAsJsonArray("phases").get(0).getAsJsonObject().add("components", ids);
        return json;
    }

    private static Points submitRow(Points out, BasicGeometryRenderer renderer, VdfInstance effect, int row,
                                    Vec3 camera, boolean wire) {
        effect.sampleComponent(row, 1);
        var component = effect.definition().components().get(effect.current.ids[row]);
        var shape = (Model.ArcBladeGeometry) effect.definition().geometries().get(component.geometry()).spec();
        double[] matrix = new double[9];
        TransformAssembler.into(effect.sample, effect.pose.basis,
                effect.core().orientationSpace(component) != Model.Space.WORLD, matrix);
        effect.transformAttachmentBasis(matrix, 1);
        renderer.submitTextured(out, shape, 0, effect.sample, matrix, camera, new Matrix4f(), 8, 4, wire);
        return out;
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
        int uvs;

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
    }
}
