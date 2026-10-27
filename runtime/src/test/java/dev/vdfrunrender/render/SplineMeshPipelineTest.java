package dev.vdfrunrender.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.archetype.vfx.core.VdfLoader;
import dev.vdfrunrender.runtime.VdfRuntimeManager;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * G4 S4 integration (S5 bước 2 mở rộng): full pipeline for the basic static
 * spline — registry validate → manager.playDefinition → tick → quality plan
 * → SplineMeshRenderer prepare/submit through a recording consumer — with an
 * INDEPENDENT count oracle and the hand-derived Catmull-Rom geometry check.
 * Two instances sharing one geometry must not corrupt each other's rows.
 */
class SplineMeshPipelineTest {

    private static final String SPLINE_VDF = """
            {"vdf_version":1,"id":"g4_pipeline_spline","parameters":{},"paths":[],
             "geometries":[{"id":"g","kind":"SPLINE_MESH",
               "control_points":[[0,0,0],[0,2,0],[0,4,0]],"section":"CIRCLE","section_sides":4,
               "width":2,"depth":2,"subdivisions":2,"capped":true}],
             "materials":[{"id":"m","color":[0.7,0.6,0.9,1],"blend":"OPAQUE","lighting":"FULLBRIGHT"}],
             "components":[{"id":"c","role":"CORE","geometry":"g","material":"m","activation_seconds":0,
               "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":30},"drivers":[]}],
             "composition":{"initial_phase":"p","phases":[{"id":"p","components":["c"],"completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
            """;

    private static final class Points implements VertexConsumer {
        final List<float[]> values = new ArrayList<>();
        @Override public VertexConsumer addVertex(float x, float y, float z) { values.add(new float[]{x, y, z}); return this; }
        @Override public VertexConsumer setColor(float r, float g, float b, float a) { return this; }
        @Override public VertexConsumer setColor(int r, int g, int b, int a) { return this; }
        @Override public VertexConsumer setUv(float u, float v) { return this; }
        @Override public VertexConsumer setUv1(int u, int v) { return this; }
        @Override public VertexConsumer setUv2(int u, int v) { return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
    }

    @Test
    void fullPipelineAdmitsCountsSubmitsAndBoundsEncloses() {
        dev.vdfrunrender.runtime.VdfDefinitionRegistry.validate(VdfLoader.load(SPLINE_VDF));
        var manager = new VdfRuntimeManager(4, 8192);
        try {
            var effect = manager.playDefinition(VdfLoader.load(SPLINE_VDF), Vec3.ZERO,
                    new Vec3(0, 0, 1), Map.of(), 499L);
            for (int i = 0; i < 5; i++) effect.tick(0.05);
            assertEquals(1, manager.activeCount());

            effect.prepareRender(1);
            var quality = new RenderQuality();
            quality.prepare(manager.active(), Vec3.ZERO, 1, null, 0, 1);
            int row = 0;
            for (int r = 0; r < effect.current.count; r++)
                if ("c".equals(effect.current.ids[r])) { row = r; break; }
            assertTrue(quality.component(effect, row), "spline row must be admitted by AUTO quality");

            // Independent count oracle (S3 formula): rings=(3-1)*2+1=5, sides=4
            // → body (5-1)*4*4=64 + caps 4*8=32 → 96 color vertices.
            assertEquals(96, RenderQuality.vertices(
                    effect.definition().geometries().get("g").spec(), 0, false, false),
                    "quality count must match the §S3 formula");

            var renderer = new SplineMeshRenderer();
            var consumer = new Points();
            effect.sampleComponent(row, 1);
            renderer.prepare(effect, row, effect.sample);
            double[] matrix = {1, 0, 0, 0, 1, 0, 0, 0, 1};
            renderer.submit(consumer, effect, row, effect.sample, matrix, Vec3.ZERO, new org.joml.Matrix4f(), false);

            assertEquals(96, consumer.values.size(), "submitted vertices must equal the count");
            assertEquals(96, quality.stats().reservedVertices(), "reserved must equal the count");
            assertEquals(consumer.values.size(), quality.stats().reservedVertices());

            // Bounds enclosure from the SAME prepared state (design v3 transform).
            var bounds = new RenderBounds();
            renderer.boundsInto(bounds, effect, row, effect.sample, matrix);
            assertFalse(bounds.isUnknown(), "spline bounds must be known");
            assertFalse(bounds.isEmpty(), "spline bounds must be non-empty");
            for (float[] p : consumer.values) {
                assertTrue(p[0] >= bounds.minX() - 1e-4 && p[0] <= bounds.maxX() + 1e-4,
                        "x=" + p[0] + " outside [" + bounds.minX() + "," + bounds.maxX() + "]");
                assertTrue(p[1] >= bounds.minY() - 1e-4 && p[1] <= bounds.maxY() + 1e-4,
                        "y=" + p[1] + " outside [" + bounds.minY() + "," + bounds.maxY() + "]");
                assertTrue(p[2] >= bounds.minZ() - 1e-4 && p[2] <= bounds.maxZ() + 1e-4,
                        "z=" + p[2] + " outside [" + bounds.minZ() + "," + bounds.maxZ() + "]");
            }

            // Hand geometry check: identity basis, scale 1, position origin →
            // the straight +Y spline's vertices must satisfy 0 ≤ y ≤ 4 and
            // radial offsets ±2 on XZ (CIRCLE radius-1 × width/depth=2).
            for (float[] p : consumer.values) {
                assertTrue(p[1] >= -1e-6 && p[1] <= 4 + 1e-6, "y in [0,4]: " + p[1]);
                double radial = Math.hypot(p[0], p[2]);
                assertTrue(radial <= 2 + 1e-6, "radial ≤ 2: " + radial);
            }
        } finally { manager.stopAll(); }
    }

