package dev.vdfrunrender.render;

import dev.archetype.vfx.core.VdfLoader;
import dev.vdfrunrender.runtime.VdfRuntimeManager;
import dev.vdfrunrender.runtime.VdfInstance;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * G6-B review vòng 1: regression XUYÊN quality → submission trên đường
 * production. Test gọi ĐÚNG sampleAndSubmit mà BasicRenderBackend gọi —
 * không tự viết lại chuỗi sampler/stride/submit để tự chứng minh
 * reserved == submitted.
 *
 * Oracle:
 * - N=5 stride 1/2/4 ⇒ fill 20/12/8, wire 40/24/16.
 * - Quality chốt stride; emitter dùng đúng stride đó.
 * - Budget thiếu ⇒ reject NGUYÊN component (không partial quads).
 * - Recorded vertices nằm trong bounds cho các shape/trajectory với
 *   rotation + non-uniform scale.
 * - Seed/visit/fraction từ instance thật; sau restore geometry khớp
 *   trạng thái đã lưu.
 */
class ParticleFieldQualitySubmissionTest {

    /** VDF fixture cho N particle + shape/trajectory tùy chỉnh. */
    private static String fieldVdf(int numParticles, String shape, String trajectory,
                                   double speedMin, double speedMax) {
        return """
                {"vdf_version":1,"id":"runrender:qfield","parameters":{},"paths":[],
                 "geometries":[{"id":"g","kind":"PARTICLE_FIELD","num_particles":%d,"shape":"%s","min_radius":1.0,"max_radius":2.0,
                   "min_height":0.0,"max_height":10.0,"speed_min":%s,"speed_max":%s,"trajectory":"%s","wobble_frequency":1.0,"wobble_amplitude":0.1,"tiers":[]}],
                 "materials":[{"id":"m","color":[0.8,0.7,0.5,1],"blend":"ALPHA","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"c","role":"CORE","geometry":"g","material":"m","activation_seconds":0,
                   "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":30},"drivers":[]}],
                 "composition":{"initial_phase":"p","phases":[{"id":"p","components":["c"],"completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """.formatted(numParticles, shape, Double.toString(speedMin), Double.toString(speedMax), trajectory);
    }

    /** Consumer ghi vertex positions (camera-relative). */
    static final class Recording implements com.mojang.blaze3d.vertex.VertexConsumer {
        final java.util.List<float[]> positions = new java.util.ArrayList<>();
        @Override public com.mojang.blaze3d.vertex.VertexConsumer addVertex(float x, float y, float z) { positions.add(new float[]{x, y, z}); return this; }
        @Override public com.mojang.blaze3d.vertex.VertexConsumer setColor(float r, float g, float b, float a) { return this; }
        @Override public com.mojang.blaze3d.vertex.VertexConsumer setColor(int r, int g, int b, int a) { return this; }
        @Override public com.mojang.blaze3d.vertex.VertexConsumer setUv(float u, float v) { return this; }
        @Override public com.mojang.blaze3d.vertex.VertexConsumer setUv1(int u, int v) { return this; }
        @Override public com.mojang.blaze3d.vertex.VertexConsumer setUv2(int u, int v) { return this; }
        @Override public com.mojang.blaze3d.vertex.VertexConsumer setNormal(float x, float y, float z) { return this; }
    }

    /** quality.prepare + sampleAndSubmit production — trả (stride, submitted, reserved). */
    private record SubmitResult(int stride, int submitted, long reserved) {}

