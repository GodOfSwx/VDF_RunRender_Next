package dev.vdfrunrender.render;

import dev.archetype.vfx.core.Model;
import dev.vdfrunrender.runtime.VdfInstance;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * R1/R2 contract regression (BASIC_GEOMETRY_REPAIR_PLAN §5): đường logic
 * VdfInstance → RenderQuality.prepare → mesh phải cho cone topology hợp lệ.
 *
 * L1 repro: hai lượt prepare lấy authored facets chỉ cho sphere/hull
 * (RenderQuality.java:100/129) — cone nhận authored=0 → facets=0 →
 * BasicMeshes.cone(0) sinh mesh rỗng → submitted=0.
 */
class BasicGeometryContractTest {

    private static final String CONE_VDF = """
            {"vdf_version":1,"id":"contract_cone","parameters":{},"paths":[],
             "geometries":[{"id":"g","kind":"CONE","radius":0.8,"height":1.4,"facets":12}],
             "materials":[{"id":"m","color":[0.3,0.8,0.5,1],"blend":"OPAQUE","lighting":"FULLBRIGHT"}],
             "components":[{"id":"c","role":"CORE","geometry":"g","material":"m","activation_seconds":0,
               "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":30},"drivers":[]}],
             "composition":{"initial_phase":"p","phases":[{"id":"p","components":["c"],"completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
            """;

    private static VdfInstance preparedCone(RenderQuality quality) {
        var def = dev.vdfrunrender.runtime.FlightDocuments.load(CONE_VDF);
        var instance = new VdfInstance(def, new net.minecraft.world.phys.Vec3(0, 0, 0),
                new net.minecraft.world.phys.Vec3(0, 0, 1), java.util.Map.of(), 499L);
        for (int i = 0; i < 5; i++) instance.tick(0.05);
        quality.reset();
        quality.setEnabled(true);
        quality.prepare(java.util.List.of(instance), new net.minecraft.world.phys.Vec3(0, 0, 3), 0.5f,
                new Matrix4f().setPerspective((float) Math.toRadians(60), 1.5f, 0.05f, 100), 480, 1.0f);
        return instance;
    }

    /**
     * R1: sau quality.prepare, admission của component cone phải true và
     * selected facets khác 0. Hành vi lỗi (đỏ): plan ghi facets=0 cho cone
     * vì authored chỉ đọc sphere/hull.
     */
    @Test
    void coneQualityPlanSelectsNonZeroFacetsAndAdmits() {
        RenderQuality quality = new RenderQuality();
        quality.budgets(65536, 16384);
        var instance = preparedCone(quality);

        assertTrue(quality.component(instance, 0),
                "cone gần camera, đủ budget: phải được admission");
        int selected = quality.facets(instance, 0, 12);
        assertTrue(selected >= 3,
                "selected facets phải hợp lệ (>=3), got " + selected + " — L1: plan ghi facets=0");

        // Mesh theo selected facets phải không rỗng và đủ đỉnh màu
        float[] mesh = BasicMeshes.cone(selected);
        assertTrue(mesh.length > 0, "cone(0) sinh mesh rỗng — L1");
        assertEquals(2 * selected * 12, mesh.length,
                "cone detail F: 2F quads (mantle+base) × 12 float");
    }

    /**
     * R1 count: cost reserve phải khớp mesh thật — cone 12 facets = 24 quads
     * = 96 vertices màu (RenderQuality.vertices qua đường shape).
     */
    @Test
    void coneVertexCostMatchesActualMesh() {
        var cone = new Model.ConeGeometry(0.8, 1.4, 12);
        long cost = RenderQuality.vertices(cone, 12, false, false);
        float[] mesh = BasicMeshes.cone(12);
        assertEquals(mesh.length / 3, cost,
                "cost phải bằng số vertex mesh thật (L1: count/emitter khác nhau)");
        long wireCost = RenderQuality.vertices(cone, 12, false, true);
        assertEquals(mesh.length / 3 * 2, wireCost, "wire phát gấp đôi vertex màu");
    }