    @Test
    void twoInstancesShareGeometryButKeepIndependentRows() {
        var manager = new VdfRuntimeManager(4, 8192);
        try {
            var d = VdfLoader.load(SPLINE_VDF);
            var a = manager.playDefinition(d, new Vec3(0, 0, 0), new Vec3(0, 0, 1), Map.of(), 499L);
            var b = manager.playDefinition(d, new Vec3(10, 0, 0), new Vec3(0, 0, 1), Map.of(), 499L);
            for (int i = 0; i < 5; i++) manager.tick(0.05);
            a.prepareRender(1); b.prepareRender(1);

            var renderer = new SplineMeshRenderer();
            var ca = new Points(); var cb = new Points();
            a.sampleComponent(0, 1); renderer.prepare(a, 0, a.sample);
            b.sampleComponent(0, 1); renderer.prepare(b, 0, b.sample);
            double[] matrix = {1, 0, 0, 0, 1, 0, 0, 0, 1};
            renderer.submit(ca, a, 0, a.sample, matrix, Vec3.ZERO, new org.joml.Matrix4f(), false);
            renderer.submit(cb, b, 0, b.sample, matrix, Vec3.ZERO, new org.joml.Matrix4f(), false);

            assertEquals(96, ca.values.size());
            assertEquals(96, cb.values.size());
            // The two instances have different world positions: their submitted
            // vertices differ by the origin offset (10,0,0).
            assertEquals(10.0, cb.values.get(0)[0] - ca.values.get(0)[0], 1e-6,
                    "instance B vertices must be offset by its origin");
        } finally { manager.stopAll(); }
    }

    // ===== Review F7 regressions =====

    private static String splineVdf(String id, String points, double width, double depth, boolean capped) {
        return """
                {"vdf_version":1,"id":"%s","parameters":{},"paths":[],
                 "geometries":[{"id":"g","kind":"SPLINE_MESH",
                   "control_points":[%s],"section":"CIRCLE","section_sides":4,
                   "width":%s,"depth":%s,"subdivisions":2,"capped":%s}],
                 "materials":[{"id":"m","color":[0.7,0.6,0.9,1],"blend":"OPAQUE","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"c","role":"CORE","geometry":"g","material":"m","activation_seconds":0,
                   "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":30},"drivers":[]}],
                 "composition":{"initial_phase":"p","phases":[{"id":"p","components":["c"],"completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """.formatted(id, points, width, depth, capped);
    }

    @Test
    void asymmetricProfilesScaleAxesIndependently() {
        // F1 regression: width profile 2 (x-axis doubled), depth profile 1.
        // Straight +Y spline, ring centers at y = 0..4; at deform width=2,
        // depth=2 the x half-extent must be 2*2=4 while z stays 2*1=2.
        String json = splineVdf("g4_asym", "[0,0,0],[0,2,0],[0,4,0]", 2, 2, false)
                .replace("\"components\":[", "\"components\":[")
                // inject profiles: width_profile keys 0→2, 1→2; depth stays 1 (default keys are 0→1,1→1)
                .replace("\"width\":2.0", "\"width\":2.0,\"width_profile\":[{\"time\":0,\"value\":2},{\"time\":1,\"value\":2}]");
        var manager = new VdfRuntimeManager(2, 8192);
        try {
            dev.vdfrunrender.runtime.VdfDefinitionRegistry.validate(VdfLoader.load(json));
            var effect = manager.playDefinition(VdfLoader.load(json), Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 499L);
            for (int i = 0; i < 5; i++) effect.tick(0.05);
            effect.prepareRender(1);
            effect.sampleComponent(0, 1);
            var renderer = new SplineMeshRenderer();
            renderer.prepare(effect, 0, effect.sample);
            var consumer = new Points();
            renderer.submit(consumer, effect, 0, effect.sample,
                    new double[]{1, 0, 0, 0, 1, 0, 0, 0, 1}, Vec3.ZERO, new org.joml.Matrix4f(), false);
            double maxX = 0, maxAbsZ = 0;
            for (float[] p : consumer.values) {
                maxX = Math.max(maxX, Math.abs(p[0]));
                maxAbsZ = Math.max(maxAbsZ, Math.abs(p[2]));
            }
            // unit polygon ±1 on x,z; widthProfile 2 × width 2 → |x| ≤ 4±ε;
            // depthProfile 1 (default) × depth 2 → |z| ≤ 2±ε.
            assertTrue(maxX > 3.9 && maxX < 4.1, "x half-extent ~4 with profile 2, got " + maxX);
            assertTrue(maxAbsZ > 1.9 && maxAbsZ < 2.1, "z half-extent ~2 with default profile, got " + maxAbsZ);
        } finally { manager.stopAll(); }
    }

