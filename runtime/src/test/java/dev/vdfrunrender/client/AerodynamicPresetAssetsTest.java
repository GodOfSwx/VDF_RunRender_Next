package dev.vdfrunrender.client;

import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.VdfLoader;
import dev.vdfrunrender.runtime.VdfDefinitionRegistry;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Guards the {@code vdf preset <name>} demo commands: every preset name must resolve to a bundled,
 * loadable, runtime-valid asset, otherwise the command fails at play time with a missing-resource error.
 */
class AerodynamicPresetAssetsTest {
    private static final String[] PRESETS = {"sphere", "meteor", "subtle", "kinetic", "anime"};

    private static String classpathOf(ResourceLocation id) {
        return "/assets/" + id.getNamespace() + "/vdf/" + id.getPath() + ".vdf.json";
    }

    private static Model.Definition load(ResourceLocation id) {
        String path = classpathOf(id);
        try (var in = AerodynamicPresetAssetsTest.class.getResourceAsStream(path)) {
            assertNotNull(in, "Preset asset is not bundled on the classpath: " + path);
            return VdfLoader.load(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (java.io.IOException error) {
            throw new AssertionError("Cannot read preset asset " + path, error);
        }
    }

    @Test
    void everyPresetResolvesToABundledValidatedAsset() {
        for (String name : PRESETS) {
            ResourceLocation id = VdfPlaybackBrowserController.presetEffect(name);
            assertNotNull(id, "Preset '" + name + "' must map to an effect id");
            Model.Definition definition = load(id);
            assertEquals(id.toString(), definition.id(), "Preset '" + name + "' asset id must match its resource path");
            assertDoesNotThrow(() -> VdfDefinitionRegistry.validate(definition),
                    "Preset '" + name + "' must pass runtime validation");
            assertEquals(Model.EffectKind.PROJECTILE, definition.metadata().effectKind(),
                    "Preset '" + name + "' must stay a projectile so the flyby/forward routing applies");
        }
    }

    @Test
    void aerodynamicPresetsKeepTheirIntendedStyle() {
        assertPreset("subtle", "projectile_head", "subtle_realistic");
        assertPreset("kinetic", "slug_core", "heavy_kinetic");
        assertPreset("anime", "blade_core", "anime_stylized");
    }

    private static void assertPreset(String name, String componentId, String stylePreset) {
        Model.Definition definition = load(VdfPlaybackBrowserController.presetEffect(name));
        Model.Component component = definition.components().get(componentId);
        assertNotNull(component, "Preset '" + name + "' must bind component " + componentId);
        assertNotNull(component.aerodynamics(), "Preset '" + name + "' must declare aerodynamics on " + componentId);
        assertTrue(component.aerodynamics().enabled(), "Preset '" + name + "' must enable aerodynamics");
        assertEquals(stylePreset, component.aerodynamics().preset(),
                "Preset '" + name + "' must keep its authored aerodynamic style");
        long enabled = definition.components().values().stream()
                .filter(c -> c.aerodynamics() != null && c.aerodynamics().enabled()).count();
        assertEquals(1, enabled, "Exactly one component may enable aerodynamics in preset '" + name + "'");
    }

    @Test
    void unknownPresetResolvesToNull() {
        assertNull(VdfPlaybackBrowserController.presetEffect("does-not-exist"));
        assertNull(VdfPlaybackBrowserController.presetEffect(null));
    }
}
