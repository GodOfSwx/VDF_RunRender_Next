package dev.vdfrunrender.gameplay.runtime;

import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.VdfLoader;
import dev.vdfrunrender.api.FlightMotion;
import dev.vdfrunrender.api.MovingEffectRequest;
import dev.vdfrunrender.runtime.FlightDocuments;
import dev.vdfrunrender.runtime.MovingEffects;
import dev.vdfrunrender.runtime.VdfDefinitionRegistry;
import dev.vdfrunrender.runtime.VdfInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The J projectile's shipped flight asset must be flight-only: one phase and no impact transition.
 * Otherwise the moving-effect player would fake an explosion when the flight simply expires or hits
 * an unloaded boundary. The real impact uses the existing audit/explosion_burst at verified contact.
 */
class ProjectileFlightAssetTest {
    private static final ResourceLocation FLIGHT = ResourceLocation.parse("vdfrunrender:gameplay/projectile_flight");
    private static final ResourceLocation IMPACT = ResourceLocation.parse("vdfrunrender:audit/explosion_burst");

    @Test
    void bundledFlightAssetHasOnlyTheFlightPhaseAndNoImpactTransition() throws Exception {
        String json = asset("assets/vdfrunrender/vdf/gameplay/projectile_flight.vdf.json");
        var parsed = VdfDefinitionRegistry.parse(Map.of(FLIGHT, json), 1);
        assertTrue(parsed.errors().isEmpty(), parsed.errors().toString());
        Model.Definition definition = parsed.definitions().get(FLIGHT);
        assertNotNull(definition);
        assertEquals(1, definition.phases().size(), "a second (impact) phase could play on expiry");
        assertEquals("flight", definition.phases().keySet().iterator().next());
        assertTrue(definition.transitions().isEmpty(), "no transition may auto-play an impact");
        assertEquals(Model.EffectKind.PROJECTILE, definition.metadata().effectKind());
        assertTrue(definition.parameterSpecs().containsKey("range"));
        assertTrue(definition.parameterSpecs().containsKey("speed"));
        assertDoesNotThrowValidation(definition);
    }

    @Test
    void theFlightVisualFinishesWithoutEnteringAnImpactPhase() {
        var definition = MovingEffects.prepare(FlightDocuments.load(bundledFlightJson()),
                new MovingEffectRequest(FLIGHT, Vec3.ZERO, new Vec3(0, 0, 24), 16.0,
                        FlightMotion.straight(), 499));
        var instance = new VdfInstance(definition, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 499);

        for (int tick = 0; tick < 40 && !instance.isFinished(); tick++) {
            instance.tick(.05);
            assertEquals("flight", instance.current.phaseId, "no automatic impact phase at tick " + tick);
        }
        assertTrue(instance.isFinished(), "the flight-only visual eventually finishes");
        assertEquals("flight", instance.current.phaseId, "expiry must not fake an impact");
        assertFalse(definition.geometries().containsKey("impact_flash"));
    }

    @Test
    void theFlightAssetIsMinimalAndCarriesNoImpactLayersOrSounds() throws Exception {
        String json = asset("assets/vdfrunrender/vdf/gameplay/projectile_flight.vdf.json");
        var definition = VdfLoader.load(json);
        assertFalse(definition.components().keySet().stream().anyMatch(id -> id.startsWith("impact")),
                "no impact component may be baked into the flight-only asset");
        assertTrue(definition.phases().get("flight").sounds().isEmpty());
        assertTrue(definition.transitions().isEmpty());
        assertEquals(java.util.List.of("head", "head_glow", "tail_glow", "tail_core"),
                definition.phases().get("flight").components());
    }

    @Test
    void realImpactReusesTheBundledExplosionBurstWithOnePhase() throws Exception {
        String json = asset("assets/vdfrunrender/vdf/audit/explosion_burst.vdf.json");
        var definition = VdfLoader.load(json);
        assertEquals(Model.EffectKind.IMPACT, definition.metadata().effectKind());
        assertEquals(1, definition.phases().size(), "the impact asset is what the server plays at contact");
        assertTrue(definition.components().containsKey("flash"));
    }

    private static void assertDoesNotThrowValidation(Model.Definition definition) {
        VdfDefinitionRegistry.validate(definition);
    }

    private static String bundledFlightJson() {
        try {
            return asset("assets/vdfrunrender/vdf/gameplay/projectile_flight.vdf.json");
        } catch (Exception error) {
            throw new AssertionError(error);
        }
    }

    private static String asset(String path) throws Exception {
        try (var stream = ProjectileFlightAssetTest.class.getClassLoader().getResourceAsStream(path)) {
            assertNotNull(stream, "missing bundled asset: " + path);
            return new String(stream.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
    }
}