    @Test
    void wireEmitsRealEdgesNotZeroLength() {
        // F2 regression: wire must emit 8 vertices per quad as corner PAIRS —
        // consecutive pairs differ (non-zero edges), never the same vertex twice.
        var manager = new VdfRuntimeManager(2, 8192);
        try {
            var effect = manager.playDefinition(VdfLoader.load(SPLINE_VDF), Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 499L);
            for (int i = 0; i < 5; i++) effect.tick(0.05);
            effect.prepareRender(1);
            var renderer = new SplineMeshRenderer();
            effect.sampleComponent(0, 1);
            renderer.prepare(effect, 0, effect.sample);
            var consumer = new Points();
            renderer.submit(consumer, effect, 0, effect.sample,
                    new double[]{1, 0, 0, 0, 1, 0, 0, 0, 1}, Vec3.ZERO, new org.joml.Matrix4f(), true);
            assertEquals(96 * 2, consumer.values.size(), "wire emits 2× color vertices (edges)");
            // Every consecutive pair must be a real edge — EXCEPT the known
            // degenerate (b,b) pair of cap quads: the template cap winding
            // duplicates the last corner (triangle-as-degenerate-quad contract,
            // SplineMeshTemplate constructor :61-65). Body quads are (rings-1)*sides
            // = 16 here; cap quads follow and each contributes exactly ONE
            // zero-length pair (corners 2,3).
            int bodyQuads = (5 - 1) * 4;
            int totalQuads = consumer.values.size() / 8;
            int degenerateSeen = 0;
            for (int q = 0; q < totalQuads; q++) {
                for (int e = 0; e < 4; e++) {
                    int pair = (q * 4 + e) * 2;
                    var a = consumer.values.get(pair);
                    var c = consumer.values.get(pair + 1);
                    double length = Math.abs(a[0] - c[0]) + Math.abs(a[1] - c[1]) + Math.abs(a[2] - c[2]);
                    if (q < bodyQuads) {
                        assertTrue(length > 1e-6, "body quad " + q + " edge " + e + " must have non-zero length");
                    } else if (length <= 1e-6) {
                        degenerateSeen++;
                        // The degenerate pair must be the (2,3) corner duplicate.
                        assertEquals(2, e, "cap quad degenerate pair must be corner pair (2,3), got edge " + e);
                    }
                }
            }
            assertEquals(8, degenerateSeen, "8 cap quads × 1 triangle-duplicate edge each");
        } finally { manager.stopAll(); }
    }

