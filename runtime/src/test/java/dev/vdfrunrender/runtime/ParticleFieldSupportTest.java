package dev.vdfrunrender.runtime;

import dev.archetype.vfx.core.VdfLoader;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * G6-B PARTICLE_FIELD integration support test (Phase 3 TDD Red Gate).
 * Verifies admission of valid PARTICLE_FIELD definitions once capability is enabled,
 * as well as admission guards (reject OPAQUE blend, reject textures).
 */
class ParticleFieldSupportTest {

    private static final String BASE = """
            {"vdf_version":1,"id":"g6b_field","parameters":{},"paths":[],
             "geometries":[{"id":"g","kind":"PARTICLE_FIELD",%s}],
             "materials":[{"id":"m","color":[0.8,0.7,0.5,1],"blend":"ALPHA","lighting":"FULLBRIGHT"}],
             "components":[{"id":"c","role":"CORE","geometry":"g","material":"m","activation_seconds":0,
               "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":30},"drivers":[]}],
             "composition":{"initial_phase":"p","phases":[{"id":"p","components":["c"],"completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
            """;

    private static final String BASIC_FIELDS = """
            "num_particles":64,"shape":"CYLINDER","min_radius":1.0,"max_radius":2.0,
            "min_height":0.0,"max_height":10.0,"speed_min":1.0,"speed_max":2.0,
            "trajectory":"VERTICAL_SURGE","wobble_frequency":1.0,"wobble_amplitude":0.1,
            "tiers":[]""";

    private static void validateAccepts(String json) {
        VdfDefinitionRegistry.validate(VdfLoader.load(json));
    }

    private static IllegalArgumentException validateRejects(String json) {
        return assertThrows(IllegalArgumentException.class, () -> validateAccepts(json));
    }

    @Test
    void basicParticleFieldPassesAdmissionNowThatCapabilityIsOn() {
        // TDD Red Gate: trước khi bật capability và hoàn tất integration,
        // test này PHẢI ĐỎ vì VdfDefinitionRegistry từ chối (UNSUPPORTED geometry).
        validateAccepts(BASE.formatted(BASIC_FIELDS));
    }

    @Test
    void opaqueBlendIsRejectedForParticleField() {
        var opaqueJson = BASE.formatted(BASIC_FIELDS)
                .replace("\"blend\":\"ALPHA\"", "\"blend\":\"OPAQUE\"");
        var error = validateRejects(opaqueJson);
        assertTrue(error.getMessage().contains("OPAQUE") || error.getMessage().contains("ALPHA or ADDITIVE") || error.getMessage().contains("UNSUPPORTED"),
                "OPAQUE blend phải bị reject: " + error.getMessage());
    }

    @Test
    void texturedMaterialIsRejectedForParticleField() {
        var texturedJson = BASE.formatted(BASIC_FIELDS)
                .replace("\"lighting\":\"FULLBRIGHT\"", "\"lighting\":\"FULLBRIGHT\",\"texture\":\"vdfrunrender:textures/vdf/spark.png\"");
        var error = validateRejects(texturedJson);
        assertTrue(error.getMessage().contains("PNG textures") || error.getMessage().contains("UNSUPPORTED"),
                "Texture trên PARTICLE_FIELD phải bị reject: " + error.getMessage());
    }

    @Test
    void additiveBlendIsAccepted() {
        var additiveJson = BASE.formatted(BASIC_FIELDS)
                .replace("\"blend\":\"ALPHA\"", "\"blend\":\"ADDITIVE\"");
        validateAccepts(additiveJson);
    }

    @Test
    void endToEndPlayManagerAndBounds() {
        var manager = new VdfRuntimeManager(2, 8192);
        try {
            var def = VdfLoader.load(BASE.formatted(BASIC_FIELDS));
            var effect = manager.playDefinition(def, net.minecraft.world.phys.Vec3.ZERO,
                    new net.minecraft.world.phys.Vec3(0, 0, 1), java.util.Map.of(), 499L);
            assertNotNull(effect);
            manager.tick(0.05);

            var bounds = new dev.vdfrunrender.render.RenderBounds();
            bounds.sample(effect, 1.0f);
            assertFalse(bounds.isEmpty(), "bounds phải không rỗng");
            assertFalse(bounds.isUnknown(), "bounds phải được nhận diện");
            assertTrue(bounds.maxY() > bounds.minY(), "chiều cao bounds phải hợp lệ");

            var buffer = effect.getOrCreateParticleFieldBuffer("c", 64);
            assertNotNull(buffer, "buffer phải được cấp phát");
            assertTrue(buffer.x.length >= 64, "buffer capacity phải >= 64");
            dev.archetype.vfx.core.ParticleFieldSampler.sample(
                    (dev.archetype.vfx.core.Model.ParticleFieldGeometry) def.geometries().get("g").spec(),
                    effect.core().particleRandomSeed(), effect.core().phaseVisit(),
                    (long) "c".hashCode(), effect.sample.age, buffer
            );
            assertEquals(64, buffer.count, "buffer count sau sample phải là 64");
        } finally {
            manager.stopAll();
        }
    }
}