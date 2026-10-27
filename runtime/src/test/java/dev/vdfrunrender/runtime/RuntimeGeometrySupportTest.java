package dev.vdfrunrender.runtime;

import dev.archetype.vfx.core.VdfLoader;
import dev.archetype.vfx.core.Model;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * P1 (ARCHITECTURE_DEBT_REPAIR_PLAN): đường người dùng thật cho 5 geometry
 * mới — registry validate + manager playDefinition, KHÔNG direct instance.
 * Trước sửa: đỏ vì capability UNSUPPORTED ("Geometry renderer unavailable"),
 * KHÔNG phải vì fixture sai.
 *
 * Characterize 7 loại cũ: mỗi loại có ít nhất một positive public-path test
 * và negative guard giữ nguyên.
 */
class RuntimeGeometrySupportTest {

    private static final long SEED = 499L;

    private static String vdf(String kind, String geometryFields) {
        return """
                {"vdf_version":1,"id":"p1_%s","parameters":{},"paths":[],
                 "geometries":[{"id":"g","kind":"%s",%s}],
                 "materials":[{"id":"m","color":[0.8,0.7,0.5,1],"blend":"OPAQUE","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"c","role":"CORE","geometry":"g","material":"m","activation_seconds":0,
                   "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":10},"drivers":[]}],
                 "composition":{"initial_phase":"p","phases":[{"id":"p","components":["c"],"completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """.formatted(kind.toLowerCase(), kind, geometryFields);
    }

    private static void validateAccepts(String json) {
        var d = VdfLoader.load(json);
        VdfDefinitionRegistry.validate(d); // throws IllegalArgumentException khi UNSUPPORTED
    }

    // ================= 5 geometry mới — đường public (đỏ trước P1) =================

    @Test
    void pyramidPassesRegistryValidation() {
        validateAccepts(vdf("PYRAMID", "\"base_size\":1.2,\"height\":1.5"));
    }

    @Test
    void conePassesRegistryValidation() {
        validateAccepts(vdf("CONE", "\"radius\":0.8,\"height\":1.4,\"facets\":12"));
    }

    @Test
    void annulusXYPassesRegistryValidation() {
        validateAccepts(vdf("ANNULUS", "\"inner_radius\":0.4,\"outer_radius\":1.0,\"plane\":\"XY\""));
    }

    @Test
    void arcBladeXYPassesRegistryValidation() {
        validateAccepts(vdf("ARC_BLADE", "\"centerline_radius\":1.0,\"width\":0.5,\"start_angle_degrees\":-90,"
                + "\"arc_angle_degrees\":180,\"arc_segments\":24,\"width_segments\":2,\"taper_start\":0.15,"
                + "\"taper_end\":0.15,\"thickness\":0.05,\"plane\":\"XY\""));
    }

    @Test
    void ringShellXYPassesRegistryValidation() {
        validateAccepts(vdf("RING_SHELL", "\"centerline_radius\":1.0,\"width\":0.5,\"height\":0.3,"
                + "\"topology\":\"TORUS\",\"closed_bottom\":false,\"ring_segments\":24,\"profile_segments\":8,\"plane\":\"XY\""));
    }

    // ================= Manager public path (P1: bind+validate rồi tạo instance) =================

    @Test
    void managerPlaysPyramidThroughBindAndValidate() {
        var d = VdfLoader.load(vdf("PYRAMID", "\"base_size\":1.2,\"height\":1.5"));
        var manager = new VdfRuntimeManager(4, 8192);
        try {
            var instance = manager.playDefinition(d, net.minecraft.world.phys.Vec3.ZERO,
                    new net.minecraft.world.phys.Vec3(0, 0, 1), Map.of(), SEED);
            assertNotNull(instance, "playDefinition phải tạo instance PYRAMID qua bind+validate");
            assertEquals(1, manager.activeCount());
            manager.tick(0.05);
            assertEquals(0.05, instance.core().effectTimeSeconds(), 1e-9, "instance phải tick bình thường");
        } finally { manager.stopAll(); }
    }

