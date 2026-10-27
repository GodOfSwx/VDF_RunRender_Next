package dev.vdfrunrender.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.VdfLoader;
import dev.vdfrunrender.runtime.VdfDefinitionRegistry;
import dev.vdfrunrender.runtime.VdfRuntimeManager;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * P1 plane capability (ARCHITECTURE_DEBT_REPAIR_PLAN, Bước 1 — TDD đỏ trước khi bật cờ).
 *
 * 3 geometry chịu plane (ANNULUS / ARC_BLADE / RING_SHELL) × 3 plane (XY/XZ/YZ)
 * qua ĐƯỜNG THẬT: registry validate → manager.playDefinition → quality →
 * BasicGeometryRenderer recording submission. Oracle tọa độ độc lập lấy từ
 * quy ước Core sampler (GeometrySurfaceSpawnSampler dòng 110-177):
 *   annulus: XY(x,y,0) / XZ(x,0,y) / YZ(0,x,y)
 *   arc + shell: XZ negate trục thứ hai: XY(x,y,axial) / XZ(x,axial,−y) / YZ(axial,x,y)
 *
 * Trước khi bật geometryPlane: XY là đối chứng (xanh), XZ/YZ phải đỏ đúng
 * diagnostic capability "Explicit geometry plane unavailable" (CoreCompiler:278) —
 * không phải lỗi khác. Sau khi bật: mọi tổ hợp xanh với reserved == submitted
 * và tọa độ thuộc plane đúng.
 */
class GeometryPlaneCapabilityTest {

    private static final long SEED = 499L;

    /** Minimal recording consumer — same contract as pipeline tests. */
    private static final class Points implements VertexConsumer {
        final List<float[]> values = new ArrayList<>();
        @Override public VertexConsumer addVertex(float x, float y, float z) {
            values.add(new float[]{x, y, z}); return this;
        }
        @Override public VertexConsumer setColor(float r, float g, float b, float a) { return this; }
        @Override public VertexConsumer setColor(int r, int g, int b, int a) { return this; }
        @Override public VertexConsumer setUv(float u, float v) { return this; }
        @Override public VertexConsumer setUv1(int u, int v) { return this; }
        @Override public VertexConsumer setUv2(int u, int v) { return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { return this; }
    }

    private static String vdf(String kind, String fields, String plane) {
        return """
                {"vdf_version":1,"id":"plane_%s_%s","parameters":{},"paths":[],
                 "geometries":[{"id":"g","kind":"%s",%s,"plane":"%s"}],
                 "materials":[{"id":"m","color":[0.8,0.7,0.5,1],"blend":"OPAQUE","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"c","role":"CORE","geometry":"g","material":"m","activation_seconds":0,
                   "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":30},"drivers":[]}],
                 "composition":{"initial_phase":"p","phases":[{"id":"p","components":["c"],"completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """.formatted(kind.toLowerCase(), plane, kind, fields, plane);
    }

    private static final String ANNULUS = "\"inner_radius\":0.4,\"outer_radius\":1.0";
    private static final String ARC = "\"centerline_radius\":1.0,\"width\":0.5,\"start_angle_degrees\":0,"
            + "\"arc_angle_degrees\":180,\"arc_segments\":24,\"width_segments\":2,\"taper_start\":0.15,"
            + "\"taper_end\":0.15,\"thickness\":0.05";
    private static final String SHELL = "\"centerline_radius\":1.0,\"width\":0.5,\"height\":0.3,"
            + "\"topology\":\"TORUS\",\"closed_bottom\":false,\"ring_segments\":24,\"profile_segments\":8";

    /** Ordered XY vertices are the geometry baseline; expected plane transforms
     * are independent algebra, not the renderer's mapping helper. Comparing every
     * vertex also detects a wrong sign on a symmetric ring that bounds cannot detect. */
    private static void assertPlaneCoordinates(String geometry, String plane,
                                               List<float[]> xy, List<float[]> vertices) {
        assertEquals(xy.size(), vertices.size(), geometry + "|" + plane + ": topology changed");
        for (int i = 0; i < xy.size(); i++) {
            float[] source = xy.get(i), actual = vertices.get(i);
            double x = source[0], y = source[1], z = source[2];
            if (geometry.equals("ANNULUS")) assertEquals(0, z, 1e-6, "XY annulus must be flat");
            double[] expected = switch (plane) {
                case "XY" -> new double[]{x, y, z};
                case "XZ" -> geometry.equals("ANNULUS") ? new double[]{x, 0, y} : new double[]{x, z, -y};
                case "YZ" -> geometry.equals("ANNULUS") ? new double[]{0, x, y} : new double[]{z, x, y};
                default -> throw new AssertionError(plane);
            };
            for (int axis = 0; axis < 3; axis++) {
                assertTrue(Float.isFinite(actual[axis]), geometry + "|" + plane + ": non-finite vertex");
                assertEquals(expected[axis], actual[axis], 1e-6,
                        geometry + "|" + plane + " vertex=" + i + " axis=" + axis);
            }
        }
    }

