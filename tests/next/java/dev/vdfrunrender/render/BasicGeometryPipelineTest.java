package dev.vdfrunrender.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.VdfLoader;
import dev.vdfrunrender.runtime.FlightDocuments;
import dev.vdfrunrender.runtime.TransformAssembler;
import dev.vdfrunrender.runtime.VdfDefinitionRegistry;
import dev.vdfrunrender.runtime.VdfInstance;
import dev.vdfrunrender.runtime.VdfMeshDebugOverlay;
import dev.vdfrunrender.runtime.VdfRuntimeManager;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** CPU admission-to-submission checks; no Minecraft client, GL context or timing. */
class BasicGeometryPipelineTest {
    private static final String[] SHAPES = {
            "\"kind\":\"PYRAMID\",\"base_size\":2,\"height\":2",
            "\"kind\":\"CONE\",\"radius\":1,\"height\":2,\"facets\":24",
            "\"kind\":\"ANNULUS\",\"inner_radius\":0.4,\"outer_radius\":2,\"plane\":\"XY\"",
            "\"kind\":\"ARC_BLADE\",\"centerline_radius\":1.5,\"width\":0.5,"
                    + "\"arc_angle_degrees\":180,\"arc_segments\":8,\"width_segments\":1,"
                    + "\"thickness\":0.2,\"taper_start\":0,\"taper_end\":0,\"plane\":\"XY\"",
            "\"kind\":\"RING_SHELL\",\"centerline_radius\":1.5,\"width\":0.5,\"height\":0.3,"
                    + "\"topology\":\"DOME\",\"closed_bottom\":true,\"ring_segments\":16,"
                    + "\"profile_segments\":4,\"plane\":\"XY\""
    };
    // Independent authored fixture counts, rather than assertions between two cost getters.
    private static final int[] COLOR_VERTICES = {20, 192, 128, 136, 320};

    @Test
    void registryManagerAndRecordingSubmissionAgreeAcrossBlendsFractionsAndExpiry() {
        int originalMode = VdfMeshDebugOverlay.getGlobalMode();
        VdfMeshDebugOverlay.setGlobalMode(VdfMeshDebugOverlay.OFF);
        try {
            for (int shape = 0; shape < SHAPES.length; shape++) {
                for (String blend : new String[]{"OPAQUE", "ALPHA", "ADDITIVE"}) {
                    var id = ResourceLocation.parse("p2:shape_" + shape + "_" + blend.toLowerCase());
                    var snapshot = VdfDefinitionRegistry.parse(Map.of(id, document(id.toString(), SHAPES[shape], blend, 0.3)), 1);
                    assertTrue(snapshot.errors().isEmpty(), snapshot.errors().toString());
                    var manager = new VdfRuntimeManager(4, 8192);
                    try {
                        var effect = manager.playDefinition(snapshot.definitions().get(id),
                                new Vec3(0, 0, -8), new Vec3(0, 0, 1), Map.of(), 499);
                        for (int tick = 0; tick < 5; tick++) manager.tick(0.05);
                        assertEquals(1, manager.activeCount());
                        var renderer = new BasicGeometryRenderer();
                        for (float fraction : new float[]{0, 0.5f, 1}) {
                            effect.prepareRender(fraction);
                            String checkpoint = effect.core().exportCheckpointJson();
                            var bounds = new RenderBounds();
                            bounds.sample(effect, fraction);
                            assertFalse(bounds.isUnknown(), "accepted shape " + shape + " needs known bounds");
                            var visibility = new RenderVisibility();
                            var selected = visibility.select(manager.active(), Vec3.ZERO, fraction, frustum(60));
                            assertEquals(1, selected.size());
                            var quality = new RenderQuality();
                            quality.prepare(selected, Vec3.ZERO, fraction, null, 0, 1);
                            var points = submit(effect, quality, renderer, fraction, Vec3.ZERO, false);
                            assertEquals(COLOR_VERTICES[shape], points.values.size());
                            assertEquals(points.values.size(), quality.stats().reservedVertices());
                            assertEquals(blend.equals("OPAQUE") ? 0 : points.values.size(), quality.stats().reservedTransparent());
                            assertEnclosed(bounds, points, Vec3.ZERO);
                            assertEquals(checkpoint, effect.core().exportCheckpointJson(), "presentation cannot advance Core");
                        }
                        manager.tick(0.1);
                        assertEquals(0, manager.activeCount(), "expired effect must leave its manager");
                        var empty = new RenderQuality();
                        empty.prepare(manager.active(), Vec3.ZERO, 1, null, 0, 1);
                        assertEquals(0, empty.stats().reservedVertices());
                        assertTrue(new RenderVisibility().select(manager.active(), Vec3.ZERO, 1, frustum(60)).isEmpty());
                    } finally { manager.stopAll(); }
                }
            }
        } finally { VdfMeshDebugOverlay.setGlobalMode(originalMode); }
    }

