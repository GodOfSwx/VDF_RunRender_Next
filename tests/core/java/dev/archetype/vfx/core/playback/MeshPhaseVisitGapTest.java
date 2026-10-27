package dev.archetype.vfx.core.playback;

import dev.archetype.vfx.core.CoreEffectInstance;
import dev.archetype.vfx.core.MeshFrameBuffer;
import dev.archetype.vfx.core.VdfLoader;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Fix-5 (phản biện vòng 3, P2): nhánh inactive→active của
 * CoreMeshPlayback.updateActiveStates cập nhật phaseVisit nhưng KHÔNG re-init
 * body — sau on→off→on, mesh mang trạng thái vật lý tích lũy từ visit cũ.
 * Repro user (.tmp/repair-review-round2/visit-gap.txt): body lệch
 * maxXYZDeltaFromFreshVisit = 0.363 tại effectVisit=2 so với body mới cùng
 * tuổi visit 0.1s.
 *
 * Fixture dùng gravity mạnh (40) để tích lũy biến dạng lớn trong visit 1 —
 * nếu body không re-init, maxDelta hàng chục đơn vị; re-init đúng thì
 * khớp fresh chính xác.
 */
class MeshPhaseVisitGapTest {

    private static final String ON_OFF_ON = """
            {"vdf_version":1,"id":"test:gap_cloth","parameters":{},"paths":[],
             "geometries":[{"id":"g_cloth","kind":"CLOTH","cloth":{
                "v2":true,"grid_width":4,"grid_height":4,"width":1.0,"height":1.0,
                "mass":0.5,"iterations":4,"pin":"TOP_EDGE","direction":[0,0,1],
                "acceleration":[0,-40,0],"damping":0.0}}],
             "materials":[{"id":"m_opaque","color":[1,1,1,1],"blend":"OPAQUE","lighting":"FULLBRIGHT"}],
             "components":[{"id":"cloth_comp","role":"CORE","geometry":"g_cloth","material":"m_opaque",
                "activation_seconds":0.0,
                "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":5.0},"drivers":[]}],
             "composition":{"initial_phase":"on",
                "phases":[
                  {"id":"on","components":["cloth_comp"],"completion":{"kind":"ALL_COMPONENTS"}},
                  {"id":"off","components":[],"completion":{"kind":"ALL_COMPONENTS"}}
                ],
                "transitions":[
                  {"id":"t1","from":"on","to":"off","trigger":{"kind":"TIME_REACHED","seconds":0.3}},
                  {"id":"t2","from":"off","to":"on","trigger":{"kind":"TIME_REACHED","seconds":0.2}}
                ]}}
            """;

    /**
     * Tái hiện repro: on(0.3s, gravity 40 → biến dạng lớn) → off(0.2s) → on,
     * chạy 0.1s tuổi visit 2; body phải KHỚP instance mới chạy 0.1s.
     * Hành vi lỗi: body cũ tích lũy → delta lớn (repro 0.363; với gravity 40
     * delta sẽ lớn hơn nhiều).
     */
    @Test
    void gapReentryOnOffOnReinitializesBodyLikeFreshVisit() {
        var def = VdfLoader.load(ON_OFF_ON);
        var cycled = CoreEffectInstance.start(def);

        // Visit 1: on 0.3s — gravity 40 tích lũy biến dạng rõ rệt
        for (int i = 0; i < 6; i++) cycled.advance(0.05);
        // off 0.2s → t2 quay lại on
        for (int i = 0; i < 4; i++) cycled.advance(0.05);
        // Visit 2: on, chạy đúng 0.1s tuổi visit mới
        for (int i = 0; i < 2; i++) cycled.advance(0.05);

        // Fresh: instance mới chạy đúng 0.1s (cùng tuổi visit)
        var fresh = CoreEffectInstance.start(VdfLoader.load(ON_OFF_ON));
        for (int i = 0; i < 2; i++) fresh.advance(0.05);

        var cycledBuffer = new MeshFrameBuffer();
        cycled.snapshotMeshInto(cycledBuffer);
        var freshBuffer = new MeshFrameBuffer();
        fresh.snapshotMeshInto(freshBuffer);

        assertEquals(1, cycledBuffer.count(), "visit 2 phải active");
        assertEquals(1, freshBuffer.count());
        int floats = freshBuffer.entry(0).activeVertexCount() * 8;
        double maxDelta = 0;
        for (int f = 0; f < floats; f++) {
            double delta = Math.abs(freshBuffer.entry(0).getVertexFloat(f) - cycledBuffer.entry(0).getVertexFloat(f));
            maxDelta = Math.max(maxDelta, delta);
        }
        assertTrue(maxDelta < 0.01,
                "on→off→on: body phải re-init như visit mới (maxDelta=" + maxDelta
                        + "; repro lỗi = 0.363 do body cũ tích lũy)");
    }
}