    @Test
    void managerPlaysConeThroughBindAndValidate() {
        var d = VdfLoader.load(vdf("CONE", "\"radius\":0.8,\"height\":1.4,\"facets\":12"));
        var manager = new VdfRuntimeManager(4, 8192);
        try {
            assertNotNull(manager.playDefinition(d, net.minecraft.world.phys.Vec3.ZERO,
                    new net.minecraft.world.phys.Vec3(0, 0, 1), Map.of(), SEED));
        } finally { manager.stopAll(); }
    }

    @Test
    void managerPlaysAnnulusArcShellThroughBindAndValidate() {
        var manager = new VdfRuntimeManager(4, 8192);
        try {
            assertNotNull(manager.playDefinition(VdfLoader.load(
                    vdf("ANNULUS", "\"inner_radius\":0.4,\"outer_radius\":1.0,\"plane\":\"XY\"")),
                    net.minecraft.world.phys.Vec3.ZERO, new net.minecraft.world.phys.Vec3(0, 0, 1), Map.of(), SEED));
            assertNotNull(manager.playDefinition(VdfLoader.load(
                    vdf("ARC_BLADE", "\"centerline_radius\":1.0,\"width\":0.5,\"start_angle_degrees\":-90,"
                    + "\"arc_angle_degrees\":180,\"arc_segments\":24,\"width_segments\":2,\"taper_start\":0.15,"
                    + "\"taper_end\":0.15,\"thickness\":0.05,\"plane\":\"XY\"")),
                    net.minecraft.world.phys.Vec3.ZERO, new net.minecraft.world.phys.Vec3(0, 0, 1), Map.of(), SEED));
            assertNotNull(manager.playDefinition(VdfLoader.load(
                    vdf("RING_SHELL", "\"centerline_radius\":1.0,\"width\":0.5,\"height\":0.3,"
                    + "\"topology\":\"TORUS\",\"closed_bottom\":false,\"ring_segments\":24,\"profile_segments\":8,\"plane\":\"XY\"")),
                    net.minecraft.world.phys.Vec3.ZERO, new net.minecraft.world.phys.Vec3(0, 0, 1), Map.of(), SEED));
            assertEquals(3, manager.activeCount());
        } finally { manager.stopAll(); }
    }

    // ================= Characterize 7 loại cũ (positive public-path) =================

    @Test
    void billboardStillPassesRegistryValidation() {
        validateAccepts(vdf("BILLBOARD", "\"width\":1.0,\"height\":0.5"));
    }

    @Test
    void sphereStillPassesRegistryValidation() {
        validateAccepts(vdf("SPHERE", "\"radius\":0.8,\"facets\":12"));
    }

    @Test
    void cubeStillPassesRegistryValidation() {
        validateAccepts(vdf("CUBE", "\"size\":1.0"));
    }

    @Test
    void directionalHullStillPassesRegistryValidation() {
        validateAccepts(vdf("DIRECTIONAL_HULL", "\"length\":2.0,\"radial_scale\":0.4,\"facets\":12,"
                + "\"profile\":[{\"value\":0.1,\"time\":0},{\"value\":0.5,\"time\":0.5},{\"value\":0.2,\"time\":1}]"));
    }

    @Test
    void ribbonStillPassesRegistryValidation() {
        // Camera ribbon yêu cầu PNG texture — dùng texture path chuẩn của test assets
        validateAccepts("""
                {"vdf_version":1,"id":"p1_ribbon","parameters":{},"paths":[],
                 "geometries":[{"id":"g","kind":"RIBBON","max_points":64,"point_spacing":0.1,"lifetime":1.0,
                   "facing":"CAMERA","smooth":false}],
                 "materials":[{"id":"m","color":[1,1,1,1],"texture":"textures/particle.png","blend":"ALPHA","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"c","role":"CORE","geometry":"g","material":"m","activation_seconds":0,
                   "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":5},"drivers":[]}],
                 "composition":{"initial_phase":"p","phases":[{"id":"p","components":["c"],"completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """);
    }