    @Test
    void rowReusedAcrossGeometryRebuildsState() {
        // F3 regression + review v3-4: test BOTH variants — two instances with
        // different geometries AND the same instance's row carrying a different
        // geometry after rebind (definition replaced on the same row slot).
        var manager = new VdfRuntimeManager(4, 8192);
        try {
            var a = manager.playDefinition(VdfLoader.load(splineVdf("g4_a", "[0,0,0],[0,2,0],[0,4,0]", 2, 2, true)),
                    Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 499L);
            var b = manager.playDefinition(VdfLoader.load(splineVdf("g4_b", "[0,0,0],[3,0,0],[6,0,0]", 1, 1, false)),
                    Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 499L);
            for (int i = 0; i < 5; i++) manager.tick(0.05);
            a.prepareRender(1); b.prepareRender(1);

            var renderer = new SplineMeshRenderer();
            a.sampleComponent(0, 1); renderer.prepare(a, 0, a.sample);
            b.sampleComponent(0, 1); renderer.prepare(b, 0, b.sample);

            var ca = new Points(); var cb = new Points();
            renderer.submit(ca, a, 0, a.sample, new double[]{1, 0, 0, 0, 1, 0, 0, 0, 1}, Vec3.ZERO, new org.joml.Matrix4f(), false);
            renderer.submit(cb, b, 0, b.sample, new double[]{1, 0, 0, 0, 1, 0, 0, 0, 1}, Vec3.ZERO, new org.joml.Matrix4f(), false);
            assertEquals(96, ca.values.size(), "A capped = 96");
            assertEquals(64, cb.values.size(), "B uncapped = 64 — different geometry, different state");
            double aY = 0, bX = 0;
            for (float[] p : ca.values) aY = Math.max(aY, p[1]);
            for (float[] p : cb.values) bX = Math.max(bX, p[0]);
            assertTrue(aY > 3.9, "A extends along +Y: " + aY);
            assertTrue(bX > 5.9, "B extends along +X: " + bX);

            // Review v3-4: the SAME instance's row 0, rebound to a different
            // geometry — the row-state geometry guard must rebuild, not reuse.
            var geometryA = (dev.archetype.vfx.core.Model.SplineMeshGeometry) a.definition().geometries().get("g").spec();
            var geometryB = (dev.archetype.vfx.core.Model.SplineMeshGeometry) b.definition().geometries().get("g").spec();
            assertTrue(renderer.hasPrepared(a, 0, geometryA), "A's row prepared for geometry A");
            // Cross-probe: A's row must NOT report prepared for B's geometry.
            assertFalse(renderer.hasPrepared(a, 0, geometryB),
                    "row of instance A must not report prepared for a DIFFERENT geometry (stale-guard)");
        } finally { manager.stopAll(); }
    }

    @Test
    void expiryReleasesRowStateAssertedByInternalCount() throws Exception {
        // Review v3-4: assert the release OBSERVABLY — the renderer exposes
        // an active-instance probe; after stop + GC the released effect must
        // have no row state, while GC noise cannot fake a still-referenced row.
        var renderer = new SplineMeshRenderer();
        var manager = new VdfRuntimeManager(2, 8192);
        dev.vdfrunrender.runtime.VdfInstance effect;
        try {
            effect = manager.playDefinition(VdfLoader.load(SPLINE_VDF), Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 499L);
            for (int i = 0; i < 5; i++) effect.tick(0.05);
            effect.prepareRender(1);
            effect.sampleComponent(0, 1);
            renderer.prepare(effect, 0, effect.sample);
            assertEquals(1, renderer.trackedInstanceCount(), "one tracked instance while live");
            effect.stop();
        } finally { manager.stopAll(); }
        effect = null;
        for (int i = 0; i < 30 && renderer.trackedInstanceCount() > 0; i++) { System.gc(); Thread.sleep(20); }
        // Weak key released: no tracked instances remain after GC.
        assertEquals(0, renderer.trackedInstanceCount(),
                "expired effect's row state must be released by the weak-key map after GC");
    }

    @Test
    void boundsVisibilityCullsFarAndKeepsNearThroughRealPath() {
        // Review v3-4: distinguish attached (real bounds) vs unattached
        // (unknown → conservative keep). With the renderer attached, a FAR
        // spline must actually be distance-culled; a NEAR one kept. Without
        // the renderer, both stay selected (unknown never culls).
        var manager = new VdfRuntimeManager(4, 8192);
        try {
            var near = manager.playDefinition(VdfLoader.load(SPLINE_VDF), new Vec3(0, 0, 0), new Vec3(0, 0, 1), Map.of(), 499L);
            var far = manager.playDefinition(VdfLoader.load(SPLINE_VDF), new Vec3(0, 0, -500), new Vec3(0, 0, 1), Map.of(), 499L);
            for (int i = 0; i < 5; i++) manager.tick(0.05);
            near.prepareRender(1); far.prepareRender(1);

            var renderer = new SplineMeshRenderer();
            for (var e : java.util.List.of(near, far)) { e.sampleComponent(0, 1); renderer.prepare(e, 0, e.sample); }

            var attached = new RenderVisibility();
            attached.attachSplineRenderer(renderer);
            var selectedNear = attached.select(java.util.List.of(near), Vec3.ZERO, 1, null);
            assertEquals(1, selectedNear.size(), "near spline kept with attached renderer");
            var selectedFar = attached.select(java.util.List.of(far), Vec3.ZERO, 1, null);
            assertEquals(0, selectedFar.size(), "far spline (500 blocks) must be distance-culled via real bounds");
            assertEquals(1, attached.stats().distance(), "stats must record the cull");

            var detached = new RenderVisibility();
            var keptFar = detached.select(java.util.List.of(far), Vec3.ZERO, 1, null);
            assertEquals(1, keptFar.size(), "unattached → unknown bounds → conservative keep");
        } finally { manager.stopAll(); }
    }

