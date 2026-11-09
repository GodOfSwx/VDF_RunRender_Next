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
 * Real manager -> Core sampling -> RenderQuality plan -> production textured RING_SHELL submission.
 * The authored DOME/TORUS topology is fixed, so the plan always keeps detail 0 and never reduces
 * one dimension. All counts are hand-derived from ring_segments, profile_segments and the cap flag.
 */
class RingShellTexturePipelineTest {
    private static final double[] POSE_QUARTER_TURN = {0,1,0, -1,0,0, 0,0,1};
    private static final int DOME_OPEN_FILL = 1024, DOME_OPEN_WIRE = 2048;
    private static final int DOME_CLOSED_FILL = 1152, DOME_CLOSED_WIRE = 2304;
    private static final int TORUS_FILL = 1024, TORUS_WIRE = 2048;

    @Test void fixedAuthoredTopologyReservesAndEmitsExactlyAtNearAndFarForFillAndWire() {
        int saved = VdfMeshDebugOverlay.getGlobalMode();
        var manager = new VdfRuntimeManager(8, 8192);
        try {
            for (boolean wire : new boolean[]{false, true}) {
                VdfMeshDebugOverlay.setGlobalMode(wire ? VdfMeshDebugOverlay.WIREFRAME : VdfMeshDebugOverlay.OFF);
                assertEquals(DOME_OPEN_FILL / 4, quads("DOME", false), "DOME S32 P8 = 256 body quads");
                assertEquals(DOME_CLOSED_FILL / 4, quads("DOME", true), "closed DOME adds 32 cap quads");
                assertEquals(TORUS_FILL / 4, quads("TORUS", false), "TORUS S32 P8 = 256 quads");
                assertRow(manager, "DOME", false, wire, wire ? DOME_OPEN_WIRE : DOME_OPEN_FILL);
                assertRow(manager, "DOME", true, wire, wire ? DOME_CLOSED_WIRE : DOME_CLOSED_FILL);
                assertRow(manager, "TORUS", false, wire, wire ? TORUS_WIRE : TORUS_FILL);
            }
        } finally { VdfMeshDebugOverlay.setGlobalMode(saved); manager.stopAll(); }
    }

    private static void assertRow(VdfRuntimeManager manager, String topology, boolean closedBottom, boolean wire,
                                  int expected) {
        var effect = play(manager, shellDocument(topology, closedBottom, 32, 8));
        manager.tick(.05);
        effect.prepareRender(1);
        for (Vec3 camera : new Vec3[]{new Vec3(0, 0, 8), new Vec3(0, 0, 96)}) {
            var quality = new RenderQuality();
            quality.prepare(List.of(effect), camera, 1, null, 0, 1);
            assertTrue(quality.component(effect, 0));
            assertEquals(0, quality.facets(effect, 0, 0), "fixed 2D topology keeps detail 0 at any distance");
            var out = submitRow(new Points(), new BasicGeometryRenderer(), effect, 0, camera, wire);
            assertEquals(expected, out.vertices, topology + " literal 4Q fill / 8Q wire at near and far");
            assertEquals(out.vertices, quality.stats().reservedVertices(), "same-plan reservation");
            assertEquals(wire ? 0 : out.vertices, out.uvs, "wire emits no texture coordinates");
            if (wire) assertEquals(0, out.uv2);
        }
    }