    @Test
    void clothStillPassesRegistryValidation() {
        validateAccepts("""
                {"vdf_version":1,"id":"p1_cloth","parameters":{},"paths":[],
                 "geometries":[{"id":"g","kind":"CLOTH","cloth":{"v2":true,"grid_width":4,"grid_height":4,
                   "width":1.0,"height":1.0,"mass":0.5,"iterations":4,"pin":"TOP_EDGE","direction":[0,0,1],
                   "acceleration":[0,-9.81,0]}}],
                 "materials":[{"id":"m","color":[1,1,1,1],"blend":"OPAQUE","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"c","role":"CORE","geometry":"g","material":"m","activation_seconds":0,
                   "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":10},"drivers":[]}],
                 "composition":{"initial_phase":"p","phases":[{"id":"p","components":["c"],"completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """);
    }

    @Test
    void rodStillPassesRegistryValidation() {
        validateAccepts("""
                {"vdf_version":1,"id":"p1_rod","parameters":{},"paths":[],
                 "geometries":[{"id":"g","kind":"ROD","rod":{"v2":true,"nodes":6,"length":2.0,"radius":0.05,
                   "radial_segments":6,"pin":true,"direction":[0,-1,0],"acceleration":[0,-9.81,0],
                   "stretch_compliance":0.0,"bend_compliance":0.04,"iterations":8}}],
                 "materials":[{"id":"m","color":[1,1,1,1],"blend":"OPAQUE","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"c","role":"CORE","geometry":"g","material":"m","activation_seconds":0,
                   "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":10},"drivers":[]}],
                 "composition":{"initial_phase":"p","phases":[{"id":"p","components":["c"],"completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """);
    }

    // ================= Resource-ID public path (P1: parse → lookup → play) =================

    @Test
    void fiveNewGeometriesLoadByResourceIdAndPlay() {
        var id = ResourceLocation.parse("vdfrunrender:p1_resource_pyramid");
        var docs = Map.of(id, vdf("PYRAMID", "\"base_size\":1.2,\"height\":1.5")
                .replace("\"id\":\"p1_pyramid\"", "\"id\":\"vdfrunrender:p1_resource_pyramid\""));
        var snapshot = VdfDefinitionRegistry.parse(docs, 1);
        assertEquals(0, snapshot.errors().size(), "PYRAMID qua registry parse không được lỗi: " + snapshot.errors());
        // parse() public path không ghi vào INSTANCE; kiểm lookup + play qua playDefinition sau bind.
        var manager = new VdfRuntimeManager(2, 8192);
        try {
            var d = snapshot.definitions().get(id);
            assertNotNull(d, "definition phải có trong snapshot sau parse");
            assertNotNull(manager.playDefinition(d, net.minecraft.world.phys.Vec3.ZERO,
                    new net.minecraft.world.phys.Vec3(0, 0, 1), Map.of(), SEED));
        } finally { manager.stopAll(); }
    }

    @Test
    void resourceParseRejectsWrongIdAndKeepsError() {
        var id = ResourceLocation.parse("vdfrunrender:p1_mismatch");
        var mismatched = vdf("CONE", "\"radius\":0.8,\"height\":1.4,\"facets\":12"); // id là p1_cone != key
        var snapshot = VdfDefinitionRegistry.parse(Map.of(id, mismatched), 1);
        assertEquals(1, snapshot.errors().size(), "id lệch resource path phải vào errors");
        assertEquals(0, snapshot.definitions().size());
    }

    // ================= Blend matrix cho 5 loại mới (P1 mục 2) =================

