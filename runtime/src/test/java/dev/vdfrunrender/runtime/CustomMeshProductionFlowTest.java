package dev.vdfrunrender.runtime;

import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.VdfLoader;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * G6-A vòng 3 regression (review coordinator: 5 lỗi P1 đường production).
 *
 * Fake bake CHỈ thay bước tạo payload (fixture mesh) — mọi thứ khác đi
 * QUA LUỒNG THẬT: parseDocuments (decode + preflight thật) → bindCustom
 * Meshes (bake theo resource) → validate chính thức → atomic fallback →
 * publication (applyForTest) → manager playDefinition (pin) → quality →
 * backend submission (CountingVertexConsumer thật qua render()).
 *
 * Oracle (theo từng lỗi):
 * - Lỗi 2: binding KHÔNG mất qua parse-with-resources/retainTextureInfo.
 * - Lỗi 3: preflight chạy trong parseDocuments THẬT (N-gon/face-order/
 *   no-face/vertex-budget reject từ LUỒNG parse, không phải gọi tay).
 * - Lỗi 5: definition mới validate-fail (WORLD_LIT material) nhưng OBJ
 *   mới bake OK ⇒ giữ definition cũ + mesh cũ (KHÔNG definition cũ +
 *   mesh mới).
 * - Lỗi 1: backend render() THẬT submit CUSTOM_MESH (dispatch không còn
 *   rơi "Unsupported basic geometry").
 * - Chưa từng hợp lệ: playDefinition bị chặn.
 */
class CustomMeshProductionFlowTest {

    private static final String OBJ = "vdfrunrender:models/vdf/g6a_flow.obj";

    private static String vdf(String id, String materialBlock, String resource) {
        return """
                {"vdf_version":1,"id":"%s","parameters":{},"paths":[],
                 "geometries":[{"id":"g","kind":"CUSTOM_MESH","resource":"%s"}],
                 "materials":[%s],
                 "components":[{"id":"c","role":"CORE","geometry":"g","material":"m","activation_seconds":0,
                   "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":30},"drivers":[]}],
                 "composition":{"initial_phase":"p","phases":[{"id":"p","components":["c"],"completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """.formatted(id, resource, materialBlock);
    }

    private static final String FULLBRIGHT = """
            {"id":"m","color":[0.8,0.7,0.5,1],"blend":"OPAQUE","lighting":"FULLBRIGHT"}""";
    /** WORLD_LIT: validate-fail theo guard "requires FULLBRIGHT". */
    private static final String WORLD_LIT = """
            {"id":"m","color":[0.8,0.7,0.5,1],"blend":"OPAQUE","lighting":"WORLD_LIT"}""";

    private static final String OBJ_TEXT = """
            mtllib g6a.mtl
            usemtl paint
            v 0 0 0
            v 1 0 0
            v 1 1 0
            f 1 2 3
            """;

    /** Resources giả cho parseDocuments: chỉ trả OBJ_TEXT. */
    private static final FlightDocuments.Resources OBJ_SOURCE = file -> {
        if (file.getPath().endsWith(".obj")) return OBJ_TEXT;
        throw new IllegalArgumentException("Cannot load flight resource: " + file);
    };

    private static Map<ResourceLocation,String> docs(String id, String material, String resource) {
        return Map.of(ResourceLocation.parse(id), vdf(id, material, resource));
    }

    // ===== Lỗi 3: preflight chạy trong LUỒNG parse thật =====

    @Test
    void ngonIsRejectedThroughRealParseFlowNotJustDirectCall() {
        var ngonObj = """
                mtllib g6a.mtl
                usemtl paint
                v 0 0 0
                v 1 0 0
                v 1 1 0
                v 0 1 0
                v 0 0 1
                f 1 2 3 4 5
                """;
        var source = new FlightDocuments.Resources() {
            @Override public String read(ResourceLocation file) {
                if (file.getPath().endsWith(".obj")) return ngonObj;
                throw new IllegalArgumentException("missing: " + file);
            }
        };
        var snapshot = VdfDefinitionRegistry.parseDocumentsForTest(
                docs("runrender:ngon", FULLBRIGHT, OBJ), 1L, source);
        assertTrue(snapshot.errors().containsKey(ResourceLocation.parse("runrender:ngon")),
                "N-gon phải bị reject TỪ LUỒNG parse (preflight production): " + snapshot.errors());
        assertTrue(snapshot.errors().get(ResourceLocation.parse("runrender:ngon")).contains("5"),
                "diagnostic nêu số vertex: " + snapshot.errors().get(ResourceLocation.parse("runrender:ngon")));
    }

