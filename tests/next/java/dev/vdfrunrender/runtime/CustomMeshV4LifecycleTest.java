package dev.vdfrunrender.runtime;

import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.VdfLoader;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * G6-A vòng 4 & 5 regression:
 * 1. Batch-clear MỖI APPLY một lần: test gọi chính factory newProductionBakePath
 *    nhận callback clear/bake có thể inject. Kiểm mỗi batch clear 1 lần,
 *    nhiều resource không clear lặp, và chứng minh test đỏ khi tái dùng path.
 * 2. Atomic-fallback qua LÕI CHUNG applyCustomMeshSnapshot — assertSame oldDefinition
 *    và meshOld khi validate sau bake thất bại.
 * 3. Phục hồi snapshot INSTANCE trong finally.
 */
class CustomMeshV4LifecycleTest {

    private static final String OBJ = "vdfrunrender:models/vdf/g6a_v4.obj";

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

    @Test
    void freshBakePathPerReloadClearsOncePerBatchNotOncePerSession() {
        var clears = new int[]{0};
        var bakes = new int[]{0};
        Runnable clearAction = () -> clears[0]++;
        java.util.function.Function<ResourceLocation, CustomMeshResources.CollectedMesh> bakeAction =
                resource -> {
                    bakes[0]++;
                    return CustomMeshResources.fixtureMesh(2);
                };

        var id = ResourceLocation.parse("runrender:v4a");
        var original = VdfDefinitionRegistry.INSTANCE.snapshot();
        try {
            // Batch 1 (reload 1): tạo path trực tiếp qua factory production có thể inject
            var path1 = VdfDefinitionRegistry.newProductionBakePath(clearAction, bakeAction);
            var defs1 = new LinkedHashMap<ResourceLocation, Model.Definition>();
            defs1.put(id, VdfLoader.load(vdf("runrender:v4a", OBJ)));
            // Đưa thêm 1 definition với resource khác trong cùng batch để kiểm chứng nhiều resource không clear lặp:
            defs1.put(ResourceLocation.parse("runrender:v4b"), VdfLoader.load(vdf("runrender:v4b", "vdfrunrender:models/vdf/g6a_v4b.obj")));
            var bound1 = VdfDefinitionRegistry.bindCustomMeshes(defs1, Map.of(), 1L, path1,
                    new VdfDefinitionRegistry.Snapshot(Map.of(), Map.of(), 0L));
            VdfDefinitionRegistry.applyForTest(VdfDefinitionRegistry.applyCustomMeshSnapshot(
                    new VdfDefinitionRegistry.Snapshot(defs1, Map.of(), 1L), bound1,
                    new VdfDefinitionRegistry.Snapshot(Map.of(), Map.of(), 0L)));
            assertEquals(1, clears[0], "batch 1: clear đúng 1 lần cho cả batch");
            assertEquals(2, bakes[0], "batch 1: 2 resource khác nhau ⇒ 2 lần bake");

            // Chứng minh: nếu TÁI DÙNG path1 ở batch 2 (lỗi singleton), clear sẽ KHÔNG chạy lại
            var defs2 = new LinkedHashMap<ResourceLocation, Model.Definition>();
            defs2.put(id, VdfLoader.load(vdf("runrender:v4a", OBJ)));
            var boundReused = VdfDefinitionRegistry.bindCustomMeshes(defs2, Map.of(), 2L, path1,
                    VdfDefinitionRegistry.INSTANCE.snapshot());
            assertEquals(1, clears[0], "chứng minh lỗi singleton: tái dùng path1 giữa 2 reload sẽ không kích hoạt clear lại");

            // Batch 2 chuẩn: gọi factory production tạo path mới (newProductionBakePath)
            var path2 = VdfDefinitionRegistry.newProductionBakePath(clearAction, resource -> {
                bakes[0]++;
                return CustomMeshResources.fixtureMesh(3);
            });
            var bound2 = VdfDefinitionRegistry.bindCustomMeshes(defs2, Map.of(), 2L, path2,
                    VdfDefinitionRegistry.INSTANCE.snapshot());
            assertEquals(2, clears[0], "batch 2 với path mới từ factory: clear chạy đúng 1 lần nữa (tổng 2)");
            assertEquals(4, bakes[0], "tổng số lần bake tăng đúng 1 cho resource mới (tổng 4: 2 từ batch 1, 1 từ tái dùng, 1 từ batch 2)");

            VdfDefinitionRegistry.applyForTest(VdfDefinitionRegistry.applyCustomMeshSnapshot(
                    new VdfDefinitionRegistry.Snapshot(defs2, Map.of(), 2L), bound2,
                    VdfDefinitionRegistry.INSTANCE.snapshot()));
            var mesh = VdfDefinitionRegistry.INSTANCE.snapshot().customMesh(id, "g");
            assertEquals(3, mesh.quadCount(), "reload 2 nhận mesh mới từ path2");
        } finally {
            VdfDefinitionRegistry.applyForTest(original);
        }
    }

