package dev.vdfrunrender.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.archetype.vfx.core.Model;
import dev.vdfrunrender.api.ParticleAttachmentMode;
import dev.vdfrunrender.runtime.AttachmentTarget;
import dev.vdfrunrender.runtime.FlightDocuments;
import dev.vdfrunrender.runtime.TransformAssembler;
import dev.vdfrunrender.runtime.VdfInstance;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Bounds are checked against separately recorded mesh vertices, never against the bounds formulas. */
class BasicGeometryBoundsTest {
    private static final float[] FRACTIONS = {0, 0.5f, 1};
    private static final Vec3 LARGE_ORIGIN = new Vec3(30_000_000.25, -12_000_000.5, 8_000_000.75);
    private static final Vec3 AIM = new Vec3(0.41, -0.28, 0.87);

    @Test
    void emittedVerticesStayInsideBoundsForEveryPlaneAndDisplayedTime() {
        for (String geometry : fixtures()) {
            VdfInstance effect = effect(geometry);
            double lastParam0 = Double.NEGATIVE_INFINITY, lastParam1 = Double.NEGATIVE_INFINITY;
            for (double targetAge : new double[]{0.25, 0.5, 1.0}) {
                tickTo(effect, targetAge);
                for (float fraction : FRACTIONS) {
                    effect.prepareRender(fraction);
                    String checkpoint = effect.core().exportCheckpointJson();
                    var emitted = emittedWorldVertices(effect, fraction);
                    assertFalse(emitted.points.isEmpty(), "fixture must emit vertices: " + geometry);
                    assertTrue(effect.sample.geomParam0 >= lastParam0, "programmed dimension 0 must vary monotonically: " + geometry);
                    assertTrue(effect.sample.geomParam1 >= lastParam1, "programmed dimension 1 must vary monotonically: " + geometry);
                    if (geometry.contains("\"inner_radius\":0")) {
                        assertEquals(0, effect.sample.geomParam0, 0, "zero inner radius must remain a real evaluated dimension");
                    }
                    lastParam0 = effect.sample.geomParam0;
                    lastParam1 = effect.sample.geomParam1;

                    var bounds = new RenderBounds();
                    bounds.sample(effect, fraction);
                    assertFalse(bounds.isUnknown(), "known basic geometry needs finite bounds: " + geometry);
                    assertFalse(bounds.isEmpty(), "visible geometry needs nonempty bounds: " + geometry);
                    for (double[] p : emitted.points) {
                        double tolerance = tolerance(bounds);
                        assertTrue(p[0] >= bounds.minX() - tolerance && p[0] <= bounds.maxX() + tolerance,
                                describe("x", p, bounds, geometry, targetAge, fraction));
                        assertTrue(p[1] >= bounds.minY() - tolerance && p[1] <= bounds.maxY() + tolerance,
                                describe("y", p, bounds, geometry, targetAge, fraction));
                        assertTrue(p[2] >= bounds.minZ() - tolerance && p[2] <= bounds.maxZ() + tolerance,
                                describe("z", p, bounds, geometry, targetAge, fraction));
                    }
                    assertEquals(checkpoint, effect.core().exportCheckpointJson(), "bounds and submit are read-only");
                }
            }
        }
    }

