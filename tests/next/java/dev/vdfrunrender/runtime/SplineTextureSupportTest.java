package dev.vdfrunrender.runtime;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.archetype.vfx.core.Model;
import dev.archetype.vfx.core.VdfLoader;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Ordinary fullbright PNG spline-mesh components must pass registry admission for every solid blend. */
class SplineTextureSupportTest {
    @Test void ordinaryTexturedSplineIsAdmittedForEveryBlend() {
        for (String blend : new String[]{"OPAQUE", "ALPHA", "ADDITIVE"}) {
            var json = document();
            json.getAsJsonArray("materials").get(0).getAsJsonObject().addProperty("blend", blend);
            var definition = VdfLoader.load(json.toString());
            assertInstanceOf(Model.SplineMeshGeometry.class, definition.geometries().get("g").spec());
            assertDoesNotThrow(() -> VdfDefinitionRegistry.validate(definition),
                    blend + " PNG SPLINE_MESH must be admitted");
        }
    }

    @Test void bundledSplineTextureLoadsThroughTheNormalRegistry() {
        var id = net.minecraft.resources.ResourceLocation.parse("vdfrunrender:test/spline_texture");
        var source = FlightDocuments.bundled(
                net.minecraft.resources.ResourceLocation.parse("vdfrunrender:vdf/test/spline_texture.vdf.json"));
        var parsed = VdfDefinitionRegistry.parse(Map.of(id, source), 1);
        assertTrue(parsed.errors().isEmpty(), parsed.errors().toString());
        var shape = assertInstanceOf(Model.SplineMeshGeometry.class,
                parsed.definitions().get(id).geometries().get("g").spec());
        assertEquals(8, shape.sectionSides());
        assertEquals(3, shape.controlPoints().size());
        assertEquals(4, shape.subdivisions());
        assertEquals(0.5, shape.width(), 1e-9);
        assertEquals(0.5, shape.depth(), 1e-9);
        assertTrue(shape.capped());
        assertEquals("vdfrunrender:textures/vfx/orb_surface.png",
                parsed.definitions().get(id).materials().get("surface").spec().texture());
    }

    @Test void splineTextureGuardsStillRejectWorldLitScrollAndFlipbook() {
        var lit = document();
        lit.getAsJsonArray("materials").get(0).getAsJsonObject().addProperty("lighting", "WORLD_LIT");
        assertRejected(VdfLoader.load(lit.toString()), "FULLBRIGHT");

        var scroll = document();
        scroll.getAsJsonArray("materials").get(0).getAsJsonObject()
                .add("uv_scroll", JsonParser.parseString("[0.5,0]"));
        assertRejected(VdfLoader.load(scroll.toString()), "uv-scroll");

        // Valid flipbook-on-PNG fixture (ring shell atlas audit): swap in the
        // spline geometry and keep the fixture's own authored material.
        var atlas = JsonParser.parseString(FlightDocuments.bundled(
                net.minecraft.resources.ResourceLocation.parse("vdfrunrender:vdf/audit/flipbook_loop.vdf.json")))
                .getAsJsonObject();
        var oldGeometry = atlas.getAsJsonArray("geometries").get(0).getAsJsonObject();
        var splineGeometry = document().getAsJsonArray("geometries").get(0).getAsJsonObject().deepCopy();
        splineGeometry.addProperty("id", oldGeometry.get("id").getAsString());
        atlas.getAsJsonArray("geometries").set(0, splineGeometry);
        var atlasDefinition = VdfLoader.load(atlas.toString());
        assertNotNull(atlasDefinition.materials().values().iterator().next().spec().surface().flipbook());
        assertRejected(atlasDefinition, "Flipbook requires a CPU particle BILLBOARD");
    }

    private static void assertRejected(Model.Definition definition, String reason) {
        var error = assertThrows(IllegalArgumentException.class,
                () -> VdfDefinitionRegistry.validate(definition));
        assertTrue(error.getMessage().contains(reason), error.getMessage());
    }

    private static JsonObject document() {
        return JsonParser.parseString("""
                {"vdf_version":1,"id":"test:spline_texture","parameters":{},"paths":[],
                 "geometries":[{"id":"g","kind":"SPLINE_MESH",
                   "control_points":[[0,0,0],[0,1,0],[0,2,0]],"section":"CIRCLE","section_sides":4,
                   "width":1.0,"depth":1.0,"subdivisions":2,"capped":true}],
                 "materials":[{"id":"surface","texture":"vdfrunrender:textures/vfx/orb_surface.png",
                   "color":[1,1,1,1],"blend":"OPAQUE","lighting":"FULLBRIGHT"}],
                 "components":[{"id":"body","role":"CORE","geometry":"g","material":"surface",
                   "emission":{"burst_count":1,"rate_per_second":0,"element_lifetime_seconds":20},"drivers":[]}],
                 "composition":{"initial_phase":"p","phases":[{"id":"p","components":["body"],
                   "completion":{"kind":"ALL_COMPONENTS"}}],"transitions":[]}}
                """).getAsJsonObject();
    }
}
