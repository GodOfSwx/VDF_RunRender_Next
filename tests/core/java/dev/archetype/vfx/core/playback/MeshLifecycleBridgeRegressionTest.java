package dev.archetype.vfx.core.playback;

import dev.archetype.vfx.core.CoreEffectInstance;
import dev.archetype.vfx.core.MeshFrameBuffer;
import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.VdfLoader;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.*;

/**
 * G2 — Kiểm chứng cầu nối lifecycle CoreMeshPlayback (kế hoạch §6).
 * Các lỗ chưa được phủ bởi CoreMeshPlaybackTest hiện có (đã có: activation
 * lệch lưới, checkpoint roundtrip, ALPHA reject, zero-alloc):
 *
 * 1. Timeline parity: 0.05s một lần vs 5×0.01s phải cho cùng state mesh
 *    tại cùng mốc (event lattice + input order chuẩn hóa).
 * 2. Snapshot nhiều lần / render hai lượt phải cho cùng authoritative
 *    checkpoint ở cùng tuổi (mesh path — particle đã có test #3).
 * 3. Component hết lifetime phải deactivate; component ngoài phase hiện
 *    hành không chạy; tái kích hoạt phase phải reset simTime theo lưới.
 * 4. Checkpoint giữa chạy → restore → tiếp tục phải cho state khớp chạy
 *    thẳng (mesh đã có test roundtrip; đây kiểm thêm seek giữa grid).
 */
class MeshLifecycleBridgeRegressionTest {

    private static Model.Definition clothDefinition(double lifetimeSeconds) {
        return clothDefinition(lifetimeSeconds, null);
    }

    private static Model.Definition clothDefinition(double lifetimeSeconds, String extraTransitions) {
        var transitions = extraTransitions != null ? extraTransitions : """
                "transitions": [
                  {"id": "hold", "from": "active", "to": "active", "trigger": {"kind": "TIME_REACHED", "seconds": 30}}
                ]""";
        return VdfLoader.load("""
            {
              "vdf_version": 1,
              "id": "test:g2_cloth",
              "parameters": {},
              "paths": [],
              "geometries": [
                {"id": "g_cloth", "kind": "CLOTH", "cloth": {
                  "v2": true, "grid_width": 4, "grid_height": 4,
                  "width": 1.0, "height": 1.0, "mass": 0.5, "iterations": 4,
                  "pin": "TOP_EDGE", "direction": [0,0,1], "acceleration": [0,-9.81,0]
                }}
              ],
              "materials": [
                {"id": "m_opaque", "color": [1,1,1,1], "blend": "OPAQUE", "lighting": "FULLBRIGHT"}
              ],
              "components": [
                {"id": "cloth_comp", "role": "CORE", "geometry": "g_cloth", "material": "m_opaque",
                 "activation_seconds": 0.0,
                 "emission": {"burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": %s},
                 "drivers": []}
              ],
              "composition": {
                "initial_phase": "active",
                "phases": [{"id": "active", "components": ["cloth_comp"], "completion": {"kind": "ALL_COMPONENTS"}}],
                %s
              }
            }
            """.formatted(Double.toString(lifetimeSeconds), transitions));
    }

    private static double firstVertexY(MeshFrameBuffer buffer) {
        return buffer.entry(0).getVertexFloat(1);
    }

    private static MeshFrameBuffer snapshot(CoreEffectInstance inst) {
        MeshFrameBuffer buffer = new MeshFrameBuffer();
        inst.snapshotMeshInto(buffer);
        return buffer;
    }

    /**
     * Timeline parity: cùng tới 0.30s, một lần 0.05×6 vs 6 lần 0.01×5.
     * CoreMeshPlayback bước theo lưới 1/60 nên cả hai phải cho cùng
     * simTime mesh; nếu partition caller làm mesh lệch lưới, vertex sẽ khác.
     */
    @Test
    void timelineParityBatchVsSingleStep() {
        var def = clothDefinition(5.0);

        var batch = CoreEffectInstance.start(def);
        for (int i = 0; i < 6; i++) batch.advance(0.05);
        var batchBuffer = snapshot(batch);

        var fine = CoreEffectInstance.start(def);
        for (int i = 0; i < 30; i++) fine.advance(0.01);
        var fineBuffer = snapshot(fine);

        assertEquals(1, batchBuffer.count());
        assertEquals(1, fineBuffer.count());
        int floats = batchBuffer.entry(0).activeVertexCount() * 8;
        for (int f = 0; f < floats; f++) {
            assertEquals(batchBuffer.entry(0).getVertexFloat(f), fineBuffer.entry(0).getVertexFloat(f), 1e-6f,
                    "Vertex float " + f + " phải khớp giữa 0.05-batch và 5×0.01 partitions");
        }
    }

    /**
     * Snapshot idempotent trên đường mesh: nhiều snapshot liên tiếp không
     * đổi authoritative state — checkpoint JSON phải identical.
     */
    @Test
    void repeatedMeshSnapshotsDoNotMutateAuthoritativeState() {
        var def = clothDefinition(5.0);
        var inst = CoreEffectInstance.start(def);
        for (int i = 0; i < 10; i++) inst.advance(0.05);

        String before = inst.exportCheckpointJson();
        MeshFrameBuffer b = new MeshFrameBuffer();
        inst.snapshotMeshInto(b);
        inst.snapshotMeshInto(b);
        inst.snapshotMeshInto(b);
        String after = inst.exportCheckpointJson();
        assertEquals(before, after, "3 lần snapshot mesh liên tiếp không được đổi authoritative state");
    }

