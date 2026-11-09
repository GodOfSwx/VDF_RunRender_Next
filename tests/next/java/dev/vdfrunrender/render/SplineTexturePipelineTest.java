package dev.vdfrunrender.render;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.VdfLoader;
import dev.vdfrunrender.runtime.TransformAssembler;
import dev.vdfrunrender.runtime.VdfDefinitionRegistry;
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
 * C4.2a Phase V: real PNG manager instances through the production SPLINE_MESH
 * normalize/inset path. Base fixture two points (0,0,0)-(0,2,0), subdivisions
 * 2, sides 4, capped: 3 rings, 64 fill / 128 wire vertices.
 */
class SplineTexturePipelineTest {
    private static final int FILL = 64, WIRE = 128;
    private static final double[] POSE_Z_90 = {0, 1, 0, -1, 0, 0, 0, 0, 1};

    @Test void samePlanAdmissionsAndTexturedSubmitParityAtNearAndFarForFillAndWire() {
        int saved = VdfMeshDebugOverlay.getGlobalMode();
        var manager = new VdfRuntimeManager(8, 8192);
        try {
            var effect = play(manager, splineDocument(twoPoints(), 4, true, null));
            manager.tick(.05);
            effect.prepareRender(1);
            var renderer = new SplineMeshRenderer();
            var quality = new RenderQuality();
            quality.bindSplineCountProvider(renderer.countProvider());
            for (boolean wire : new boolean[]{false, true}) {
                VdfMeshDebugOverlay.setGlobalMode(wire ? VdfMeshDebugOverlay.WIREFRAME : VdfMeshDebugOverlay.OFF);
                int expected = wire ? WIRE : FILL;
                for (Vec3 camera : new Vec3[]{new Vec3(0, 0, 8), new Vec3(0, 0, 96)}) {
                    effect.sampleComponent(0, 1); // prepareRender alone does not sample
                    renderer.prepare(effect, 0, effect.sample);
                    quality.prepare(manager.active(), camera, 1, null, 0, 1);
                    assertTrue(quality.component(effect, 0), "spline row admitted at " + camera);
                    assertEquals(0, quality.facets(effect, 0, 0), "fixture keeps authored detail 0");
                    var out = new Recorder();
                    submit(renderer, out, effect, camera, wire);
                    assertEquals(expected, out.vertices, "same plan count at " + camera);
                    assertEquals(expected, quality.stats().reservedVertices(), "reservation equals emitted count");
                    assertEquals(wire ? 0 : expected, out.uvs);
                    assertEquals(wire ? 0 : expected, out.uv2);
                    if (!wire) for (float[] uv : out.uvValues)
                        assertTrue(uv[0] >= 0 && uv[0] <= 1 && uv[1] >= 0 && uv[1] <= 1);
                }
            }
        } finally { VdfMeshDebugOverlay.setGlobalMode(saved); manager.stopAll(); }
    }

    @Test void budgetPressureAdmitsWholeClosedSplineRowsFromOneOriginalPlan() {
        int saved = VdfMeshDebugOverlay.getGlobalMode();
        var manager = new VdfRuntimeManager(8, 8192);
        try {
            var effect = play(manager, repeated(document(TWO_POINTS, 16, 16, true), 4));
            manager.tick(.05);
            effect.prepareRender(1);
            var renderer = new SplineMeshRenderer();
            var quality = new RenderQuality();
            quality.bindSplineCountProvider(renderer.countProvider());
            quality.budgets(4096, 4096);
            for (boolean wire : new boolean[]{false, true}) {
                VdfMeshDebugOverlay.setGlobalMode(wire ? VdfMeshDebugOverlay.WIREFRAME : VdfMeshDebugOverlay.OFF);
                long perRow = wire ? 2304 : 1152; // 1024 body + 128 cap
                int expectedAdmitted = wire ? 1 : 3;
                assertTrue(4 * perRow > 4096, "four rows must exceed the budget before prepare");
                quality.prepare(manager.active(), Vec3.ZERO, 1, null, 0, 1);
                var out = new Recorder();
                int admitted = 0;
                for (int row = 0; row < effect.current.count; row++) {
                    if (!quality.component(effect, row)) continue;
                    admitted++;
                    long before = out.vertices;
                    submit(renderer, out, effect, Vec3.ZERO, wire, row);
                    assertEquals(perRow, out.vertices - before, "admitted row emits its fixed demand");
                }
                assertEquals(expectedAdmitted, admitted);
                assertEquals(4 - admitted, quality.stats().droppedCommands());
                assertEquals(out.vertices, quality.stats().reservedVertices());
                assertTrue(out.vertices <= 4096);
            }
        } finally { VdfMeshDebugOverlay.setGlobalMode(saved); manager.stopAll(); }
    }