    /**
     * R1: pyramid — geometry tĩnh không có khái niệm facets — cũng không
     * được nhận facets=0 gây path đặc biệt; admission phải như thường.
     */
    @Test
    void pyramidQualityPlanAdmitsStaticGeometry() {
        RenderQuality quality = new RenderQuality();
        quality.budgets(65536, 16384);
        var def = dev.vdfrunrender.runtime.FlightDocuments.load("""
                {"vdf_version":1,"id":"contract_pyramid","parameters":{},"paths":[],
                 "geometries":[{"id":"g","kind":"PYRAMID","base_size":1.2,"height":1.5}],
                 "materials":[{"id":"m","color":[0.9,0.6,0.2,1],"blend":"OPAQUE","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"c","role":"CORE","geometry":"g","material":"m","activation_seconds":0,
                   "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":30},"drivers":[]}],
                 "composition":{"initial_phase":"p","phases":[{"id":"p","components":["c"],"completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """);
        var instance = new VdfInstance(def, new net.minecraft.world.phys.Vec3(0, 0, 0),
                new net.minecraft.world.phys.Vec3(0, 0, 1), java.util.Map.of(), 499L);
        for (int i = 0; i < 5; i++) instance.tick(0.05);
        quality.reset();
        quality.setEnabled(true);
        quality.prepare(java.util.List.of(instance), new net.minecraft.world.phys.Vec3(0, 0, 3), 0.5f,
                new Matrix4f().setPerspective((float) Math.toRadians(60), 1.5f, 0.05f, 100), 480, 1.0f);
        assertTrue(quality.component(instance, 0), "pyramid phải được admission");
    }

    /**
     * R2: cone mesh phải đúng bán kính — unit radius là 1 (không phải 0.5)
     * để backend nhân trực tiếp geomParam0=radius. Oracle: 12 facets, đỉnh
     * đáy ở radial distance 1.0, y=-0.5; apex y=+0.5.
     */
    @Test
    void coneUnitMeshUsesUnitRadius() {
        float[] mesh = BasicMeshes.cone(12);
        boolean foundBase = false;
        for (int i = 0; i < mesh.length; i += 3) {
            float y = mesh[i + 1];
            if (y != -0.5f) continue;
            float x = mesh[i], z = mesh[i + 2];
            if (x == 0 && z == 0) continue; // base center of the fan
            float radial = (float) Math.sqrt(x * x + z * z);
            assertEquals(1.0, radial, 1e-5, "đáy cone: radial phải = 1.0 (unit radius), got " + radial);
            foundBase = true;
        }
        assertTrue(foundBase, "cone phải có đáy y=-0.5 với đỉnh vành");
        boolean apex = false;
        for (int i = 1; i < mesh.length; i += 3) if (mesh[i] == 0.5f) apex = true;
        assertTrue(apex, "cone phải có apex y=+0.5");
    }

    // ==================== R3: ANNULUS ====================

    /**
     * Annulus mesh phải scale theo ratio authored (inner/outer) tại build —
     * backend chỉ nhân outerRadius một lần. Oracle: 8 segments, inner/outer
     * (0.4, 1.0) — bán kính các đỉnh trong [0.4, 1.0], có cả hai biên.
     */
    @Test
    void annulusMeshScalesBothRadiiByAuthoredRatio() {
        var geometry = new Model.AnnulusGeometry(0.4, 1.0, Model.GeometryPlane.XY);
        float[] mesh = BasicMeshes.annulus(geometry, 8);
        assertEquals(8 * 12, mesh.length, "annulus: 1 dải quad/segment (NO_CULL), 8 segments");
        double minR = Double.MAX_VALUE, maxR = 0;
        for (int i = 0; i < mesh.length; i += 3) {
            double r = Math.sqrt(mesh[i] * mesh[i] + (mesh[i + 1] * mesh[i + 1] + mesh[i + 2] * mesh[i + 2]));
            minR = Math.min(minR, r); maxR = Math.max(maxR, r);
        }
        assertEquals(0.4, minR, 1e-5, "phải có đỉnh ở inner radius 0.4");
        assertEquals(1.0, maxR, 1e-5, "phải có đỉnh ở outer radius 1.0");
    }

    /** inner=0 tạo đĩa đặc (fan) — không còn lỗ; các đỉnh trải từ tâm ra biên. */
    @Test
    void annulusInnerZeroIsAFanDisc() {
        var geometry = new Model.AnnulusGeometry(0.0, 1.0, Model.GeometryPlane.XY);
        float[] mesh = BasicMeshes.annulus(geometry, 8);
        assertEquals(8 * 12, mesh.length, "inner=0: vẫn 1 dải quad/segment (fan)");
        boolean centerSeen = false;
        double maxR = 0;
        for (int i = 0; i < mesh.length; i += 3) {
            double r = Math.sqrt(mesh[i] * mesh[i] + (mesh[i + 1] * mesh[i + 1] + mesh[i + 2] * mesh[i + 2]));
            if (r < 1e-6) centerSeen = true;
            maxR = Math.max(maxR, r);
        }
        assertTrue(centerSeen, "inner=0: phải có đỉnh tâm (fan)");
        assertEquals(1.0, maxR, 1e-5);
    }

