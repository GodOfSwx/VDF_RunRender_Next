package dev.vdfrunrender.runtime;

import dev.archetype.vfx.core.VdfLoader;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * G4 SPLINE_MESH (S5 bước 2 — TDD đỏ trước khi triển khai): admission qua
 * normal loading phải hiện FAIL đúng diagnostic "Geometry renderer
 * unavailable" (capability UNSUPPORTED), KHÔNG phải parse error.
 * Support matrix chốt ở G4-SPLINE-MESH-DESIGN.md bản 3: reject wave/morph/
 * texture/adaptive+dynamic; trần 65.536 vertex màu gồm caps.
 */
class SplineMeshSupportTest {

    private static final String BASE = """
            {"vdf_version":1,"id":"g4_spline","parameters":{},"paths":[],
             "geometries":[{"id":"g","kind":"SPLINE_MESH",%s}],
             "materials":[{"id":"m","color":[0.8,0.7,0.5,1],"blend":"OPAQUE","lighting":"FULLBRIGHT"}],
             "components":[{"id":"c","role":"CORE","geometry":"g","material":"m","activation_seconds":0,
               "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":30},"drivers":[]}],
             "composition":{"initial_phase":"p","phases":[{"id":"p","components":["c"],"completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
            """;

    /** Straight 3-point spline +Y, uniform subdivisions 2 → rings 5. */
    private static final String BASIC_FIELDS = """
            "control_points":[[0,0,0],[0,2,0],[0,4,0]],"section":"CIRCLE","section_sides":4,
             "width":2,"depth":2,"subdivisions":2,"capped":true""";

    private static void validateAccepts(String json) {
        VdfDefinitionRegistry.validate(VdfLoader.load(json));
    }

    private static IllegalArgumentException validateRejects(String json) {
        return assertThrows(IllegalArgumentException.class, () -> validateAccepts(json));
    }

    @Test
    void basicSplinePassesNormalAdmissionNowThatCapabilityIsOn() {
        // TDD flip: this test was red with the capability diagnostic
        // ("Geometry renderer unavailable") before S5-b7; with SPLINE_MESH
        // admitted this basic static fixture must now pass validation.
        validateAccepts(BASE.formatted(BASIC_FIELDS));
    }

    // ===== Reject matrix chốt (support matrix bản 3) =====

    @Test
    void waveAmplitudeIsRejectedWithFieldDiagnostic() {
        var json = BASE.formatted(BASIC_FIELDS + ",\"wave_amplitude\":0.1");
        var error = validateRejects(json);
        assertTrue(error.getMessage().contains("wave_amplitude"),
                "diagnostic phải nêu wave_amplitude: " + error.getMessage());
    }

    @Test
    void waveAmplitudeProgramIsRejectedLikeWaveAmplitude() {
        var json = BASE.formatted(BASIC_FIELDS
                + ",\"wave_amplitude\":{\"parameter\":\"p\"}")
                .replace("\"parameters\":{}", "\"parameters\":{\"p\":{\"default\":0.1,\"min\":0,\"max\":1,\"mutability\":\"RUNTIME\"}}");
        var error = validateRejects(json);
        assertTrue(error.getMessage().contains("wave_amplitude"),
                "program variant cũng phải reject nêu wave_amplitude: " + error.getMessage());
    }

    @Test
    void sectionMorphIsRejectedWithFieldDiagnostic() {
        var json = BASE.formatted(BASIC_FIELDS
                + ",\"section_morph\":[{\"time\":0,\"section\":\"CIRCLE\"},{\"time\":1,\"section\":\"STAR\"}]");
        var error = validateRejects(json);
        assertTrue(error.getMessage().contains("section_morph"),
                "diagnostic phải nêu section_morph: " + error.getMessage());
    }

    @Test
    void metricTextureIsRejectedWithFieldDiagnostic() {
        var json = BASE.formatted(BASIC_FIELDS + ",\"texture_repeat_length\":0.5");
        var error = validateRejects(json);
        // Either the Core material guard ("Metric spline texture requires a
        // surface material") or the Runtime texture guard rejects; both name
        // the metric-texture cause.
        assertTrue(error.getMessage().contains("texture_repeat_length")
                        || error.getMessage().contains("Metric spline texture"),
                "diagnostic phải nêu texture/metric cause: " + error.getMessage());
    }