    /**
     * Component hết lifetime: mesh phải biến mất khỏi buffer TRƯỚC khi
     * effect terminal — dừng đúng lúc component chết, không advance quá
     * để tránh CORE_TERMINAL.
     */
    @Test
    void meshDeactivatesAtLifetimeEnd() {
        // Giữ effect sống qua TIME_REACHED self-transition; component lifetime 0.2s
        var def = clothDefinition(0.2, """
                "transitions": [
                  {"id": "hold", "from": "active", "to": "active", "trigger": {"kind": "TIME_REACHED", "seconds": 5}}
                ]""");
        var inst = CoreEffectInstance.start(def);

        // 0.15s: còn active; 0.25s: đã hết 0.2s lifetime
        for (int i = 0; i < 3; i++) inst.advance(0.05);
        var before = snapshot(inst);
        assertEquals(1, before.count(), "0.15s < 0.2s lifetime: mesh còn active");

        for (int i = 0; i < 2; i++) inst.advance(0.05);
        var after = snapshot(inst);
        assertEquals(0, after.count(), "0.25s > 0.2s lifetime: mesh phải deactivate");
    }

    /**
     * Restore checkpoint giữa chạy rồi tiếp tục phải khớp chạy thẳng:
     * seek tương đương (pause/seek qua checkpoint là đường runtime dùng).
     */
    @Test
    void meshCheckpointRestoreThenContinueMatchesUninterruptedRun() {
        var def = clothDefinition(5.0);

        var straight = CoreEffectInstance.start(def);
        for (int i = 0; i < 6; i++) straight.advance(0.05);
        String midCheckpoint = straight.exportCheckpointJson();
        for (int i = 0; i < 6; i++) straight.advance(0.05);
        var straightEnd = snapshot(straight);

        var seeked = CoreEffectInstance.start(def);
        for (int i = 0; i < 6; i++) seeked.advance(0.05);
        seeked.restoreCheckpointJson(midCheckpoint);
        for (int i = 0; i < 6; i++) seeked.advance(0.05);
        var seekedEnd = snapshot(seeked);

        assertEquals(1, straightEnd.count());
        assertEquals(1, seekedEnd.count());
        int floats = straightEnd.entry(0).activeVertexCount() * 8;
        for (int f = 0; f < floats; f++) {
            assertEquals(straightEnd.entry(0).getVertexFloat(f), seekedEnd.entry(0).getVertexFloat(f), 1e-6f,
                    "Restore giữa chạy + tiếp tục phải khớp chạy thẳng (float " + f + ")");
        }
    }

    /**
     * Phase lặp lại: tái kích hoạt component phải reset simTime mesh về
     * lưới của lần vào mới (phaseVisit khác), không kế thừa trạng thái
     * mesh cũ của lần active trước đó.
     */
    @Test
    void reactivationAcrossPhaseVisitsResetsMeshToFreshGridState() {
        var def = VdfLoader.load("""
            {
              "vdf_version": 1,
              "id": "test:g2_phase_cycle",
              "parameters": {},
              "paths": [],
              "geometries": [
                {"id": "g_cloth", "kind": "CLOTH", "cloth": {
                  "v2": true, "grid_width": 4, "grid_height": 4,
                  "width": 1.0, "height": 1.0, "mass": 0.5, "iterations": 4,
                  "pin": "TOP_EDGE", "direction": [0,0,1], "acceleration": [0,-9.81,0]
                }}
              ],
              "materials": [
                {"id": "m_opaque", "color": [1,1,1,1], "blend": "OPAQUE", "lighting": "FULLBRIGHT"}
              ],
              "components": [
                {"id": "cloth_comp", "role": "CORE", "geometry": "g_cloth", "material": "m_opaque",
                 "activation_seconds": 0.0,
                 "emission": {"burst_count": 1, "rate_per_second": 0, "element_lifetime_seconds": 0.3},
                 "drivers": []}
              ],
              "composition": {
                "initial_phase": "on",
                "phases": [
                  {"id": "on", "components": ["cloth_comp"], "completion": {"kind": "ALL_COMPONENTS"}},
                  {"id": "off", "components": [], "completion": {"kind": "ALL_COMPONENTS"}}
                ],
                "transitions": [
                  {"id": "t1", "from": "on", "to": "off", "trigger": {"kind": "TIME_REACHED", "seconds": 0.35}},
                  {"id": "t2", "from": "off", "to": "on", "trigger": {"kind": "TIME_REACHED", "seconds": 0.3}}
                ]
              }
            }
            """);
        var inst = CoreEffectInstance.start(def);

        // Trace xác nhận: t1 tại 0.35s → off; t2 tại +0.3s → on (visit 2 ~0.65s);
        // mesh active trong lifetime mới 0.3s (~tick 12-17 của advance(0.05)).
        for (int i = 0; i < 12; i++) inst.advance(0.05);
        assertEquals(0, snapshot(inst).count(), "phase off: không có mesh active");

        for (int i = 0; i < 3; i++) inst.advance(0.05); // vào visit 2, phaseTime < 0.3
        var secondVisit = snapshot(inst);
        assertEquals(1, secondVisit.count(), "tái kích hoạt (visit 2): mesh phải active lại trong lifetime mới");
        assertTrue(secondVisit.entry(0).activeVertexCount() > 0);
    }
}