    @Test void oversizedSplineIsRejectedWholeWithinTheAdmissionCeiling() {
        int saved = VdfMeshDebugOverlay.getGlobalMode();
        var manager = new VdfRuntimeManager(4, 8192);
        try {
            // 2 points x subdiv 32 -> 33 rings; sides 64 -> 32*64*4=8192 body + 512 caps.
            var json = document(TWO_POINTS, 64, 32, true);
            var definition = VdfLoader.load(json.toString());
            VdfDefinitionRegistry.validate(definition);
            var geometry = assertInstanceOf(Model.SplineMeshGeometry.class,
                    definition.geometries().get("g").spec());
            assertEquals(2, geometry.controlPoints().size());
            assertEquals(32, geometry.subdivisions());
            assertEquals(64, geometry.sectionSides());
            var effect = play(manager, json);
            manager.tick(.05);
            effect.prepareRender(1);
            var renderer = new SplineMeshRenderer();
            assertEquals(33, renderer.templateFor(geometry).ringCount(), "uniform sampling: (2-1)*32+1");
            assertEquals(8704L, renderer.countFor(geometry), "8192 body + 512 cap");
            assertEquals(8704L, renderer.colorVertices(geometry));
            assertTrue(17408L > 4096 && 8704L < 65_536L, "whole demand 8704 fill / 17408 wire");

            var quality = new RenderQuality();
            quality.bindSplineCountProvider(renderer.countProvider());
            quality.budgets(4096, 4096);
            for (boolean wire : new boolean[]{false, true}) {
                VdfMeshDebugOverlay.setGlobalMode(wire ? VdfMeshDebugOverlay.WIREFRAME : VdfMeshDebugOverlay.OFF);
                effect.sampleComponent(0, 1);
                renderer.prepare(effect, 0, effect.sample); // actual PNG row prepared before quality
                quality.prepare(manager.active(), Vec3.ZERO, 1, null, 0, 1);
                assertFalse(quality.component(effect, 0), "oversized row rejected whole: " + wire);
                assertEquals(0, quality.stats().reservedVertices(), "nothing reserved: " + wire);
                assertEquals(1, quality.stats().droppedCommands());
                var out = new Recorder();
                if (quality.component(effect, 0)) submit(renderer, out, effect, Vec3.ZERO, wire);
                assertEquals(0, out.vertices, "rejected rows never reach submit: " + wire);
            }
        } finally { VdfMeshDebugOverlay.setGlobalMode(saved); manager.stopAll(); }
    }

