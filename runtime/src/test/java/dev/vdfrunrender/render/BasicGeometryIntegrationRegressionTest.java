package dev.vdfrunrender.render;

import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.CoreFrameInterpolator;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.vdfrunrender.runtime.FlightDocuments;
import dev.vdfrunrender.runtime.VdfInstance;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import org.joml.Matrix4f;

import java.util.List;
import java.util.Map;
import java.util.ArrayList;

import static org.junit.jupiter.api.Assertions.*;

/** Admission is checked against actual authored geometry, rather than its own cost helper. */
class BasicGeometryIntegrationRegressionTest {
    private static final double[] IDENTITY = {1,0,0,0,1,0,0,0,1};

    @Test
    void annulusSubmissionUsesAbsoluteEvaluatedRadiiExactlyOnce() {
        var shape = new Model.AnnulusGeometry(0.8, 2.0, Model.GeometryPlane.XY);
        var vertices = submit(new BasicGeometryRenderer(), shape, 32, sample(0.8, 2));
        assertRadii(vertices, false, 0.8, 2.0);
    }

    @Test
    void annulusSubmissionUpdatesInnerAndOuterIndependently() {
        var renderer = new BasicGeometryRenderer();
        var shape = new Model.AnnulusGeometry(0.8, 2.0, Model.GeometryPlane.XY);
        submit(renderer, shape, 32, sample(0.8, 2));
        assertRadii(submit(renderer, shape, 32, sample(0.25, 3)), false, 0.25, 3);
    }

    @Test
    void arcSubmissionUsesEvaluatedRadiusAndWidth() {
        var shape = new Model.ArcBladeGeometry(1, 0.5, 0, 180, 8, 1, 0, 0, 0, Model.GeometryPlane.XY);
        assertRadii(submit(new BasicGeometryRenderer(), shape, 0, sample(3, 1)), false, 2.5, 3.5);
    }

    @Test
    void shellSubmissionUsesEvaluatedRadiusAndWidth() {
        var shape = new Model.RingShellGeometry(1, 0.5, 0.3, Model.RingShellTopology.TORUS,
                false, 16, 8, Model.GeometryPlane.XZ);
        assertRadii(submit(new BasicGeometryRenderer(), shape, 0, sample(3, 1)), true, 2.5, 3.5);
    }

    @Test
    void coreTimeProgramsReachSubmittedVerticesAtEachRenderFractionWithoutAdvancingCore() {
        String[] geometries = {
                """
                {"id":"g","kind":"ANNULUS","inner_radius":{"add":[0.4,{"mul":[0.1,{"time":"EFFECT_TIME"}]}]},
                 "outer_radius":{"add":[2,{"time":"EFFECT_TIME"}]},"plane":"XY"}
                """,
                """
                {"id":"g","kind":"ARC_BLADE","centerline_radius":{"add":[1,{"time":"EFFECT_TIME"}]},
                 "width":0.5,"arc_angle_degrees":180,"arc_segments":8,"width_segments":1,
                 "taper_start":0,"taper_end":0,"plane":"XY"}
                """,
                """
                {"id":"g","kind":"RING_SHELL","centerline_radius":{"add":[1,{"time":"EFFECT_TIME"}]},
                 "width":0.5,"height":0.3,"topology":"TORUS","ring_segments":16,"profile_segments":8,"plane":"XZ"}
                """
        };
        var renderer = new BasicGeometryRenderer();
        for (String geometry : geometries) {
            var effect = effect(geometry);
            var shape = effect.definition().geometries().get("g").spec();
            for (int targetTick : new int[]{5, 10, 20}) {
                while (effect.current.effectTime < targetTick * 0.05 - 1e-9) effect.tick(0.05);
                String checkpoint = effect.core().exportCheckpointJson();
                for (float fraction : new float[]{0, 0.5f, 1}) {
                    effect.prepareRender(fraction);
                    effect.sampleComponent(0, fraction);
                    double time = effect.previous.effectTime
                            + (effect.current.effectTime - effect.previous.effectTime) * fraction;
                    int detail = shape instanceof Model.AnnulusGeometry ? 32 : 0;
                    var vertices = submit(renderer, shape, detail, effect.sample);
                    if (shape instanceof Model.AnnulusGeometry) {
                        assertRadii(vertices, false, 0.4 + 0.1*time, 2 + time);
                    } else {
                        assertRadii(vertices, shape instanceof Model.RingShellGeometry, 0.75 + time, 1.25 + time);
                    }
                }
                assertEquals(checkpoint, effect.core().exportCheckpointJson(), "render sampling must not mutate Core");
            }
        }
    }