    private static void runPlaneCase(String kind, String fields, String plane) {
        var xy = runFullPipeline(kind, fields, "XY");
        var actual = plane.equals("XY") ? xy : runFullPipeline(kind, fields, plane);
        assertPlaneCoordinates(kind, plane, xy, actual);
    }

    private static List<float[]> runFullPipeline(String kind, String fields, String plane) {
        var json = vdf(kind, fields, plane);
        // 1) Registry validate — public admission path.
        var d = VdfLoader.load(json);
        VdfDefinitionRegistry.validate(d); // throws with UNSUPPORTED while the flag is off
        // 2) Manager play — bind + validate + instance.
        var manager = new VdfRuntimeManager(4, 8192);
        try {
            var effect = manager.playDefinition(d, net.minecraft.world.phys.Vec3.ZERO,
                    new net.minecraft.world.phys.Vec3(0, 0, 1), Map.of(), SEED);
            for (int i = 0; i < 5; i++) manager.tick(0.05);
            assertEquals(1, manager.activeCount());
            // 3) Quality + recording submission through the real renderer path.
            effect.prepareRender(1);
            var quality = new dev.vdfrunrender.render.RenderQuality();
            quality.prepare(manager.active(), net.minecraft.world.phys.Vec3.ZERO, 1, null, 0, 1);
            assertTrue(quality.component(effect, 0), kind + "|" + plane + " must be admitted");
            var renderer = new dev.vdfrunrender.render.BasicGeometryRenderer();
            var consumer = new Points();
            var geometry = (Model.GeometrySpec) effect.definition().geometries()
                    .get(effect.definition().components().get(effect.current.ids[0]).geometry()).spec();
            effect.sampleComponent(0, 1);
            var s = effect.sample;
            double[] matrix = {1, 0, 0, 0, 1, 0, 0, 0, 1};
            renderer.submit(consumer, geometry,
                    dev.vdfrunrender.render.BasicGeometryTopology.authoredDetail(geometry),
                    s, matrix, net.minecraft.world.phys.Vec3.ZERO, new org.joml.Matrix4f(), false);
            assertTrue(consumer.values.size() > 0, kind + "|" + plane + " submitted no vertices");
            assertEquals(consumer.values.size(), quality.stats().reservedVertices(),
                    kind + "|" + plane + ": reserved must equal submitted");
            // 4) Every submitted world-space vertex must be enclosed, not just
            // have a known/non-empty bounds result. Camera and view are identity here.
            var bounds = new dev.vdfrunrender.render.RenderBounds();
            bounds.sample(effect, 1);
            assertFalse(bounds.isUnknown(), kind + "|" + plane + ": bounds must be known");
            assertFalse(bounds.isEmpty(), kind + "|" + plane + ": bounds must be non-empty");
            for (float[] p : consumer.values) {
                assertTrue(p[0] >= bounds.minX() - 1e-5 && p[0] <= bounds.maxX() + 1e-5
                                && p[1] >= bounds.minY() - 1e-5 && p[1] <= bounds.maxY() + 1e-5
                                && p[2] >= bounds.minZ() - 1e-5 && p[2] <= bounds.maxZ() + 1e-5,
                        kind + "|" + plane + ": vertex outside bounds " + java.util.Arrays.toString(p));
            }
            return consumer.values;
        } finally { manager.stopAll(); }
    }

    // ===== XY control group — must stay green before and after the flag flip =====

    @Test
    void xyControlGroupStaysGreen() {
        runPlaneCase("ANNULUS", ANNULUS, "XY");
        runPlaneCase("ARC_BLADE", ARC, "XY");
        runPlaneCase("RING_SHELL", SHELL, "XY");
    }

    // ===== XZ/YZ — đỏ đúng diagnostic capability trước khi bật cờ =====

    @Test
    void annulusXzPassesFullPipeline() { runPlaneCase("ANNULUS", ANNULUS, "XZ"); }

    @Test
    void annulusYzPassesFullPipeline() { runPlaneCase("ANNULUS", ANNULUS, "YZ"); }

    @Test
    void arcBladeXzPassesFullPipeline() { runPlaneCase("ARC_BLADE", ARC, "XZ"); }

    @Test
    void arcBladeYzPassesFullPipeline() { runPlaneCase("ARC_BLADE", ARC, "YZ"); }

    @Test
    void ringShellXzPassesFullPipeline() { runPlaneCase("RING_SHELL", SHELL, "XZ"); }

    @Test
    void ringShellYzPassesFullPipeline() { runPlaneCase("RING_SHELL", SHELL, "YZ"); }
}