    @Test
    void negativeNonuniformScaleAndLargeWorldCameraRelativeSubmissionRemainEnclosed() {
        for (String geometry : representativeGeometries()) {
            VdfInstance effect = effect(geometry);
            effect.tick(0.05);
            effect.previous.scaleX[0] = effect.current.scaleX[0] = -1.75;
            effect.previous.scaleY[0] = effect.current.scaleY[0] = 0.35;
            effect.previous.scaleZ[0] = effect.current.scaleZ[0] = 2.2;
            effect.prepareRender(0.5f);
            effect.sampleComponent(0, 0.5f);

            var emitted = emittedWorldVertices(effect, 0.5f);
            assertEquals(-1.75, effect.sample.scaleX, 0, "fixture must really sample a negative X scale");
            assertEquals(0.35, effect.sample.scaleY, 0, "fixture must really sample a nonuniform Y scale");
            assertEquals(2.2, effect.sample.scaleZ, 0, "fixture must really sample a nonuniform Z scale");
            var bounds = new RenderBounds();
            bounds.sample(effect, 0.5f);
            assertFalse(bounds.isUnknown(), "negative scale remains bounded: " + geometry);
            assertFalse(emitted.points.isEmpty());
            double tolerance = tolerance(bounds);
            for (double[] p : emitted.points) {
                assertTrue(p[0] >= bounds.minX() - tolerance && p[0] <= bounds.maxX() + tolerance, geometry + " x " + point(p));
                assertTrue(p[1] >= bounds.minY() - tolerance && p[1] <= bounds.maxY() + tolerance, geometry + " y " + point(p));
                assertTrue(p[2] >= bounds.minZ() - tolerance && p[2] <= bounds.maxZ() + tolerance, geometry + " z " + point(p));
            }
        }
    }

    @Test
    void zeroScaleRemainsAnEmptySubmissionAndDoesNotCreateUnknownBounds() {
        var effect = effect(fixtures().getFirst());
        effect.previous.scaleY[0] = effect.current.scaleY[0] = 0;
        effect.prepareRender(0.5f);
        var vertices = emittedWorldVertices(effect, 0.5f);
        assertEquals(0, effect.sample.scaleY, 0, "fixture must really sample zero scale");
        var bounds = new RenderBounds();
        bounds.sample(effect, 0.5f);
        assertTrue(vertices.points.isEmpty());
        assertTrue(bounds.isEmpty());
        assertFalse(bounds.isUnknown());
    }

    @Test
    void attachedPlacementAndBasisAreAppliedOnceToBoundsAndEmittedVertices() {
        String geometry = fixtures().stream().filter(s -> s.contains("\"kind\":\"RING_SHELL\"")
                && s.contains("\"topology\":\"DOME\"")).findFirst().orElseThrow();
        {
            var template = effect(geometry).definition();
            final class MovingTarget implements AttachmentTarget {
                private Vec3 point = LARGE_ORIGIN.add(5.25, -2.5, 3.75);
                private Vec3 direction = new Vec3(-0.25, 0.91, 0.33);
                @Override public Vec3 position() { return point; }
                @Override public Vec3 direction() { return direction; }
                @Override public boolean hasRenderPose() { return true; }
                @Override public Vec3 position(float fraction) {
                    return point.add(0.4 * fraction, -0.2 * fraction, 0.3 * fraction);
                }
                @Override public Vec3 direction(float fraction) {
                    return direction.add(0.05 * fraction, 0.02 * fraction, -0.03 * fraction);
                }
            }
            var target = new MovingTarget();
            var effect = new VdfInstance(template, LARGE_ORIGIN, AIM, Map.of(), 499,
                    target, ParticleAttachmentMode.FOLLOW_TARGET);
            effect.tick(0.05);
            target.point = target.point.add(0.75, 0.5, -0.25);
            target.direction = new Vec3(0.62, -0.11, 0.78);
            effect.tick(0.05);
            float fraction = 0.5f;
            effect.prepareRender(fraction);
            String checkpoint = effect.core().exportCheckpointJson();
            var emitted = emittedWorldVertices(effect, fraction);
            var bounds = new RenderBounds();
            bounds.sample(effect, fraction);
            assertFalse(bounds.isUnknown(), "attached shape needs known bounds: " + geometry);
            assertFalse(emitted.points.isEmpty());
            double tolerance = tolerance(bounds);
            for (double[] p : emitted.points) {
                assertTrue(p[0] >= bounds.minX() - tolerance && p[0] <= bounds.maxX() + tolerance, geometry + " attached x " + point(p));
                assertTrue(p[1] >= bounds.minY() - tolerance && p[1] <= bounds.maxY() + tolerance, geometry + " attached y " + point(p));
                assertTrue(p[2] >= bounds.minZ() - tolerance && p[2] <= bounds.maxZ() + tolerance, geometry + " attached z " + point(p));
            }
            assertEquals(checkpoint, effect.core().exportCheckpointJson(), "attachment render sampling is read-only");
        }
    }