    @Test void dynamicCoreMidpointDrivesNormalizedVWhileBoundsAndCheckpointStayExact() {
        int saved = VdfMeshDebugOverlay.getGlobalMode();
        VdfMeshDebugOverlay.setGlobalMode(VdfMeshDebugOverlay.OFF);
        var manager = new VdfRuntimeManager(4, 8192);
        try {
            var origin = new Vec3(30_000_000.25, 64, 30_000_000.5);
            var camera = new Vec3(30_000_000, 63, 30_000_000);
            var effect = play(manager, dynamicDocument(), origin);
            System.arraycopy(POSE_Z_90, 0, effect.pose.basis, 0, 9);
            manager.tick(.05);
            effect.prepareRender(1);
            var renderer = new SplineMeshRenderer();
            var bounds = new RenderBounds();
            assertTrue(bounds.isUnknown() || bounds.isEmpty(), "unbound bounds are not an enclosure");
            bounds.attachSplineRenderer(renderer);
            effect.sampleComponent(0, 1);
            assertEquals(1.0, effect.sample.splineControlPoints[4], 0, "mid defaults to 1");
            renderer.prepare(effect, 0, effect.sample);
            var before = new Recorder();
            submit(renderer, before, effect, camera, false);
            assertEquals(96, before.vertices, "3 points x subdiv 2 -> 5 rings: 64 body + 32 caps");
            // Ring 2 sits at t=.5 (the authored middle point): V=1/3, so the
            // 8x4 inset is .125+(1/3)*.75. Vertex 36 = ring 2, side 1, corner 0.
            assertEquals(.375f, before.uvValues.get(36)[1], 1e-6);
            assertEquals(.28125f, before.uvValues.get(36)[0], 1e-6);
            var checkpoint = effect.core().checkpoint();

            effect.updateParameters(Map.of("mid", 2.0));
            manager.tick(.05);
            effect.prepareRender(1);
            effect.sampleComponent(0, 1);
            assertEquals(2.0, effect.sample.splineControlPoints[4], 1e-9);
            renderer.prepare(effect, 0, effect.sample);
            var changed = new Recorder();
            submit(renderer, changed, effect, camera, false);
            // Ring 2 is the authored middle control point: mid 2 makes the first
            // span longer, so arc-length V at ring 2 is 2/3 (inset .625).
            assertEquals(.625f, changed.uvValues.get(36)[1], 1e-6, "mid 2 -> arc-length V 2/3");
            assertNotEquals(rawPositions(before), rawPositions(changed), "real geometry moved");

            bounds.sample(effect, 1);
            assertFalse(bounds.isUnknown());
            assertFalse(bounds.isEmpty());
            for (float[] p : changed.positions) {
                double x = p[0] + camera.x, y = p[1] + camera.y, z = p[2] + camera.z;
                assertTrue(x >= bounds.minX() - 1e-4 && x <= bounds.maxX() + 1e-4, "x inside bounds");
                assertTrue(y >= bounds.minY() - 1e-4 && y <= bounds.maxY() + 1e-4, "y inside bounds");
                assertTrue(z >= bounds.minZ() - 1e-4 && z <= bounds.maxZ() + 1e-4, "z inside bounds");
            }

            effect.restore(checkpoint);
            effect.prepareRender(1);
            effect.sampleComponent(0, 1);
            renderer.prepare(effect, 0, effect.sample);
            var restored = new Recorder();
            submit(renderer, restored, effect, camera, false);
            assertEquals(rawPositions(before), rawPositions(restored), "restore reproduces positions");
            assertEquals(rawUvs(before), rawUvs(restored), "restore reproduces normalized UV bits");
        } finally { VdfMeshDebugOverlay.setGlobalMode(saved); manager.stopAll(); }
    }