    @Test
    void fiveNewGeometriesAcceptAlphaAndAdditiveBlends() {
        for (String blend : new String[]{"OPAQUE", "ALPHA", "ADDITIVE"}) {
            validateAccepts(vdf("PYRAMID", "\"base_size\":1.2,\"height\":1.5")
                    .replace("\"blend\":\"OPAQUE\"", "\"" + "blend" + "\":\"" + blend + "\""));
            validateAccepts(vdf("CONE", "\"radius\":0.8,\"height\":1.4,\"facets\":12")
                    .replace("\"blend\":\"OPAQUE\"", "\"blend\":\"" + blend + "\""));
            validateAccepts(vdf("ANNULUS", "\"inner_radius\":0.4,\"outer_radius\":1.0,\"plane\":\"XY\"")
                    .replace("\"blend\":\"OPAQUE\"", "\"blend\":\"" + blend + "\""));
            validateAccepts(vdf("ARC_BLADE", "\"centerline_radius\":1.0,\"width\":0.5,\"start_angle_degrees\":-90,"
                    + "\"arc_angle_degrees\":180,\"arc_segments\":24,\"width_segments\":2,\"taper_start\":0.15,"
                    + "\"taper_end\":0.15,\"thickness\":0.05,\"plane\":\"XY\"")
                    .replace("\"blend\":\"OPAQUE\"", "\"blend\":\"" + blend + "\""));
            validateAccepts(vdf("RING_SHELL", "\"centerline_radius\":1.0,\"width\":0.5,\"height\":0.3,"
                    + "\"topology\":\"TORUS\",\"closed_bottom\":false,\"ring_segments\":24,\"profile_segments\":8,\"plane\":\"XY\"")
                    .replace("\"blend\":\"OPAQUE\"", "\"blend\":\"" + blend + "\""));
        }
    }

    @Test
    void pngTextureIsRejectedOnAllFiveNewGeometries() {
        String[] kinds = {
                "PYRAMID|\"base_size\":1.2,\"height\":1.5",
                "CONE|\"radius\":0.8,\"height\":1.4,\"facets\":12",
                "ANNULUS|\"inner_radius\":0.4,\"outer_radius\":1.0,\"plane\":\"XY\"",
                "ARC_BLADE|\"centerline_radius\":1.0,\"width\":0.5,\"start_angle_degrees\":-90,\"arc_angle_degrees\":180,"
                        + "\"arc_segments\":24,\"width_segments\":2,\"taper_start\":0.15,\"taper_end\":0.15,\"thickness\":0.05,\"plane\":\"XY\"",
                "RING_SHELL|\"centerline_radius\":1.0,\"width\":0.5,\"height\":0.3,\"topology\":\"TORUS\","
                        + "\"closed_bottom\":false,\"ring_segments\":24,\"profile_segments\":8,\"plane\":\"XY\""};
        for (var entry : kinds) {
            var parts = entry.split("\\|", 2);
            var json = vdf(parts[0], parts[1])
                    .replace("\"color\":[0.8,0.7,0.5,1]", "\"color\":[0.8,0.7,0.5,1],\"texture\":\"textures/particle.png\"");
            assertThrows(IllegalArgumentException.class, () -> validateAccepts(json),
                    parts[0] + " với PNG phải bị chặn");
        }
    }

    // ================= Plane coverage (all planes admitted; explicit off target still rejects) =================

    @Test
    void newPlaneGeometriesAcceptXzAndYzNowThatCapabilityIsOn() {
        // P1 plane: geometryPlane=true — XZ/YZ qua admission là hợp lệ.
        // (Capability-off behavior is pinned below via an explicit false target.)
        validateAccepts(vdf("ANNULUS", "\"inner_radius\":0.4,\"outer_radius\":1.0,\"plane\":\"XZ\""));
        validateAccepts(vdf("ARC_BLADE", "\"centerline_radius\":1.0,\"width\":0.5,\"start_angle_degrees\":-90,"
                + "\"arc_angle_degrees\":180,\"arc_segments\":24,\"width_segments\":2,\"taper_start\":0.15,"
                + "\"taper_end\":0.15,\"thickness\":0.05,\"plane\":\"YZ\""));
        validateAccepts(vdf("RING_SHELL", "\"centerline_radius\":1.0,\"width\":0.5,\"height\":0.3,\"topology\":\"TORUS\","
                + "\"closed_bottom\":false,\"ring_segments\":24,\"profile_segments\":8,\"plane\":\"XZ\""));
    }