    private static List<String> fixtures() {
        var result = new ArrayList<String>();
        result.add("""
                {"id":"g","kind":"PYRAMID","base_size":{"add":[0.8,{"mul":[0.1,{"time":"EFFECT_TIME"}]}]},
                 "height":{"add":[0.9,{"mul":[0.3,{"time":"EFFECT_TIME"}]}]}}
                """);
        result.add("""
                {"id":"g","kind":"CONE","radius":{"add":[0.5,{"mul":[0.2,{"time":"EFFECT_TIME"}]}]},
                 "height":{"add":[1,{"mul":[0.5,{"time":"EFFECT_TIME"}]}]},"facets":12}
                """);
        for (Model.GeometryPlane plane : Model.GeometryPlane.values()) {
            String p = plane.name();
            result.add("""
                    {"id":"g","kind":"ANNULUS","inner_radius":{"add":[0.2,{"mul":[0.1,{"time":"EFFECT_TIME"}]}]},
                     "outer_radius":{"add":[1.2,{"mul":[0.5,{"time":"EFFECT_TIME"}]}]},"plane":"%s"}
                    """.formatted(p));
            if (plane == Model.GeometryPlane.XY) {
                result.add("""
                        {"id":"g","kind":"ANNULUS","inner_radius":0,
                         "outer_radius":{"add":[1.2,{"mul":[0.5,{"time":"EFFECT_TIME"}]}]},"plane":"%s"}
                        """.formatted(p));
                result.add("""
                        {"id":"g","kind":"ARC_BLADE","centerline_radius":{"add":[1.2,{"mul":[0.4,{"time":"EFFECT_TIME"}]}]},
                         "width":{"add":[0.2,{"mul":[0.1,{"time":"EFFECT_TIME"}]}]},"start_angle_degrees":17,
                         "arc_angle_degrees":220,"arc_segments":12,"width_segments":3,"taper_start":0.3,
                         "taper_end":0,"thickness":0.25,"plane":"%s"}
                        """.formatted(p));
            }
            result.add("""
                    {"id":"g","kind":"ARC_BLADE","centerline_radius":{"add":[1.2,{"mul":[0.4,{"time":"EFFECT_TIME"}]}]},
                     "width":{"add":[0.2,{"mul":[0.1,{"time":"EFFECT_TIME"}]}]},"start_angle_degrees":23,
                     "arc_angle_degrees":270,"arc_segments":12,"width_segments":3,"taper_start":0.3,
                     "taper_end":0.2,"thickness":0.25,"plane":"%s"}
                    """.formatted(p));
            result.add(shell(p, "TORUS", false));
            result.add(shell(p, "DOME", true));
            if (plane == Model.GeometryPlane.XY) result.add(shell(p, "DOME", false));
        }
        return result;
    }

    private static List<String> representativeGeometries() {
        var all = fixtures();
        var selected = new ArrayList<String>();
        for (String kind : new String[]{"PYRAMID", "CONE", "ANNULUS", "ARC_BLADE", "RING_SHELL"}) {
            selected.add(all.stream().filter(s -> s.contains("\"kind\":\"" + kind + "\"")).findFirst().orElseThrow());
        }
        return selected;
    }

    private static String shell(String plane, String topology, boolean cap) {
        return """
                {"id":"g","kind":"RING_SHELL","centerline_radius":{"add":[1.2,{"mul":[0.4,{"time":"EFFECT_TIME"}]}]},
                 "width":{"add":[0.2,{"mul":[0.1,{"time":"EFFECT_TIME"}]}]},"height":0.65,
                 "topology":"%s","closed_bottom":%s,"ring_segments":16,"profile_segments":8,"plane":"%s"}
                """.formatted(topology, cap, plane);
    }