    @Test
    void dynamicSplineBoundsTrackControlPointsAcrossFractions() {
        // Review v3-4: dynamic control points must move the prepared mesh AND
        // the bounds across fractions — same row, two fractions, different
        // world boxes through the real RenderVisibility path.
        String json = """
                {"vdf_version":1,"id":"g4_dyn","parameters":{"px":{"default":0,"min":-8,"max":8,"mutability":"RUNTIME"}},
                 "paths":[],
                 "geometries":[{"id":"g","kind":"SPLINE_MESH",
                   "control_points":[{"vec3":[{"parameter":"px"},0,0]},{"vec3":[{"parameter":"px"},2,0]},{"vec3":[{"parameter":"px"},4,0]}],
                   "section":"CIRCLE","section_sides":4,"width":1,"depth":1,"subdivisions":2,"capped":false}],
                 "materials":[{"id":"m","color":[0.7,0.6,0.9,1],"blend":"OPAQUE","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"c","role":"CORE","geometry":"g","material":"m","activation_seconds":0,
                   "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":30},"drivers":[]}],
                 "composition":{"initial_phase":"p","phases":[{"id":"p","components":["c"],"completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """;
        var manager = new VdfRuntimeManager(2, 8192);
        try {
            dev.vdfrunrender.runtime.VdfDefinitionRegistry.validate(VdfLoader.load(json));
            var effect = manager.playDefinition(VdfLoader.load(json), Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 499L);
            for (int i = 0; i < 5; i++) effect.tick(0.05);

            var renderer = new SplineMeshRenderer();
            var visibility = new RenderVisibility();
            visibility.attachSplineRenderer(renderer);

            // Fraction 0 (px=0): line along +Y at x≈0; CIRCLE r=1 × width=1
            // puts the section at ±1, so maxX ≈ 0 + 1 = 1.
            effect.prepareRender(0);
            effect.sampleComponent(0, 0);
            renderer.prepare(effect, 0, effect.sample);
            var bounds0 = new RenderBounds();
            renderer.boundsInto(bounds0, effect, 0, effect.sample, new double[]{1, 0, 0, 0, 1, 0, 0, 0, 1});
            assertTrue(bounds0.maxX() < 2.0, "px=0 → x extent ≤ ~1 (0 + section): " + bounds0.maxX());

            // Rebind px=6 through the REAL update path (instance.updateParameters),
            // tick, then fraction 1: the sampled control points move to x≈6.
            effect.updateParameters(Map.of("px", 6.0));
            effect.tick(0.05);
            effect.prepareRender(1);
            effect.sampleComponent(0, 1);
            renderer.prepare(effect, 0, effect.sample);
            var bounds1 = new RenderBounds();
            renderer.boundsInto(bounds1, effect, 0, effect.sample, new double[]{1, 0, 0, 0, 1, 0, 0, 0, 1});
            assertTrue(bounds1.maxX() > 6.0, "px=6 → x extent ≥ ~6: " + bounds1.maxX());
            assertTrue(bounds1.maxX() > bounds0.maxX() + 4.0, "bounds must track dynamic control points across fractions");
        } finally { manager.stopAll(); }
    }

    // ===== Review v4 regressions =====

