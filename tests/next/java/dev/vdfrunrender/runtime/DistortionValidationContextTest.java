package dev.vdfrunrender.runtime;

import dev.archetype.vfx.core.CoreCompiler;
import dev.archetype.vfx.core.VdfLoader;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

final class DistortionValidationContextTest {

    private static final String DISTORTION_VDF = """
        {
          "vdf_version": 1,
          "id": "test:distortion_validation",
          "paths": [],
          "geometries": [
            {
              "id": "g_wave",
              "kind": "DISTORTION_WAVE",
              "period": 2.0,
              "min_radius": 1.0,
              "max_radius": 8.0,
              "plane": "HORIZONTAL_GROUND",
              "max_alpha": 0.8
            }
          ],
          "materials": [
            { "id": "m", "color": [1,1,1,1], "blend": "ALPHA", "lighting": "FULLBRIGHT" }
          ],
          "components": [
            { "id": "c", "role": "CORE", "geometry": "g_wave", "material": "m", "drivers": [], "emission": {} }
          ],
          "composition": {
            "initial_phase": "p",
            "phases": [{ "id": "p", "components": ["c"], "completion": { "kind": "ALL_COMPONENTS" } }],
            "transitions": []
          }
        }
        """;

    @AfterEach
    void cleanUp() {
        VdfRuntimeManager.INSTANCE.setCapabilitiesOverrideForTest(null);
        VdfRuntimeManager.INSTANCE.stopAll();
    }

    @Test
    void testProductionCapabilitiesRejectsDistortionWave() {
        var def = VdfLoader.load(DISTORTION_VDF);

        // Production validate(d) must reject DISTORTION_WAVE because capability is off
        var error = assertThrows(IllegalArgumentException.class, () -> VdfDefinitionRegistry.validate(def));
        assertTrue(error.getMessage().contains("distortionVectorBuffer")
                        || error.getMessage().contains("DISTORTION_WAVE"),
                "Production capabilities must reject DISTORTION_WAVE: " + error.getMessage());
    }

    @Test
    void testRegistryValidateWithCapabilitiesOverride() {
        var def = VdfLoader.load(DISTORTION_VDF);

        // Enable DISTORTION_WAVE token and distortionVectorBuffer flag on test capabilities
        var testCaps = VdfDefinitionRegistry.capabilities()
                .withGeometryKind("DISTORTION_WAVE")
                .withDistortionVectorBuffer(true);

        // Overloaded validate with testCaps must succeed without throwing
        assertDoesNotThrow(() -> VdfDefinitionRegistry.validate(def, VdfDefinitionRegistry.INSTANCE.snapshot(), testCaps));
    }

    @Test
    void testManagerCapabilitiesOverrideAndInstanceSequence() {
        var def = VdfLoader.load(DISTORTION_VDF);
        var manager = VdfRuntimeManager.INSTANCE;

        // Without override, manager.playDefinition must fail with IllegalArgumentException
        manager.setCapabilitiesOverrideForTest(null);
        assertThrows(IllegalArgumentException.class,
                () -> manager.playDefinition(def, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 101L));

        // With test override, manager.playDefinition must succeed
        var testCaps = VdfDefinitionRegistry.capabilities()
                .withGeometryKind("DISTORTION_WAVE")
                .withDistortionVectorBuffer(true);
        manager.setCapabilitiesOverrideForTest(testCaps);

        var instance1 = manager.playDefinition(def, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 101L);
        assertNotNull(instance1);
        long seq1 = instance1.instanceSequence();
        assertTrue(seq1 > 0, "Instance sequence must be positive");

        var instance2 = manager.playDefinition(def, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 102L);
        assertNotNull(instance2);
        long seq2 = instance2.instanceSequence();
        assertTrue(seq2 > seq1, "Subsequent instance must have strictly increasing sequence");
    }
}
