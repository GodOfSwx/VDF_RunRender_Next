package dev.vdfrunrender.runtime;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.VdfLoader;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Ordinary fullbright PNG ring-shell components must pass registry admission for every solid blend. */
class RingShellTextureSupportTest {
    @Test void ordinaryTexturedRingShellIsAdmittedForEveryBlend() {
        for (String blend : new String[]{"OPAQUE", "ALPHA", "ADDITIVE"}) {
            var json = document();
            json.getAsJsonArray("materials").get(0).getAsJsonObject().addProperty("blend", blend);
            var definition = VdfLoader.load(json.toString());
            assertInstanceOf(Model.RingShellGeometry.class, definition.geometries().get("shell").spec());
            assertDoesNotThrow(() -> VdfDefinitionRegistry.validate(definition),
                    blend + " PNG RING_SHELL must be admitted");
        }
    }

    @Test void bundledRingShellSamplesLoadThroughTheNormalRegistry() {
        for (String path : new String[]{"ring_shell_dome_texture", "ring_shell_torus_texture"}) {
            var id = ResourceLocation.parse("vdfrunrender:test/" + path);
            var source = FlightDocuments.bundled(
                    ResourceLocation.parse("vdfrunrender:vdf/test/" + path + ".vdf.json"));
            var parsed = VdfDefinitionRegistry.parse(Map.of(id, source), 1);
            assertTrue(parsed.errors().isEmpty(), parsed.errors().toString());
            var shape = assertInstanceOf(Model.RingShellGeometry.class,
                    parsed.definitions().get(id).geometries().get("shell").spec());
            assertEquals(32, shape.ringSegments());
            assertEquals(8, shape.profileSegments());
            assertEquals(1.0, shape.centerlineRadius(), 1e-9);
            assertEquals(.6, shape.width(), 1e-9);
            assertEquals(.6, shape.height(), 1e-9);
        }
    }

    @Test void ringShellTextureGuardsStillRejectParticlesFlipbookScrollAndWorldLighting() {
        var particle = document();
        var emission = particle.getAsJsonArray("components").get(0).getAsJsonObject().getAsJsonObject("emission");
        emission.add("motion", JsonParser.parseString("""
                {"spawn_shape":"SPHERE","dimensions":[0.1,0.1,0.1],"velocity":[0,0,0],"velocity_variation":[0,0,0],"acceleration":[0,0,0],"drag":0,"seed":499}
                """));
        emission.add("particle_simulation", JsonParser.parseString("{\"capacity\":16,\"particle_lifetime_seconds\":1}"));
        assertRejected(VdfLoader.load(particle.toString()), "static billboard");

        var atlas = JsonParser.parseString(FlightDocuments.bundled(
                ResourceLocation.parse("vdfrunrender:vdf/audit/flipbook_loop.vdf.json"))).getAsJsonObject();
        var oldGeometry = atlas.getAsJsonArray("geometries").get(0).getAsJsonObject();
        var shellGeometry = document().getAsJsonArray("geometries").get(0).getAsJsonObject().deepCopy();
        shellGeometry.addProperty("id", oldGeometry.get("id").getAsString());
        atlas.getAsJsonArray("geometries").set(0, shellGeometry);
        var atlasDefinition = VdfLoader.load(atlas.toString());
        assertNotNull(atlasDefinition.materials().values().iterator().next().spec().surface().flipbook());
        assertRejected(atlasDefinition, "Flipbook requires a CPU particle BILLBOARD");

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
        return JsonParser.parseString("""
                {"vdf_version":1,"id":"vdfrunrender:test/ring_shell_texture_probe","parameters":{},"paths":[],
                 "geometries":[{"id":"shell","kind":"RING_SHELL","centerline_radius":1.0,"width":0.6,
                   "height":0.6,"topology":"DOME","closed_bottom":true,"ring_segments":8,
                   "profile_segments":4,"plane":"XY"}],
                 "materials":[{"id":"surface","texture":"vdfrunrender:textures/vfx/orb_surface.png",
                   "color":[1,1,1,1],"blend":"OPAQUE","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"body","role":"CORE","geometry":"shell","material":"surface",
                   "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":20},"drivers":[]}],
                 "composition":{"initial_phase":"show","phases":[{"id":"show","components":["body"],
                   "completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """).getAsJsonObject();
    }
}