    @Test
    void newShapesCullOutOfRangeAndOutOfFrustumButRetainIntersectingBounds() {
        for (String shape : SHAPES) {
            var manager = new VdfRuntimeManager(8, 8192);
            try {
                var near = play(manager, shape, new Vec3(0, 0, -8));
                var far = play(manager, shape, new Vec3(0, 0, -256));
                var side = play(manager, shape, new Vec3(60, 0, -8));
                var edge = play(manager, shape, new Vec3(3.1, 0, -8));
                manager.tick(0.05);
                for (var effect : manager.active()) effect.prepareRender(1);
                var visibility = new RenderVisibility();
                assertTrue(visibility.select(List.of(far), Vec3.ZERO, 1, null).isEmpty(), shape + " must range-cull");
                assertEquals(1, visibility.stats().distance());
                assertTrue(visibility.select(List.of(side), Vec3.ZERO, 1, frustum(25)).isEmpty(), shape + " must frustum-cull");
                assertEquals(1, visibility.stats().frustum());
                assertEquals(1, visibility.select(List.of(near), Vec3.ZERO, 1, frustum(25)).size());
                assertEquals(1, visibility.select(List.of(edge), Vec3.ZERO, 1, frustum(25)).size(),
                        "conservative bounds intersect the view even if the center is outside");
            } finally { manager.stopAll(); }
        }
    }

    @Test
    void distanceLodChangesSelectableDetailAndReservesTheActualEmission() {
        int originalMode = VdfMeshDebugOverlay.getGlobalMode();
        VdfMeshDebugOverlay.setGlobalMode(VdfMeshDebugOverlay.OFF);
        var manager = new VdfRuntimeManager(8, 8192);
        try {
            for (int shape : new int[]{1, 2}) {
                var effect = play(manager, SHAPES[shape], Vec3.ZERO);
                manager.tick(0.05);
                effect.prepareRender(1);
                String checkpoint = effect.core().exportCheckpointJson();
                var near = new RenderQuality();
                near.prepare(List.of(effect), new Vec3(0, 0, 4), 1, null, 0, 1);
                var far = new RenderQuality();
                far.prepare(List.of(effect), new Vec3(0, 0, 100), 1, null, 0, 1);
                assertTrue(far.facets(effect, 0, 32) < near.facets(effect, 0, 32), "known bounds allow distant LOD");
                var renderer = new BasicGeometryRenderer();
                assertEquals(COLOR_VERTICES[shape], submit(effect, near, renderer, 1, new Vec3(0, 0, 4), false).values.size());
                var points = submit(effect, far, renderer, 1, new Vec3(0, 0, 100), false);
                assertFalse(points.values.isEmpty());
                assertTrue(points.values.size() < COLOR_VERTICES[shape]);
                assertEquals(points.values.size(), far.stats().reservedVertices());
                assertEquals(checkpoint, effect.core().exportCheckpointJson());
            }
        } finally { manager.stopAll(); VdfMeshDebugOverlay.setGlobalMode(originalMode); }
    }

    @Test
    void fixedArcAndShellKeepAuthoredTopologyAtDistance() {
        int originalMode = VdfMeshDebugOverlay.getGlobalMode();
        VdfMeshDebugOverlay.setGlobalMode(VdfMeshDebugOverlay.OFF);
        var manager = new VdfRuntimeManager(4, 8192);
        try {
            for (int shape : new int[]{3, 4}) {
                var effect = play(manager, SHAPES[shape], Vec3.ZERO);
                manager.tick(0.05);
                effect.prepareRender(1);
                var quality = new RenderQuality();
                quality.prepare(List.of(effect), new Vec3(0, 0, 100), 1, null, 0, 1);
                assertEquals(0, quality.facets(effect, 0, -1));
                var points = submit(effect, quality, new BasicGeometryRenderer(), 1, Vec3.ZERO, false);
                assertEquals(COLOR_VERTICES[shape], points.values.size());
                assertEquals(points.values.size(), quality.stats().reservedVertices());
            }
        } finally { manager.stopAll(); VdfMeshDebugOverlay.setGlobalMode(originalMode); }
    }