    /** Plane XZ/YZ: trục vuông góc bằng 0 theo quy ước Core sampler (dòng 110-114). */
    @Test
    void annulusRespectsAuthoredPlane() {
        var xz = new Model.AnnulusGeometry(0.4, 1.0, Model.GeometryPlane.XZ);
        float[] m = BasicMeshes.annulus(xz, 8);
        for (int i = 1; i < m.length; i += 3)
            assertEquals(0f, m[i], 1e-6f, "annulus XZ: y=0 (quy ước Core)");
        var yz = new Model.AnnulusGeometry(0.4, 1.0, Model.GeometryPlane.YZ);
        float[] n = BasicMeshes.annulus(yz, 8);
        for (int i = 0; i < n.length; i += 3)
            assertEquals(0f, n[i], 1e-6f, "annulus YZ: x=0 (quy ước Core)");
    }

    // ==================== R4: ARC_BLADE ====================

    /**
     * Arc theo công thức Core (sampler 117-135): radial = R ± W/2 × taper(s),
     * taper dùng smoothstep của Core. Oracle taperStart=taperEnd=0.2, kiểm
     * s=0/0.1/0.2/0.5/0.8/0.9/1 → 0/0.5/1/1/1/0.5/0.
     */
    @Test
    void arcBladeWidthFollowsCoreTaperProfile() {
        double[] sValues = {0, 0.1, 0.2, 0.5, 0.8, 0.9, 1.0};
        double[] expected = {0, 0.5, 1, 1, 1, 0.5, 0};
        for (int i = 0; i < sValues.length; i++) {
            double got = dev.archetype.vfx.core.GeometrySurfaceSpawnSampler.taper(0.2, 0.2, sValues[i]);
            assertEquals(expected[i], got, 1e-6, "taper(" + sValues[i] + ") phải theo smoothstep Core");
        }
        // Mesh với taper 0.2/0.2: width tại giữa = W đầy đủ
        var arc = new Model.ArcBladeGeometry(1.0, 0.5, -90, 180, 24, 2, 0.2, 0.2, 0.0, Model.GeometryPlane.XY);
        float[] mesh = BasicMeshes.arcBlade(arc);
        // Tìm đỉnh giữa cung (s≈0.5): radial khoảng R=1.0 ± kiểm width đầy
        double maxRadialSpan = 0;
        for (int i = 0; i < mesh.length; i += 3) {
            double radial = Math.sqrt(mesh[i] * mesh[i] + (mesh[i + 1] * mesh[i + 1] + mesh[i + 2] * mesh[i + 2]));
            maxRadialSpan = Math.max(maxRadialSpan, radial);
        }
        assertEquals(1.25, maxRadialSpan, 1e-4, "taper giữa cung = 1 → outer = R + W/2 = 1.25");
    }

    /** Arc count theo bảng §4.1: S=24/B=2, thickness=0 → Q=S*B → 192 vertex màu. */
    @Test
    void arcBladeFlatCountMatchesPlanTable() {
        var flat = new Model.ArcBladeGeometry(1.0, 0.5, -90, 180, 24, 2, 0.0, 0.0, 0.0, Model.GeometryPlane.XY);
        assertEquals(192, BasicGeometryTopology.vertexCount(flat, 24, false));
        assertEquals(384, BasicGeometryTopology.vertexCount(flat, 24, true));
        // Solid taper 0.2/0.2: Q=2*S*B+2*S+2*B*2caps → 576 màu
        var solid = new Model.ArcBladeGeometry(1.0, 0.5, -90, 180, 24, 2, 0.2, 0.2, 0.05, Model.GeometryPlane.XY);
        assertEquals(576, BasicGeometryTopology.vertexCount(solid, 24, false));
        // Solid không taper: caps hai đầu → 592
        var solidNoTaper = new Model.ArcBladeGeometry(1.0, 0.5, -90, 180, 24, 2, 0.0, 0.0, 0.05, Model.GeometryPlane.XY);
        assertEquals(592, BasicGeometryTopology.vertexCount(solidNoTaper, 24, false));
        // Sweep 360 không taper: seam khép, không cap → 576
        var full = new Model.ArcBladeGeometry(1.0, 0.5, 0, 360, 24, 2, 0.0, 0.0, 0.05, Model.GeometryPlane.XY);
        assertEquals(576, BasicGeometryTopology.vertexCount(full, 24, false));
    }

