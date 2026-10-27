package dev.vdfrunrender.render;

import dev.archetype.vfx.core.VdfLoader;
import dev.vdfrunrender.runtime.VdfRuntimeManager;
import dev.vdfrunrender.runtime.VdfInstance;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * G6-D review vòng 1 — regression xuyên tuyến cho 4 lỗi tích hợp:
 * 1. Skipped draw: cùng lịch tick ⇒ cùng render snapshot (capture theo tick).
 * 2. Restore khi pause: render snapshot sync về mốc checkpoint (cả 2 pool + origins).
 * 3. Opacity ≠ fraction: backend truyền fraction vào nội suy, opacity vào tint alpha.
 * 4. Budget nhiều emitter: per-particle cull theo DENSITY; reserved == submitted.
 * 5. Hết emission nhưng hạt GPU còn sống: manager giữ effect active (GPU tail).
 */
class GpuParticleIntegrationRegressionTest {

    private static final String FIXTURE = """
            {"vdf_version":1,"id":"runrender:gpu_regression","parameters":{},"paths":[],
             "geometries":[{"id":"g","kind":"GPU_PARTICLE","capacity":8,"spawn_shape":"POINT",
              "facing":"CAMERA","particle_shape":"TEXTURE","lifetime_min":10,"lifetime_max":10,
              "initial_velocity":[1,0,0],"velocity_variance":[0,0,0],"acceleration":[0,0,0],"drag":0,
              "curl_strength":0,"seed":42}],
             "materials":[{"id":"m","blend":"ALPHA","lighting":"FULLBRIGHT","color":[1,1,1,1],
              "texture":"vdfrunrender:textures/vdf/g6d_spark.png"}],
             "components":[{"id":"c","role":"CORE","geometry":"g","material":"m",
              "emission":{"burst_count":3,"rate_per_second":0,"element_lifetime_seconds":30},"drivers":[]}],
             "composition":{"initial_phase":"p","phases":[{"id":"p","components":["c"],
              "completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
            """;

    /** Consumer ghi vertex + màu alpha. */
    static final class Recording implements com.mojang.blaze3d.vertex.VertexConsumer {
        final java.util.List<float[]> positions = new java.util.ArrayList<>();
        final java.util.List<float[]> colors = new java.util.ArrayList<>();
        @Override public com.mojang.blaze3d.vertex.VertexConsumer addVertex(float x, float y, float z) { positions.add(new float[]{x, y, z}); return this; }
        @Override public com.mojang.blaze3d.vertex.VertexConsumer addVertex(org.joml.Matrix4f m, float x, float y, float z) { positions.add(new float[]{x, y, z}); return this; }
        @Override public com.mojang.blaze3d.vertex.VertexConsumer setColor(float r, float g, float b, float a) { colors.add(new float[]{r, g, b, a}); return this; }
        @Override public com.mojang.blaze3d.vertex.VertexConsumer setColor(int r, int g, int b, int a) { return this; }
        @Override public com.mojang.blaze3d.vertex.VertexConsumer setUv(float u, float v) { return this; }
        @Override public com.mojang.blaze3d.vertex.VertexConsumer setUv1(int u, int v) { return this; }
        @Override public com.mojang.blaze3d.vertex.VertexConsumer setUv2(int u, int v) { return this; }
        @Override public com.mojang.blaze3d.vertex.VertexConsumer setNormal(float x, float y, float z) { return this; }
    }

