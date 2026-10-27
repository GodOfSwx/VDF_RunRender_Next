package dev.archetype.vfx.core.playback;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.VdfLoader;
import dev.archetype.vfx.core.compute.ComputeRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * G6 mục 5 (kế hoạch CORE_RUNTIME_REPAIR §10): replay determinism qua
 * checkpoint ở nhiều mốc với fluid thật 16 hạt (không phải capacity 16),
 * cho CẢ WCSPH lẫn PBF. Seek/pause tương đương restore giữa chạy;
 * continuation phải khớp chạy thẳng bit-tről-título (exact checkpoint
 * JSON), seed cố định 47001 như fixture chuẩn của dự án.
 */
class FluidReplayDeterminismRegressionTest {
    @AfterEach void resetBackend(){ComputeRegistry.resetToCpu();}

    private static JsonObject document(String solver) {
        return JsonParser.parseString("""
                {"vdf_version":1,"id":"fluid_replay","paths":[],
                 "geometries":[{"id":"g","kind":"BILLBOARD","width":1,"height":1}],
                 "materials":[{"id":"m","color":[1,1,1,1],"blend":"ADDITIVE","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"fluid","role":"CORE","geometry":"g","material":"m","drivers":[],
                   "emission":{"burst_count":16,"rate_per_second":0,"element_lifetime_seconds":5,
                     "motion":{"spawn_shape":"SPHERE","dimensions":[0.4,0.4,0.4],"velocity":[0,-1,0],
                       "velocity_variation":[0.5,0.2,0.5],"acceleration":[0,-4,0],"drag":0.05,"seed":47001},
                     "particle_simulation":{"capacity":16,"particle_lifetime_seconds":5,
                       "fluid":{"solver":"%s","smoothing_radius":0.35,"particle_mass":0.02,
                         "rest_density":100,"max_step_seconds":0.005,"iterations":2,
                         "viscosity":2,"surface_tension":0.05}}}}],
                 "composition":{"initial_phase":"main","phases":[{"id":"main","components":["fluid"],
                   "completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """.formatted(solver)).getAsJsonObject();
    }

    /**
     * 16 hạt thật sinh từ burst: frame count phải = 16 (chứng minh đã spawn
     * đủ 16, không phải chỉ capacity) — rồi restore ở 2 mốc khác nhau,
     * continuation phải khớp chạy thẳng từng mốc.
     */
    @ParameterizedTest
    @ValueSource(strings={"WCSPH","PBF"})
    void fluidCheckpointReplayMatchesUninterruptedRunAtMultipleMarks(String solver) throws Exception {
        var definition = VdfLoader.load(document(solver).toString());
        var straight = PlaybackEngine.start(definition);
        straight.advance(0.01);
        var identity = straight.newParticleFrameBuffer();
        straight.snapshotParticlesInto(identity);
        assertEquals(16, identity.count, solver + ": burst 16 phải spawn đủ 16 hạt thật");

        // Mốc 1: checkpoint sau 0.30s
        for (int i = 0; i < 29; i++) straight.advance(0.01);
        String mid1 = straight.exportCheckpointJson();
        for (int i = 0; i < 20; i++) straight.advance(0.01);

        // Mốc 2: checkpoint sau 0.50s
        String mid2 = straight.exportCheckpointJson();
        for (int i = 0; i < 20; i++) straight.advance(0.01);
        String straightEnd = straight.exportCheckpointJson();

        // Replay từ mốc 1
        var replay1 = PlaybackEngine.create(definition);
        replay1.restoreCheckpointJson(mid1);
        for (int i = 0; i < 40; i++) replay1.advance(0.01);
        assertEquals(straightEnd, replay1.exportCheckpointJson(),
                solver + ": continuation từ mốc 0.30s phải khớp chạy thẳng exact");

        // Replay từ mốc 2
        var replay2 = PlaybackEngine.create(definition);
        replay2.restoreCheckpointJson(mid2);
        for (int i = 0; i < 20; i++) replay2.advance(0.01);
        assertEquals(straightEnd, replay2.exportCheckpointJson(),
                solver + ": continuation từ mốc 0.50s phải khớp chạy thẳng exact");
    }

    /**
     * Hai instance độc lập cùng seed phải sinh state identical (kiểm kê
     * RNG consumption / iteration order — mục 4 kế hoạch G6).
     */
    @Test
    void independentInstancesWithSameSeedProduceIdenticalState() throws Exception {
        for (String solver : new String[]{"WCSPH", "PBF"}) {
            var definition = VdfLoader.load(document(solver).toString());
            var a = PlaybackEngine.start(definition);
            var b = PlaybackEngine.start(definition);
            for (int i = 0; i < 50; i++) { a.advance(0.01); b.advance(0.01); }
            assertEquals(a.exportCheckpointJson(), b.exportCheckpointJson(),
                    solver + ": hai instance cùng seed phải identical sau 0.5s");
        }
    }
}