    @Test void twoEffectsKeepIndependentUvsAndRendererResetIsPerRow() {
        int saved = VdfMeshDebugOverlay.getGlobalMode();
        VdfMeshDebugOverlay.setGlobalMode(VdfMeshDebugOverlay.OFF);
        var manager = new VdfRuntimeManager(8, 8192);
        try {
            var definition = VdfLoader.load(dynamicDocument().toString());
            var camera = Vec3.ZERO;
            var a = manager.playDefinition(definition, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 499);
            var b = manager.playDefinition(definition, new Vec3(10, 0, 0), new Vec3(0, 0, 1), Map.of(), 499);
            a.updateParameters(Map.of("mid", 1.0));
            b.updateParameters(Map.of("mid", 2.0));
            for (int i = 0; i < 5; i++) manager.tick(.05);
            a.prepareRender(1); b.prepareRender(1);
            var renderer = new SplineMeshRenderer();
            a.sampleComponent(0, 1); renderer.prepare(a, 0, a.sample);
            var ca = new Recorder(); submit(renderer, ca, a, camera, false);
            var ua = rawUvs(ca);
            b.sampleComponent(0, 1); renderer.prepare(b, 0, b.sample);
            var cb = new Recorder(); submit(renderer, cb, b, camera, false);
            assertNotEquals(rawUvs(ca), rawUvs(cb), "each row has independent normalized UVs");
            var againA = new Recorder(); submit(renderer, againA, a, camera, false);
            assertEquals(ua, rawUvs(againA), "preparing B must not disturb A");
            assertEquals(1, renderer.templateBuilds(), "same immutable geometry pins one template");

            // Submit insets are not baked: 8x4 and 16x8 differ in the emitted UVs only.
            var wide = new Recorder();
            a.sampleComponent(0, 1);
            renderer.submitTextured(wide, a, 0, a.sample, IDENTITY, camera, new Matrix4f(), 16, 8, false);
            assertNotEquals(ca.uvValues.get(1)[0], wide.uvValues.get(1)[0], "inset follows image width");
            assertEquals(.265625f, wide.uvValues.get(1)[0], 1e-6);

            renderer.clear();
            // Reprepare B AFTER clear but BEFORE releasing A, so a release-all
            // bug cannot be hidden by a later B prepare.
            b.sampleComponent(0, 1); renderer.prepare(b, 0, b.sample);
            var bGeometry = splineGeometry(b);
            assertTrue(renderer.hasPrepared(b, 0, bGeometry), "B prepared after clear");
            int bDeforms = renderer.deformCount(b, 0, bGeometry);
            renderer.releaseInstance(a);
            // Inspect B immediately: no prepare/submit may run before these checks.
            assertFalse(renderer.hasPrepared(a, 0, splineGeometry(a)), "releasing A drops only A");
            assertTrue(renderer.hasPrepared(b, 0, bGeometry), "releasing A must not drop B");
            assertEquals(bDeforms, renderer.deformCount(b, 0, bGeometry), "B state untouched by A release");
            var cbAfter = new Recorder();
            submit(renderer, cbAfter, b, camera, false);
            assertEquals(rawUvs(cb), rawUvs(cbAfter), "B output unchanged after releasing A");
        } finally { VdfMeshDebugOverlay.setGlobalMode(saved); manager.stopAll(); }
    }