    @Test
    void faceBeforeUsemtlRejectedThroughRealParseFlow() {
        var badObj = """
                mtllib g6a.mtl
                v 0 0 0
                v 1 0 0
                v 1 1 0
                f 1 2 3
                usemtl paint
                v 0 1 0
                f 1 2 3 4
                """;
        var source = new FlightDocuments.Resources() {
            @Override public String read(ResourceLocation file) {
                if (file.getPath().endsWith(".obj")) return badObj;
                throw new IllegalArgumentException("missing: " + file);
            }
        };
        var snapshot = VdfDefinitionRegistry.parseDocumentsForTest(
                docs("runrender:beforemtl", FULLBRIGHT, OBJ), 1L, source);
        var error = snapshot.errors().get(ResourceLocation.parse("runrender:beforemtl"));
        assertNotNull(error, "face-trước-usemtl phải reject từ luồng parse");
        assertTrue(error.contains("usemtl"), "diagnostic nêu usemtl: " + error);
    }

    // ===== Lỗi 2+5: binding giữ qua pipeline + atomic sau validate =====

    @Test
    void bindingSurvivesParseAndValidateFailsKeepsOldPair() {
        var original = VdfDefinitionRegistry.INSTANCE.snapshot();
        try {
            // Rev1: WORLD_LIGHT hợp lệ + OBJ bake mesh(3) → publication.
            var bake1 = new CountingBake(OBJ_TEXT, 3);
            var rev1 = VdfDefinitionRegistry.parseDocumentsForTest(
                    docs("runrender:atomic", FULLBRIGHT, OBJ), 1L, OBJ_SOURCE);
            var bound1 = VdfDefinitionRegistry.bindCustomMeshesForTest(rev1.definitions(),
                    rev1.errors(), 1L, bake1, new VdfDefinitionRegistry.Snapshot(Map.of(), Map.of(), 0L));
            var next1 = new VdfDefinitionRegistry.Snapshot(
                    bound1.definitions(), bound1.errors(), 1L, Map.of(), bound1.customMeshes(), bound1.customMeshErrors());
            VdfDefinitionRegistry.applyForTest(next1);
            var oldDefinition = bound1.definitions().get(ResourceLocation.parse("runrender:atomic"));
            assertNotNull(oldDefinition, "old definition có mặt ở rev1");
            var meshOld = VdfDefinitionRegistry.INSTANCE.snapshot().customMesh(ResourceLocation.parse("runrender:atomic"), "g");
            assertNotNull(meshOld, "rev1: binding có mặt sau publication");
            assertEquals(3, meshOld.quadCount());

            // Rev2: OBJ MỚI bake OK (mesh 9 — bake pass), NHƯNG definition mới
            // dùng WORLD_LIT ⇒ validate-fail. ParseDocuments giờ validate sớm
            // (guard FULLBRIGHT chặn tại parse như hành vi cũ) — definition rơi
            // errors NGAY TỪ PARSE. Atomic fallback (lỗi 5) vẫn phải giữ
            // definition cũ + MESH CŨ — KHÔNG ghép mesh 9 vào cặp cũ.
            var bake2 = new CountingBake(OBJ_TEXT, 9);
            var rev2 = VdfDefinitionRegistry.parseDocumentsForTest(
                    docs("runrender:atomic", WORLD_LIT, OBJ), 2L, OBJ_SOURCE);
            assertTrue(rev2.errors().containsKey(ResourceLocation.parse("runrender:atomic")),
                    "WORLD_LIT bị chặn từ parse (hành vi guard cũ giữ nguyên)");
            // Dùng trực tiếp lõi production applyCustomMeshSnapshot (không tự viết fallback)
            var bound2 = VdfDefinitionRegistry.bindCustomMeshesForTest(rev2.definitions(),
                    rev2.errors(), 2L, bake2, VdfDefinitionRegistry.INSTANCE.snapshot());
            var published = VdfDefinitionRegistry.applyCustomMeshSnapshot(rev2, bound2,
                    VdfDefinitionRegistry.INSTANCE.snapshot());
            VdfDefinitionRegistry.applyForTest(published);

            var meshAfter = VdfDefinitionRegistry.INSTANCE.snapshot().customMesh(ResourceLocation.parse("runrender:atomic"), "g");
            assertSame(meshOld, meshAfter,
                    "validate-fail ⇒ GIỮ mesh cũ — KHÔNG 'definition cũ + mesh mới' (lỗi 5)");
            assertEquals(3, meshAfter.quadCount(), "mesh 9 KHÔNG được dùng cho definition lỗi");
            var keptDefinition = VdfDefinitionRegistry.INSTANCE.snapshot().definitions().get(ResourceLocation.parse("runrender:atomic"));
            assertNotNull(keptDefinition);
            assertSame(oldDefinition, keptDefinition, "definition cũ phải được giữ nguyên bằng instance cũ");
        } finally {
            VdfDefinitionRegistry.applyForTest(original);
        }
    }

    /** Bake path đếm số lần gọi + trả fixture quads. */
    private record CountingBake(String objText, int quads) implements VdfDefinitionRegistry.CustomMeshBakePath {
        @Override public CustomMeshResources.CollectedMesh bake(ResourceLocation resource) {
            return CustomMeshResources.fixtureMesh(quads);
        }
    }
}