    @Test
    void renderSnapshotIndependentOfDrawCallCount() {
        // Lỗi 2: cùng lịch tick (3 tick), một effect draw mỗi tick, một effect
        // bỏ draw giữa chừng ⇒ prev pool phải GIỐNG NHAU (capture theo tick).
        var manager = new VdfRuntimeManager(2, 8192);
        try {
            var definition = VdfLoader.load(FIXTURE);
            var a = manager.playDefinition(definition, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 499L);
            var b = manager.playDefinition(definition, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 499L);
            manager.tick(0.05);
            a.gpuCurrPool(0); b.gpuCurrPool(0); // draw t=0.05
            manager.tick(0.05);
            a.gpuCurrPool(0); // b BỎ draw t=0.10
            manager.tick(0.05);
            a.gpuCurrPool(0); b.gpuCurrPool(0); // draw t=0.15

            // Sau cùng một lịch tick, prev của a và b phải bit-identical.
            var prevA = a.gpuPrevPool(0);
            var prevB = b.gpuPrevPool(0);
            assertNotNull(prevA); assertNotNull(prevB);
            assertEquals(prevA.aliveCount, prevB.aliveCount);
            for (int i = 0; i < prevA.aliveCount; i++) {
                assertEquals(prevA.posX[i], prevB.posX[i], 0.0f, "prev pos X phải giống nhau bất kể skipped draw (hạt " + i + ")");
                assertEquals(prevA.posY[i], prevB.posY[i], 0.0f);
                assertEquals(prevA.posZ[i], prevB.posZ[i], 0.0f);
            }
        } finally { manager.stopAll(); }
    }

    @Test
    void restoreSyncsRenderSnapshotToCheckpointClock() {
        // Lỗi 2 (restore): t=0.05 checkpoint → t=0.15 → restore →
        // render snapshot (cả prev LẪN curr) phải phản ánh mốc 0.05,
        // khớp authoritative pool của Core.
        var manager = new VdfRuntimeManager(2, 8192);
        try {
            var definition = VdfLoader.load(FIXTURE);
            var e = manager.playDefinition(definition, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 499L);
            manager.tick(0.05); e.gpuCurrPool(0);
            var checkpoint = e.core().checkpoint();
            manager.tick(0.05); e.gpuCurrPool(0);
            manager.tick(0.05); e.gpuCurrPool(0);

            e.restore(checkpoint);
            assertEquals(0.05, e.core().effectTimeSeconds(), 1e-9);
            float authoritative = e.core().gpuParticles().pools[0].posX[0];
            var render = e.gpuCurrPool(0);
            var prev = e.gpuPrevPool(0);
            assertNotNull(render); assertNotNull(prev);
            assertEquals(authoritative, render.posX[0], 0.0f, "render curr phải khớp authoritative sau restore");
            assertEquals(authoritative, prev.posX[0], 0.0f, "render prev phải sync về mốc restore");
        } finally { manager.stopAll(); }
    }

    @Test
    void backendPassesFractionForInterpolationAndOpacityAsTintAlpha() {
        // Review vòng 3 việc 3: test QUA BRIDGE production dùng chung
        // (sampleAndSubmit) — đổi sai tham số trong backend làm test ĐỎ.
        // fraction renderFraction thật (0.3 khi alpha=0.3); opacity 0.7 vào
        // tint alpha qua driver. Hai giá trị KHÁC nhau.
        var manager = new VdfRuntimeManager(2, 8192);
        try {
            var definition = VdfLoader.load(FIXTURE.replace("\"drivers\":[]",
                    "\"drivers\":[{\"property\":\"material.opacity\",\"clock\":\"ELEMENT_AGE\",\"interpolation\":\"LINEAR\",\"keys\":[{\"time\":0.0,\"value\":0.7},{\"time\":30.0,\"value\":0.7}]}]"));
            var e = manager.playDefinition(definition, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 499L);
            manager.tick(0.05);
            float posAtTick1 = e.gpuCurrPool(0).posX[0];
            manager.tick(0.05);
            float posAtTick2 = e.gpuCurrPool(0).posX[0];

            // Bridge production: quality chuẩn bị + sampleAndSubmit với
            // renderFraction 0.3 — KHÔNG tự truyền tham số renderer.
            var quality = new RenderQuality();
            quality.prepare(List.of(e), Vec3.ZERO, 1.0f, null, 1080, 1.0f);
            var consumer = new Recording();
            int submitted = GpuParticleRenderer.sampleAndSubmit(
                    new GpuParticleRenderer(), consumer, e, 0,
                    0.3f, // renderFraction → fraction nội suy = 0.3
                    Vec3.ZERO, null,
                    new double[]{1, 0, 0, 0, 1, 0, 0, 0, 1}, quality, false);
            assertEquals(3 * 4, submitted, "3 hạt × 4 đỉnh qua bridge");
            // Vị trí phải ở 30% giữa prev (tick1) và curr (tick2) — nếu
            // opacity 0.7 bị dùng làm fraction, vị trí sẽ lệch hẳn.
            double expectedX = posAtTick1 * 0.7 + posAtTick2 * 0.3;
            double sum = 0;
            for (int i = 0; i < 4; i++) sum += consumer.positions.get(i)[0];
            assertEquals(expectedX, sum / 4.0, 1e-3,
                    "vị trí nội suy tại fraction 0.3 (KHÔNG phải opacity 0.7)");
            // Alpha = opacity 0.7 qua tint (bridge đọc từ sample driver).
            for (float[] c : consumer.colors) {
                assertEquals(0.7f, c[3], 1e-4f, "alpha phải là opacity 0.7 qua tint (không phải fraction 0.3)");
            }
        } finally { manager.stopAll(); }
    }