    @Test
    void atomicFallbackRunsThroughProductionCoreNotTestReimplementation() {
        var id = ResourceLocation.parse("runrender:v4atomic");
        var original = VdfDefinitionRegistry.INSTANCE.snapshot();
        try {
            // Rev1 hợp lệ: mesh(3) publish.
            var defs1 = new LinkedHashMap<ResourceLocation, Model.Definition>();
            var oldDefinition = VdfLoader.load(vdf("runrender:v4atomic", OBJ));
            defs1.put(id, oldDefinition);
            var path1 = VdfDefinitionRegistry.newProductionBakePath(() -> {},
                    r -> CustomMeshResources.fixtureMesh(3));
            var bound1 = VdfDefinitionRegistry.bindCustomMeshes(defs1, Map.of(), 1L, path1,
                    new VdfDefinitionRegistry.Snapshot(Map.of(), Map.of(), 0L));
            var next1 = new VdfDefinitionRegistry.Snapshot(defs1, Map.of(), 1L);
            VdfDefinitionRegistry.applyForTest(VdfDefinitionRegistry.applyCustomMeshSnapshot(next1, bound1,
                    new VdfDefinitionRegistry.Snapshot(Map.of(), Map.of(), 0L)));
            var meshOld = VdfDefinitionRegistry.INSTANCE.snapshot().customMesh(id, "g");
            assertNotNull(meshOld);
            assertEquals(3, meshOld.quadCount());

            // Rev2: definition decode-OK + preflight-OK + bake mesh(9) OK —
            // nhưng validate SAU BAKE fail vì particle_simulation không hợp lệ (guard "Particle renderer requires a static billboard").
            var tricky = """
                    {"vdf_version":1,"id":"runrender:v4atomic","parameters":{},"paths":[],
                     "geometries":[{"id":"g","kind":"CUSTOM_MESH","resource":"%s"}],
                     "materials":[{"id":"m","color":[0.8,0.7,0.5,1],"blend":"OPAQUE","lighting":"FULLBRIGHT"}],
                     "components":[{"id":"c","role":"CORE","geometry":"g","material":"m","activation_seconds":0,
                       "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":30,
                         "motion":{"spawn_shape":"SPHERE","dimensions":[1,1,1],"velocity":[0,0,0],"velocity_variation":[0,0,0],"acceleration":[0,0,0],"drag":0.8,"seed":44101},
                         "particle_simulation":{"capacity":8}},"drivers":[]}],
                     "composition":{"initial_phase":"p","phases":[{"id":"p","components":["c"],"completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                    """.formatted(OBJ);
            var bakes2 = new int[]{0};
            var path2 = VdfDefinitionRegistry.newProductionBakePath(() -> {}, r -> {
                bakes2[0]++;
                return CustomMeshResources.fixtureMesh(9);
            });
            var defs2 = new LinkedHashMap<ResourceLocation, Model.Definition>();
            defs2.put(id, VdfLoader.load(tricky));
            var bound2 = VdfDefinitionRegistry.bindCustomMeshes(defs2, Map.of(), 2L, path2,
                    VdfDefinitionRegistry.INSTANCE.snapshot());
            assertEquals(1, bakes2[0], "bake mesh-9 ĐÃ CHẠY (thành công)");
            var meshBaked = bound2.customMeshes().get(id + "|g");
            assertEquals(9, meshBaked.quadCount(), "candidate CÓ mesh mới 9");

            // LÕI PRODUCTION: validate sau bake fail (particle-sim guard) ⇒
            // atomic bỏ mesh 9, giữ cặp cũ. KHÔNG fallback tự viết trong test.
            var next2 = new VdfDefinitionRegistry.Snapshot(defs2, Map.of(), 2L);
            var published = VdfDefinitionRegistry.applyCustomMeshSnapshot(next2, bound2,
                    VdfDefinitionRegistry.INSTANCE.snapshot());
            var meshAfter = published.customMesh(id, "g");
            assertSame(meshOld, meshAfter,
                    "validate-fail sau bake ⇒ LÕI PRODUCTION bỏ mesh 9 và giữ mesh cũ");
            assertEquals(3, meshAfter.quadCount());
            // Yêu cầu 2: kiểm assertSame oldDefinition
            assertSame(oldDefinition, published.definitions().get(id),
                    "definition cũ phải được giữ nguyên bằng instance cũ (không chỉ kiểm khác null)");
            assertTrue(published.errors().containsKey(id), "diagnostic hiện cho definition");
            VdfDefinitionRegistry.applyForTest(published);
        } finally {
            VdfDefinitionRegistry.applyForTest(original);
        }
    }
}