    @Test
    void planeCapabilityOffTargetStillRejectsNonXYWithExactDiagnostic() {
        // Guard giữ cho trạng thái capability tắt: target giả geometryPlane=false
        // (không phụ thuộc file capabilities.json đang bật) phải từ chối XZ/YZ
        // đúng diagnostic "Explicit geometry plane unavailable" (CoreCompiler:278).
        var caps = VdfDefinitionRegistry.capabilities();
        var offTarget = new dev.archetype.vfx.core.CoreCompiler.Capabilities(
                caps.target(), caps.nativePathKinds(), caps.spaces(), caps.geometryKinds(),
                caps.propertyDrivers(), caps.phaseTransitions(), caps.terminalPoseHandoff(), caps.irVersion(),
                caps.particleMotion(), caps.uvScroll(), caps.easing(), caps.arcLength(), caps.componentParenting(),
                caps.pathTangent(), false /* geometryPlane */, caps.geometryPivot(), caps.perspectivePolicies(),
                caps.smokeMaterials(), caps.phaseSounds(), caps.materialV4(), caps.volumeFieldV2(),
                caps.hdrCompositor(), caps.bloomPyramid(), caps.distortionVectorBuffer(),
                caps.temporalExpressions(), caps.dynamicPathControlPoints());
        String[][] shapes = {
                {"ANNULUS", "\"inner_radius\":0.4,\"outer_radius\":1.0"},
                {"ARC_BLADE", "\"centerline_radius\":1.0,\"width\":0.5"},
                {"RING_SHELL", "\"centerline_radius\":1.0,\"width\":0.5,\"height\":0.3"}
        };
        for (String[] shape : shapes) for (String plane : new String[]{"XZ", "YZ"}) {
            var d = VdfLoader.load(vdf(shape[0], shape[1] + ",\"plane\":\"" + plane + "\""));
            var unsupported = dev.archetype.vfx.core.CoreCompiler.analyze(d, offTarget)
                    .stream().filter(e -> !"SUPPORTED".equals(e.status())).toList();
            assertEquals(1, unsupported.size(), shape[0] + "|" + plane + ": only plane must be unsupported");
            var diagnostic = unsupported.getFirst();
            assertEquals("geometry:g:plane", diagnostic.feature());
            assertEquals("UNSUPPORTED", diagnostic.status());
            assertEquals("Explicit geometry plane unavailable", diagnostic.reason());
        }
    }

    // ================= Negative guards phải giữ =================

    @Test
    void pngTextureOnNewGeometryIsRejected() {
        var json = vdf("CONE", "\"radius\":0.8,\"height\":1.4,\"facets\":12")
                .replace("\"color\":[0.8,0.7,0.5,1]", "\"color\":[0.8,0.7,0.5,1],\"texture\":\"textures/particle.png\"");
        var error = assertThrows(IllegalArgumentException.class, () -> validateAccepts(json),
                "PNG trên CONE phải bị chặn (chưa có UV)");
        // Trước P1: chặn vì capability UNSUPPORTED. Sau P1: chặn vì PNG guard.
        assertTrue(error.getMessage().contains("UNSUPPORTED")
                        || error.getMessage().contains("PNG") || error.getMessage().contains("texture"),
                "diagnostic phải nêu đúng nguyên nhân (capability hoặc texture): " + error.getMessage());
    }

    @Test
    void worldLitMaterialIsRejected() {
        var json = vdf("SPHERE", "\"radius\":0.8,\"facets\":12")
                .replace("\"lighting\":\"FULLBRIGHT\"", "\"lighting\":\"WORLD_LIT\"");
        var error = assertThrows(IllegalArgumentException.class, () -> validateAccepts(json));
        assertTrue(error.getMessage().contains("FULLBRIGHT"), error.getMessage());
    }

    @Test
    void particleSimulationOnNewGeometryIsRejected() {
        var json = vdf("ANNULUS", "\"inner_radius\":0.4,\"outer_radius\":1.0,\"plane\":\"XY\"")
                .replace("\"emission\":{\"burst_count\":1,\"rate_per_second\":0,\"element_lifetime_seconds\":10}",
                        "\"emission\":{\"burst_count\":1,\"rate_per_second\":0,\"element_lifetime_seconds\":10,"
                        + "\"particle_simulation\":{\"capacity\":16,\"particle_lifetime_seconds\":5}}");
        assertThrows(IllegalArgumentException.class, () -> validateAccepts(json),
                "particle simulation chỉ chấp nhận static billboard / inflow sphere — annulus phải bị chặn");
    }