    @Test
    void budgetDistinguishesEmittersWithinSameEffect() {
        // Review vòng 3: 1 effect với HAI GPU emitters (2 geometries + 2
        // components) — key mask phải phân biệt emitter index; parity từng
        // emitter + tổng; áp lực budget thật.
        var manager = new VdfRuntimeManager(2, 8192);
        try {
            var definition = VdfLoader.load("""
                    {"vdf_version":1,"id":"runrender:gpu_two_emitters","parameters":{},"paths":[],
                     "geometries":[{"id":"g1","kind":"GPU_PARTICLE","capacity":2048,"spawn_shape":"POINT",
                       "facing":"CAMERA","particle_shape":"TEXTURE","lifetime_min":10,"lifetime_max":10,
                       "initial_velocity":[1,0,0],"velocity_variance":[0,0,0],"acceleration":[0,0,0],"drag":0,
                       "curl_strength":0,"seed":42},
                      {"id":"g2","kind":"GPU_PARTICLE","capacity":2048,"spawn_shape":"POINT",
                       "facing":"CAMERA","particle_shape":"TEXTURE","lifetime_min":10,"lifetime_max":10,
                       "initial_velocity":[0,1,0],"velocity_variance":[0,0,0],"acceleration":[0,0,0],"drag":0,
                       "curl_strength":0,"seed":99}],
                     "materials":[{"id":"m","blend":"ALPHA","lighting":"FULLBRIGHT","color":[1,1,1,1],
                      "texture":"vdfrunrender:textures/vdf/g6d_spark.png"}],
                     "components":[{"id":"c1","role":"CORE","geometry":"g1","material":"m",
                       "emission":{"burst_count":2048,"rate_per_second":0,"element_lifetime_seconds":30},"drivers":[]},
                      {"id":"c2","role":"CORE","geometry":"g2","material":"m",
                       "emission":{"burst_count":2048,"rate_per_second":0,"element_lifetime_seconds":30},"drivers":[]}],
                     "composition":{"initial_phase":"p","phases":[{"id":"p","components":["c1","c2"],
                      "completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                    """);
            var e = manager.playDefinition(definition, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 499L);
            manager.tick(0.05);
            assertEquals(2, e.core().gpuParticles().count, "2 GPU emitters trong 1 effect");
            assertEquals(2048, e.gpuCurrPool(0).aliveCount);
            assertEquals(2048, e.gpuCurrPool(1).aliveCount);

            // Budget 8192 < tổng nhu cầu 2×2048×4 = 16384 ⇒ áp lực thật.
            var quality = new RenderQuality();
            quality.budgets(8192, 8192);
            quality.prepare(List.of(e), Vec3.ZERO, 1.0f, null, 1080, 1.0f);
            long reserved = quality.stats().reservedVertices();
            assertTrue(reserved > 0 && reserved <= 8192, "reserved trong budget: " + reserved);

            // Parity QUA BRIDGE: từng emitter submit theo mask riêng, tổng == reserved.
            var renderer = new GpuParticleRenderer();
            var consumer = new Recording();
            int submitted = 0;
            for (int emitter = 0; emitter < 2; emitter++) {
                submitted += GpuParticleRenderer.sampleAndSubmit(renderer, consumer, e, emitter,
                        1.0f, Vec3.ZERO, null,
                        new double[]{1, 0, 0, 0, 1, 0, 0, 0, 1}, quality, false);
            }
            assertEquals(reserved, submitted, "reserved (" + reserved + ") == submitted (" + submitted + ") qua bridge, 2 emitter cùng effect");
        } finally { manager.stopAll(); }
    }

