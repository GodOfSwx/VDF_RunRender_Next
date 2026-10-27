package dev.vdfrunrender.runtime;

import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.VdfLoader;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * G6-A CUSTOM_MESH pipeline regression (A3 — binding per-definition, bản 5).
 *
 * Toàn bộ phần SNAPSHOT/BINDING trong file này chạy với bakePath GIẢ
 * (fixture CollectedMesh — không gọi ObjLoader thật: client-only). Ranh
 * giới: đây KHÔNG phải bằng chứng loadModel/bake/reload OBJ-MTL thật đã
 * PASS — phần đó cần client probe (ghi trong bàn giao, không claim).
 *
 * Oracle matrix (bản 5 A2):
 * - Binding per-definition + chia sẻ payload khi trùng resource.
 * - Two-definitions-shared-OBJ: X hỏng giữ A, Y hợp lệ nhận B.
 * - Reload-hỏng giữ cặp definition+mesh cũ cho lượt phát mới.
 * - Reload thành công: cũ pin A, mới nhận B.
 * - Chưa-từng-hợp-lệ: từ chối lượt phát.
 */
class CustomMeshPipelineTest {

    private static final String OBJ = "vdfrunrender:models/vdf/g6a_shared.obj";

    private static String vdf(String id, String resource) {
        return """
                {"vdf_version":1,"id":"%s","parameters":{},"paths":[],
                 "geometries":[{"id":"g","kind":"CUSTOM_MESH","resource":"%s"}],
                 "materials":[{"id":"m","color":[0.8,0.7,0.5,1],"blend":"OPAQUE","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"c","role":"CORE","geometry":"g","material":"m","activation_seconds":0,
                   "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":30},"drivers":[]}],
                 "composition":{"initial_phase":"p","phases":[{"id":"p","components":["c"],"completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """.formatted(id, resource);
    }

    private static Model.Definition def(String id) {
        return VdfLoader.load(vdf(id, OBJ));
    }

    private static ResourceLocation id(String s) { return ResourceLocation.parse(s); }

    /** BakePath giả cho JUnit: trả payload theo resource + đếm số lần bake. */
    private static final class CountingBakePath implements VdfDefinitionRegistry.CustomMeshBakePath {
        int bakeCalls;
        final Map<ResourceLocation, CustomMeshResources.CollectedMesh> payloads = new LinkedHashMap<>();
        final java.util.function.Function<ResourceLocation, CustomMeshResources.CollectedMesh> factory;

        CountingBakePath(java.util.function.Function<ResourceLocation, CustomMeshResources.CollectedMesh> factory) {
            this.factory = factory;
        }

        @Override
        public CustomMeshResources.CollectedMesh bake(ResourceLocation resource) {
            bakeCalls++;
            return payloads.computeIfAbsent(resource, factory);
        }
    }

    private static CustomMeshResources.CollectedMesh mesh(int quads) {
        return CustomMeshResources.fixtureMesh(quads);
    }

    // ===== Binding + chia sẻ payload =====

    @Test
    void twoDefinitionsSharingOneObjShareASingleBakedPayload() {
        var bake = new CountingBakePath(r -> mesh(4));
        var defs = new LinkedHashMap<ResourceLocation, Model.Definition>();
        defs.put(id("runrender:a"), def("runrender:a"));
        defs.put(id("runrender:b"), def("runrender:b"));
        var snapshot = VdfDefinitionRegistry.bindCustomMeshes(defs, Map.of(), 1L, bake);
        assertEquals(1, bake.bakeCalls, "một resource OBJ dùng chung ⇒ đúng 1 lần bake");
        var meshA = snapshot.customMesh(id("runrender:a"), "g");
        var meshB = snapshot.customMesh(id("runrender:b"), "g");
        assertNotNull(meshA);
        assertNotNull(meshB);
        assertSame(meshA, meshB, "hai definition dùng chung OBJ ⇒ binding trỏ CHUNG payload");
        assertEquals(4, meshA.quadCount());
    }

    // ===== Two-definitions-shared-OBJ: X hỏng giữ A, Y nhận B =====