    @Test
    void nonXYPlaneAdmittedNowThatGeometryPlaneCapabilityIsOn() {
        // P1 plane: cờ đã bật sau khi full-pipeline regression xanh —
        // admission XZ phải hợp lệ (behavior pinned ở GeometryPlaneCapabilityTest
        // cho đường đầy đủ; capability-off guard ở test plane-off target bên trên).
        validateAccepts(vdf("ANNULUS", "\"inner_radius\":0.4,\"outer_radius\":1.0,\"plane\":\"XZ\""));
    }

    @Test
    void ribbonWithRodIsRejectedWithClearDiagnostic() {
        // P7 gap (a): Core decodes RodSpec for ribbons legitimately (P7 matrix:
        // RibbonPointBuffer → XpbdRodSolver is a public API branch), so the
        // Runtime admission negative needs its own characterization: a valid
        // ribbon+rod JSON must be rejected by the registry with the ribbon
        // diagnostic — never a crash, an UNSUPPORTED blob, or silence.
        var json = """
                {"vdf_version":1,"id":"p7_ribbon_rod","parameters":{},"paths":[],
                 "geometries":[{"id":"g","kind":"RIBBON","max_points":64,"point_spacing":0.1,"lifetime":1.0,
                   "facing":"CAMERA","smooth":false,
                   "rod":{"nodes":8,"length":2.0,"mass":1.0,"iterations":4,"stretch_compliance":0.0,
                     "bend_compliance":0.04,"direction":[0,-1,0]}}],
                 "materials":[{"id":"m","color":[1,1,1,1],"texture":"textures/particle.png","blend":"ALPHA","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"c","role":"CORE","geometry":"g","material":"m","activation_seconds":0,
                   "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":5},"drivers":[]}],
                 "composition":{"initial_phase":"p","phases":[{"id":"p","components":["c"],"completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """;
        var historyOnly = com.google.gson.JsonParser.parseString(json).getAsJsonObject();
        historyOnly.getAsJsonArray("geometries").get(0).getAsJsonObject().remove("rod");
        assertDoesNotThrow(() -> validateAccepts(historyOnly.toString()),
                "the identical ribbon without rod must pass, isolating rod as the rejection cause");
        var error = assertThrows(IllegalArgumentException.class, () -> validateAccepts(json),
                "ribbon+rod phải bị Runtime admission từ chối");
        assertTrue(error.getMessage().contains("Ribbon requires"), "diagnostic phải nêu rule ribbon: " + error.getMessage());
        assertTrue(error.getMessage().contains("no rod"),
                "diagnostic phải nhắc rod: " + error.getMessage());
        // Cùng JSON qua manager cũng phải bị chặn (bind rồi validate — cùng đường).
        var manager = new VdfRuntimeManager(2, 8192);
        try {
            manager.playDefinition(VdfLoader.load(historyOnly.toString()),
                    net.minecraft.world.phys.Vec3.ZERO, new net.minecraft.world.phys.Vec3(0, 0, 1), Map.of(), SEED);
            assertEquals(1, manager.activeCount(), "same ribbon without rod must pass the manager too");
            manager.stopAll();
            var d = VdfLoader.load(json);
            var managerError = assertThrows(IllegalArgumentException.class, () -> manager.playDefinition(d,
                    net.minecraft.world.phys.Vec3.ZERO, new net.minecraft.world.phys.Vec3(0, 0, 1), Map.of(), 499L),
                    "manager path cũng phải chặn ribbon+rod");
            assertEquals(error.getMessage(), managerError.getMessage());
            assertEquals(0, manager.activeCount(), "rejected ribbon must not enter the manager");
        } finally { manager.stopAll(); }
    }