    @Test void budgetPressureAdmitsWholeClosedDomeRowsAndRejectsTheRest() {
        int saved = VdfMeshDebugOverlay.getGlobalMode();
        var manager = new VdfRuntimeManager(8192, 8192);
        try {
            var effect = play(manager, repeatedShells("DOME", true, 32, 8, 4));
            manager.tick(.05);
            effect.prepareRender(1);
            for (boolean wire : new boolean[]{false, true}) {
                VdfMeshDebugOverlay.setGlobalMode(wire ? VdfMeshDebugOverlay.WIREFRAME : VdfMeshDebugOverlay.OFF);
                long perRow = wire ? DOME_CLOSED_WIRE : DOME_CLOSED_FILL;
                int expectedAdmitted = wire ? 1 : 3;
                assertTrue(4 * perRow > 4096, "four authored closed DOME rows must exceed the budget before prepare");
                var quality = new RenderQuality();
                quality.budgets(4096, 4096);
                quality.prepare(manager.active(), Vec3.ZERO, 1, null, 0, 1); // ONE prepare only
                var out = new Points();
                var renderer = new BasicGeometryRenderer();
                int admitted = 0;
                for (int row = 0; row < effect.current.count; row++) {
                    // The backend gates admission BEFORE the geometry helper; mirror that order.
                    if (!quality.component(effect, row)) continue;
                    admitted++;
                    long before = out.vertices;
                    submitRow(out, renderer, effect, row, Vec3.ZERO, wire);
                    assertEquals(perRow, out.vertices - before, "admitted row emits exactly its fixed demand");
                }
                assertEquals(expectedAdmitted, admitted, "fixed-cost admission count under 4096");
                assertEquals(4 - admitted, quality.stats().droppedCommands(), "exact dropped count");
                assertEquals(out.vertices, quality.stats().reservedVertices(), "sum equals the untouched plan");
                assertTrue(out.vertices <= 4096);
            }
        } finally { VdfMeshDebugOverlay.setGlobalMode(saved); manager.stopAll(); }
    }

    @Test void oversizedClosedDomeIsRejectedWholeWithNoFacetReductionOrPartialDraw() {
        int saved = VdfMeshDebugOverlay.getGlobalMode();
        var manager = new VdfRuntimeManager(4, 8192);
        try {
            var effect = play(manager, shellDocument("DOME", true, 128, 32));
            manager.tick(.05);
            effect.prepareRender(1);
            var shape = (Model.RingShellGeometry) effect.definition().geometries().get("shell").spec();
            assertEquals(128, shape.ringSegments());
            assertEquals(32, shape.profileSegments());
            long quads = 128L * (32 + 1); // 4224
            assertTrue(quads * 4 > 4096, "authored fill demand 16896 must exceed the budget");
            assertTrue(quads * 8 > 4096, "authored wire demand 33792 must exceed the budget");
            for (boolean wire : new boolean[]{false, true}) {
                VdfMeshDebugOverlay.setGlobalMode(wire ? VdfMeshDebugOverlay.WIREFRAME : VdfMeshDebugOverlay.OFF);
                var quality = new RenderQuality();
                quality.budgets(4096, 4096);
                quality.prepare(manager.active(), Vec3.ZERO, 1, null, 0, 1);
                assertFalse(quality.component(effect, 0), "fixed oversized component is rejected whole");
                assertEquals(0, quality.facets(effect, 0, 0), "no invented 1D LOD reduction");
                assertEquals(0, quality.stats().reservedVertices());
                assertEquals(1, quality.stats().droppedCommands());
                var out = new Points();
                // Mirror the backend: a rejected row is skipped BEFORE the helper.
                if (quality.component(effect, 0))
                    submitRow(out, new BasicGeometryRenderer(), effect, 0, Vec3.ZERO, wire);
                assertEquals(0, out.vertices, "rejected rows never reach the helper");
            }
        } finally { VdfMeshDebugOverlay.setGlobalMode(saved); manager.stopAll(); }
    }