    @Test
    void boundsEncloseSubmittedVerticesWithBulgingSizeLutAndMultiEmitterScale() {
        // Review vòng 3 việc 1: bounds phải bao VERTEX ĐÃ SUBMIT (không chỉ
        // tâm) — (a) size LUT phình giữa hai tick (max giữa dải tuổi); (b)
        // hai emitter scale khác nhau trong cùng effect (sample đúng emitter).
        var manager = new VdfRuntimeManager(2, 8192);
        try {
            // Fixture: 2 emitters với scale driver KHÁC NHAU (2 và 10);
            // size LUT phình (0.1 → 2.0 → 0.1) để kích hoạt max-between-ticks.
            var definition = VdfLoader.load("""
                    {"vdf_version":1,"id":"runrender:gpu_bounds_v3","parameters":{},"paths":[],
                     "geometries":[{"id":"g1","kind":"GPU_PARTICLE","capacity":8,"spawn_shape":"POINT",
                       "facing":"CAMERA","particle_shape":"TEXTURE","lifetime_min":2,"lifetime_max":2,
                       "initial_velocity":[1,0,0],"velocity_variance":[0,0,0],"acceleration":[0,0,0],"drag":0,
                       "curl_strength":0,"seed":7,
                       "size_over_life":[{"time":0.0,"value":0.1},{"time":0.3,"value":2.0},{"time":1.0,"value":0.1}]},
                      {"id":"g2","kind":"GPU_PARTICLE","capacity":8,"spawn_shape":"POINT",
                       "facing":"CAMERA","particle_shape":"TEXTURE","lifetime_min":2,"lifetime_max":2,
                       "initial_velocity":[0,1,0],"velocity_variance":[0,0,0],"acceleration":[0,0,0],"drag":0,
                       "curl_strength":0,"seed":8,
                       "size_over_life":[{"time":0.0,"value":0.1},{"time":0.3,"value":2.0},{"time":1.0,"value":0.1}]}],
                     "materials":[{"id":"m","blend":"ALPHA","lighting":"FULLBRIGHT","color":[1,1,1,1],
                      "texture":"vdfrunrender:textures/vdf/g6d_spark.png"}],
                     "components":[{"id":"c1","role":"CORE","geometry":"g1","material":"m",
                       "emission":{"burst_count":3,"rate_per_second":0,"element_lifetime_seconds":30},
                       "drivers":[{"property":"transform.scale","clock":"ELEMENT_AGE","interpolation":"LINEAR",
                         "keys":[{"time":0.0,"value":[2,2,2]},{"time":30.0,"value":[2,2,2]}]}]},
                      {"id":"c2","role":"CORE","geometry":"g2","material":"m",
                       "emission":{"burst_count":3,"rate_per_second":0,"element_lifetime_seconds":30},
                       "drivers":[{"property":"transform.scale","clock":"ELEMENT_AGE","interpolation":"LINEAR",
                         "keys":[{"time":0.0,"value":[10,10,10]},{"time":30.0,"value":[10,10,10]}]}]}],
                     "composition":{"initial_phase":"p","phases":[{"id":"p","components":["c1","c2"],
                      "completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                    """);
            var e = manager.playDefinition(definition, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 499L);
            manager.tick(0.4); // tuổi hạt ≈ 0.4/2 = 0.2 normalized — LUT tăng dần
            manager.tick(0.4); // 0.4→0.8: 0.4 normalized — giữa dải phình

            var bounds = new RenderBounds();
            bounds.sample(e, 1.0f);
            assertFalse(bounds.isUnknown());

            // Submit VERTEX QUA BRIDGE với nhiều fraction — mọi vertex phải nằm trong bounds.
            var quality = new RenderQuality();
            quality.prepare(List.of(e), Vec3.ZERO, 1.0f, null, 1080, 1.0f);
            var renderer = new GpuParticleRenderer();
            for (float f : new float[]{0.0f, 0.25f, 0.5f, 0.75f, 1.0f}) {
                var consumer = new Recording();
                for (int emitter = 0; emitter < 2; emitter++) {
                    GpuParticleRenderer.sampleAndSubmit(renderer, consumer, e, emitter,
                            f, Vec3.ZERO, null,
                            new double[]{1, 0, 0, 0, 1, 0, 0, 0, 1}, quality, false);
                }
                double pad = 1e-3;
                for (float[] p : consumer.positions) {
                    assertTrue(p[0] >= bounds.minX() - pad && p[0] <= bounds.maxX() + pad,
                            "fraction " + f + ": vertex X " + p[0] + " ngoài [" + bounds.minX() + "," + bounds.maxX() + "]");
                    assertTrue(p[1] >= bounds.minY() - pad && p[1] <= bounds.maxY() + pad,
                            "fraction " + f + ": vertex Y " + p[1] + " ngoài [" + bounds.minY() + "," + bounds.maxY() + "]");
                    assertTrue(p[2] >= bounds.minZ() - pad && p[2] <= bounds.maxZ() + pad,
                            "fraction " + f + ": vertex Z " + p[2] + " ngoài [" + bounds.minZ() + "," + bounds.maxZ() + "]");
                }
            }
        } finally { manager.stopAll(); }
    }