    @Test
    void failingDefinitionKeepsOldPairWhileValidDefinitionReceivesNewMesh() {
        var bake = new CountingBakePath(r -> mesh(4));
        var defsA = new LinkedHashMap<ResourceLocation, Model.Definition>();
        defsA.put(id("runrender:x"), def("runrender:x"));
        defsA.put(id("runrender:y"), def("runrender:y"));
        var rev1 = VdfDefinitionRegistry.bindCustomMeshes(defsA, Map.of(), 1L, bake);
        var meshA = rev1.customMesh(id("runrender:x"), "g");
        var meshY1 = rev1.customMesh(id("runrender:y"), "g");
        assertSame(meshA, meshY1);

        // Rev2: X rơi vào errors (giữ cặp cũ), Y hợp lệ với OBJ mới (mesh B).
        // previous = rev1 (tham số — đúng đường apply(), không global read).
        var bake2 = new CountingBakePath(r -> mesh(7));
        var defsB = new LinkedHashMap<ResourceLocation, Model.Definition>();
        defsB.put(id("runrender:y"), def("runrender:y"));
        var rev2 = VdfDefinitionRegistry.bindCustomMeshes(defsB,
                Map.of(id("runrender:x"), "JSON hỏng cố ý"), 2L, bake2, rev1);
        var meshX2 = rev2.customMesh(id("runrender:x"), "g");
        var meshY2 = rev2.customMesh(id("runrender:y"), "g");
        assertSame(meshA, meshX2, "X đang lỗi ⇒ binding giữ NGUYÊN cặp hợp lệ trước đó (mesh A)");
        assertNotSame(meshA, meshY2, "Y hợp lệ ⇒ binding mới trỏ payload mới (mesh B)");
        assertEquals(7, meshY2.quadCount());
        assertEquals(4, meshX2.quadCount(), "mesh A không đổi khi X fail");
    }

    // ===== Reload-hỏng: giữ cặp cũ cho lượt phát mới =====

    @Test
    void brokenReloadKeepsLastValidPairForNewPlays() {
        var bake = new CountingBakePath(r -> mesh(3));
        var defs = new LinkedHashMap<ResourceLocation, Model.Definition>();
        defs.put(id("runrender:solo"), def("runrender:solo"));
        var rev1 = VdfDefinitionRegistry.bindCustomMeshes(defs, Map.of(), 1L, bake);
        var meshA = rev1.customMesh(id("runrender:solo"), "g");
        assertEquals(3, meshA.quadCount());

        // Rev2: mọi thứ fail — không definition hợp lệ nào cả. previous = rev1.
        var rev2 = VdfDefinitionRegistry.bindCustomMeshes(new LinkedHashMap<>(),
                Map.of(id("runrender:solo"), "OBJ giờ là JSON rác"), 2L,
                new CountingBakePath(r -> { throw new IllegalStateException("bake fail cố ý"); }), rev1);
        var meshAfterFail = rev2.customMesh(id("runrender:solo"), "g");
        assertSame(meshA, meshAfterFail, "reload hỏng ⇒ giữ cặp hợp lệ cũ cho lượt phát mới (policy bản 4/5)");
    }

    @Test
    void neverValidResourceHasNoMeshAndPlayIsRejected() {
        // Chưa từng hợp lệ: definition không mesh ⇒ customMesh null ⇒
        // lượt phát bị từ chối tại điểm kiểm (được pin ở test manager).
        var rev = VdfDefinitionRegistry.bindCustomMeshes(new LinkedHashMap<>(),
                Map.of(id("runrender:ghost"), "resource chưa từng load được"), 1L,
                new CountingBakePath(r -> { throw new IllegalStateException(); }));
        assertNull(rev.customMesh(id("runrender:ghost"), "g"),
                "chưa từng hợp lệ ⇒ không mesh ⇒ không có cặp để giữ");
    }

    // ===== Reload thành công: definition mới nhận mesh mới =====

    @Test
    void successfulReloadPublishesNewMeshToNewDefinitions() {
        var bake1 = new CountingBakePath(r -> mesh(2));
        var defs = new LinkedHashMap<ResourceLocation, Model.Definition>();
        defs.put(id("runrender:ok"), def("runrender:ok"));
        var rev1 = VdfDefinitionRegistry.bindCustomMeshes(defs, Map.of(), 1L, bake1);
        var meshA = rev1.customMesh(id("runrender:ok"), "g");

        var bake2 = new CountingBakePath(r -> mesh(9));
        var rev2 = VdfDefinitionRegistry.bindCustomMeshes(defs, Map.of(), 2L, bake2);
        var meshB = rev2.customMesh(id("runrender:ok"), "g");
        assertNotSame(meshA, meshB, "reload thành công ⇒ binding mới trỏ payload mới");
        assertEquals(2, meshA.quadCount(), "payload A không bị thay đổi nội dung");
        assertEquals(9, meshB.quadCount());
    }

    // ===== Preflight fail ⇒ definition rơi errors, không publish binding mới =====

