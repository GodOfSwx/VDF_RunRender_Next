package dev.vdfrunrender.runtime;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.VdfLoader;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class PyramidTextureSupportTest {
    @Test void ordinaryTexturedPyramidsReachManagerForEverySupportedBlend() {
        for (String blend : new String[]{"OPAQUE", "ALPHA", "ADDITIVE"}) {
            var json = document();
            json.getAsJsonArray("materials").get(0).getAsJsonObject().addProperty("blend", blend);
            var definition = VdfLoader.load(json.toString());
            assertInstanceOf(Model.PyramidGeometry.class, definition.geometries().get("pyramid").spec());
            var manager = new VdfRuntimeManager(4, 8192);
            try {
                var instance = manager.playDefinition(definition, Vec3.ZERO, new Vec3(0, 0, 1), Map.of(), 499);
                manager.tick(.05);
                assertEquals(1, manager.activeCount());
                assertEquals(1, instance.current.count);
            } finally { manager.stopAll(); }
        }
    }

    @Test void pyramidTextureGuardsStillRejectParticleAtlasScrollAndWorldLighting() {
        var particle = document();
        var emission = particle.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("emission");
        emission.add("motion", JsonParser.parseString("""
                {"spawn_shape":"SPHERE","dimensions":[0.1,0.1,0.1],"velocity":[0,0,0],"velocity_variation":[0,0,0],"acceleration":[0,0,0],"drag":0,"seed":499}
                """));
        emission.add("particle_simulation", JsonParser.parseString("{\"capacity\":16,\"particle_lifetime_seconds\":1}"));
        assertRejected(VdfLoader.load(particle.toString()), "static billboard");

        var atlas=JsonParser.parseString(FlightDocuments.bundled(ResourceLocation.parse(
                "vdfrunrender:vdf/audit/flipbook_loop.vdf.json"))).getAsJsonObject();
        var oldGeometry=atlas.getAsJsonArray("geometries").get(0).getAsJsonObject();
        var pyramidGeometry=document().getAsJsonArray("geometries").get(0).getAsJsonObject().deepCopy();
        pyramidGeometry.addProperty("id",oldGeometry.get("id").getAsString());
        atlas.getAsJsonArray("geometries").set(0,pyramidGeometry);
        var atlasDefinition=VdfLoader.load(atlas.toString());
        assertNotNull(atlasDefinition.materials().values().iterator().next().spec().surface().flipbook());
        assertRejected(atlasDefinition,"Flipbook requires a CPU particle BILLBOARD");

        var scroll = document();
        scroll.getAsJsonArray("materials").get(0).getAsJsonObject().add("uv_scroll", JsonParser.parseString("[0.5,0]"));
        assertRejected(VdfLoader.load(scroll.toString()), "uv-scroll");
        var lit = document();
        lit.getAsJsonArray("materials").get(0).getAsJsonObject().addProperty("lighting", "WORLD_LIT");
        assertRejected(VdfLoader.load(lit.toString()), "FULLBRIGHT");
    }

    private static void assertRejected(Model.Definition definition, String reason) {
        var error = assertThrows(IllegalArgumentException.class, () -> VdfDefinitionRegistry.validate(definition));
        assertTrue(error.getMessage().contains(reason), error.getMessage());
    }

    private static JsonObject document() {
        return JsonParser.parseString(FlightDocuments.bundled(ResourceLocation.parse(
                "vdfrunrender:vdf/test/pyramid_texture.vdf.json"))).getAsJsonObject();
    }
}
