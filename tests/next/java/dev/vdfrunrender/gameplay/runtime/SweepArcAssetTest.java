package dev.vdfrunrender.gameplay.runtime;

import dev.archetype.vfx.core.Model;
import dev.vdfrunrender.runtime.VdfDefinitionRegistry;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The shipped sweep swing must pass the real registry admission path with the existing ARC_BLADE
 * renderer and an untextured ADDITIVE POSITION_COLOR material. This catches an asset that loads
 * as JSON but cannot render; the former spark_soft texture made the planar-UV outer annulus
 * sample fully transparent texels and draw nothing.
 */
class SweepArcAssetTest {
    private static final ResourceLocation ID = ResourceLocation.parse("vdfrunrender:gameplay/sweep_arc");

    @Test
    void bundledSweepAssetIsAdmittedWithAnArcBladeAndUntexturedMaterial() throws Exception {
        String path = "assets/vdfrunrender/vdf/gameplay/sweep_arc.vdf.json";
        String json;
        try (var stream = getClass().getClassLoader().getResourceAsStream(path)) {
            assertNotNull(stream, "missing bundled sweep asset: " + path);
            json = new String(stream.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }

        var parsed = VdfDefinitionRegistry.parse(java.util.Map.of(ID, json), 1);
        assertTrue(parsed.errors().isEmpty(), parsed.errors().toString());
        var definition = parsed.definitions().get(ID);
        assertNotNull(definition);
        var blade = assertInstanceOf(Model.ArcBladeGeometry.class,
                definition.geometries().get("blade").spec());
        assertEquals(90.0, blade.arcAngleDegrees(), 1e-9);
        assertEquals(-135.0, blade.startAngleDegrees(), 1e-9);
        assertEquals(Model.GeometryPlane.XZ, blade.plane());
        assertEquals(dev.vdfrunrender.gameplay.SweepSpec.PROTOTYPE.rangeBlocks(),
                blade.centerlineRadius() + blade.width() * 0.5, 1e-9,
                "the rendered outer edge must match the gameplay reach");

        var material = definition.materials().get("arc").spec();
        assertNull(material.texture(),
                "the swing must stay untextured so ADDITIVE POSITION_COLOR draws the blade directly");
        assertNotNull(material.color());
        assertTrue(material.color().alpha() > 0,
                "untextured material color alpha must contribute: " + material.color());
        assertDoesNotThrow(() -> VdfDefinitionRegistry.validate(definition));
    }

    @Test
    void sweepAssetUsesAOneShotChargeablePresentation() throws Exception {
        String json;
        try (var stream = getClass().getClassLoader().getResourceAsStream(
                "assets/vdfrunrender/vdf/gameplay/sweep_arc.vdf.json")) {
            assertNotNull(stream);
            json = new String(stream.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
        var definition = dev.archetype.vfx.core.VdfLoader.load(json);
        var component = definition.components().get("swing");
        assertNotNull(component);
        // 0.35s at 20 ticks/s is seven ticks: a short, clearly visible swing.
        assertEquals(0.35, component.emission().elementLifetimeSeconds(), 1e-9);
    }
}