    @Test
    void boundsEncloseNarrowAuthoredPeakBetweenLutTexels() {
        // Review vòng 5 (chỉ theo spec của coordinator): lifetime 10s, hai
        // tick 0.05s → dải tuổi chuẩn hóa [0.005..0.01]; curve đỉnh THẬT SỰ
        // HẸP giữa hai endpoint thấp (0.005→0.2, 0.0075→4.0, 0.01→0.2) —
        // quét 64 mốc LUT BẢO SÓT đỉnh này (texel 0 là 0, texel 1 là
        // 1/63≈0.0159 > 0.01 — cả dải nằm TRƯỚC texel 1; mọi mốc ≥ 0.0159
        // sampling ≥ 0.2, thấp hơn đỉnh 4.0). Assert đỉnh nằm giữa hai tuổi
        // thực tế; submit fraction=0.5 QUA BRIDGE. Mutation: bỏ authored
        // keys → max quét LUT ≈ 0.2 → vertex size 4.0·baseSize ngoài bounds.
        var manager = new VdfRuntimeManager(2, 8192);
        try {
            var definition = VdfLoader.load("""
                    {"vdf_version":1,"id":"runrender:gpu_narrow_peak","parameters":{},"paths":[],
                     "geometries":[{"id":"g","kind":"GPU_PARTICLE","capacity":8,"spawn_shape":"POINT",
                      "facing":"CAMERA","particle_shape":"TEXTURE","lifetime_min":10,"lifetime_max":10,
                      "initial_velocity":[1,0,0],"velocity_variance":[0,0,0],"acceleration":[0,0,0],"drag":0,
                      "curl_strength":0,"seed":42,
                      "size_over_life":[{"time":0.005,"value":0.2},{"time":0.0075,"value":4.0},{"time":0.01,"value":0.2}]}],
                     "materials":[{"id":"m","blend":"ALPHA","lighting":"FULLBRIGHT","color":[1,1,1,1],
                      "texture":"vdfrunrender:textures/vdf/g6d_spark.png"}],
                     "components":[{"id":"c","role":"CORE","geometry":"g","material":"m",
                      "emission":{"burst_count":3,"rate_per_second":0,"element_lifetime_seconds":30},
                      "drivers":[{"property":"transform.scale","clock":"ELEMENT_AGE","interpolation":"LINEAR",
                        "keys":[{"time":0.0,"value":[10,10,10]},{"time":30.0,"value":[10,10,10]}]}]}],
                     "composition":{"initial_phase":"p","phases":[{"id":"p","components":["c"],
                      "completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                    """);
            var e = manager.playDefinition(definition, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 499L);
            // Hai tick 0.05s: hạt sinh tại grid 0.05 (burst), tick 2 cho:
            // prevAge = 0.05s → normalized 0.005; currAge = 0.10s → 0.01.
            manager.tick(0.05);
            manager.tick(0.05);

            var currPool = e.gpuCurrPool(0);
            var prevPool = e.gpuPrevPool(0);
            assertEquals(3, currPool.aliveCount, "burst 3 hạt");
            // Xác nhận dải tuổi chuẩn hóa đúng [0.005..0.01] và đỉnh NẰM GIỮA.
            float a0 = prevPool.age[0] / 10f;   // prevAge/lifetime
            float a1 = currPool.age[0] / 10f;   // currAge/lifetime
            assertEquals(0.005f, a0, 1e-6f, "dải dưới = 0.005 (endpoint thấp)");
            assertEquals(0.01f, a1, 1e-6f, "dải trên = 0.01 (endpoint thấp)");
            assertTrue(0.0075f > a0 && 0.0075f < a1,
                    "đỉnh 0.0075 phải nằm GIỮA hai tuổi thực tế [" + a0 + ", " + a1 + "]");

            var bounds = new RenderBounds();
            bounds.sample(e, 1.0f);
            assertFalse(bounds.isUnknown());

            // Submit fraction=0.5 QUA BRIDGE — vertex nội suy tại đỉnh 0.0075
            // (renderAge = lerp(prevAge, currAge, 0.5) = 0.0075 đúng đỉnh).
            var quality = new RenderQuality();
            quality.prepare(List.of(e), Vec3.ZERO, 1.0f, null, 1080, 1.0f);
            var consumer = new Recording();
            int submitted = GpuParticleRenderer.sampleAndSubmit(new GpuParticleRenderer(), consumer, e, 0,
                    0.5f, Vec3.ZERO, null,
                    new double[]{1, 0, 0, 0, 1, 0, 0, 0, 1}, quality, false);
            assertEquals(12, submitted, "3 hạt × 4 đỉnh qua bridge");
            double pad = 1e-3;
            for (float[] p : consumer.positions) {
                assertTrue(p[0] >= bounds.minX() - pad && p[0] <= bounds.maxX() + pad,
                        "fraction 0.5: vertex X " + p[0] + " ngoài [" + bounds.minX() + "," + bounds.maxX()
                                + "] — đỉnh 4.0 tại 0.0075 phải được bao (endpoint chỉ 0.2)");
                assertTrue(p[1] >= bounds.minY() - pad && p[1] <= bounds.maxY() + pad,
                        "vertex Y " + p[1] + " ngoài bounds");
                assertTrue(p[2] >= bounds.minZ() - pad && p[2] <= bounds.maxZ() + pad,
                        "vertex Z " + p[2] + " ngoài bounds");
            }
        } finally { manager.stopAll(); }
    }