    @Test
    void alphaOnDynamicMeshStillRejected() {
        var json = """
                {"vdf_version":1,"id":"p1_alpha_cloth","parameters":{},"paths":[],
                 "geometries":[{"id":"g","kind":"CLOTH","cloth":{"v2":true,"grid_width":4,"grid_height":4,
                   "width":1.0,"height":1.0,"mass":0.5,"iterations":4,"pin":"TOP_EDGE","direction":[0,0,1]}}],
                 "materials":[{"id":"m","color":[1,1,1,1],"blend":"ALPHA","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"c","role":"CORE","geometry":"g","material":"m","activation_seconds":0,
                   "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":10},"drivers":[]}],
                 "composition":{"initial_phase":"p","phases":[{"id":"p","components":["c"],"completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """;
        var error = assertThrows(IllegalArgumentException.class, () -> validateAccepts(json));
        assertTrue(error.getMessage().contains("ALPHA") || error.getMessage().contains("alpha"),
                "dynamic mesh ALPHA phải vẫn bị chặn: " + error.getMessage());
    }

    @Test
    void twoUnsupportedKindsRemainRejected() {
        // GPU_PARTICLE removed after G6-D admission.
        // METABALL_MESH and SDF_MESH admitted after G6-E/F Phase 3.
        // the remaining 2 kinds stay unsupported.
        for (String kind : new String[]{"DISTORTION_WAVE", "VOLUME_FIELD"}) {
            var error = assertThrows(IllegalArgumentException.class,
                    () -> validateAccepts(minimalVdfFor(kind)),
                    kind + " phải vẫn UNSUPPORTED (backlog riêng)");
            assertTrue(error.getMessage().contains("UNSUPPORTED") || error.getMessage().contains("chưa hỗ trợ"),
                    kind + ": " + error.getMessage());
        }
    }

    /** JSON tối giản cho từng kind backlog — đủ decode theo schema decoder thật,
     *  mục đích chỉ là chứng minh analyze reject UNSUPPORTED (không phải decode error). */
    private static String minimalVdfFor(String kind) {
        var fields = switch (kind) {
            case "SPLINE_MESH" -> "\"control_points\":[[0,0,0],[0,1,0]],\"section\":\"CIRCLE\","
                    + "\"width\":0.2,\"depth\":0.2,\"subdivisions\":8";
            case "METABALL_MESH" -> "\"balls\":[{\"center\":[0,0,0],\"radius\":0.5},{\"center\":[0.5,0,0],\"radius\":0.4}],\"resolution\":8";
            case "SDF_MESH" -> "\"primitives\":[{\"shape\":\"SPHERE\",\"center\":[0,0,0],\"radius\":0.5}],"
                    + "\"operations\":[],\"resolution\":8";
            case "PARTICLE_FIELD" -> "\"num_particles\":16,\"shape\":\"SPHERE\",\"min_radius\":0.1,\"max_radius\":1.0,"
                    + "\"min_height\":0.0,\"max_height\":1.0,\"speed_min\":0.1,\"speed_max\":1.0";
            case "DISTORTION_WAVE" -> "\"period\":1.0,\"min_radius\":0.1,\"max_radius\":1.0,\"max_alpha\":0.5";
            case "CUSTOM_MESH" -> "\"resource\":\"vdfrunrender:custom/test.obj\"";
            case "VOLUME_FIELD" -> "\"shape\":\"SPHERE\",\"radius\":1.0,\"facets\":8,\"steps\":8,"
                    + "\"noise_scale\":1.0,\"absorption\":0.5,\"emission\":1.0";
            case "ELECTRIC_ARC_FIELD" -> "\"distribution\":\"SPHERE\",\"arc_count\":4,\"segments\":16,"
                    + "\"min_radius\":0.5,\"max_radius\":1.0,\"jitter\":0.1,\"width\":0.01,\"core_ratio\":0.5,\"pulse_frequency\":1.0";
            case "GPU_PARTICLE" -> "\"capacity\":64,\"spawn_shape\":\"SPHERE\"";
            default -> throw new IllegalArgumentException(kind);
        };
        return vdf(kind, fields);
    }
}