    @Test void runtimeRadiusWidthChangesStayWithinActualBoundsAndRestoreRebuildsPositionsAndUvs() {
        int saved = VdfMeshDebugOverlay.getGlobalMode();
        VdfMeshDebugOverlay.setGlobalMode(VdfMeshDebugOverlay.OFF);
        var manager = new VdfRuntimeManager(4, 8192);
        try {
            var json = shellDocument("DOME", true, 32, 8);
            json.add("parameters", JsonParser.parseString("""
                    {"r":{"default":1,"min":0.05,"max":4,"mutability":"RUNTIME"},
                     "w":{"default":0.6,"min":0.01,"max":4,"mutability":"RUNTIME"}}
                    """));
            var geometry = json.getAsJsonArray("geometries").get(0).getAsJsonObject();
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
            effect.sampleComponent(0, 1); // real sample state, never overwritten by the test
            assertEquals(1, effect.sample.geomParam0, 1e-9, "sample radius comes from the real sample");
            assertEquals(.6, effect.sample.geomParam1, 1e-9, "sample width comes from the real sample");
            // Literal world extents for this authored fixture (r1 w.6 h.6, XY, POSE_QUARTER_TURN,
            // scale +2/+3/.5): radial envelope r+w/2=1.3 sweeps the full ring, so local x,y are
            // +/-1.3 and axial is [0,.6]. worldX = -3*y, worldY = 2*x, worldZ = .5*axial.
            var initialBounds = new RenderBounds();
            initialBounds.sample(effect, 1);
            assertEquals(30_000_000.25 - 3.9, initialBounds.minX(), 1e-4);
            assertEquals(30_000_000.25 + 3.9, initialBounds.maxX(), 1e-4);
            assertEquals(64 - 2.6, initialBounds.minY(), 1e-4);
            assertEquals(64 + 2.6, initialBounds.maxY(), 1e-4);
            assertEquals(30_000_000.5 - .3, initialBounds.minZ(), 1e-4, "DOME conservative symmetric axial box/padding");
            assertEquals(30_000_000.5 + .3, initialBounds.maxZ(), 1e-4, "DOME rises by the authored height");
            var initial = submitRow(new Points(), new BasicGeometryRenderer(), effect, 0, camera, false);
            assertEquals(DOME_CLOSED_FILL, initial.vertices);
            assertWithinBounds(effect, initial, camera);

            effect.updateParameters(Map.of("r", 1.4, "w", .9));
            var changed = submitRow(new Points(), new BasicGeometryRenderer(), effect, 0, camera, false);
            assertEquals(1.4, effect.sample.geomParam0, 1e-9, "runtime radius is sampled");
            assertEquals(.9, effect.sample.geomParam1, 1e-9, "runtime width is sampled");
            assertEquals(initial.vertices, changed.vertices, "fixed topology keeps the same count");
            assertNotEquals(raw(initial), raw(changed), "radius/width change moves positions and UVs");
            assertWithinBounds(effect, changed, camera);

            for (int tick = 0; tick < 80; tick++) manager.tick(.05);
            effect.prepareRender(1);
            var advanced = submitRow(new Points(), new BasicGeometryRenderer(), effect, 0, camera, false);
            assertNotEquals(raw(changed), raw(advanced), "the time-varying rotation moved the geometry");
            assertWithinBounds(effect, advanced, camera);

            effect.restore(checkpoint);
            effect.prepareRender(1);
            var restored = submitRow(new Points(), new BasicGeometryRenderer(), effect, 0, camera, false);
            assertEquals(1, effect.sample.geomParam0, 1e-9, "restore returns the saved radius");
            assertEquals(.6, effect.sample.geomParam1, 1e-9, "restore returns the saved width");
            double restoredMinZ = Double.POSITIVE_INFINITY, restoredMaxZ = Double.NEGATIVE_INFINITY;
            for (float[] p : restored.positions) {
                restoredMinZ = Math.min(restoredMinZ, p[2] + camera.z);
                restoredMaxZ = Math.max(restoredMaxZ, p[2] + camera.z);
            }
            assertEquals(.3, restoredMaxZ - restoredMinZ, 1e-5,
                    "restored DOME still rises .5*height=.3 along world Z");
            assertEquals(raw(initial), raw(restored), "restore reproduces exact saved positions AND UV bits");
            assertWithinBounds(effect, restored, camera);
        } finally { VdfMeshDebugOverlay.setGlobalMode(saved); manager.stopAll(); }
    }

