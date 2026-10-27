package dev.vdfrunrender.runtime;

import dev.archetype.vfx.core.VdfLoader;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

/**
 * G6-A CUSTOM_MESH — TDD đỏ trước khi triển khai (A3 bước 2 theo
 * G6-A-CUSTOM-MESH-DESIGN.md bản 5).
 *
 * Phạm vi test NÀY (headless, không client):
 * - Admission: CUSTOM_MESH hợp lệ Core-level phải bị Runtime validate từ
 *   chối đúng diagnostic "Geometry renderer unavailable" CHO ĐẾN KHI
 *   capability bật (bật capability là bước CUỐI của A3 — test
 *   basicCustomMeshPassesNormalAdmission flip đỏ→xanh khi đó).
 * - Preflight fixtures theo face (dùng ObjTokenizer thật — public, chỉ cần
 *   InputStream): face-order A/B, N-gon, no-face, usemtl-vs-MTL.
 *
 * KHÔNG claim trong file này: loadModel/bake thật, reload OBJ/MTL thực tế,
 * cache loader thật — những thứ đó cần client probe (ranh giới bản 5).
 */
class CustomMeshSupportTest {

    private static final String BASE = """
            {"vdf_version":1,"id":"g6a_custom","parameters":{},"paths":[],
             "geometries":[{"id":"g","kind":"CUSTOM_MESH","resource":"vdfrunrender:models/vdf/g6a_mesh.obj"}],
             "materials":[{"id":"m","color":[0.8,0.7,0.5,1],"blend":"OPAQUE","lighting":"FULLBRIGHT"}],
             "components":[{"id":"c","role":"CORE","geometry":"g","material":"m","activation_seconds":0,
               "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":30},"drivers":[]}],
             "composition":{"initial_phase":"p","phases":[{"id":"p","components":["c"],"completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
            """;

    private static void validateAccepts(String json) {
        VdfDefinitionRegistry.validate(VdfLoader.load(json));
    }

    private static IllegalArgumentException validateRejects(String json) {
        return assertThrows(IllegalArgumentException.class, () -> validateAccepts(json));
    }

    @Test
    void basicCustomMeshPassesNormalAdmissionNowThatCapabilityIsOn() {
        // TDD flip (bước capability-cuối): hợp lệ Core-level + snapshot có
        // binding ⇒ validate PASS. (Trước khi bật capability test này đỏ
        // với "Geometry renderer unavailable".)
        var definition = VdfLoader.load(BASE);
        var defs = new java.util.LinkedHashMap<net.minecraft.resources.ResourceLocation, dev.archetype.vfx.core.Model.Definition>();
        defs.put(net.minecraft.resources.ResourceLocation.parse("g6a_custom"), definition);
        var original = VdfDefinitionRegistry.INSTANCE.snapshot();
        var bound = VdfDefinitionRegistry.bindCustomMeshes(defs,
                java.util.Map.of(), 0L,
                resource -> CustomMeshResources.fixtureMesh(2),
                new VdfDefinitionRegistry.Snapshot(java.util.Map.of(), java.util.Map.of(), 0L));
        VdfDefinitionRegistry.applyForTest(bound);
        try {
            validateAccepts(BASE);
        } finally {
            VdfDefinitionRegistry.applyForTest(original);
        }
    }

    // ===== Preflight theo face (ObjTokenizer thật, headless) =====

    private static CustomMeshResources.Preflight preflight(String obj) {
        return CustomMeshResources.preflight(
                new ByteArrayInputStream(obj.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void preflightAcceptsMaterialCarriedAcrossGroups() {
        // Fixture A (bản 5): usemtl M → o group2 → f... — material GIỮ
        // NGUYÊN qua group (bytecode: o/g không đụng material hiện hành)
        // ⇒ preflight PASS, đủ faces.
        var result = preflight("""
                mtllib g6a.mtl
                usemtl paint
                v 0 0 0
                v 1 0 0
                v 1 1 0
                v 0 1 0
                f 1 2 3 4
                o group2
                v 2 0 0
                v 3 0 0
                v 3 1 0
                f 5 6 7
                """);
        assertTrue(result.problem().isEmpty(), "material giữ qua group ⇒ pass: " + result.problem().orElse(""));
        assertEquals(2, result.faceCount());
        assertEquals(7, result.vertexCount());
    }

    @Test
    void preflightRejectsFaceBeforeAnyUsemtl() {
        // Fixture B (bản 5): f... TRƯỚC usemtl đầu — face đầu mat=null bị
        // loader bỏ ⇒ preflight REJECT đúng dòng face đầu.
        var result = preflight("""
                mtllib g6a.mtl
                v 0 0 0
                v 1 0 0
                v 1 1 0
                f 1 2 3
                usemtl paint
                v 0 1 0
                f 1 2 3 4
                """);
        assertTrue(result.problem().isPresent(), "face trước usemtl ⇒ reject");
        assertTrue(result.problem().orElse("").contains("usemtl"),
                "diagnostic phải nêu usemtl: " + result.problem().orElse(""));
    }

    @Test
    void preflightRejectsNgonWithLineDiagnostics() {
        var result = preflight("""
                mtllib g6a.mtl
                usemtl paint
                v 0 0 0
                v 1 0 0
                v 1 1 0
                v 0 1 0
                v 0 0 1
                f 1 2 3 4 5
                """);
        assertTrue(result.problem().isPresent(), "N-gon ≥5 ⇒ reject");
        var message = result.problem().orElse("");
        assertTrue(message.contains("5") && message.contains("4"),
                "diagnostic phải nêu số vertex thực và giới hạn: " + message);
    }

    @Test
    void preflightRejectsObjWithoutFaces() {
        var result = preflight("""
                mtllib g6a.mtl
                usemtl paint
                v 0 0 0
                v 1 0 0
                """);
        assertTrue(result.problem().isPresent(), "OBJ không face ⇒ reject");
        assertTrue(result.problem().orElse("").toLowerCase().contains("face"),
                "diagnostic phải nêu faces: " + result.problem().orElse(""));
    }

    @Test
    void preflightCollectsUsemtlNamesForMtlCrossCheck() {
        // usemtl-vs-MTL đối chiếu (headless thật): preflight thu danh sách
        // material names để đối chiếu với MTL content; phần loadModel-throw
        // là client probe — KHÔNG claim ở đây.
        var result = preflight("""
                mtllib g6a.mtl
                usemtl paint
                v 0 0 0
                v 1 0 0
                v 1 1 0
                f 1 2 3
                usemtl metal
                v 0 1 0
                f 1 2 3 4
                """);
        assertTrue(result.problem().isEmpty(), "đủ material ⇒ pass: " + result.problem().orElse(""));
        assertEquals(java.util.Set.of("paint", "metal"), result.materialNames());
    }
}