    @Test
    void sharedTopologyDoesNotShareInstanceDimensionsAndWireHasExactReservation() {
        var renderer = new BasicGeometryRenderer();
        var shape = new Model.RingShellGeometry(1, 0.5, 0.3, Model.RingShellTopology.DOME,
                true, 16, 4, Model.GeometryPlane.XZ);
        var a = sample(1, 0.5);
        var b = sample(3, 1);
        assertRadii(submit(renderer, shape, 0, a), true, 0.75, 1.25);
        assertRadii(submit(renderer, shape, 0, b), true, 2.5, 3.5);
        assertRadii(submit(renderer, shape, 0, a), true, 0.75, 1.25);
        var wire = new Recorded();
        renderer.submit(wire, shape, 0, a, IDENTITY, Vec3.ZERO, new Matrix4f(), true);
        assertEquals(640, wire.points.size());
        assertEquals(RenderQuality.vertices(shape, 0, false, true), wire.points.size());
    }

    @Test
    void parameterRebindingAndCacheFullFallbackProduceIdenticalVertices() {
        var cache = new ParametricBasicMeshCache();
        var cached = new BasicGeometryRenderer(cache);
        var uncached = new BasicGeometryRenderer(new ParametricBasicMeshCache(0, 0));
        for (int i = 0; i < 20; i++) {
            // Radius/width changes represent rebinding; static topology is identical.
            var shape = new Model.AnnulusGeometry(0.1 + i*0.01, 2 + i*0.1, Model.GeometryPlane.XY);
            var s = sample(0.2 + i*0.01, 3 + i*0.1);
            var a = submit(cached, shape, 32, s);
            var b = submit(uncached, shape, 32, s);
            assertEquals(a.points.size(), b.points.size());
            for (int v = 0; v < a.points.size(); v++) {
                for (int axis = 0; axis < 3; axis++) {
                    assertEquals(Float.floatToRawIntBits(a.points.get(v)[axis]),
                            Float.floatToRawIntBits(b.points.get(v)[axis]));
                }
            }
        }
        assertEquals(1, cache.entryCount(), "dimension rebinding must reuse one topology");
        cached.clear();
        assertEquals(0, cache.entryCount());
        assertEquals(0, cache.payloadBytes());
    }

    @Test
    void geometryDimensionsScaleBasisAndCameraAreAppliedExactlyOnce() {
        var shape = new Model.AnnulusGeometry(0.8, 2, Model.GeometryPlane.XY);
        var s = sample(0.8, 2);
        s.scaleX = -2;
        s.scaleY = 3;
        s.scaleZ = 4;
        s.x = 10;
        s.y = 20;
        s.z = 30;
        double[] quarterTurn = {0,1,0,-1,0,0,0,0,1};
        var vertices = new Recorded();
        new BasicGeometryRenderer().submit(vertices, shape, 32, s, quarterTurn,
                new Vec3(2, 3, 4), new Matrix4f(), false);
        // Outer angle zero: (2,0,0) -> scaled(-4,0,0) -> rotated(0,-4,0).
        assertArrayEquals(new float[]{8,13,26}, vertices.points.getFirst(), 1e-5f);
        float minX = Float.POSITIVE_INFINITY, maxX = Float.NEGATIVE_INFINITY;
        float minY = Float.POSITIVE_INFINITY, maxY = Float.NEGATIVE_INFINITY;
        for (float[] p : vertices.points) {
            minX = Math.min(minX, p[0]); maxX = Math.max(maxX, p[0]);
            minY = Math.min(minY, p[1]); maxY = Math.max(maxY, p[1]);
            assertEquals(26, p[2], 1e-5f);
        }
        assertEquals(2, minX, 1e-5f); assertEquals(14, maxX, 1e-5f);
        assertEquals(13, minY, 1e-5f); assertEquals(21, maxY, 1e-5f);
    }

    private static CoreFrameInterpolator.ComponentSample sample(double first, double second) {
        var s = new CoreFrameInterpolator.ComponentSample();
        s.scaleX = s.scaleY = s.scaleZ = s.opacity = s.colorR = s.colorG = s.colorB = 1;
        s.geomParam0 = first;
        s.geomParam1 = second;
        return s;
    }