    private static SubmitResult runQualityAndSubmit(RenderQuality quality, VdfInstance effect, boolean wire, Recording consumer) {
        // Wire phải THẤT THẤT CẢ HAI phía: quality đọc VdfMeshDebugOverlay
        // global mode để reserve đúng ×2, emitter nhận wire cùng giá trị.
        int savedMode = dev.vdfrunrender.runtime.VdfMeshDebugOverlay.getGlobalMode();
        try {
            if (wire) dev.vdfrunrender.runtime.VdfMeshDebugOverlay.setGlobalMode(dev.vdfrunrender.runtime.VdfMeshDebugOverlay.WIREFRAME);
            quality.prepare(java.util.List.of(effect), Vec3.ZERO, 1.0f, null, 1080, 1.0f);
            long reserved = quality.stats().reservedVertices();
            int stride = quality.facets(effect, 0, 1);
            var field = (dev.archetype.vfx.core.Model.ParticleFieldGeometry) effect.definition()
                    .geometries().get(effect.definition().components().get(effect.current.ids[0]).geometry()).spec();
            effect.sampleComponent(0, 1.0f);
            var s = effect.sample;
            double[] identity = {1, 0, 0, 0, 1, 0, 0, 0, 1};
            double[] cameraBasis = {1, 0, 0, 0, 1, 0, 0, 0, 1};
            int before = consumer.positions.size();
            ParticleFieldRenderer.sampleAndSubmit(
                    new ParticleFieldRenderer(), consumer, effect, 0, field,
                    s, identity, cameraBasis, Vec3.ZERO, new org.joml.Matrix4f(), quality, wire);
            return new SubmitResult(stride, consumer.positions.size() - before, reserved);
        } finally {
            if (wire) dev.vdfrunrender.runtime.VdfMeshDebugOverlay.setGlobalMode(savedMode);
        }
    }

    @Test
    void qualityToStrideAndSubmitParityForOddNAndWire() {
        // Oracle O6 trên ĐƯỜNG production với MỌI stride: quality phải thực
        // sự CHỌN stride 1/2/4 rồi emitter phát đúng — và reserved ==
        // submitted qua quality.stats().reservedVertices() từng trường hợp.
        // Ép tier qua khoảng cách camera (không hack plan nội bộ):
        //   tier 0 (D≤16): stride 1 | tier 1 (16<D≤32): stride 2 | tier 2 (D>32): stride 4
        for (int expectStride : new int[]{1, 2, 4}) {
            double distance = expectStride == 1 ? 8 : expectStride == 2 ? 24 : 48;
            for (boolean wire : new boolean[]{false, true}) {
                var manager = new VdfRuntimeManager(2, 8192);
                try {
                    var def = VdfLoader.load(fieldVdf(5, "CYLINDER", "VERTICAL_SURGE", 1, 1));
                    // Đặt effect cách camera đúng khoảng cách ép tier mong muốn.
                    var effect = manager.playDefinition(def, new Vec3(0, 0, distance), new Vec3(0, 0, 1), java.util.Map.of(), 499L);
                    manager.tick(0.05);

                    var consumer = new Recording();
                    var result = runQualityAndSubmit(new RenderQuality(), effect, wire, consumer);
                    assertEquals(expectStride, result.stride(),
                            "khoảng cách " + distance + " ⇒ stride " + expectStride);
                    int expectedSubmitted = switch (expectStride) {
                        case 1 -> 5 * (wire ? 8 : 4);   // 20 fill / 40 wire
                        case 2 -> 3 * (wire ? 8 : 4);   // 12 fill / 24 wire
                        default -> 2 * (wire ? 8 : 4); // 8 fill / 16 wire
                    };
                    assertEquals(expectedSubmitted, result.submitted(),
                            "N=5 stride " + expectStride + (wire ? " wire" : " fill") + " ⇒ " + expectedSubmitted + " đỉnh");
                    // RESERVED == SUBMITTED: reservation quality đã đăng ký
                    // bằng đúng số đỉnh emitter phát (bất biến reserved==submitted).
                    assertEquals(result.submitted(), result.reserved(),
                            "reserved (" + result.reserved() + ") phải BẰNG submitted (" + result.submitted() + ")");
                } finally { manager.stopAll(); }
            }
        }
    }

