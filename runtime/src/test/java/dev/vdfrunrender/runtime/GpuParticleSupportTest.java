package dev.vdfrunrender.runtime;

import dev.archetype.vfx.core.VdfLoader;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * G6-D GPU_PARTICLE integration support test (Phase 3 TDD Red Gate).
 * Verifies admission of a valid Subset-1 GPU_PARTICLE definition once
 * capability is enabled, plus admission guards from design bản 7:
 * - reject GPU_PARTICLE + particle_simulation trên cùng component (exclusion rule)
 * - reject curl_strength != 0 (Subset 1)
 * - reject facing != CAMERA (Subset 1)
 * - reject silhouette != TEXTURE (Subset 1)
 * - reject OPAQUE blend
 * - reject non-textured material? — Subset 1 YÊU CẦU texture (billboard quad);
 *   per design §6.2 texture accessor qua TextureResources.location (bắt buộc).
 */
class GpuParticleSupportTest {

    /** Material có texture PNG hợp lệ theo TextureResources.location(). */
    private static final String MAT_TEXTURED = """
            {"id":"m","color":[1,1,1,1],"blend":"ALPHA","lighting":"FULLBRIGHT",
             "texture":"vdfrunrender:textures/vdf/g6d_spark.png"}""";

    private static final String BASE = """
            {"vdf_version":1,"id":"runrender:g6d_gpu","parameters":{},"paths":[],
             "geometries":[{"id":"g","kind":"GPU_PARTICLE",%s}],
             "materials":[%s],
             "components":[{"id":"c","role":"CORE","geometry":"g","material":"m","activation_seconds":0,
               "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":30}%s,"drivers":[]}],
             "composition":{"initial_phase":"p","phases":[{"id":"p","components":["c"],"completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
            """;

    /** Subset 1 hợp lệ: POINT spawn, CAMERA facing, TEXTURE silhouette,
     *  không curl/fluid/flow/boids/toroidal/surface-flow/colliders/forces. */
    private static final String BASIC_FIELDS = """
            "capacity":256,"spawn_shape":"POINT","facing":"CAMERA",
            "lifetime_min":0.5,"lifetime_max":1.5,
            "initial_velocity":[0,2,0],"velocity_variance":[0.5,0.2,0.5],
            "acceleration":[0,-9.8,0],"drag":0.5,
            "curl_scale":1.0,"curl_strength":0.0,"curl_speed":1.0,
            "seed":42,"particle_shape":"TEXTURE",
            "size_over_life":[{"time":0,"value":0.2},{"time":1,"value":0.1}],
            "opacity_over_life":[{"time":0,"value":1.0},{"time":1,"value":1.0}]""";

    private static void validateAccepts(String json) {
        VdfDefinitionRegistry.validate(VdfLoader.load(json));
    }

    private static IllegalArgumentException validateRejects(String json) {
        return assertThrows(IllegalArgumentException.class, () -> validateAccepts(json));
    }

    @Test
    void basicGpuParticlePassesAdmissionNowThatCapabilityIsOn() {
        // TDD Red Gate: trước khi bật capability, test này phải đỏ với
        // "Geometry renderer unavailable" (UNSUPPORTED).
        validateAccepts(BASE.formatted(BASIC_FIELDS, MAT_TEXTURED, ""));
    }

    @Test
    void exclusionRuleRejectsSimulationOnSameComponent() {
        // §3.1: một component không thể vừa GPU_PARTICLE vừa particle_simulation.
        var json = BASE.formatted(BASIC_FIELDS, MAT_TEXTURED,
                ",\"particle_simulation\":{\"capacity\":8}");
        var error = validateRejects(json);
        assertTrue(error.getMessage().contains("GPU_PARTICLE") || error.getMessage().contains("particle_simulation"),
                "diagnostic phải nêu exclusion rule: " + error.getMessage());
    }

    @Test
    void curlStrengthIsRejectedInSubsetOne() {
        var json = BASE.formatted(BASIC_FIELDS.replace("\"curl_strength\":0.0", "\"curl_strength\":0.5"),
                MAT_TEXTURED, "");
        var error = validateRejects(json);
        assertTrue(error.getMessage().contains("curl_strength") || error.getMessage().contains("UNSUPPORTED"),
                "curl_strength != 0 phải reject ở Subset 1: " + error.getMessage());
    }

    @Test
    void nonCameraFacingIsRejectedInSubsetOne() {
        var json = BASE.formatted(BASIC_FIELDS.replace("\"facing\":\"CAMERA\"", "\"facing\":\"VELOCITY\""),
                MAT_TEXTURED, "");
        var error = validateRejects(json);
        assertTrue(error.getMessage().contains("facing") || error.getMessage().contains("UNSUPPORTED"),
                "facing != CAMERA phải reject ở Subset 1: " + error.getMessage());
    }

    @Test
    void nonTextureSilhouetteIsRejectedInSubsetOne() {
        var json = BASE.formatted(BASIC_FIELDS.replace("\"particle_shape\":\"TEXTURE\"", "\"particle_shape\":\"SOFT\""),
                MAT_TEXTURED, "");
        var error = validateRejects(json);
        assertTrue(error.getMessage().contains("particle_shape") || error.getMessage().contains("silhouette") || error.getMessage().contains("UNSUPPORTED"),
                "silhouette != TEXTURE phải reject ở Subset 1: " + error.getMessage());
    }

    @Test
    void opaqueBlendIsRejected() {
        var opaqueMat = MAT_TEXTURED.replace("\"blend\":\"ALPHA\"", "\"blend\":\"OPAQUE\"");
        var json = BASE.formatted(BASIC_FIELDS, opaqueMat, "");
        var error = validateRejects(json);
        assertTrue(error.getMessage().contains("OPAQUE") || error.getMessage().contains("UNSUPPORTED"),
                "OPAQUE blend phải bị reject: " + error.getMessage());
    }

    @Test
    void untexturedMaterialIsRejected() {
        var plainMat = "{\"id\":\"m\",\"color\":[1,1,1,1],\"blend\":\"ALPHA\",\"lighting\":\"FULLBRIGHT\"}";
        var json = BASE.formatted(BASIC_FIELDS, plainMat, "");
        var error = validateRejects(json);
        assertTrue(error.getMessage().contains("texture") || error.getMessage().contains("UNSUPPORTED"),
                "GPU_PARTICLE Subset 1 yêu cầu texture: " + error.getMessage());
    }

    @Test
    void additiveBlendIsAccepted() {
        var additiveMat = MAT_TEXTURED.replace("\"blend\":\"ALPHA\"", "\"blend\":\"ADDITIVE\"");
        validateAccepts(BASE.formatted(BASIC_FIELDS, additiveMat, ""));
    }
}
