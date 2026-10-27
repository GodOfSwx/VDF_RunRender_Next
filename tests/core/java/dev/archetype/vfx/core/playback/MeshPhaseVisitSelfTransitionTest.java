package dev.archetype.vfx.core.playback;

import com.google.gson.JsonParser;
import dev.archetype.vfx.core.CoreEffectInstance;
import dev.archetype.vfx.core.MeshFrameBuffer;
import dev.archetype.vfx.core.VdfLoader;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Fix-3 (phản biện P2): CoreMeshPlayback chỉ cập nhật phaseVisits[i] khi
 * chuyển inactive→active. Với phase TỰ LẶP (on→on), component liên tục
 * active giữ phaseVisit mesh cũ — probe đã tái hiện effect phaseVisit=1
 * nhưng mesh phaseVisit=0. Hậu quả: consumer phân biệt visit (để reset
 * interpolation/dependency topology) nhìn trạng thái stale; simTime mesh
 * cũng không align lại lưới của visit mới.
 *
 * Contract: mỗi lần phase effect vào visit mới (kể cả self-transition),
 * mesh active trong phase đó phải (a) mang phaseVisit mới và (b) body
 * re-init theo trạng thái đầu của visit mới (fresh grid), tương tự lần
 * active đầu tiên.
 */
class MeshPhaseVisitSelfTransitionTest {

    private static final String SELF_LOOP_CLOTH = """
            {"vdf_version":1,"id":"test:self_loop_cloth","parameters":{},"paths":[],
             "geometries":[{"id":"g_cloth","kind":"CLOTH","cloth":{
                "v2":true,"grid_width":4,"grid_height":4,"width":1.0,"height":1.0,
                "mass":0.5,"iterations":4,"pin":"TOP_EDGE","direction":[0,0,1],
                "acceleration":[0,-9.81,0]}}],
             "materials":[{"id":"m_opaque","color":[1,1,1,1],"blend":"OPAQUE","lighting":"FULLBRIGHT"}],
             "components":[{"id":"cloth_comp","role":"CORE","geometry":"g_cloth","material":"m_opaque",
                "activation_seconds":0.0,
                "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":5.0},"drivers":[]}],
             "composition":{"initial_phase":"on",
                "phases":[{"id":"on","components":["cloth_comp"],"completion":{"kind":"ALL_COMPONENTS"}}],
                "transitions":[{"id":"loop","from":"on","to":"on","trigger":{"kind":"TIME_REACHED","seconds":0.2}}]}}
            """;

    private static long meshPhaseVisit(CoreEffectInstance inst) throws Exception {
        Field engineField = CoreEffectInstance.class.getDeclaredField("engine");
        engineField.setAccessible(true);
        PlaybackEngine engine = (PlaybackEngine) engineField.get(inst);
        Field meshesField = PlaybackEngine.class.getDeclaredField("meshes");
        meshesField.setAccessible(true);
        CoreMeshPlayback meshes = (CoreMeshPlayback) meshesField.get(engine);
        return meshes.phaseVisits[0];
    }

    /**
     * Tái hiện probe: chạy qua self-transition on→on; effect phaseVisit
     * tăng lên 1 (hoặc hơn), mesh phaseVisits[0] phải TĂNH THEO. Hành vi
     * lỗi hiện tại: mesh giữ 0.
     */
    @Test
    void selfLoopPhaseVisitIsReflectedInMeshState() throws Exception {
        var def = VdfLoader.load(SELF_LOOP_CLOTH);
        var inst = CoreEffectInstance.start(def);

        // Trước transition đầu: cả hai visit = 0
        inst.advance(0.1);
        assertEquals(0, inst.phaseVisit(), "chưa qua transition: effect visit 0");
        assertEquals(0, meshPhaseVisit(inst), "mesh phải khớp effect visit 0");

        // Qua self-transition đầu tại 0.2s → effect visit 1
        inst.advance(0.15);
        assertEquals(1, inst.phaseVisit(), "sau TIME_REACHED 0.2s: effect visit 1");

        // FIX mong đợi: mesh phải phản ánh visit 1 (probe thấy 0 — đỏ)
        assertEquals(1, meshPhaseVisit(inst),
                "mesh phaseVisits phải theo effect phaseVisit qua self-transition");
    }

    /**
     * Body mesh phải re-init theo visit mới khi component liên tục active:
     * sau self-transition, snapshot phải cho đỉnh ở trạng thái đầu của
     * visit mới (gravity tái tích phân từ 0), không kế thừa độ giãn của
     * visit trước. So sánh trực tiếp với instance mới chạy đúng 2 tick.
     */
    @Test
    void selfLoopReinitializesMeshBodyForNewVisit() throws Exception {
        var def = VdfLoader.load(SELF_LOOP_CLOTH);
        var looped = CoreEffectInstance.start(def);
        // Chạy 0.3s: qua transition tại 0.2s; sau transition 0.1s tuổi mesh
        looped.advance(0.1);
        looped.advance(0.1);
        looped.advance(0.1);

        var fresh = CoreEffectInstance.start(def);
        fresh.advance(0.1); // 0.1s sau khi active — cùng "tuổi visit"

        var loopedBuffer = new MeshFrameBuffer();
        looped.snapshotMeshInto(loopedBuffer);
        var freshBuffer = new MeshFrameBuffer();
        fresh.snapshotMeshInto(freshBuffer);

        assertEquals(1, loopedBuffer.count());
        assertEquals(1, freshBuffer.count());
        int floats = Math.min(loopedBuffer.entry(0).activeVertexCount(), freshBuffer.entry(0).activeVertexCount()) * 8;
        for (int f = 0; f < floats; f++) {
            assertEquals(freshBuffer.entry(0).getVertexFloat(f), loopedBuffer.entry(0).getVertexFloat(f), 1e-4f,
                    "Sau self-transition, mesh phải re-init như visit mới (float " + f + ")");
        }
    }
}