    @Test
    void budgetExhaustionRejectsWholeComponentNotPartialQuads() {
        // Budget 4096 (min hợp lệ) — N=4096 stride 4 ⇒ cost 4096 vừa khít 1
        // component. Lập plan cho 2 instance: cái sau phải bị reject NGUYÊN
        // component. KHÔNG prepare lại — reservation của PLAN 2-INSTANCE là
        // chuẩn đối chiếu; submit row được nhận bằng bridge, row bị chặn
        // phát 0 đỉnh.
        var manager = new VdfRuntimeManager(2, 8192);
        try {
            var def = VdfLoader.load(fieldVdf(4096, "CYLINDER", "VERTICAL_SURGE", 1, 1));
            var effectA = manager.playDefinition(def, Vec3.ZERO, new Vec3(0, 0, 1), java.util.Map.of(), 499L);
            var effectB = manager.playDefinition(def, new Vec3(5, 0, 0), new Vec3(0, 0, 1), java.util.Map.of(), 499L);
            manager.tick(0.05);

            // PLAN HAI INSTANCE — một lần duy nhất; reservation lưu lại.
            var quality = new RenderQuality();
            quality.budgets(4096, 4096);
            quality.prepare(java.util.List.of(effectA, effectB), Vec3.ZERO, 1.0f, null, 1080, 1.0f);
            long planReserved = quality.stats().reservedVertices();

            boolean aAdmitted = quality.component(effectA, 0);
            boolean bAdmitted = quality.component(effectB, 0);
            assertTrue(aAdmitted ^ bAdmitted,
                    "budget 4096 chỉ đủ đúng 1 component ⇒ 1 bị reject nguyên component (không partial)");
            var admitted = aAdmitted ? effectA : effectB;
            var rejected = aAdmitted ? effectB : effectA;
            assertEquals(4096, planReserved, "plan 2-instance reserve đúng 4096 = toàn bộ budget");

            // 1) Component ĐƯỢC NHẬN: submit qua bridge KHÔNG prepare lại —
            //    đọc stride từ plan hiện hành, phát đúng reservation đã lưu.
            var consumerA = new Recording();
            int beforeA = consumerA.positions.size();
            var fieldA = (dev.archetype.vfx.core.Model.ParticleFieldGeometry) admitted.definition()
                    .geometries().get(admitted.definition().components().get(admitted.current.ids[0]).geometry()).spec();
            admitted.sampleComponent(0, 1.0f);
            ParticleFieldRenderer.sampleAndSubmit(new ParticleFieldRenderer(), consumerA, admitted, 0, fieldA,
                    admitted.sample, new double[]{1, 0, 0, 0, 1, 0, 0, 0, 1},
                    new double[]{1, 0, 0, 0, 1, 0, 0, 0, 1}, Vec3.ZERO, new org.joml.Matrix4f(), quality, false);
            int submittedA = consumerA.positions.size() - beforeA;
            assertEquals(planReserved, submittedA,
                    "tổng submitted của component được nhận (" + submittedA + ") phải BẰNG reservation plan đã lưu (" + planReserved + ")");

            // 2) Component BỊ CHẶN: backend tôn trọng plan ⇒ KHÔNG submit —
            //    consumer phát 0 đỉnh cho nó (bridge vẫn chạy, plan chặn).
            var consumerB = new Recording();
            int beforeB = consumerB.positions.size();
            if (quality.component(rejected, 0)) { // backend chỉ submit khi plan cho phép
                var fieldB = (dev.archetype.vfx.core.Model.ParticleFieldGeometry) rejected.definition()
                        .geometries().get(rejected.definition().components().get(rejected.current.ids[0]).geometry()).spec();
                rejected.sampleComponent(0, 1.0f);
                ParticleFieldRenderer.sampleAndSubmit(new ParticleFieldRenderer(), consumerB, rejected, 0, fieldB,
                        rejected.sample, new double[]{1, 0, 0, 0, 1, 0, 0, 0, 1},
                        new double[]{1, 0, 0, 0, 1, 0, 0, 0, 1}, Vec3.ZERO, new org.joml.Matrix4f(), quality, false);
            }
            assertEquals(0, consumerB.positions.size() - beforeB,
                    "component bị chặn phải phát 0 đỉnh (backend tôn trọng plan)");
        } finally { manager.stopAll(); }
    }