    @Test void warmedPreparedSubmitAndChangedDeformAllocateNothing() {
        var bean = ManagementFactory.getThreadMXBean();
        Assumptions.assumeTrue(bean instanceof com.sun.management.ThreadMXBean);
        var memory = (com.sun.management.ThreadMXBean) bean;
        Assumptions.assumeTrue(memory.isThreadAllocatedMemorySupported());
        if (!memory.isThreadAllocatedMemoryEnabled()) memory.setThreadAllocatedMemoryEnabled(true);

        var manager = new VdfRuntimeManager(4, 8192);
        try {
            var effect = manager.playDefinition(VdfLoader.load(dynamicDocument().toString()),
                    Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 499);
            manager.tick(.05);
            effect.prepareRender(1);
            effect.sampleComponent(0, 1);
            var renderer = new SplineMeshRenderer();
            renderer.prepare(effect, 0, effect.sample);
            var geometry = splineGeometry(effect);
            int vertexCount = renderer.templateFor(geometry).vertexCount();
            var fill = new Counting();
            var wire = new Counting();
            var cam = Vec3.ZERO;
            var view = new Matrix4f();
            for (int i = 0; i < 20_000; i++) {
                renderer.prepare(effect, 0, effect.sample);
                renderer.submitTextured(fill, effect, 0, effect.sample, IDENTITY, cam, view, 8, 4, false);
                renderer.submitTextured(wire, effect, 0, effect.sample, IDENTITY, cam, view, 8, 4, true);
            }
            long thread = Thread.currentThread().threadId();
            long before = memory.getThreadAllocatedBytes(thread);
            long fill0 = fill.vertices, uv0 = fill.uvs, lm0 = fill.uv2, wire0 = wire.vertices;
            for (int i = 0; i < 1_000; i++) {
                renderer.prepare(effect, 0, effect.sample);
                renderer.submitTextured(fill, effect, 0, effect.sample, IDENTITY, cam, view, 8, 4, false);
                renderer.submitTextured(wire, effect, 0, effect.sample, IDENTITY, cam, view, 8, 4, true);
            }
            long allocated = memory.getThreadAllocatedBytes(thread) - before;
            assertEquals(1_000L * vertexCount, fill.vertices - fill0);
            assertEquals(1_000L * vertexCount, fill.uvs - uv0);
            assertEquals(1_000L * vertexCount, fill.uv2 - lm0);
            assertEquals(1_000L * vertexCount * 2, wire.vertices - wire0);
            assertEquals(0, allocated, "warmed prepared row and submit must not allocate");

            // Changed prepare: only the caller-owned render sample changes, so the
            // real Core UV writer branch runs once per call and allocates nothing.
            // Measurement scope: this final prepared fixture warms the same changed
            // branch for 20k iterations before the 1k measurement. The earlier
            // full-gate 72-byte failure has no established cause; this test claims
            // only this fixture's steady state, not a general JIT/lazy explanation.
            for (int i = 0; i < 20_000; i++) {
                effect.sample.splineControlPoints[4] = (i & 1) == 0 ? 1.5 : 2.0;
                renderer.prepare(effect, 0, effect.sample);
            }
            int deforms0 = renderer.deformCount(effect, 0, geometry);
            before = memory.getThreadAllocatedBytes(thread);
            for (int i = 0; i < 1_000; i++) {
                effect.sample.splineControlPoints[4] = (i & 1) == 0 ? 1.5 : 2.0;
                renderer.prepare(effect, 0, effect.sample);
            }
            allocated = memory.getThreadAllocatedBytes(thread) - before;
            assertEquals(deforms0 + 1_000, renderer.deformCount(effect, 0, geometry),
                    "each changed sample must deform and rewrite Core UVs");
            assertEquals(0, allocated, "changed deform path must not allocate");
        } finally { manager.stopAll(); }
    }

    private static final double[] IDENTITY = {1, 0, 0, 0, 1, 0, 0, 0, 1};
    private static final String TWO_POINTS = "[[0,0,0],[0,2,0]]";

    private static VdfInstance play(VdfRuntimeManager manager, JsonObject document) {
        return play(manager, document, Vec3.ZERO);
    }

    private static VdfInstance play(VdfRuntimeManager manager, JsonObject document, Vec3 origin) {
        VdfDefinitionRegistry.validate(VdfLoader.load(document.toString()));
        return manager.playDefinition(VdfLoader.load(document.toString()), origin,
                new Vec3(0, 0, 1), Map.of(), 499);
    }

    private static void submit(SplineMeshRenderer renderer, Recorder out, VdfInstance effect,
                               Vec3 camera, boolean wire) {
        submit(renderer, out, effect, camera, wire, 0);
    }

    private static void submit(SplineMeshRenderer renderer, Recorder out, VdfInstance effect,
                               Vec3 camera, boolean wire, int row) {
        effect.sampleComponent(row, 1);
        var component = effect.definition().components().get(effect.current.ids[row]);
        double[] matrix = new double[9];
        TransformAssembler.into(effect.sample, effect.pose.basis,
                effect.core().orientationSpace(component) != Model.Space.WORLD, matrix);
        effect.transformAttachmentBasis(matrix, 1);
        renderer.prepare(effect, row, effect.sample);
        renderer.submitTextured(out, effect, row, effect.sample, matrix, camera, new Matrix4f(),
                8, 4, wire);
    }

    private static Model.SplineMeshGeometry splineGeometry(VdfInstance effect) {
        var component = effect.definition().components().get(effect.current.ids[0]);
        return (Model.SplineMeshGeometry) effect.definition().geometries().get(component.geometry()).spec();
    }

    private static String twoPoints() { return TWO_POINTS; }

    private static JsonObject dynamicDocument() {
        return document("[[0,0,0],{\"vec3\":[0,{\"parameter\":\"mid\"},0]},[0,3,0]]", 4, 2, true)
                .getAsJsonObject();
    }