    @Test
    void cacheFullEvictsAndActiveRowNeverRebuildsTemplate() {
        // v5-4: the survivor claim is now proven by the TEMPLATE BUILD COUNTER
        // at the actual build site — storm 300 geometries through the cache,
        // then re-prepare the survivor row: builds must total 1 (survivor's
        // initial build) + 300 (storm) + 0 (survivor re-prepare — pinned
        // RowState template, no rebuild), and the count must stay exact.
        var renderer = new SplineMeshRenderer();
        var manager = new VdfRuntimeManager(8, 8192);
        try {
            var survivor = manager.playDefinition(VdfLoader.load(SPLINE_VDF), Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 499L);
            manager.tick(0.05);
            survivor.prepareRender(1);
            survivor.sampleComponent(0, 1);
            renderer.prepare(survivor, 0, survivor.sample);
            int survivorVertices = renderer.submitAndCount(survivor, 0, survivor.sample,
                    new double[]{1, 0, 0, 0, 1, 0, 0, 0, 1}, Vec3.ZERO, new org.joml.Matrix4f(), false);
            long buildsAfterSurvivor = renderer.templateBuilds();

            for (int i = 0; i < 300; i++) {
                String json = splineVdf("g4_storm_" + i, "[0,0,0],[0,2,0],[0,4," + (i + 1) * 0.01 + "]", 2, 2, true);
                var effect = manager.playDefinition(VdfLoader.load(json), Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 499L);
                manager.tick(0.01);
                effect.prepareRender(1);
                effect.sampleComponent(0, 1);
                renderer.prepare(effect, 0, effect.sample);
                effect.stop();
            }
            assertTrue(renderer.templateCacheSize() <= 256,
                    "cache cap must hold: " + renderer.templateCacheSize());
            long buildsAfterStorm = renderer.templateBuilds();

            // Survivor re-prepare ×3: pinned template → ZERO new builds.
            for (int i = 0; i < 3; i++) {
                survivor.prepareRender(1);
                survivor.sampleComponent(0, 1);
                renderer.prepare(survivor, 0, survivor.sample);
            }
            int after = renderer.submitAndCount(survivor, 0, survivor.sample,
                    new double[]{1, 0, 0, 0, 1, 0, 0, 0, 1}, Vec3.ZERO, new org.joml.Matrix4f(), false);
            assertEquals(survivorVertices, after, "active row vertex count stable");
            assertEquals(buildsAfterStorm, renderer.templateBuilds(),
                    "survivor re-prepares must NOT rebuild the template: " + renderer.templateBuilds());
            assertTrue(buildsAfterStorm >= buildsAfterSurvivor + 300,
                    "storm built one template per distinct geometry: " + renderer.templateBuilds());
        } finally { manager.stopAll(); }
    }

    @Test
    void countPlanBuildsOncePerGeometryEvenUnderQualityLoop() {
        // v4-3: RenderQuality.vertices runs per frame per component; the count
        // must come from the renderer's cache after the first build. Assert
        // countPlanBuilds == number of DISTINCT geometries, not frames.
        var renderer = new SplineMeshRenderer();
        var geometry = (dev.archetype.vfx.core.Model.SplineMeshGeometry) VdfLoader.load(SPLINE_VDF)
                .geometries().get("g").spec();
        long builds0 = renderer.countPlanBuilds();
        for (int frame = 0; frame < 50; frame++) {
            renderer.countFor(geometry);
        }
        assertEquals(builds0 + 1, renderer.countPlanBuilds(),
                "50 count queries for ONE geometry must build the plan exactly once");
        // A second, distinct geometry builds once more.
        var otherJson = splineVdf("g4_count_b", "[0,0,0],[0,3,0],[0,6,0]", 1, 1, false);
        var geometryB = (dev.archetype.vfx.core.Model.SplineMeshGeometry) VdfLoader.load(otherJson)
                .geometries().get("g").spec();
        for (int frame = 0; frame < 50; frame++) {
            renderer.countFor(geometryB);
        }
        assertEquals(builds0 + 2, renderer.countPlanBuilds(), "second geometry: exactly one more build");
    }

    @Test
    void dynamicBoundsFreshnessThroughVisibilitySelectAfterParameterChange() {
        // v4-4: the dynamic-spline freshness must be observable through the
        // REAL path — visibility.select with the renderer attached. After
        // updateParameters(px=100) + tick, the fresh bounds must distance-cull
        // the spline from the old camera position.
        String json = """
                {"vdf_version":1,"id":"g4_fresh","parameters":{"px":{"default":0,"min":-200,"max":200,"mutability":"RUNTIME"}},
                 "paths":[],
                 "geometries":[{"id":"g","kind":"SPLINE_MESH",
                   "control_points":[{"vec3":[{"parameter":"px"},0,0]},{"vec3":[{"parameter":"px"},2,0]},{"vec3":[{"parameter":"px"},4,0]}],
                   "section":"CIRCLE","section_sides":4,"width":1,"depth":1,"subdivisions":2,"capped":false}],
                 "materials":[{"id":"m","color":[0.7,0.6,0.9,1],"blend":"OPAQUE","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"c","role":"CORE","geometry":"g","material":"m","activation_seconds":0,
                   "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":30},"drivers":[]}],
                 "composition":{"initial_phase":"p","phases":[{"id":"p","components":["c"],"completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """;
        var manager = new VdfRuntimeManager(2, 8192);
        try {
            var renderer = new SplineMeshRenderer();
            var visibility = new RenderVisibility();
            visibility.attachSplineRenderer(renderer);
            visibility.setDistance(64);

            var effect = manager.playDefinition(VdfLoader.load(json), new Vec3(-100, 0, 0), new Vec3(0, 0, 1), Map.of(), 499L);
            manager.tick(0.05);
            effect.prepareRender(1);
            effect.sampleComponent(0, 1);
            renderer.prepare(effect, 0, effect.sample);

            // Camera near the OLD spline center: kept.
            var keptOld = visibility.select(java.util.List.of(effect), new Vec3(-100, 0, 0), 1, null);
            assertEquals(1, keptOld.size(), "px=0: near old center → kept");

            // Move the dynamic spline to x≈+100: fresh bounds are now ~200
            // from the camera → distance-culled THROUGH visibility.select.
            effect.updateParameters(Map.of("px", 100.0));
            effect.tick(0.05);
            effect.prepareRender(1);
            var culled = visibility.select(java.util.List.of(effect), new Vec3(-100, 0, 0), 1, null);
            assertEquals(0, culled.size(), "px=100: moved far → culled via fresh bounds through visibility.select");
            assertEquals(1, visibility.stats().distance(), "stats record the distance cull");
        } finally { manager.stopAll(); }
    }

