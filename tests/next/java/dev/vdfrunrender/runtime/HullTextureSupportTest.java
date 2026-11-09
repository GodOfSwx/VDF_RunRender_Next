package dev.vdfrunrender.runtime;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.VdfLoader;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class HullTextureSupportTest {
    @Test void texturedParticleHullStillRequiresTheBillboardParticleRenderer() {
        var json = document();
        var emission = json.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("emission");
        emission.add("motion", JsonParser.parseString("""
                {"spawn_shape":"SPHERE","dimensions":[0.1,0.1,0.1],"velocity":[0,0,0],
                 "velocity_variation":[0,0,0],"acceleration":[0,0,0],"drag":0,"seed":499}
                """));
        emission.add("particle_simulation", JsonParser.parseString("{\"capacity\":16,\"particle_lifetime_seconds\":1}"));
        var definition = VdfLoader.load(json.toString());
        assertNotNull(definition.components().get("hull").emission().particleSimulation());
        assertRejected(definition, "static billboard");
    }

    @Test void atlasOnHullStillRequiresTheBillboardAtlasPipeline() {
        var file = ResourceLocation.parse("vdfrunrender:vdf/audit/flipbook_loop.vdf.json");
        var json = JsonParser.parseString(FlightDocuments.bundled(file)).getAsJsonObject();
        var original = json.getAsJsonArray("geometries").get(0).getAsJsonObject();
        var geometry = document().getAsJsonArray("geometries").get(0).getAsJsonObject().deepCopy();
        geometry.addProperty("id", original.get("id").getAsString());
        json.getAsJsonArray("geometries").set(0, geometry);
        var definition = VdfLoader.load(json.toString());
        assertInstanceOf(Model.DirectionalHullGeometry.class, definition.geometries().values().iterator().next().spec());
        assertNotNull(definition.materials().values().iterator().next().spec().surface().flipbook());
        assertRejected(definition, "Flipbook requires a CPU particle BILLBOARD");
    }

    @Test void uvScrollAndWorldLightingRemainUnavailable() {
        var scroll = document();
        scroll.getAsJsonArray("materials").get(0).getAsJsonObject().add("uv_scroll", JsonParser.parseString("[0.5,0]"));
        assertRejected(VdfLoader.load(scroll.toString()), "uv-scroll");
        var lighting = document();
        lighting.getAsJsonArray("materials").get(0).getAsJsonObject().addProperty("lighting", "WORLD_LIT");
        assertRejected(VdfLoader.load(lighting.toString()), "FULLBRIGHT");
    }

    private static void assertRejected(Model.Definition definition, String reason) {
        var error = assertThrows(IllegalArgumentException.class, () -> VdfDefinitionRegistry.validate(definition));
        assertTrue(error.getMessage().contains(reason), error.getMessage());
    }

    private static JsonObject document() {
        return JsonParser.parseString("""
                {"vdf_version":1,"id":"test:hull_texture_guards","parameters":{},"paths":[],
                 "geometries":[{"id":"g","kind":"DIRECTIONAL_HULL","length":4,"radial_scale":0.5,
                   "facets":16,"profile":[{"time":0,"value":1},{"time":1,"value":0.5}],"pivot":"START"}],
                 "materials":[{"id":"m","texture":"vdfrunrender:textures/vfx/orb_surface.png",
                   "color":[1,1,1,1],"blend":"ALPHA","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"hull","role":"CORE","geometry":"g","material":"m",
                   "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":2},"drivers":[]}],
                 "composition":{"initial_phase":"p","phases":[{"id":"p","components":["hull"],
                   "completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """).getAsJsonObject();
    }
}