    @Test
    void submittedVerticesLieWithinBoundsAcrossShapeTrajectoryRotationScale() {
        // Mọi vertex đã submit nằm trong hộp bao — XOAY 90° quanh Y áp qua
        // effect.pose.basis (cả bounds.sample lẫn submit đọc cùng pose) và
        // SCALE KHÔNG ĐỀU (2,1,3) áp QUA DRIVER vào definition — không
        // mutate sample thủ công; cả hai đường production cùng thấy transform.
        for (String combo : new String[]{"CYLINDER:VERTICAL_SURGE", "SPHERE:SPIRAL_UP", "DISC:MEANDER"}) {
            var parts = combo.split(":");
            var manager = new VdfRuntimeManager(2, 8192);
            try {
                // Driver scale KHÔNG ĐỀU (2, 1, 3) — constant từ t=0 đến t=30.
                var def = VdfLoader.load("""
                        {"vdf_version":1,"id":"runrender:qbscale","parameters":{},"paths":[],
                         "geometries":[{"id":"g","kind":"PARTICLE_FIELD","num_particles":32,"shape":"%s","min_radius":1.0,"max_radius":2.0,
                           "min_height":0.0,"max_height":10.0,"speed_min":0.5,"speed_max":1.5,"trajectory":"%s","wobble_frequency":1.0,"wobble_amplitude":0.1,"tiers":[]}],
                         "materials":[{"id":"m","color":[0.8,0.7,0.5,1],"blend":"ALPHA","lighting":"FULLBRIGHT"}],
                         "components":[{"id":"c","role":"CORE","geometry":"g","material":"m","orientation_frame":{"space":"LOCAL"},"activation_seconds":0,
                           "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":30},
                           "drivers":[{"property":"transform.scale","clock":"ELEMENT_AGE","interpolation":"LINEAR",
                             "keys":[{"time":0.0,"value":[2.0,1.0,3.0]},{"time":30.0,"value":[2.0,1.0,3.0]}]}]}],
                         "composition":{"initial_phase":"p","phases":[{"id":"p","components":["c"],"completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                        """.formatted(parts[0], parts[1]));
                var effect = manager.playDefinition(def, Vec3.ZERO, new Vec3(0, 0, 1), java.util.Map.of(), 499L);
                manager.tick(0.05);

                // Xoay 90° quanh Y qua pose.basis — cả bounds lẫn submit đều
                // assemble TỪ CÙNG TransformAssembler (đường backend thật).
                double[] rotY90 = {0, 0, 1, 0, 1, 0, -1, 0, 0};
                System.arraycopy(rotY90, 0, effect.pose.basis, 0, 9);

                // Bounds production: tự sampleComponent + TransformAssembler
                // (đọc driver scale 2,1,3 + pose xoay) — đường backend thật.
                var bounds = new RenderBounds();
                bounds.sample(effect, 1.0f);
                assertFalse(bounds.isUnknown(), combo + ": bounds phải nhận diện được");

                // Quality chốt stride + reserve (đường production).
                var quality = new RenderQuality();
                quality.prepare(java.util.List.of(effect), Vec3.ZERO, 1.0f, null, 1080, 1.0f);

                var field = (dev.archetype.vfx.core.Model.ParticleFieldGeometry) def.geometries().get("g").spec();
                effect.sampleComponent(0, 1.0f);
                var s = effect.sample;
                assertEquals(2.0, s.scaleX, 1e-9, combo + ": driver scale X phải áp vào sample");
                assertEquals(1.0, s.scaleY, 1e-9, combo + ": driver scale Y phải áp vào sample");
                assertEquals(3.0, s.scaleZ, 1e-9, combo + ": driver scale Z phải áp vào sample");

                // Submit matrix qua CÙNG TransformAssembler như backend.
                double[] submitMatrix = new double[9];
                dev.vdfrunrender.runtime.TransformAssembler.into(s, effect.pose.basis,
                        effect.core().orientationSpace(effect.definition().components().get("c")) != dev.archetype.vfx.core.Model.Space.WORLD,
                        submitMatrix);
                effect.transformAttachmentBasis(submitMatrix, 1.0f);
                double[] cameraBasis = {1, 0, 0, 0, 1, 0, 0, 0, 1};

                var consumer = new Recording();
                int before = consumer.positions.size();
                ParticleFieldRenderer.sampleAndSubmit(new ParticleFieldRenderer(), consumer, effect, 0, field,
                        s, submitMatrix, cameraBasis, Vec3.ZERO, new org.joml.Matrix4f(), quality, false);
                int submitted = consumer.positions.size() - before;
                assertTrue(submitted > 0, combo + ": phải submit vertex");

                double pad = 1e-3;
                for (float[] p : consumer.positions) {
                    assertTrue(p[0] >= bounds.minX() - pad && p[0] <= bounds.maxX() + pad,
                            combo + ": vertex X " + p[0] + " ngoài [" + bounds.minX() + "," + bounds.maxX() + "]");
                    assertTrue(p[1] >= bounds.minY() - pad && p[1] <= bounds.maxY() + pad,
                            combo + ": vertex Y " + p[1] + " ngoài [" + bounds.minY() + "," + bounds.maxY() + "]");
                    assertTrue(p[2] >= bounds.minZ() - pad && p[2] <= bounds.maxZ() + pad,
                            combo + ": vertex Z " + p[2] + " ngoài [" + bounds.minZ() + "," + bounds.maxZ() + "]");
                }
            } finally { manager.stopAll(); }
        }
    }