    private static VdfInstance effect(String geometry) {
        String json = """
                {"vdf_version":1,"id":"test:basic_bounds","parameters":{},"paths":[],"geometries":[%s],
                 "materials":[{"id":"m","color":[0.4,0.8,0.6,1],"blend":"OPAQUE","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"c","role":"CORE","geometry":"g","material":"m","scale":[1.7,0.65,1.25],
                   "rotation":[0.37,-0.81,1.16],"emission":{"burst_count":1,"element_lifetime_seconds":30},"drivers":[]}],
                 "composition":{"initial_phase":"p","phases":[{"id":"p","components":["c"],
                   "completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """.formatted(geometry);
        var effect = new VdfInstance(FlightDocuments.load(json), LARGE_ORIGIN, AIM, Map.of(), 499);
        effect.tick(0.05);
        return effect;
    }

    private static void tickTo(VdfInstance effect, double targetAge) {
        while (effect.current.effectTime + 1e-9 < targetAge) effect.tick(Math.min(0.05, targetAge - effect.current.effectTime));
    }

    private static Recorded emittedWorldVertices(VdfInstance effect, float fraction) {
        effect.sampleComponent(0, effect.renderFraction(fraction));
        var s = effect.sample;
        var component = effect.definition().components().get("c");
        var geometry = effect.definition().geometries().get("g").spec();
        if (s.opacity <= 0 || s.scaleX == 0 || s.scaleY == 0 || s.scaleZ == 0) return new Recorded();
        double[] matrix = new double[9];
        TransformAssembler.into(s, effect.pose.basis, effect.core().orientationSpace(component) != Model.Space.WORLD, matrix);
        effect.transformAttachmentBasis(matrix, effect.renderFraction(fraction));
        var recorded = new Recorded();
        if (geometry instanceof Model.AnnulusGeometry || geometry instanceof Model.ArcBladeGeometry
                || geometry instanceof Model.RingShellGeometry) {
            int detail = geometry instanceof Model.AnnulusGeometry ? 32 : 0;
            new BasicGeometryRenderer().submit(recorded, geometry, detail, s, matrix, LARGE_ORIGIN, new Matrix4f(), false);
        } else {
            float[] mesh = geometry instanceof Model.PyramidGeometry ? BasicMeshes.pyramid()
                    : BasicMeshes.cone(((Model.ConeGeometry) geometry).facets());
            BasicRenderBackend.submitGeometry(recorded, mesh, matrix, s.scaleX * s.geomParam0,
                    s.scaleY * s.geomParam1, s.scaleZ * s.geomParam0, s, LARGE_ORIGIN, new Matrix4f(), false);
        }
        for (double[] point : recorded.points) {
            point[0] += LARGE_ORIGIN.x;
            point[1] += LARGE_ORIGIN.y;
            point[2] += LARGE_ORIGIN.z;
        }
        return recorded;
    }

    private static String describe(String axis, double[] point, RenderBounds b, String geometry, double age, float fraction) {
        return geometry + " age=" + age + " fraction=" + fraction + " axis=" + axis + " point=" + point(point)
                + " bounds=[" + b.minX() + "," + b.minY() + "," + b.minZ() + " .. "
                + b.maxX() + "," + b.maxY() + "," + b.maxZ() + "]";
    }

    private static String point(double[] p) { return "(" + p[0] + "," + p[1] + "," + p[2] + ")"; }

    private static double tolerance(RenderBounds bounds) {
        return 1e-5 * Math.max(1, Math.max(bounds.maxX() - bounds.minX(),
                Math.max(bounds.maxY() - bounds.minY(), bounds.maxZ() - bounds.minZ())));
    }

    private static final class Recorded implements VertexConsumer {
        final List<double[]> points = new ArrayList<>();
        void add(double x, double y, double z) { points.add(new double[]{x, y, z}); }
        @Override public VertexConsumer addVertex(float x, float y, float z) { add(x, y, z); return this; }
        @Override public VertexConsumer setColor(float r,float g,float b,float a){return this;}
        @Override public VertexConsumer setColor(int r,int g,int b,int a){return this;}
        @Override public VertexConsumer setUv(float u,float v){return this;}
        @Override public VertexConsumer setUv1(int u,int v){return this;}
        @Override public VertexConsumer setUv2(int u,int v){return this;}
        @Override public VertexConsumer setNormal(float x,float y,float z){return this;}
    }
}