    @Test
    void wireAndCacheFullFallbackMatchAdmissionAndFloatVertices() {
        int originalMode = VdfMeshDebugOverlay.getGlobalMode();
        var manager = new VdfRuntimeManager(8, 8192);
        try {
            for (int shape = 0; shape < SHAPES.length; shape++) {
                var effect = play(manager, SHAPES[shape], Vec3.ZERO);
                manager.tick(0.05);
                effect.prepareRender(1);
                VdfMeshDebugOverlay.setGlobalMode(VdfMeshDebugOverlay.WIREFRAME);
                var quality = new RenderQuality();
                quality.prepare(List.of(effect), new Vec3(0, 0, 4), 1, null, 0, 1);
                var cached = submit(effect, quality, new BasicGeometryRenderer(), 1, Vec3.ZERO, true);
                var fallback = submit(effect, quality, new BasicGeometryRenderer(new ParametricBasicMeshCache(0, 0)), 1, Vec3.ZERO, true);
                assertEquals(COLOR_VERTICES[shape] * 2, cached.values.size());
                assertEquals(cached.values.size(), quality.stats().reservedVertices());
                assertEquals(cached.values.size(), fallback.values.size());
                for (int v = 0; v < cached.values.size(); v++) {
                    for (int axis = 0; axis < 3; axis++) {
                        assertEquals(Float.floatToRawIntBits(cached.values.get(v)[axis]),
                                Float.floatToRawIntBits(fallback.values.get(v)[axis]));
                    }
                }
            }
        } finally { manager.stopAll(); VdfMeshDebugOverlay.setGlobalMode(originalMode); }
    }

    @Test
    void oversizedFixedTopologyIsRejectedWithoutConsumingTheSmallShapesBudget() {
        int originalMode = VdfMeshDebugOverlay.getGlobalMode();
        VdfMeshDebugOverlay.setGlobalMode(VdfMeshDebugOverlay.OFF);
        var manager = new VdfRuntimeManager(4, 8192);
        try {
            var large = play(manager, SHAPES[4].replace("\"ring_segments\":16", "\"ring_segments\":64")
                    .replace("\"profile_segments\":4", "\"profile_segments\":24"), Vec3.ZERO);
            var small = play(manager, SHAPES[0], Vec3.ZERO);
            manager.tick(0.05);
            for (var e : manager.active()) e.prepareRender(1);
            var quality = new RenderQuality();
            quality.budgets(4096, 4096);
            quality.prepare(manager.active(), new Vec3(0, 0, 4), 1, null, 0, 1);
            assertFalse(quality.component(large, 0));
            assertTrue(quality.component(small, 0));
            var rejected = submit(large, quality, new BasicGeometryRenderer(), 1, Vec3.ZERO, false);
            assertTrue(rejected.values.isEmpty(), "submission follows admission; no partial mesh");
            var accepted = submit(small, quality, new BasicGeometryRenderer(), 1, Vec3.ZERO, false);
            assertEquals(20, accepted.values.size());
            assertEquals(20, quality.stats().reservedVertices());
        } finally { manager.stopAll(); VdfMeshDebugOverlay.setGlobalMode(originalMode); }
    }

    @Test
    void evaluatedAnnulusCanCollapseToZeroWhileBoundsAndSubmissionRemainFinite() {
        int originalMode = VdfMeshDebugOverlay.getGlobalMode();
        VdfMeshDebugOverlay.setGlobalMode(VdfMeshDebugOverlay.OFF);
        String shape = "\"kind\":\"ANNULUS\",\"inner_radius\":0,"
                + "\"outer_radius\":{\"max\":[0,{\"sub\":[1,{\"time\":\"EFFECT_TIME\"}]}]},\"plane\":\"XY\"";
        var manager = new VdfRuntimeManager(4, 8192);
        try {
            var effect = play(manager, shape, new Vec3(0, 0, -8));
            manager.tick(0.05);
            effect.prepareRender(0);
            effect.sampleComponent(0, 0);
            assertEquals(1, effect.sample.geomParam1, 1e-12, "program maximum at previous time zero");
            for (int tick = 0; tick < 21; tick++) manager.tick(0.05);
            effect.prepareRender(1);
            effect.sampleComponent(0, 1);
            assertEquals(0, effect.sample.geomParam0, 0);
            assertEquals(0, effect.sample.geomParam1, 0, "program reaches its valid zero minimum");
            String checkpoint = effect.core().exportCheckpointJson();
            var bounds = new RenderBounds();
            bounds.sample(effect, 1);
            assertFalse(bounds.isUnknown());
            assertFalse(bounds.isEmpty(), "zero-radius geometry is a finite point, distinct from zero component scale");
            var quality = new RenderQuality();
            quality.prepare(manager.active(), Vec3.ZERO, 1, null, 0, 1);
            var points = submit(effect, quality, new BasicGeometryRenderer(), 1, Vec3.ZERO, false);
            assertEquals(128, points.values.size(), "topology count does not depend on sampled radius");
            assertEquals(128, quality.stats().reservedVertices());
            for (float[] point : points.values) assertArrayEquals(new float[]{0, 0, -8}, point, 0);
            assertEnclosed(bounds, points, Vec3.ZERO);
            assertEquals(checkpoint, effect.core().exportCheckpointJson());
        } finally { manager.stopAll(); VdfMeshDebugOverlay.setGlobalMode(originalMode); }
    }