    @Test
    void adaptivePlusDynamicControlPointsIsRejected() {
        // Đối chiếu thực tế (sửa thiết kế): Model record constructor đã chặn
        // tổ hợp này ở CORE (Model.java:2788 "Adaptive sampling requires numeric
        // static control points") — Runtime admission guard là lớp phòng thủ
        // thứ hai. Test pin hành vi quan sát được: reject với diagnostic nêu
        // adaptive/control points từ MỘT trong hai tầng.
        // Vector expression dùng {"vec3":[scalarExpr,...]} — "parameter"
        // trực tiếp không phải vector form (ExpressionCompilation:455).
        var json = BASE.formatted("""
                "control_points":[{"vec3":[{"parameter":"px"},0,0]},[0,2,0],[0,4,0]],
                 "section":"CIRCLE","section_sides":4,"width":2,"depth":2,
                 "adaptive_sampling":{"max_chord_error":0.01},"capped":true""")
                .replace("\"parameters\":{}", "\"parameters\":{\"px\":{\"default\":0,\"min\":-8,\"max\":8,\"mutability\":\"RUNTIME\"}}");
        var error = validateRejects(json);
        assertTrue(error.getMessage().contains("adaptive") || error.getMessage().contains("Adaptive")
                        || error.getMessage().contains("control_points"),
                "adaptive+dynamic phải bị chặn (Core :2788 hoặc Runtime guard), diagnostic: " + error.getMessage());
    }

    // ===== Guards khác không mất (sẽ xanh khi capability bật) =====

    @Test
    void pngTextureOnSplineIsRejected() {
        var json = BASE.formatted(BASIC_FIELDS)
                .replace("\"color\":[0.8,0.7,0.5,1]", "\"color\":[0.8,0.7,0.5,1],\"texture\":\"textures/particle.png\"");
        var error = validateRejects(json);
        assertTrue(error.getMessage().contains("UNSUPPORTED") || error.getMessage().contains("PNG") || error.getMessage().contains("texture"),
                "PNG guard hoặc capability phải chặn: " + error.getMessage());
    }

    @Test
    void particleSimulationOnSplineIsRejected() {
        var json = BASE.formatted(BASIC_FIELDS).replace(
                "\"emission\":{\"burst_count\":1,\"rate_per_second\":0,\"element_lifetime_seconds\":30}",
                "\"emission\":{\"burst_count\":1,\"rate_per_second\":0,\"element_lifetime_seconds\":30,"
                        + "\"particle_simulation\":{\"capacity\":16,\"particle_lifetime_seconds\":5}}");
        var error = validateRejects(json);
        assertTrue(error.getMessage().contains("UNSUPPORTED") || error.getMessage().contains("particle"),
                "particle-sim guard hoặc capability phải chặn: " + error.getMessage());
    }

    @Test
    void overBudgetSplineIsRejectedWholeComponent() {
        // (rings-1)*sides*4 + sides*8 > 65536 → reject nguyên component.
        // subdivisions max 32 (decoder range 2..32); 24 control points × 32 subdiv
        // → rings = 23*32+1 = 737; body = 736*64*4 = 188416 > 65536 (sides 64 CIRCLE).
        var points = new StringBuilder();
        for (int i = 0; i < 24; i++) {
            if (i > 0) points.append(',');
            points.append("[0,").append(i * 4).append(",0]");
        }
        String fields = "\"control_points\":[" + points + "],\"section\":\"CIRCLE\",\"section_sides\":64,"
                + "\"width\":2,\"depth\":2,\"subdivisions\":32,\"capped\":true";
        var json = BASE.formatted(fields);
        var error = validateRejects(json);
        assertTrue(error.getMessage().contains("65") || error.getMessage().contains("budget") || error.getMessage().toLowerCase().contains("vertex"),
                "trần 65.536 vertex màu gồm caps phải reject: " + error.getMessage());
    }
}