    @Test
    void budgetAcrossMultipleEmittersPerParticleCullAndParity() {
        // Lỗi 1 (review vòng 2: ÁP LỰC NGÂN SÁCH THẬT): 2 effects × 3 hạt
        // (24 đỉnh) với budget 8 đỉnh (min hợp lệ 4096→ không được; min là
        // 4096) — dùng budgets(4096,4096) + 500 effects không thể; thay vào
        // đó: 2 effects × 2048 hạt = 16384 đỉnh > budget 8192 ⇒ cull thật.
        var manager = new VdfRuntimeManager(4, 8192);
        try {
            var definition = VdfLoader.load(FIXTURE
                    .replace("\"burst_count\":3", "\"burst_count\":2048")
                    .replace("\"capacity\":8", "\"capacity\":4096"));
            var e1 = manager.playDefinition(definition, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 499L);
            var e2 = manager.playDefinition(definition, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 499L);
            manager.tick(0.05);

            // Budget 8192 < tổng nhu cầu 2×2048×4 = 16384 ⇒ áp lực thật.
            var quality = new RenderQuality();
            quality.budgets(8192, 8192);
            quality.prepare(List.of(e1, e2), Vec3.ZERO, 1.0f, null, 1080, 1.0f);
            long reserved = quality.stats().reservedVertices();
            assertTrue(reserved > 0 && reserved <= 8192,
                    "reserved phải >0 và <= budget 8192 (áp lực thật), got " + reserved);

            // Parity: submit theo mask ⇒ tổng submitted == reserved.
            var renderer = new GpuParticleRenderer();
            var consumer = new Recording();
            int submitted = 0;
            for (VdfInstance e : List.of(e1, e2)) {
                var pool = e.gpuCurrPool(0); var prev = e.gpuPrevPool(0);
                var spec = e.core().gpuParticles().specs[0];
                submitted += renderer.submit(consumer, prev,
                        e.gpuPrevOriginX(0), e.gpuPrevOriginY(0), e.gpuPrevOriginZ(0),
                        pool, e.gpuCurrOriginX(0), e.gpuCurrOriginY(0), e.gpuCurrOriginZ(0),
                        spec, 1.0f, 1, 1, 1, 1.0f, 1.0f, 1.0f, 1.0f,
                        0.0f, 0.0f, 1.0f, 1.0f,
                        new double[]{1, 0, 0, 0, 1, 0, 0, 0, 1}, Vec3.ZERO, null,
                        idx -> quality.gpuParticle(e, 0, idx), false);
            }
            assertEquals(reserved, submitted, "reserved (" + reserved + ") phải BẰNG submitted (" + submitted + ") dưới áp lực ngân sách");
        } finally { manager.stopAll(); }
    }

