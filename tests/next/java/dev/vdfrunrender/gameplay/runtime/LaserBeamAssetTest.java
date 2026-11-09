package dev.vdfrunrender.gameplay.runtime;

import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.ParameterMutability;
import dev.archetype.vfx.core.VdfLoader;
import dev.vdfrunrender.gameplay.LaserSpec;
import dev.vdfrunrender.runtime.VdfDefinitionRegistry;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The shipped laser asset must pass real registry admission, use the release pose at the START
 * pivot, carry no impact phase, and expose its visible length as a RUNTIME parameter so live cutoff
 * updates are supported without a second protocol.
 */
class LaserBeamAssetTest {
    private static final ResourceLocation ID = ResourceLocation.parse("vdfrunrender:gameplay/laser_beam");
    private static final String PATH = "assets/vdfrunrender/vdf/gameplay/laser_beam.vdf.json";

    @Test
    void theBundledAssetIsAdmittedWithTheExpectedHullsAndMaterials() throws Exception {
        String json = asset(PATH);
        var parsed = VdfDefinitionRegistry.parse(Map.of(ID, json), 1);
        assertTrue(parsed.errors().isEmpty(), parsed.errors().toString());
        Model.Definition definition = parsed.definitions().get(ID);
        assertNotNull(definition);
        assertEquals(Model.EffectKind.BEAM, definition.metadata().effectKind());
        assertEquals(1, definition.phases().size(), "no impact phase that could replay per pulse");
        assertTrue(definition.transitions().isEmpty());

        var glow = assertInstanceOf(Model.DirectionalHullGeometry.class,
                definition.geometries().get("glow").spec());
        var core = assertInstanceOf(Model.DirectionalHullGeometry.class,
                definition.geometries().get("core").spec());
        assertEquals(Model.GeometryPivot.START, glow.pivot(), "the beam starts at the release eye position");
        assertEquals(Model.GeometryPivot.START, core.pivot());
        assertTrue(glow.radialScale() > core.radialScale(), "the glow is the wider outer hull");
        VdfDefinitionRegistry.validate(definition);
    }

    @Test
    void visibleLengthIsARuntimeParameterUsedByBothHulls() throws Exception {
        Model.Definition definition = VdfLoader.load(asset(PATH));
        var reach = definition.parameterSpecs().get(LaserAdapter.REACH_PARAMETER);
        assertNotNull(reach, "reach must be a declared parameter");
        assertEquals(ParameterMutability.RUNTIME, reach.mutability(),
                "live cutoff changes require a RUNTIME parameter, not a rebuild");
        assertEquals(LaserSpec.PROTOTYPE.rangeBlocks(), reach.defaultValue(), 1e-9);
        assertFalse(definition.dynamicParameters().contains(LaserAdapter.REACH_PARAMETER),
                "the hull length is evaluated from the runtime slot, not stamped as a structural field");

        var glow = (Model.DirectionalHullGeometry) definition.geometries().get("glow").spec();
        var core = (Model.DirectionalHullGeometry) definition.geometries().get("core").spec();
        assertFalse(glow.lengthProgram().isConstant(), "glow length follows the reach parameter");
        assertFalse(core.lengthProgram().isConstant(), "core length follows the reach parameter");
    }

    @Test
    void theAssetFitsTheEffectDurationAndHasNoExtraPhases() throws Exception {
        Model.Definition definition = VdfLoader.load(asset(PATH));
        List<String> ids = List.copyOf(definition.components().keySet());
        assertEquals(List.of("glow", "core"), ids);
        for (String id : ids) {
            var component = definition.components().get(id);
            assertEquals(1.8, component.emission().elementLifetimeSeconds(), 1e-9,
                    "1.8 s is the 36-tick effect duration at 20 ticks/s");
        }
    }

    private static String asset(String path) throws Exception {
        try (var stream = LaserBeamAssetTest.class.getClassLoader().getResourceAsStream(path)) {
            assertNotNull(stream, "missing bundled asset: " + path);
            return new String(stream.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
    }
}