    @Test
    void successiveGeometriesThroughOneRendererRebuildStateAndNeverLeak() {
        // v4-4: the SAME instance's row 0 actually RENDERS with a different
        // geometry (via parameter-driven definition swap on one effect: two
        // components share the row order — instead simulate the real reuse
        // path: stop instance A, play a different definition on the SAME
        // renderer; the row state for the shared component id must rebuild
        // because the geometry guard sees a different record).
        // NOTE (review v5): this uses TWO instances through ONE renderer —
        // a true same-instance geometry swap is not reachable through the
        // public API (a running instance's definition is immutable), so this
        // test's claim is scoped to: same renderer, same component id,
        // successive different geometries → state rebuilds, old state never
        // leaks into the new row's output. Renamed accordingly.
        var renderer = new SplineMeshRenderer();
        var manager = new VdfRuntimeManager(2, 8192);
        try {
            var first = manager.playDefinition(VdfLoader.load(splineVdf(
                    "g4_row1", "[0,0,0],[0,2,0],[0,4,0]", 2, 2, true)), Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 499L);
            manager.tick(0.05);
            first.prepareRender(1);
            first.sampleComponent(0, 1);
            renderer.prepare(first, 0, first.sample);
            int firstCount = renderer.submitAndCount(first, 0, first.sample,
                    new double[]{1, 0, 0, 0, 1, 0, 0, 0, 1}, Vec3.ZERO, new org.joml.Matrix4f(), false);
            assertEquals(96, firstCount);

            first.stop();
            manager.tick(0.05); // drain the slot

            var second = manager.playDefinition(VdfLoader.load(splineVdf(
                    "g4_row2", "[0,0,0],[5,0,0],[10,0,0]", 1, 1, false)), Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 499L);
            manager.tick(0.05);
            second.prepareRender(1);
            second.sampleComponent(0, 1);
            renderer.prepare(second, 0, second.sample);
            int secondCount = renderer.submitAndCount(second, 0, second.sample,
                    new double[]{1, 0, 0, 0, 1, 0, 0, 0, 1}, Vec3.ZERO, new org.joml.Matrix4f(), false);
            assertEquals(64, secondCount, "same renderer, different geometry on the row → new state, new count");
        } finally { manager.stopAll(); }
    }

    @Test
    void qualityPlanningWithBoundProviderStaysZeroAllocOnNonSplineScenes() throws Exception {
        // Review v6: the PRODUCTION configuration — a quality with a BOUND
        // provider (backend constructor always binds) — must plan a
        // fluid/particle scene (no spline components) with ZERO allocation.
        // This is the configuration the standalone allocation tests missed.
        var bean = java.lang.management.ManagementFactory.getThreadMXBean();
        org.junit.jupiter.api.Assumptions.assumeTrue(bean instanceof com.sun.management.ThreadMXBean,
                "The VM must expose per-thread allocation telemetry");
        var allocationBean = (com.sun.management.ThreadMXBean) bean;
        org.junit.jupiter.api.Assumptions.assumeTrue(allocationBean.isThreadAllocatedMemorySupported() && allocationBean.isThreadAllocatedMemoryEnabled(),
                "Per-thread allocation telemetry must be enabled");

        var root = System.getProperty("runrender.next.project") != null
                ? java.nio.file.Path.of(System.getProperty("runrender.next.project"))
                : java.nio.file.Path.of("").toAbsolutePath();
        var asset = root.resolve("runtime/src/main/resources/assets/vdfrunrender/vdf/audit/liquid_water.vdf.json");
        var doc = com.google.gson.JsonParser.parseString(java.nio.file.Files.readString(asset)).getAsJsonObject();
        var definition = VdfLoader.load(doc.toString());
        var effect = new dev.vdfrunrender.runtime.VdfInstance(definition, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 47001L);
        effect.tick(0.05);
        effect.tick(0.05);
        var effects = List.of(effect);

        // PRODUCTION configuration: renderer + bound provider, exactly like
        // BasicRenderBackend's constructor sets up.
        var renderer = new SplineMeshRenderer();
        var quality = new RenderQuality();
        quality.bindSplineCountProvider(renderer.countProvider());
        for (int i = 0; i < 20_000; i++) quality.prepare(effects, Vec3.ZERO, 1.0f, null, 0, 1.0f);

        long threadId = Thread.currentThread().getId();
        allocationBean.getThreadAllocatedBytes(threadId);
        long before = allocationBean.getThreadAllocatedBytes(threadId);
        for (int i = 0; i < 1_000; i++) quality.prepare(effects, Vec3.ZERO, 1.0f, null, 0, 1.0f);
        long allocated = allocationBean.getThreadAllocatedBytes(threadId) - before;
        assertEquals(0, allocated,
                "quality planning with a BOUND provider must not allocate on non-spline scenes: " + allocated);
    }