    @Test void torusHalfHeightIsBoundedWhileTheHollowCenterStaysOpen() {
        int saved = VdfMeshDebugOverlay.getGlobalMode();
        VdfMeshDebugOverlay.setGlobalMode(VdfMeshDebugOverlay.OFF);
        var manager = new VdfRuntimeManager(4, 8192);
        try {
            var effect = play(manager, shellDocument("TORUS", false, 32, 8));
            manager.tick(.05);
            effect.prepareRender(1);
            // Literal topographic extents at the origin with identity pose: on XY the axial (height)
            // axis is world Z, so TORUS spans +/- height/2 = +/- .3 and the radial hollow spans
            // local r-w/2=.7 .. r+w/2=1.3 in world X/Y.
            var bounds = new RenderBounds();
            bounds.sample(effect, 1);
            assertEquals(-.3, bounds.minZ(), 1e-4, "TORUS lower half-height");
            assertEquals(.3, bounds.maxZ(), 1e-4, "TORUS upper half-height");
            assertEquals(-1.3, bounds.minY(), 1e-4, "conservative radial envelope bound");
            assertEquals(1.3, bounds.maxY(), 1e-4, "conservative radial envelope bound");
            var camera = new Vec3(0, 0, 8);
            var out = submitRow(new Points(), new BasicGeometryRenderer(), effect, 0, camera, false);
            assertEquals(TORUS_FILL, out.vertices);
            assertWithinBounds(effect, out, camera);
            double minRadial = Double.POSITIVE_INFINITY, maxRadial = Double.NEGATIVE_INFINITY;
            for (float[] p : out.positions) {
                double radial = Math.hypot(p[0], p[1]);
                minRadial = Math.min(minRadial, radial);
                maxRadial = Math.max(maxRadial, radial);
            }
            assertEquals(.7, minRadial, 1e-5, "authored r1 w.6 leaves an actual hollow center at inner .7");
            assertEquals(1.3, maxRadial, 1e-5, "outer envelope r1 + w.6/2");
        } finally { VdfMeshDebugOverlay.setGlobalMode(saved); manager.stopAll(); }
    }

