package dev.archetype.vfx.core;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * G5 — Force-field decode contract (kế hoạch CORE_RUNTIME_REPAIR §9,
 * G1-CONTRACT §4). Bốn entrypoint parse force field với policy khác nhau:
 *
 * | Context | Default radius | Miền seed | Nguồn |
 * |---|---|---|---|
 * | geometries.force_fields (GPU_PARTICLE) | 8.0 | int 0..2³¹−1 | ParticleGeometryParser |
 * | emission.particle_simulation.force_fields | 8.0 | int 0..2³¹−1 | VdfComponentDecoder |
 * | cloth.force_fields | 64.0 | 0..2³²−1 | ClothSpec.parse |
 * | rod.force_fields | 64.0 | 0..2³²−1 | RodSpec.parse |
 *
 * Khác biệt là POLICY ĐẶT TÊN theo context (không phải số ma thuật rải rác).
 * Test này ghim từng policy trước khi gom parse chung vào helper — sau refactor
 * cả 4 phải cho kết quả y hệt (parity), không đổi asset im lặng.
 */
class ForceFieldPolicyRegressionTest {

    /** Truy cập ParticleGeometryParser qua đường VdfGeometryDecoder thực tế. */
    static final class ParticleGeometryParserTestAccess {
        static dev.archetype.vfx.core.Model.GpuParticleGeometry parseGeometry(String json) {
            var parser = com.google.gson.JsonParser.parseString(json);
            return dev.archetype.vfx.core.definition.ParticleGeometryParser.gpu(parser.getAsJsonObject());
        }
    }

    private static final String PARTICLE_GEOM_JSON = """
            {"id":"g","kind":"GPU_PARTICLE","capacity":10,"force_fields":[
              {"type":"ATTRACT","position":[0,0,0],"strength":5.0}
            ]}
            """;

    private static final String PARTICLE_SIM_JSON = """
            {"vdf_version":1,"id":"ff_sim","parameters":{},"paths":[],
             "geometries":[{"id":"pg","kind":"GPU_PARTICLE","capacity":10}],
             "materials":[{"id":"m","color":[1,1,1,1],"blend":"ALPHA","lighting":"FULLBRIGHT"}],
             "components":[{"id":"c","role":"CORE","geometry":"pg","material":"m","activation_seconds":0,
               "drivers":[],
               "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":5.0,
                 "motion":{"spawn_shape":"POINT","dimensions":[0,0,0],"velocity":[0,0,0],"acceleration":[0,0,0]},
                 "particle_simulation":{"capacity":10,"force_fields":[{"type":"ATTRACT","position":[0,0,0],"strength":5.0}]}}}],
             "composition":{"initial_phase":"p","phases":[{"id":"p","components":["c"],"completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
            """;

    private static final String CLOTH_JSON = """
            {"grid_width":2,"grid_height":2,"force_fields":[
              {"type":"ATTRACT","position":[0,0,0],"strength":5.0}
            ]}
            """;

    private static final String ROD_JSON = """
            {"nodes":3,"length":1.0,"force_fields":[
              {"type":"ATTRACT","position":[0,0,0],"strength":5.0}
            ]}
            """;

    @Test
    void particleGeometryPolicyRadius8() {
        var geom = ParticleGeometryParserTestAccess.parseGeometry(PARTICLE_GEOM_JSON);
        var fields = geom.forceFields();
        assertEquals(1, fields.size());
        // Default radius theo policy PARTICLE: 8.0
        assertEquals(8.0, fields.get(0).radius(), 1e-12,
                "particle force field thiếu radius dùng policy PARTICLE = 8.0");
    }

    @Test
    void particleSimulationPolicyRadius8() {
        var def = VdfLoader.load(PARTICLE_SIM_JSON);
        // emission.particle_simulation đi qua VdfComponentDecoder
        var comp = def.components().values().iterator().next();
        var sim = comp.emission().particleSimulation();
        assertNotNull(sim, "particle_simulation phải được decode");
        var fields = sim.forceFields();
        assertEquals(1, fields.size());
        assertEquals(8.0, fields.get(0).radius(), 1e-12,
                "particle simulation force field thiếu radius dùng policy PARTICLE = 8.0");
    }

    @Test
    void clothPolicyRadius64() {
        var spec = ClothSpec.parse(JsonParser.parseString(CLOTH_JSON));
        assertEquals(1, spec.forceFields().size());
        assertEquals(64.0, spec.forceFields().get(0).radius(), 1e-12,
                "cloth force field thiếu radius dùng policy MESH = 64.0");
    }

    @Test
    void rodPolicyRadius64() {
        var spec = RodSpec.parse(JsonParser.parseString(ROD_JSON));
        assertEquals(1, spec.forceFields().size());
        assertEquals(64.0, spec.forceFields().get(0).radius(), 1e-12,
                "rod force field thiếu radius dùng policy MESH = 64.0");
    }

    // ---------- Seed domain: PARTICLE int 0..2³¹−1 vs MESH 0..2³²−1 ----------

    @Test
    void particleSeedDomainIsSigned31Bit() {
        String withMax = """
                {"id":"g","kind":"GPU_PARTICLE","capacity":10,"force_fields":[
                  {"type":"ATTRACT","seed":2147483647}
                ]}
                """;
        var geom = ParticleGeometryParserTestAccess.parseGeometry(withMax);
        assertEquals(2147483647, geom.forceFields().get(0).seed());

        String overMax = """
                {"id":"g","kind":"GPU_PARTICLE","capacity":10,"force_fields":[
                  {"type":"ATTRACT","seed":2147483648}
                ]}
                """;
        assertThrows(RuntimeException.class,
                () -> ParticleGeometryParserTestAccess.parseGeometry(overMax),
                "seed 2³¹ ngoài miền particle phải bị reject, không clamp");
    }

    @Test
    void clothSeedDomainIsUnsigned32Bit() {
        String withLarge = """
                {"grid_width":2,"grid_height":2,"force_fields":[
                  {"type":"ATTRACT","seed":4294967295}
                ]}
                """;
        var spec = ClothSpec.parse(JsonParser.parseString(withLarge));
        // Miền 0..0xffffffff được chấp nhận; cast int giữ bit-pattern
        int seed = spec.forceFields().get(0).seed();
        assertEquals(-1, seed, "0xffffffff cast int giữ bit-pattern = -1 (được phép)");

        String over = """
                {"grid_width":2,"grid_height":2,"force_fields":[
                  {"type":"ATTRACT","seed":4294967296}
                ]}
                """;
        assertThrows(RuntimeException.class, () -> ClothSpec.parse(JsonParser.parseString(over)),
                "seed 2³² ngoài miền cloth phải bị reject");
    }

    // ---------- Lỗi phải đúng field, không biến invalid thành default ----------

    @Test
    void invalidRadiusIsRejectedNotDefaulted() {
        String badRadius = """
                {"id":"g","kind":"GPU_PARTICLE","capacity":10,"force_fields":[
                  {"type":"ATTRACT","radius":-5}
                ]}
                """;
        assertThrows(RuntimeException.class, () -> ParticleGeometryParserTestAccess.parseGeometry(badRadius),
                "radius âm phải bị reject với đường dẫn field, không thành default 8");
    }

    @Test
    void unknownTypeIsRejected() {
        String badType = """
                {"id":"g","kind":"GPU_PARTICLE","capacity":10,"force_fields":[
                  {"type":"NOT_A_FIELD"}
                ]}
                """;
        assertThrows(RuntimeException.class, () -> ParticleGeometryParserTestAccess.parseGeometry(badType),
                "type lạ phải bị reject");
    }
}