    // ==================== R5: RING_SHELL ====================

    /**
     * TORUS theo contract §3: radial = R + (W/2)·cos(phi), axial = (H/2)·sin(phi).
     * Oracle profile=8: kiểm radial max/min = R±W/2, axial max/min = ±H/2.
     */
    @Test
    void torusMeshMatchesCoreFormula() {
        var torus = new Model.RingShellGeometry(1.0, 0.5, 0.3, Model.RingShellTopology.TORUS,
                false, 16, 8, Model.GeometryPlane.XZ);
        float[] mesh = BasicMeshes.ringShell(torus);
        double minRadial = Double.MAX_VALUE, maxRadial = 0, minAxial = Double.MAX_VALUE, maxAxial = -Double.MAX_VALUE;
        for (int i = 0; i < mesh.length; i += 3) {
            double radial = Math.sqrt(mesh[i] * mesh[i] + mesh[i + 2] * mesh[i + 2]);
            double axial = mesh[i + 1];
            minRadial = Math.min(minRadial, radial); maxRadial = Math.max(maxRadial, radial);
            minAxial = Math.min(minAxial, axial); maxAxial = Math.max(maxAxial, axial);
        }
        assertEquals(0.75, minRadial, 1e-4, "TORUS: min radial = R - W/2 = 0.75");
        assertEquals(1.25, maxRadial, 1e-4, "TORUS: max radial = R + W/2 = 1.25");
        assertEquals(-0.15, minAxial, 1e-4, "TORUS: min axial = -H/2 = -0.15");
        assertEquals(0.15, maxAxial, 1e-4, "TORUS: max axial = +H/2 = 0.15");
    }

    /**
     * DOME theo contract §3: radial = R - (W/2)·cos(phi), axial = H·sin(phi),
     * phi∈[0,π]. Oracle profile=4: đáy axial=0, đỉnh axial=H, radial đáy = R+W/2.
     */
    @Test
    void domeMeshMatchesCoreFormula() {
        var dome = new Model.RingShellGeometry(1.0, 0.5, 0.3, Model.RingShellTopology.DOME,
                false, 16, 4, Model.GeometryPlane.XZ);
        float[] mesh = BasicMeshes.ringShell(dome);
        double maxRadial = 0, minRadial = Double.MAX_VALUE, maxAxial = -Double.MAX_VALUE;
        for (int i = 0; i < mesh.length; i += 3) {
            double radial = Math.sqrt(mesh[i] * mesh[i] + mesh[i + 2] * mesh[i + 2]);
            double axial = mesh[i + 1];
            maxRadial = Math.max(maxRadial, radial); minRadial = Math.min(minRadial, radial);
            maxAxial = Math.max(maxAxial, axial);
        }
        assertEquals(1.25, maxRadial, 1e-4, "DOME đáy: radial = R + W/2 = 1.25");
        assertEquals(0.3, maxAxial, 1e-4, "DOME đỉnh: axial = H = 0.3");
        assertTrue(minRadial > 0.1, "DOME đỉnh co về R - W/2 = 0.75, got min " + minRadial);
    }

    /** Shell count bảng §4.1: R=16/P=4 — TORUS 256; DOME mở 256; đóng đáy 320. */
    @Test
    void shellCountsMatchPlanTable() {
        var torus = new Model.RingShellGeometry(1.0, 0.5, 0.3, Model.RingShellTopology.TORUS,
                false, 16, 4, Model.GeometryPlane.XZ);
        assertEquals(256, BasicGeometryTopology.vertexCount(torus, 16, false));
        var domeOpen = new Model.RingShellGeometry(1.0, 0.5, 0.3, Model.RingShellTopology.DOME,
                false, 16, 4, Model.GeometryPlane.XZ);
        assertEquals(256, BasicGeometryTopology.vertexCount(domeOpen, 16, false));
        var domeClosed = new Model.RingShellGeometry(1.0, 0.5, 0.3, Model.RingShellTopology.DOME,
                true, 16, 4, Model.GeometryPlane.XZ);
        assertEquals(320, BasicGeometryTopology.vertexCount(domeClosed, 16, false));
        assertEquals(640, BasicGeometryTopology.vertexCount(domeClosed, 16, true));
    }
}