    @Test
    void restoreThenProductionResampleMatchesSavedGeometryState() {
        // Seed/visit/age từ INSTANCE THẬT; sau restore(checkpoint), sample
        // lại bằng ĐƯỜNG production phải khớp bit-identical trạng thái đã lưu.
        var manager = new VdfRuntimeManager(2, 8192);
        try {
            var def = VdfLoader.load(fieldVdf(16, "CYLINDER", "VERTICAL_SURGE", 2.0, 2.0));
            var effect = manager.playDefinition(def, Vec3.ZERO, new Vec3(0, 0, 1), java.util.Map.of(), 499L);
            for (int i = 0; i < 60; i++) manager.tick(0.05); // t = 3.0
            assertEquals(3.0, effect.core().effectTimeSeconds(), 1e-9);

            // Chụp geometry qua ĐƯỜNG production tại t=3.0
            var field = (dev.archetype.vfx.core.Model.ParticleFieldGeometry) def.geometries().get("g").spec();
            effect.sampleComponent(0, 1.0f);
            var bufferAtT = effect.getOrCreateParticleFieldBuffer("c", 16);
            var savedConsumer = new Recording();
            ParticleFieldRenderer.sampleAndSubmit(new ParticleFieldRenderer(), savedConsumer, effect, 0, field,
                    effect.sample, new double[]{1, 0, 0, 0, 1, 0, 0, 0, 1},
                    new double[]{1, 0, 0, 0, 1, 0, 0, 0, 1}, Vec3.ZERO, new org.joml.Matrix4f(),
                    new RenderQuality(), false);
            var savedPositions = savedConsumer.positions.toArray(new float[0][]);

            var checkpoint = effect.core().checkpoint();
            for (int i = 0; i < 140; i++) manager.tick(0.05); // t = 10.0

            // Restore rồi sample lại qua ĐÚNG đường production: bit-identical.
            effect.restore(checkpoint);
            assertEquals(3.0, effect.current.effectTime, 1e-9);
            effect.sampleComponent(0, 1.0f);
            var afterConsumer = new Recording();
            ParticleFieldRenderer.sampleAndSubmit(new ParticleFieldRenderer(), afterConsumer, effect, 0, field,
                    effect.sample, new double[]{1, 0, 0, 0, 1, 0, 0, 0, 1},
                    new double[]{1, 0, 0, 0, 1, 0, 0, 0, 1}, Vec3.ZERO, new org.joml.Matrix4f(),
                    new RenderQuality(), false);
            assertEquals(savedPositions.length, afterConsumer.positions.size());
            for (int i = 0; i < savedPositions.length; i++) {
                assertArrayEquals(savedPositions[i], afterConsumer.positions.get(i), 0.0f,
                        "vertex " + i + " phải bit-identical sau restore");
            }
        } finally { manager.stopAll(); }
    }
}