    @Test
    void unsupportedGeometryRetainsConservativeUnknownBoundsFallback() {
        String spline = "\"kind\":\"SPLINE_MESH\",\"control_points\":[[0,0,0],[0,1,0]],"
                + "\"section\":\"CIRCLE\",\"width\":0.2,\"depth\":0.2,\"subdivisions\":8";
        // The unsupported direct utility fixture is intentional: manager must reject this kind.
        var effect = new VdfInstance(FlightDocuments.load(document("p2:unknown", spline, "OPAQUE", 10)),
                Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 499);
        try {
            effect.tick(0.05);
            effect.prepareRender(1);
            var bounds = new RenderBounds();
            bounds.sample(effect, 1);
            assertTrue(bounds.isUnknown());
            assertEquals(1, new RenderVisibility().select(List.of(effect), new Vec3(0, 0, 1000), 1, null).size());
        } finally { effect.stop(); }
    }

    private static VdfInstance play(VdfRuntimeManager manager, String shape, Vec3 origin) {
        return manager.playDefinition(VdfLoader.load(document("p2:pipeline", shape, "OPAQUE", 10)),
                origin, new Vec3(0, 0, 1), Map.of(), 499);
    }

    private static String document(String id, String shape, String blend, double lifetime) {
        return """
                {"vdf_version":1,"id":"%s","parameters":{},"paths":[],
                 "geometries":[{"id":"g",%s}],
                 "materials":[{"id":"m","color":[0.4,0.8,0.6,1],"blend":"%s","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"c","role":"CORE","geometry":"g","material":"m",
                   "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":%s},"drivers":[]}],
                 "composition":{"initial_phase":"p","phases":[{"id":"p","components":["c"],
                   "completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """.formatted(id, shape, blend, lifetime);
    }

    private static Frustum frustum(float degrees) {
        var result = new Frustum(new Matrix4f(), new Matrix4f().setPerspective((float) Math.toRadians(degrees), 1.5f, 0.05f, 1024));
        result.prepare(0, 0, 0);
        return result;
    }

    private static Points submit(VdfInstance effect, RenderQuality quality, BasicGeometryRenderer renderer,
                                 float fraction, Vec3 camera, boolean wire) {
        var out = new Points();
        if (!quality.component(effect, 0)) return out;
        effect.sampleComponent(0, fraction);
        var component = effect.definition().components().get(effect.current.ids[0]);
        var shape = effect.definition().geometries().get(component.geometry()).spec();
        var sample = effect.sample;
        double[] matrix = new double[9];
        TransformAssembler.into(sample, effect.pose.basis, effect.core().orientationSpace(component) != Model.Space.WORLD, matrix);
        effect.transformAttachmentBasis(matrix, fraction);
        if (shape instanceof Model.PyramidGeometry || shape instanceof Model.ConeGeometry) {
            float[] mesh = shape instanceof Model.ConeGeometry cone
                    ? BasicMeshes.cone(quality.facets(effect, 0, cone.facets())) : BasicMeshes.pyramid();
            BasicRenderBackend.submitGeometry(out, mesh, matrix, sample.scaleX * sample.geomParam0,
                    sample.scaleY * sample.geomParam1, sample.scaleZ * sample.geomParam0, sample, camera, new Matrix4f(), wire);
        } else {
            renderer.submit(out, shape, quality.facets(effect, 0, 32), sample, matrix, camera, new Matrix4f(), wire);
        }
        return out;
    }

    private static void assertEnclosed(RenderBounds bounds, Points points, Vec3 camera) {
        for (float[] p : points.values) {
            double x = p[0] + camera.x, y = p[1] + camera.y, z = p[2] + camera.z;
            assertTrue(x >= bounds.minX() - 1e-5 && x <= bounds.maxX() + 1e-5
                    && y >= bounds.minY() - 1e-5 && y <= bounds.maxY() + 1e-5
                    && z >= bounds.minZ() - 1e-5 && z <= bounds.maxZ() + 1e-5);
        }
    }

    private static final class Points implements VertexConsumer {
        final List<float[]> values = new ArrayList<>();
        @Override public VertexConsumer addVertex(float x, float y, float z) {
            assertTrue(Float.isFinite(x) && Float.isFinite(y) && Float.isFinite(z));
            values.add(new float[]{x, y, z});
            return this;
        }
        @Override public VertexConsumer setColor(float r, float g, float b, float a) { return this; }
        @Override public VertexConsumer setColor(int r, int g, int b, int a) { return this; }
        @Override public VertexConsumer setUv(float u, float v) { return this; }
        @Override public VertexConsumer setUv1(int u, int v) { return this; }
        @Override public VertexConsumer setUv2(int u, int v) { return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
    }
}