    @Test
    void gpuTailParticlesAdvanceAgeAndExpire() {
        // Review vòng 2 việc 1: hạt GPU tail PHẢI tăng tuổi theo tick sau khi
        // component kết thúc — không đứng tại tuổi 0.03s; hết lifetime thì chết.
        var manager = new VdfRuntimeManager(2, 8192);
        try {
            var definition = VdfLoader.load(FIXTURE
                    .replace("\"element_lifetime_seconds\":30", "\"element_lifetime_seconds\":0.03")
                    .replace("\"lifetime_min\":10,\"lifetime_max\":10", "\"lifetime_min\":0.2,\"lifetime_max\":0.2"));
            var e = manager.playDefinition(definition, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 499L);
            manager.tick(0.03);
            float ageAtComponentEnd = e.core().gpuParticles().pools[0].age[0];
            assertEquals(0.03f, ageAtComponentEnd, 0.01f);
            // Tail: tick tiếp — tuổi PHẢI tăng (không đứng yên).
            manager.tick(0.05);
            manager.tick(0.05);
            float ageAfterTail = e.core().gpuParticles().pools[0].age[0];
            assertTrue(ageAfterTail > ageAtComponentEnd + 0.05f,
                    "tuổi GPU tail phải tăng theo tick (0.13 > 0.03), got " + ageAfterTail);
            // Hết lifetime 0.2s ⇒ hạt chết, effect kết thúc.
            for (int i = 0; i < 10; i++) manager.tick(0.05); // tail đến 0.63s
            assertEquals(0, e.core().gpuParticles().pools[0].aliveCount,
                    "hạt lifetime 0.2s phải chết sau khi tail chạy qua 0.2s");
            assertFalse(e.hasLiveGpuParticles(), "không còn hạt sống");
            assertTrue(e.isFinished(), "effect kết thúc khi GPU pool rỗng");
        } finally { manager.stopAll(); }
    }