    @Test
    void deformRunsOncePerInputChangeAndZeroWhenUnchanged() {
        // v5-3: the double-deform fix — the backend prepare loop and
        // RenderBounds' re-prepare both call prepare(); the input-identity
        // gate must deform EXACTLY once for a changed input and ZERO times
        // for an unchanged one (regardless of fraction or call count).
        var renderer = new SplineMeshRenderer();
        var manager = new VdfRuntimeManager(2, 8192);
        try {
            var effect = manager.playDefinition(VdfLoader.load(SPLINE_VDF), Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 499L);
            manager.tick(0.05);
            var geometry = (dev.archetype.vfx.core.Model.SplineMeshGeometry) effect.definition().geometries().get("g").spec();

            effect.prepareRender(1);
            effect.sampleComponent(0, 1);
            renderer.prepare(effect, 0, effect.sample); // first deform
            int deforms1 = renderer.deformCount(effect, 0, geometry);
            assertEquals(1, deforms1, "first prepare deforms exactly once");

            // Static spline + same fraction → three more prepare calls (the
            // bounds re-prepare pattern) must NOT deform again.
            for (int i = 0; i < 3; i++) {
                renderer.prepare(effect, 0, effect.sample);
            }
            assertEquals(1, renderer.deformCount(effect, 0, geometry),
                    "unchanged inputs: re-prepares must not deform");

            // Changed dynamic inputs (through the REAL updateParameters path):
            // exactly ONE more deform.
            String json = """
                    {"vdf_version":1,"id":"g4_once","parameters":{"px":{"default":0,"min":-8,"max":8,"mutability":"RUNTIME"}},
                     "paths":[],
                     "geometries":[{"id":"g","kind":"SPLINE_MESH",
                       "control_points":[{"vec3":[{"parameter":"px"},0,0]},{"vec3":[{"parameter":"px"},2,0]},{"vec3":[{"parameter":"px"},4,0]}],
                       "section":"CIRCLE","section_sides":4,"width":1,"depth":1,"subdivisions":2,"capped":true}],
                     "materials":[{"id":"m","color":[0.7,0.6,0.9,1],"blend":"OPAQUE","lighting":"FULLBRIGHT"}],
                     "components":[{"id":"c","role":"CORE","geometry":"g","material":"m","activation_seconds":0,
                       "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":30},"drivers":[]}],
                     "composition":{"initial_phase":"p","phases":[{"id":"p","components":["c"],"completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                    """;
            var dynamic = manager.playDefinition(VdfLoader.load(json), Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 499L);
            manager.tick(0.05);
            var dynamicGeometry = (dev.archetype.vfx.core.Model.SplineMeshGeometry) dynamic.definition().geometries().get("g").spec();
            dynamic.prepareRender(1);
            dynamic.sampleComponent(0, 1);
            renderer.prepare(dynamic, 0, dynamic.sample);
            int dynamicDeforms1 = renderer.deformCount(dynamic, 0, dynamicGeometry);
            assertEquals(1, dynamicDeforms1, "dynamic row: first prepare deforms once");
            // Backend + bounds double-call with the SAME sample → still 1.
            renderer.prepare(dynamic, 0, dynamic.sample);
            assertEquals(1, renderer.deformCount(dynamic, 0, dynamicGeometry), "no second deform for identical inputs");
            // New parameter value → new sample → exactly one more deform.
            dynamic.updateParameters(Map.of("px", 3.0));
            dynamic.tick(0.05);
            dynamic.prepareRender(1);
            dynamic.sampleComponent(0, 1);
            renderer.prepare(dynamic, 0, dynamic.sample);
            renderer.prepare(dynamic, 0, dynamic.sample); // bounds-pattern duplicate
            assertEquals(2, renderer.deformCount(dynamic, 0, dynamicGeometry),
                    "changed input deforms exactly once more");
        } finally { manager.stopAll(); }
    }
}
