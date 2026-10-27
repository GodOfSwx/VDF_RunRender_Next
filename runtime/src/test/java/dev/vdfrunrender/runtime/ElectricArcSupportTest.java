package dev.vdfrunrender.runtime;

import dev.archetype.vfx.core.VdfLoader;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * G6-C ELECTRIC_ARC_FIELD integration support test (Phase 3 TDD Red Gate).
 * Verifies admission of valid ELECTRIC_ARC_FIELD definitions once capability
 * is enabled, as well as admission guards (reject OPAQUE blend, reject
 * textures, reject surface_follow on non-SPHERE distributions).
 */
class ElectricArcSupportTest {

    private static final String BASE = """
            {"vdf_version":1,"id":"runrender:g6c_arc","parameters":{},"paths":[],
             "geometries":[{"id":"g","kind":"ELECTRIC_ARC_FIELD",%s}],
             "materials":[{"id":"m","color":[0.8,0.9,1.0,1],"blend":"ADDITIVE","lighting":"FULLBRIGHT"}],
             "components":[{"id":"c","role":"CORE","geometry":"g","material":"m","activation_seconds":0,
               "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":30},"drivers":[]}],
             "composition":{"initial_phase":"p","phases":[{"id":"p","components":["c"],"completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
            """;

    private static final String BASIC_FIELDS = """
            "distribution":"SPHERE","arc_count":4,"segments":8,"min_radius":0.5,"max_radius":1.5,
            "width":0.02,"glow_width":2.0,"core_ratio":0.5,"jitter":0.1,
            "fork_chance":0.5,"pulse_frequency":4.0,"seed":499""";

    private static void validateAccepts(String json) {
        VdfDefinitionRegistry.validate(VdfLoader.load(json));
    }

    private static IllegalArgumentException validateRejects(String json) {
        return assertThrows(IllegalArgumentException.class, () -> validateAccepts(json));
    }

    @Test
    void basicElectricArcPassesAdmissionNowThatCapabilityIsOn() {
        // TDD Red Gate: trước khi bật capability, test này phải đỏ với
        // "Geometry renderer unavailable" (UNSUPPORTED).
        validateAccepts(BASE.formatted(BASIC_FIELDS));
    }

    @Test
    void alphaBlendIsAccepted() {
        var alphaJson = BASE.formatted(BASIC_FIELDS)
                .replace("\"blend\":\"ADDITIVE\"", "\"blend\":\"ALPHA\"");
        validateAccepts(alphaJson);
    }

    @Test
    void opaqueBlendIsRejected() {
        var opaqueJson = BASE.formatted(BASIC_FIELDS)
                .replace("\"blend\":\"ADDITIVE\"", "\"blend\":\"OPAQUE\"");
        var error = validateRejects(opaqueJson);
        assertTrue(error.getMessage().contains("OPAQUE") || error.getMessage().contains("ALPHA or ADDITIVE") || error.getMessage().contains("UNSUPPORTED"),
                "OPAQUE blend phải bị reject: " + error.getMessage());
    }

    @Test
    void texturedMaterialIsRejected() {
        var texturedJson = BASE.formatted(BASIC_FIELDS)
                .replace("\"lighting\":\"FULLBRIGHT\"", "\"lighting\":\"FULLBRIGHT\",\"texture\":\"vdfrunrender:textures/vdf/spark.png\"");
        var error = validateRejects(texturedJson);
        assertTrue(error.getMessage().contains("PNG textures") || error.getMessage().contains("UNSUPPORTED"),
                "Texture trên ELECTRIC_ARC_FIELD phải bị reject: " + error.getMessage());
    }

    @Test
    void surfaceFollowOnCylinderIsRejectedByCore() {
        // Core constructor chặn surface_follow != SPHERE — phải hiện đúng
        // CORE diagnostic (không phải runtime UNSUPPORTED).
        var badJson = BASE.formatted(BASIC_FIELDS + ",\"surface_follow\":true")
                .replace("\"distribution\":\"SPHERE\"", "\"distribution\":\"CYLINDER\"");
        var error = assertThrows(RuntimeException.class,
                () -> validateAccepts(badJson),
                "surface_follow trên CYLINDER phải reject từ Core");
        assertTrue(error.getMessage().contains("surface_follow") || error.getMessage().contains("Surface-following"),
                "diagnostic phải nêu surface_follow: " + error.getMessage());
    }
}