    @Test
    void boundsEncloseInterpolatedVerticesAtFractionZero() {
        // Review vòng 2 việc 2: bounds phải bao vertex tại fraction=0
        // (prev pool + prev origin) — KHÔNG chỉ curr.
        var manager = new VdfRuntimeManager(2, 8192);
        try {
            var definition = VdfLoader.load(FIXTURE);
            var e = manager.playDefinition(definition, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 499L);
            manager.tick(0.05);
            manager.tick(0.05);

            var bounds = new RenderBounds();
            bounds.sample(e, 1.0f);
            assertFalse(bounds.isUnknown());
            var prev = e.gpuPrevPool(0);
            assertNotNull(prev);
            assertTrue(prev.aliveCount > 0);
            // Vertex tại fraction=0 = prev pool position (camera 0, origin 0):
            for (int j = 0; j < prev.aliveCount; j++) {
                double x = prev.posX[j], y = prev.posY[j], z = prev.posZ[j];
                assertTrue(x >= bounds.minX() - 1e-3 && x <= bounds.maxX() + 1e-3,
                        "prev X " + x + " phải nằm trong bounds [" + bounds.minX() + "," + bounds.maxX() + "]");
                assertTrue(y >= bounds.minY() - 1e-3 && y <= bounds.maxY() + 1e-3, "prev Y trong bounds");
                assertTrue(z >= bounds.minZ() - 1e-3 && z <= bounds.maxZ() + 1e-3, "prev Z trong bounds");
            }
        } finally { manager.stopAll(); }
    }

    @Test
    void collapseInterpolationSyncsGpuPrevToCurr() {
        // Review vòng 2 việc 3: sau collapseInterpolation(), GPU prev phải
        // BẰNG curr (cùng playback state) — không còn lệch (5 vs 10).
        var manager = new VdfRuntimeManager(2, 8192);
        try {
            var definition = VdfLoader.load(FIXTURE.replace("\"initial_velocity\":[1,0,0]", "\"initial_velocity\":[100,0,0]"));
            var e = manager.playDefinition(definition, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 499L);
            manager.tick(0.05);
            manager.tick(0.05);
            float currX = e.gpuCurrPool(0).posX[0];
            float prevX = e.gpuPrevPool(0).posX[0];
            assertTrue(Math.abs(currX - prevX) > 1.0f, "trước collapse: prev và curr phải khác nhau (hạt di chuyển nhanh)");

            e.collapseInterpolation();
            var curr = e.gpuCurrPool(0);
            var prev = e.gpuPrevPool(0);
            for (int j = 0; j < curr.aliveCount; j++) {
                assertEquals(curr.posX[j], prev.posX[j], 0.0f, "sau collapse: prev X phải BẰNG curr X (hạt " + j + ")");
                assertEquals(curr.posY[j], prev.posY[j], 0.0f);
                assertEquals(curr.posZ[j], prev.posZ[j], 0.0f);
            }
        } finally { manager.stopAll(); }
    }

    @Test
    void managerKeepsEffectAliveWhileGpuParticlesLive() {
        // Lỗi 4: component kết thúc (element_lifetime 0.03s) nhưng hạt GPU
        // (lifetime 10s) còn sống ⇒ manager KHÔNG loại effect (GPU tail).
        var manager = new VdfRuntimeManager(2, 8192);
        try {
            var definition = VdfLoader.load(FIXTURE
                    .replace("\"element_lifetime_seconds\":30", "\"element_lifetime_seconds\":0.03"));
            var e = manager.playDefinition(definition, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 499L);
            manager.tick(0.03);
            assertTrue(e.core().gpuParticles().pools[0].aliveCount > 0, "hạt GPU phải còn sống");
            assertTrue(e.hasLiveGpuParticles(), "GPU tail phải giữ hiệu ứng");
            assertFalse(e.isFinished(), "effect KHÔNG được coi là kết thúc khi hạt GPU còn sống");
            assertTrue(manager.activeCount() >= 1, "manager phải giữ effect active (GPU tail)");
        } finally { manager.stopAll(); }
    }
}
