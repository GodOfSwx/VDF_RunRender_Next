package dev.vdfrunrender.gameplay;

import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.VdfLoader;
import dev.vdfrunrender.runtime.VdfDefinitionRegistry;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Guards the effect ids that server gameplay passes to {@code ServerVfxPlayback}.
 *
 * <p>This test exists because a missing asset is invisible until a player casts: the runtime logs a
 * warning, returns a null handle, and the skill still resolves damage with nothing on screen. That is
 * exactly what happened before these files existed — the ids {@code gameplay/projectile_flight},
 * {@code gameplay/laser_beam} and {@code gameplay/sweep_arc} were referenced by production code
 * while no such resources existed, so no skill had a visible effect.
 *
 * <p>The ids are resolved from the classpath rather than from the working tree, so this check also
 * proves they are bundled in the built jar.
 */
class GameplayEffectAssetsTest {
    /** Every effect id that gameplay runtime code hard-codes. */
    private static final String[] EFFECT_IDS = {
            "gameplay/projectile_flight",
            "gameplay/laser_beam",
            "gameplay/sweep_arc",
            "gameplay/gravity_orb",
            "audit/explosion_burst"
    };

    private static ResourceLocation id(String path) {
        return ResourceLocation.parse("vdfrunrender:" + path);
    }

    private static String classpathOf(ResourceLocation effect) {
        return "/assets/" + effect.getNamespace() + "/vdf/" + effect.getPath() + ".vdf.json";
    }

    private static Model.Definition load(ResourceLocation effect) {
        String path = classpathOf(effect);
        try (var in = GameplayEffectAssetsTest.class.getResourceAsStream(path)) {
            assertNotNull(in, "Gameplay effect asset is not bundled on the classpath: " + path);
            return VdfLoader.load(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (java.io.IOException error) {
            throw new AssertionError("Cannot read gameplay effect asset " + path, error);
        }
    }

    @Test
    void everyGameplayEffectIdResolvesToABundledValidatedAsset() {
        // Assert one id at a time so a failure names the offending asset. A loop that asserts inside
        // its body still throws on the first bad file, but the assertion message alone does not say
        // which one, which turns a one-line fix into a bisect.
        for (String path : EFFECT_IDS) {
            ResourceLocation effect = id(path);
            Model.Definition definition;
            try {
                definition = load(effect);
            } catch (RuntimeException failure) {
                throw new AssertionError("effect id '" + path + "' failed to load: " + failure.getMessage(), failure);
            }

            // A file that loads but declares a different id is silently unreachable, because the
            // registry keys by declared id and the runtime asks by resource path.
            assertEquals(effect.toString(), definition.id(),
                    "'" + path + "' declares a different id, so the runtime lookup would miss it");

            try {
                VdfDefinitionRegistry.validate(definition);
            } catch (RuntimeException failure) {
                throw new AssertionError("effect id '" + path + "' failed validation: " + failure.getMessage(), failure);
            }
        }
    }

    @Test
    void theGravityOrbAssetIsAFlyableProjectileNotAStationaryWell() {
        // The visible sphere travels with the launched orb, so it must be a PROJECTILE with a "head"
        // component and a path: MovingEffects.prepare rejects anything else, and the rejection is a
        // logged warning rather than a crash, so the skill would silently lose its effect.
        //
        // An earlier version of this asset was copied from audit/attraction_launch, which is a
        // stationary charged burst with no effect_kind and no head. It loaded, but could never be
        // used as a flight presentation.
        Model.Definition definition = load(id("gameplay/gravity_orb"));
        assertEquals(Model.EffectKind.PROJECTILE, definition.metadata().effectKind(),
                "the flown sphere must be classed as a projectile");
        assertTrue(definition.components().containsKey("head"),
                "MovingEffects.prepare requires a component named 'head'");
        assertTrue(definition.parameterSpecs().containsKey("range"));
        assertTrue(definition.parameterSpecs().containsKey("speed"));
    }
}