    private static Recorded submit(BasicGeometryRenderer renderer, Model.GeometrySpec shape,
                                   int detail, CoreFrameInterpolator.ComponentSample sample) {
        var vertices = new Recorded();
        renderer.submit(vertices, shape, detail, sample, IDENTITY, Vec3.ZERO, new Matrix4f(), false);
        return vertices;
    }

    private static void assertRadii(Recorded vertices, boolean xz, double inner, double outer) {
        assertFalse(vertices.points.isEmpty());
        double min = Double.POSITIVE_INFINITY, max = 0;
        for (float[] point : vertices.points) {
            double r = Math.hypot(point[0], point[xz ? 2 : 1]);
            min = Math.min(min, r);
            max = Math.max(max, r);
        }
        assertEquals(inner, min, 1e-5);
        assertEquals(outer, max, 1e-5);
    }

    private static final class Recorded implements VertexConsumer {
        final List<float[]> points = new ArrayList<>();
        @Override public VertexConsumer addVertex(float x,float y,float z) {
            assertTrue(Float.isFinite(x) && Float.isFinite(y) && Float.isFinite(z));
            points.add(new float[]{x,y,z});
            return this;
        }
        @Override public VertexConsumer setColor(float r,float g,float b,float a){return this;}
        @Override public VertexConsumer setColor(int r,int g,int b,int a){return this;}
        @Override public VertexConsumer setUv(float u,float v){return this;}
        @Override public VertexConsumer setUv1(int u,int v){return this;}
        @Override public VertexConsumer setUv2(int u,int v){return this;}
        @Override public VertexConsumer setNormal(float x,float y,float z){return this;}
    }

    static VdfInstance effect(String geometry) {
        String json = """
                {"vdf_version":1,"id":"test:basic_regression","parameters":{},"paths":[],
                 "geometries":[%s],
                 "materials":[{"id":"m","color":[0.4,0.8,0.6,1],"blend":"OPAQUE","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"c","role":"CORE","geometry":"g","material":"m",
                   "emission":{"burst_count":1,"element_lifetime_seconds":30},"drivers":[]}],
                 "composition":{"initial_phase":"p","phases":[{"id":"p","components":["c"],
                   "completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """.formatted(geometry);
        var effect = new VdfInstance(FlightDocuments.load(json), Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 499);
        for (int i = 0; i < 5; i++) effect.tick(0.05);
        effect.prepareRender(0.5f);
        return effect;
    }

    @Test
    void fixedShellTooLargeForBudgetIsRejectedRatherThanUnderReserved() {
        var effect = effect("""
                {"id":"g","kind":"RING_SHELL","centerline_radius":1,"width":0.5,"height":0.3,
                 "topology":"TORUS","ring_segments":64,"profile_segments":24,"plane":"XZ"}
                """);
        var geometry = (Model.RingShellGeometry) effect.definition().geometries().get("g").spec();
        assertEquals(6144, BasicMeshes.ringShell(geometry).length / 3,
                "authored 64x24 shell emits 6,144 colored vertices");
        var quality = new RenderQuality();
        quality.budgets(4096, 4096);
        quality.prepare(List.of(effect), new Vec3(0, 0, 3), 0.5f, null, 0, 1);
        assertFalse(quality.component(effect, 0),
                "fixed shell cannot fit: reducing only the reserved ring count admits an oversized mesh");
        assertEquals(0, quality.stats().reservedVertices());
        assertEquals(1, quality.stats().droppedCommands());
    }

    @Test
    void admittedShellReservationEqualsItsActualVertexCount() {
        var effect = effect("""
                {"id":"g","kind":"RING_SHELL","centerline_radius":1,"width":0.5,"height":0.3,
                 "topology":"DOME","closed_bottom":true,"ring_segments":16,"profile_segments":4,"plane":"XZ"}
                """);
        var geometry = (Model.RingShellGeometry) effect.definition().geometries().get("g").spec();
        var quality = new RenderQuality();
        quality.prepare(List.of(effect), new Vec3(0, 0, 3), 0.5f, null, 0, 1);
        assertTrue(quality.component(effect, 0));
        assertEquals(320, BasicMeshes.ringShell(geometry).length / 3);
        assertEquals(320, quality.stats().reservedVertices());
    }
}