    private static JsonObject splineDocument(String points, int sides, boolean capped, String ignored) {
        return document(points, sides, 2, capped);
    }

    private static JsonObject document(String points, int sides, int subdivisions, boolean capped) {
        var json = JsonParser.parseString("""
                {"vdf_version":1,"id":"test:spline_texture_pipeline","parameters":{},"paths":[],
                 "geometries":[{"id":"g","kind":"SPLINE_MESH","control_points":%s,
                   "section":"CIRCLE","section_sides":%d,"width":1.0,"depth":1.0,
                   "subdivisions":%d,"capped":%s}],
                 "materials":[{"id":"surface","texture":"vdfrunrender:textures/vfx/orb_surface.png",
                   "color":[1,1,1,1],"blend":"OPAQUE","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"body","role":"CORE","geometry":"g","material":"surface",
                   "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":20},"drivers":[]}],
                 "composition":{"initial_phase":"p","phases":[{"id":"p","components":["body"],
                   "completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """.formatted(points, sides, subdivisions, capped)).getAsJsonObject();
        if (points.contains("parameter")) {
            json.add("parameters", JsonParser.parseString(
                    "{\"mid\":{\"default\":1.0,\"min\":0.5,\"max\":2.5,\"mutability\":\"RUNTIME\"}}"));
            var component = json.getAsJsonArray("components").get(0).getAsJsonObject();
            component.add("orientation_frame", JsonParser.parseString("{\"space\":\"LOCAL\"}"));
            component.add("drivers", JsonParser.parseString("""
                    [{"property":"transform.scale","clock":"ELEMENT_AGE","interpolation":"LINEAR",
                      "keys":[{"time":0,"value":[2,3,0.5]},{"time":20,"value":[2,3,0.5]}]}]
                    """));
        }
        return json;
    }

    private static JsonObject repeated(JsonObject json, int count) {
        var template = json.getAsJsonArray("components").get(0).getAsJsonObject();
        var components = new com.google.gson.JsonArray();
        var ids = new com.google.gson.JsonArray();
        for (int i = 0; i < count; i++) {
            var component = template.deepCopy();
            component.addProperty("id", "body_" + i);
            components.add(component);
            ids.add("body_" + i);
        }
        json.add("components", components);
        json.getAsJsonObject("composition").getAsJsonArray("phases").get(0).getAsJsonObject()
                .add("components", ids);
        return json;
    }

    private static List<Integer> rawPositions(Recorder out) {
        var values = new ArrayList<Integer>(out.positions.size() * 3);
        for (float[] p : out.positions)
            for (float value : p) values.add(Float.floatToRawIntBits(value));
        return values;
    }

    private static List<Integer> rawUvs(Recorder out) {
        var values = new ArrayList<Integer>(out.uvValues.size() * 2);
        for (float[] uv : out.uvValues)
            for (float value : uv) values.add(Float.floatToRawIntBits(value));
        return values;
    }

    private static class Counting implements VertexConsumer {
        long vertices, uvs, uv2;
        @Override public VertexConsumer addVertex(float x, float y, float z) { vertices++; return this; }
        @Override public VertexConsumer setColor(float r, float g, float b, float a) { return this; }
        @Override public VertexConsumer setColor(int r, int g, int b, int a) { return this; }
        @Override public VertexConsumer setUv(float u, float v) { uvs++; return this; }
        @Override public VertexConsumer setUv1(int u, int v) { return this; }
        @Override public VertexConsumer setUv2(int u, int v) { uv2++; return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
    }

    private static final class Recorder extends Counting {
        final List<float[]> positions = new ArrayList<>(), uvValues = new ArrayList<>();
        @Override public VertexConsumer addVertex(float x, float y, float z) {
            super.addVertex(x, y, z);
            positions.add(new float[]{x, y, z});
            return this;
        }
        @Override public VertexConsumer setUv(float u, float v) {
            super.setUv(u, v);
            uvValues.add(new float[]{u, v});
            return this;
        }
    }
}