    @Test
    void preflightFailureRecordsErrorInsteadOfPublishingBinding() {
        var bake = new CountingBakePath(r -> mesh(1));
        // Definition với OBJ giả định vượt trần: bake path giả ném lỗi theo
        // preflight-failure — mô phỏng "preflight fail ⇒ không bake".
        var failing = new CountingBakePath(r -> { throw new IllegalArgumentException("face ≥5 tại dòng 7"); });
        var defs = new LinkedHashMap<ResourceLocation, Model.Definition>();
        defs.put(id("runrender:bad"), def("runrender:bad"));
        var rev = VdfDefinitionRegistry.bindCustomMeshes(defs, Map.of(), 1L, failing,
                new VdfDefinitionRegistry.Snapshot(Map.of(), Map.of(), 0L));
        assertNull(rev.customMesh(id("runrender:bad"), "g"),
                "bake fail ⇒ không publish binding cho definition lỗi");
        assertTrue(rev.customMeshErrors().containsKey(id("runrender:bad")),
                "lỗi bake phải hiện trong errors map");
    }

    // ===== Review A3-2: commit toàn bộ cặp — 2 mesh, 1 fail ⇒ KHÔNG TRỘN =====

    private static String twoMeshVdf(String id) {
        return """
                {"vdf_version":1,"id":"%s","parameters":{},"paths":[],
                 "geometries":[{"id":"gA","kind":"CUSTOM_MESH","resource":"vdfrunrender:models/vdf/twin_a.obj"},
                               {"id":"gB","kind":"CUSTOM_MESH","resource":"vdfrunrender:models/vdf/twin_b.obj"}],
                 "materials":[{"id":"m","color":[0.8,0.7,0.5,1],"blend":"OPAQUE","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"c1","role":"CORE","geometry":"gA","material":"m","activation_seconds":0,
                   "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":30},"drivers":[]},
                  {"id":"c2","role":"CORE","geometry":"gB","material":"m","activation_seconds":0,
                   "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":30},"drivers":[]}],
                 "composition":{"initial_phase":"p","phases":[{"id":"p","components":["c1","c2"],"completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """.formatted(id);
    }

    @Test
    void twoMeshesWithOneFailedDependencyKeepTheWholeOldPair() {
        // Rev1: definition 2-mesh bake pass — gA→mesh(3), gB→mesh(4).
        var bake1 = new CountingBakePath(r -> mesh(r.getPath().endsWith("twin_a.obj") ? 3 : 4));
        var defs = new LinkedHashMap<ResourceLocation, Model.Definition>();
        defs.put(id("runrender:twin"), VdfLoader.load(twoMeshVdf("runrender:twin")));
        var rev1 = VdfDefinitionRegistry.bindCustomMeshes(defs, Map.of(), 1L, bake1,
                new VdfDefinitionRegistry.Snapshot(Map.of(), Map.of(), 0L));
        var meshA1 = rev1.customMesh(id("runrender:twin"), "gA");
        var meshB1 = rev1.customMesh(id("runrender:twin"), "gB");
        assertEquals(3, meshA1.quadCount());
        assertEquals(4, meshB1.quadCount());

        // Rev2: gA bake THÀNH CÔNG (mesh mới 9), gB bake THẤT BẠI ⇒ cả cặp
        // phải giữ rev1: gA KHÔNG nhận mesh 9, gB giữ mesh 4 — không trộn
        // mesh mới với mesh cũ trong cùng definition.
        var bake2 = new CountingBakePath(r -> {
            if (r.getPath().endsWith("twin_b.obj")) throw new IllegalArgumentException("twin_b hỏng cố ý");
            return mesh(9);
        });
        var rev2 = VdfDefinitionRegistry.bindCustomMeshes(defs, Map.of(), 2L, bake2, rev1);
        var meshA2 = rev2.customMesh(id("runrender:twin"), "gA");
        var meshB2 = rev2.customMesh(id("runrender:twin"), "gB");
        assertSame(meshA1, meshA2, "một dependency fail ⇒ gA GIỮ mesh cũ (không trộn mesh mới)");
        assertSame(meshB1, meshB2, "gB giữ mesh cũ");
        assertEquals(3, meshA2.quadCount(), "không có mesh-9 trong cặp");
        assertTrue(rev2.customMeshErrors().containsKey(id("runrender:twin")),
                "diagnostic phải hiện cho definition");
        // Definition cũ được giữ trong committed definitions.
        assertNotNull(rev2.definitions().get(id("runrender:twin")));
    }
}