    @Test void warmedTexturedSubmissionAllocatesNoHeapForSmallFixedDomeAndTorus() {
        var bean = ManagementFactory.getThreadMXBean();
        Assumptions.assumeTrue(bean instanceof com.sun.management.ThreadMXBean);
        var memory = (com.sun.management.ThreadMXBean) bean;
        Assumptions.assumeTrue(memory.isThreadAllocatedMemorySupported());
        if (!memory.isThreadAllocatedMemoryEnabled()) memory.setThreadAllocatedMemoryEnabled(true);
        // Small fixed S8 P4 fixtures measure the EXACT same helper loop without huge triangulations:
        // closed DOME Q=8*(4+1)=40 => 160/320; TORUS Q=8*4=32 => 128/256.
        var dome = new Model.RingShellGeometry(1, .6, .6, Model.RingShellTopology.DOME, true,
                8, 4, Model.GeometryPlane.XY);
        var torus = new Model.RingShellGeometry(1, .6, .6, Model.RingShellTopology.TORUS, false,
                8, 4, Model.GeometryPlane.XY);
        var sample = new CoreFrameInterpolator.ComponentSample();
        sample.geomParam0 = 1;
        sample.geomParam1 = .6;
        sample.scaleX = sample.scaleY = sample.scaleZ = sample.opacity = 1;
        double[] matrix = {1,0,0, 0,1,0, 0,0,1};
        var view = new Matrix4f();
        long thread = Thread.currentThread().threadId();
        for (var shape : new Model.RingShellGeometry[]{dome, torus}) {
            int quads = shape.topology() == Model.RingShellTopology.DOME ? 8 * (4 + 1) : 8 * 4;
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
                    if (!wire) assertEquals(counter.vertices, counter.uvs, "fill emits one UV per vertex");
                    assertEquals(0, allocated, "warmed helper/cache lookup must not allocate");
                }
            }
        }
    }

    private static int quads(String topology, boolean closedBottom) {
        var shape = new Model.RingShellGeometry(1, .6, .6, Model.RingShellTopology.valueOf(topology),
                closedBottom, 32, 8, Model.GeometryPlane.XY);
        return (int) (BasicGeometryTopology.vertexCount(shape, 0, false) / 4);
    }

    private static VdfInstance play(VdfRuntimeManager manager, JsonObject document) {
        return manager.playDefinition(VdfLoader.load(document.toString()), Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 499);
    }

    private static JsonObject shellDocument(String topology, boolean closedBottom, int rings, int profiles) {
        return JsonParser.parseString("""
                {"vdf_version":1,"id":"vdfrunrender:test/ring_shell_pipeline","parameters":{},"paths":[],
                 "geometries":[{"id":"shell","kind":"RING_SHELL","centerline_radius":1.0,"width":0.6,
                   "height":0.6,"topology":"%s","closed_bottom":%s,"ring_segments":%s,
                   "profile_segments":%s,"plane":"XY"}],
                 "materials":[{"id":"surface","texture":"vdfrunrender:textures/vfx/orb_surface.png",
                   "color":[1,1,1,1],"blend":"OPAQUE","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"body","role":"CORE","geometry":"shell","material":"surface",
                   "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":20},"drivers":[]}],
                 "composition":{"initial_phase":"show","phases":[{"id":"show","components":["body"],
                   "completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """.formatted(topology, closedBottom, rings, profiles)).getAsJsonObject();
    }

    private static JsonObject repeatedShells(String topology, boolean closedBottom, int rings, int profiles,
                                             int count) {
        var json = shellDocument(topology, closedBottom, rings, profiles);
        var template = json.getAsJsonArray("components").get(0).getAsJsonObject();
        var components = new JsonArray();
        var ids = new JsonArray();
        for (int i = 0; i < count; i++) {
            var component = template.deepCopy();
            component.addProperty("id", "shell_" + i);
            components.add(component);
            ids.add("shell_" + i);
        }
        json.add("components", components);
        json.getAsJsonObject("composition").getAsJsonArray("phases").get(0).getAsJsonObject().add("components", ids);
        return json;
    }

    private static Points submitRow(Points out, BasicGeometryRenderer renderer, VdfInstance effect, int row,
                                    Vec3 camera, boolean wire) {
        effect.sampleComponent(row, 1);
        var component = effect.definition().components().get(effect.current.ids[row]);
        var shape = (Model.RingShellGeometry) effect.definition().geometries().get(component.geometry()).spec();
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
            assertTrue(x >= bounds.minX() - 1e-4 && x <= bounds.maxX() + 1e-4, "x within bounds");
            assertTrue(y >= bounds.minY() - 1e-4 && y <= bounds.maxY() + 1e-4, "y within bounds");
            assertTrue(z >= bounds.minZ() - 1e-4 && z <= bounds.maxZ() + 1e-4, "z within bounds");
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
        long vertices, uvs, uv2;

        @Override public VertexConsumer addVertex(float x, float y, float z) { vertices++; return this; }
        @Override public VertexConsumer setColor(float r, float g, float b, float a) { return this; }
        @Override public VertexConsumer setColor(int r, int g, int b, int a) { return this; }
        @Override public VertexConsumer setUv(float u, float v) { uvs++; return this; }
        @Override public VertexConsumer setUv1(int u, int v) { return this; }
        @Override public VertexConsumer setUv2(int u, int v) { uv2++; return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
    }

    private static final class Points extends Counter {
        final List<float[]> positions = new ArrayList<>();
        final List<float[]> uvValues = new ArrayList<>();
        int uv2Count;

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
        @Override public VertexConsumer setUv2(int u, int v) { uv2Count++; return this; }
    }
}
