package dev.archetype.vfx.core;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class QuickVdfAuthoringTest {
    private static final String QUICK = """
        {"vdf_version":1,"id":"test:quick","controls":{"pulseWidth":{"add":[0.2,{"mul":[0.04,{"sin":{"time":"ELEMENT_AGE"}}]}]}},"quick":{
          "path":{"kind":"LINEAR","space":"LOCAL","start":[0,0,0],"end":[0,0,2]},
          "geometries":{"dot":{"kind":"BILLBOARD","width":{"control":"pulseWidth"},"height":0.2}},
          "materials":{"glow":{"color":[0.2,0.8,1,1],"blend":"ADDITIVE","lighting":"FULLBRIGHT"}},
          "layers":[
            {"id":"core","geometry":"dot","material":"glow","life":2,
             "animate":{"material.opacity":{"keys":[[0,1],[2,0]],"ease":"EASE_OUT"}}},
            {"id":"ring","shape":{"kind":"ANNULUS","inner_radius":0.3,"outer_radius":0.5,"plane":"XZ"},
             "material":"glow","life":1.5,"emit":{"count":2,"rate":0}}
          ]}}
        """;

    @Test void compactLayersLowerToNormalDefinitionAndKeepCompactRoundTrip() {
        var definition = VdfLoader.load(QUICK);
        assertEquals(2, definition.components().size());
        assertEquals(2, definition.geometries().size());
        assertEquals(1, definition.materials().size());
        assertTrue(definition.executableJson().contains("\"initial_phase\": \"active\""));
        assertFalse(definition.executableJson().contains("\"quick\""));
        assertFalse(definition.executableJson().contains("\"control\""));
        assertFalse(definition.executableJson().contains("\"controls\""));
        assertTrue(definition.toVdfJson().contains("\"quick\""));

        var roundTrip = VdfLoader.load(definition.toVdfJson());
        assertEquals(definition.components().keySet(), roundTrip.components().keySet());
        assertEquals(definition.geometries().keySet(), roundTrip.geometries().keySet());
    }

    @Test void shorthandKeyPairsAndEmissionAliasesExpandForExistingRuntime() {
        var definition = VdfLoader.load(QUICK);
        var executable = JsonParser.parseString(definition.executableJson()).getAsJsonObject();
        var core = executable.getAsJsonArray("components").get(0).getAsJsonObject();
        var keys = core.getAsJsonArray("drivers").get(0).getAsJsonObject().getAsJsonArray("keys");
        assertEquals(2, keys.size());
        assertEquals(2, keys.get(1).getAsJsonObject().get("time").getAsDouble());
        assertEquals("EASE_OUT", core.getAsJsonArray("drivers").get(0).getAsJsonObject().get("interpolation").getAsString());
        var ring = executable.getAsJsonArray("components").get(1).getAsJsonObject();
        assertEquals(2, ring.getAsJsonObject("emission").get("burst_count").getAsInt());
        assertEquals(1.5, ring.getAsJsonObject("emission").get("element_lifetime_seconds").getAsDouble());
    }

    @Test void rejectsAmbiguousAndMixedAuthoringInsteadOfSilentlyIgnoringFields() {
        var mixed = JsonParser.parseString(QUICK).getAsJsonObject();
        mixed.add("components", new com.google.gson.JsonArray());
        CoreException conflict = assertThrows(CoreException.class, () -> VdfLoader.load(mixed.toString()));
        assertEquals("CORE_QUICK_CONFLICT", conflict.code());

        var badRef = JsonParser.parseString(QUICK).getAsJsonObject();
        badRef.getAsJsonObject("quick").getAsJsonArray("layers").get(0).getAsJsonObject().addProperty("geometry", "missing");
        CoreException missing = assertThrows(CoreException.class, () -> VdfLoader.load(badRef.toString()));
        assertEquals("CORE_QUICK_REFERENCE", missing.code());

        var badTemplate = JsonParser.parseString(QUICK).getAsJsonObject();
        badTemplate.getAsJsonObject("quick").getAsJsonArray("layers").get(0).getAsJsonObject()
                .addProperty("template", "missing");
        CoreException missingTemplate = assertThrows(CoreException.class, () -> VdfLoader.load(badTemplate.toString()));
        assertEquals("CORE_QUICK_REFERENCE", missingTemplate.code());
    }

    @Test void suppliesUsefulDefaultsForAnInlineOneLayerEffect() {
        String source = """
            {"vdf_version":1,"id":"test:quick_flash","quick":{"layers":[
              {"id":"flash","shape":{"kind":"BILLBOARD","width":0.8,"height":0.8},"life":0.4}
            ]}}
            """;
        var definition = VdfLoader.load(source);
        var executable = JsonParser.parseString(definition.executableJson()).getAsJsonObject();
        assertEquals("quick_path", executable.getAsJsonArray("paths").get(0).getAsJsonObject().get("id").getAsString());
        assertEquals("flash_geometry", executable.getAsJsonArray("components").get(0).getAsJsonObject().get("geometry").getAsString());
        assertEquals("flash_material", executable.getAsJsonArray("components").get(0).getAsJsonObject().get("material").getAsString());
        var component = executable.getAsJsonArray("components").get(0).getAsJsonObject();
        assertEquals("CORE", component.get("role").getAsString());
        assertTrue(component.getAsJsonArray("drivers").isEmpty());
        assertEquals(0.4, component.getAsJsonObject("emission").get("element_lifetime_seconds").getAsDouble());
    }

    @Test void supportsNamedPathsAndFullParticleSimulationOptions() {
        String source = """
            {"vdf_version":1,"id":"test:quick_particles","quick":{
              "paths":{"flight":{"kind":"CATMULL_ROM","space":"LOCAL","points":[[0,0,0],[0,1,2],[1,0,4]]}},
              "layers":[{"id":"dust","path":"flight","shape":{"kind":"BILLBOARD","width":0.08,"height":0.08},
                "material":{"color":[0.4,0.7,1,1],"blend":"ADDITIVE","lighting":"FULLBRIGHT"},
                "emit":{"count":12,"rate":4,"life":2,
                  "motion":{"spawn_shape":"SPHERE","dimensions":[0.1,0.1,0.1],"velocity":[0,0.2,0],"acceleration":[0,0,0]},
                  "particles":{"capacity":32,"particle_lifetime_seconds":0.8,"simulation_space":"WORLD"}},
                "animate":{"transform.scale":{"keys":[[0,[0.5,0.5,0.5]],[0.8,[1,1,1]]],"clock":"ELEMENT_AGE","ease":"EASE_OUT"}}}
              ]}}
            """;
        var definition = VdfLoader.load(source);
        var component = JsonParser.parseString(definition.executableJson()).getAsJsonObject()
                .getAsJsonArray("components").get(0).getAsJsonObject();
        assertEquals("flight", component.get("path").getAsString());
        assertEquals(32, component.getAsJsonObject("emission").getAsJsonObject("particle_simulation").get("capacity").getAsInt());
        assertEquals("ELEMENT_AGE", component.getAsJsonArray("drivers").get(0).getAsJsonObject().get("clock").getAsString());
        assertEquals("EASE_OUT", component.getAsJsonArray("drivers").get(0).getAsJsonObject().get("interpolation").getAsString());
    }

    @Test void appliesSharedDefaultsAndAllowsLayerOverrides() {
        String source = """
            {"vdf_version":1,"id":"test:quick_defaults","quick":{
              "paths":{"impact":{"kind":"LINEAR","space":"WORLD","start":[0,0,0],"end":[0,0,0]}},
              "materials":{"glow":{"color":[0.3,0.8,1,1],"blend":"ADDITIVE","lighting":"FULLBRIGHT"}},
              "defaults":{"path":"impact","material":"glow","life":1.2,"role":"SECONDARY",
                "emit":{"count":1,"rate":0},
                "animate":{"material.opacity":{"keys":[[0,1],[1.2,0]]},
                  "transform.scale":{"keys":[[0,[0.5,0.5,0.5]],[1.2,[1,1,1]]]}}},
              "layers":[
                {"id":"outer","shape":{"kind":"ANNULUS","inner_radius":0.8,"outer_radius":1,"plane":"XZ"},
                 "life":0.6,"emit":{"count":3},
                 "animate":{"material.opacity":{"keys":[[0,0.8],[0.6,0]]}}},
                {"id":"inner","shape":{"kind":"ANNULUS","inner_radius":0.2,"outer_radius":0.35,"plane":"XZ"},
                 "animate":{"transform.rotation":{"keys":[[0,[0,0,0]],[1.2,[0,0,0.5]]]}}}
              ]}}
            """;
        var executable = JsonParser.parseString(VdfLoader.load(source).executableJson()).getAsJsonObject();
        var components = executable.getAsJsonArray("components");
        var outer = components.get(0).getAsJsonObject();
        var inner = components.get(1).getAsJsonObject();

        assertEquals("impact", outer.get("path").getAsString());
        assertEquals("glow", outer.get("material").getAsString());
        assertEquals("SECONDARY", outer.get("role").getAsString());
        assertEquals(3, outer.getAsJsonObject("emission").get("burst_count").getAsInt());
        assertEquals(0, outer.getAsJsonObject("emission").get("rate_per_second").getAsDouble());
        assertEquals(0.6, outer.getAsJsonObject("emission").get("element_lifetime_seconds").getAsDouble());
        assertEquals(2, outer.getAsJsonArray("drivers").size());
        assertTrue(outer.getAsJsonArray("drivers").toString().contains("material.opacity"));
        assertTrue(outer.getAsJsonArray("drivers").toString().contains("transform.scale"));
        double outerOpacityStart = Double.NaN;
        for (var element : outer.getAsJsonArray("drivers")) {
            var driver = element.getAsJsonObject();
            if (driver.get("property").getAsString().equals("material.opacity")) {
                outerOpacityStart = driver.getAsJsonArray("keys").get(0).getAsJsonObject().get("value").getAsDouble();
            }
        }
        assertEquals(0.8, outerOpacityStart);
        assertEquals(3, inner.getAsJsonArray("drivers").size());
        assertTrue(inner.getAsJsonArray("drivers").toString().contains("transform.scale"));
        assertTrue(inner.getAsJsonArray("drivers").toString().contains("transform.rotation"));
        assertEquals(1.2, inner.getAsJsonObject("emission").get("element_lifetime_seconds").getAsDouble());
    }

    @Test void namedLayerTemplatesComposeWithDefaultsAndLayerOverrides() {
        String source = """
            {"vdf_version":1,"id":"test:quick_templates","quick":{
              "paths":{"impact":{"kind":"LINEAR","space":"WORLD","start":[0,0,0],"end":[0,0,0]}},
              "geometries":{
                "ring_a":{"kind":"ANNULUS","inner_radius":0.2,"outer_radius":0.4,"plane":"XZ"},
                "ring_b":{"kind":"ANNULUS","inner_radius":0.5,"outer_radius":0.7,"plane":"XZ"}},
              "materials":{
                "glow":{"color":[0.3,0.8,1,1],"blend":"ADDITIVE","lighting":"FULLBRIGHT"},
                "hot":{"color":[1,0.4,0.1,1],"blend":"ADDITIVE","lighting":"FULLBRIGHT"}},
              "defaults":{"path":"impact","life":1.2,"emit":{"rate":2},
                "animate":{"material.opacity":{"keys":[[0,1],[1.2,0]]}}},
              "templates":{"ring":{"geometry":"ring_a","material":"glow","role":"DECORATIVE",
                "emit":{"count":4},
                "animate":{"transform.scale":{"keys":[[0,[0.5,0.5,0.5]],[1.2,[1,1,1]]]}}}},
              "layers":[
                {"id":"outer","template":"ring","emit":{"count":9}},
                {"id":"inner","template":"ring","geometry":"ring_b","material":"hot","life":0.6}
              ]}}
            """;
        var components = JsonParser.parseString(VdfLoader.load(source).executableJson()).getAsJsonObject()
                .getAsJsonArray("components");
        var outer = components.get(0).getAsJsonObject();
        var inner = components.get(1).getAsJsonObject();

        assertEquals("ring_a", outer.get("geometry").getAsString());
        assertEquals("glow", outer.get("material").getAsString());
        assertEquals("impact", outer.get("path").getAsString());
        assertEquals("DECORATIVE", outer.get("role").getAsString());
        assertEquals(9, outer.getAsJsonObject("emission").get("burst_count").getAsInt());
        assertEquals(2, outer.getAsJsonObject("emission").get("rate_per_second").getAsDouble());
        assertEquals(2, outer.getAsJsonArray("drivers").size());
        assertEquals("ring_b", inner.get("geometry").getAsString());
        assertEquals("hot", inner.get("material").getAsString());
        assertEquals(4, inner.getAsJsonObject("emission").get("burst_count").getAsInt());
        assertEquals(0.6, inner.getAsJsonObject("emission").get("element_lifetime_seconds").getAsDouble());
    }

    @Test void namedLayerTemplatesCanInheritAndMergeEmissionAndAnimationFields() {
        String source = """
            {"vdf_version":1,"id":"test:quick_template_inheritance","quick":{
              "materials":{"blue":{"color":[0.2,0.6,1,1],"blend":"ADDITIVE","lighting":"FULLBRIGHT"},
                "gold":{"color":[1,0.7,0.2,1],"blend":"ADDITIVE","lighting":"FULLBRIGHT"}},
              "templates":{
                "base":{"material":"blue","role":"SECONDARY","life":1.4,
                  "emit":{"count":2,"rate":3},
                  "animate":{"material.opacity":{"keys":[[0,1],[1.4,0]]}}},
                "spark":{"extends":"base","material":"gold","emit":{"count":8},
                  "animate":{"transform.scale":{"keys":[[0,[0.2,0.2,0.2]],[1.4,[1,1,1]]]}}}},
              "layers":[{"id":"spark_layer","template":"spark",
                "shape":{"kind":"BILLBOARD","width":0.2,"height":0.2}}]}}
            """;
        var component = JsonParser.parseString(VdfLoader.load(source).executableJson()).getAsJsonObject()
                .getAsJsonArray("components").get(0).getAsJsonObject();

        assertEquals("gold", component.get("material").getAsString());
        assertEquals("SECONDARY", component.get("role").getAsString());
        assertEquals(8, component.getAsJsonObject("emission").get("burst_count").getAsInt());
        assertEquals(3, component.getAsJsonObject("emission").get("rate_per_second").getAsDouble());
        assertEquals(2, component.getAsJsonArray("drivers").size());
    }

    @Test void layerTemplateInheritanceRejectsMissingParentsCyclesAndExcessiveDepth() {
        String base = """
            {"vdf_version":1,"id":"test:bad_template_inheritance","quick":{
              "templates":{"a":{"extends":"b"},"b":{"extends":"a"}},
              "layers":[{"id":"dot","template":"a","shape":{"kind":"BILLBOARD","width":1,"height":1}}]}}
            """;
        CoreException cycle = assertThrows(CoreException.class, () -> VdfLoader.load(base));
        assertEquals("CORE_QUICK_TEMPLATE_CYCLE", cycle.code());

        String missing = base.replace("\"extends\":\"b\"", "\"extends\":\"missing\"");
        CoreException missingParent = assertThrows(CoreException.class, () -> VdfLoader.load(missing));
        assertEquals("CORE_QUICK_REFERENCE", missingParent.code());

        StringBuilder templates = new StringBuilder("{\"vdf_version\":1,\"id\":\"test:deep_templates\",\"quick\":{\"templates\":{");
        for (int i = 0; i < 17; i++) {
            if (i > 0) templates.append(',');
            templates.append("\"t").append(i).append("\":{");
            if (i > 0) templates.append("\"extends\":\"t").append(i - 1).append("\",");
            templates.append("\"role\":\"SECONDARY\"}");
        }
        templates.append("},\"layers\":[{\"id\":\"dot\",\"template\":\"t16\",\"shape\":{\"kind\":\"BILLBOARD\",\"width\":1,\"height\":1}}]}}");
        CoreException depth = assertThrows(CoreException.class, () -> VdfLoader.load(templates.toString()));
        assertEquals("CORE_QUICK_TEMPLATE_DEPTH", depth.code());
    }

    @Test void animationShorthandsLowerToExistingPropertyDrivers() {
        String source = """
            {"vdf_version":1,"id":"test:quick_animation","quick":{"layers":[
              {"id":"fade","life":0.8,"shape":{"kind":"BILLBOARD","width":1,"height":1},
                "animate":{"fade":{"from":0.8,"to":0,"ease":"EASE_OUT"}}},
              {"id":"grow","life":0.6,"shape":{"kind":"BILLBOARD","width":1,"height":1},
                "animate":{"grow":{"from":0.1,"to":1}}},
              {"id":"pulse","life":1.5,"shape":{"kind":"BILLBOARD","width":1,"height":1},
                "animate":{"pulse":{"min":0.7,"max":1.1,"cycles":2}}},
              {"id":"spin","life":2,"shape":{"kind":"BILLBOARD","width":1,"height":1},
                "animate":{"spin":360}},
              {"id":"move","life":1.25,"shape":{"kind":"BILLBOARD","width":1,"height":1},
                "animate":{"move":{"from":[-1,0,0],"to":[2,3,4],"duration":0.8,"delay":0.2,"ease":"EASE_OUT"}}},
              {"id":"tint","life":0.7,"shape":{"kind":"BILLBOARD","width":1,"height":1},
                "animate":{"tint":{"from":[0.2,0.4,0.8],"to":[1,0.5,0.1],"duration":0.4}}},
              {"id":"glow","life":0.5,"shape":{"kind":"BILLBOARD","width":1,"height":1},
                "animate":{"glow":{"from":0.25,"to":3.5,"delay":0.1}}}
            ]}}
            """;
        var components = JsonParser.parseString(VdfLoader.load(source).executableJson()).getAsJsonObject()
                .getAsJsonArray("components");
        var fade = components.get(0).getAsJsonObject().getAsJsonArray("drivers").get(0).getAsJsonObject();
        assertEquals("material.opacity", fade.get("property").getAsString());
        assertEquals(0.8, fade.getAsJsonArray("keys").get(0).getAsJsonObject().get("value").getAsDouble());
        assertEquals(0.8, fade.getAsJsonArray("keys").get(1).getAsJsonObject().get("time").getAsDouble());
        assertEquals("EASE_OUT", fade.get("interpolation").getAsString());

        var grow = components.get(1).getAsJsonObject().getAsJsonArray("drivers").get(0).getAsJsonObject();
        assertEquals("transform.scale", grow.get("property").getAsString());
        assertEquals(0.6, grow.getAsJsonArray("keys").get(1).getAsJsonObject().get("time").getAsDouble());
        assertEquals(5, components.get(2).getAsJsonObject().getAsJsonArray("drivers").get(0).getAsJsonObject()
                .getAsJsonArray("keys").size());

        var spin = components.get(3).getAsJsonObject().getAsJsonArray("drivers").get(0).getAsJsonObject();
        assertEquals("transform.rotation", spin.get("property").getAsString());
        assertEquals(2 * Math.PI, spin.getAsJsonArray("keys").get(1).getAsJsonObject().getAsJsonArray("value").get(2).getAsDouble(), 1e-12);

        var move = components.get(4).getAsJsonObject().getAsJsonArray("drivers").get(0).getAsJsonObject();
        assertEquals("transform.position", move.get("property").getAsString());
        assertEquals(0.2, move.getAsJsonArray("keys").get(0).getAsJsonObject().get("time").getAsDouble());
        assertEquals(1.0, move.getAsJsonArray("keys").get(1).getAsJsonObject().get("time").getAsDouble());
        assertEquals(2, move.getAsJsonArray("keys").get(1).getAsJsonObject().getAsJsonArray("value").get(0).getAsInt());
        CoreException missingDestination = assertThrows(CoreException.class, () -> VdfLoader.load("""
            {"vdf_version":1,"id":"test:quick_move_missing_to","quick":{"layers":[
              {"id":"move","shape":{"kind":"BILLBOARD","width":1,"height":1},"animate":{"move":{"from":[0,0,0]}}}]}}
            """));
        assertEquals("CORE_QUICK_ANIMATION", missingDestination.code());

        var tint = components.get(5).getAsJsonObject().getAsJsonArray("drivers").get(0).getAsJsonObject();
        assertEquals("material.color", tint.get("property").getAsString());
        assertEquals(0.1, tint.getAsJsonArray("keys").get(1).getAsJsonObject().getAsJsonArray("value").get(2).getAsDouble());
        var glow = components.get(6).getAsJsonObject().getAsJsonArray("drivers").get(0).getAsJsonObject();
        assertEquals("material.emission", glow.get("property").getAsString());
        assertEquals(0.1, glow.getAsJsonArray("keys").get(0).getAsJsonObject().get("time").getAsDouble());
        assertEquals(3.5, glow.getAsJsonArray("keys").get(1).getAsJsonObject().get("value").getAsDouble());

        CoreException invalidTint = assertThrows(CoreException.class, () -> VdfLoader.load("""
            {"vdf_version":1,"id":"test:quick_tint_range","quick":{"layers":[
              {"id":"tint","shape":{"kind":"BILLBOARD","width":1,"height":1},"animate":{"tint":{"from":[0,0,0],"to":[1.2,0,0]}}}]}}
            """));
        assertEquals("CORE_RANGE", invalidTint.code());
    }

    @Test void materialRecipesInheritDeeplyAndLayerUvScrollGetsAnIndependentClone() {
        String source = """
            {"vdf_version":1,"id":"test:quick_material_recipes","quick":{
              "materials":{
                "base":{"color":[0.2,0.5,1,1],"blend":"ADDITIVE","lighting":"FULLBRIGHT",
                  "surface":{"textures":{"color":"test:glow"},"uv":{"scale":[2,2]}}},
                "hot":{"extends":"base","color":[1,0.25,0.1,0.9],"surface":{"uv":{"rotation":15}}}},
              "layers":[{"id":"sparks","shape":{"kind":"ANNULUS","inner_radius":0.2,"outer_radius":0.4},
                "material":"hot","uv_scroll":[0.25,-0.5]}]}}
            """;
        var executable = JsonParser.parseString(VdfLoader.load(source).executableJson()).getAsJsonObject();
        var component = executable.getAsJsonArray("components").get(0).getAsJsonObject();
        assertEquals("sparks_scroll_material", component.get("material").getAsString());
        var materials = executable.getAsJsonArray("materials");
        com.google.gson.JsonObject inherited = null, scrolling = null;
        for (var value : materials) {
            var material = value.getAsJsonObject();
            if (material.get("id").getAsString().equals("hot")) inherited = material;
            if (material.get("id").getAsString().equals("sparks_scroll_material")) scrolling = material;
        }
        assertNotNull(inherited);
        assertEquals(1.0, inherited.getAsJsonArray("color").get(0).getAsDouble());
        assertEquals("test:glow", inherited.getAsJsonObject("surface").getAsJsonObject("textures").get("color").getAsString());
        assertEquals(2.0, inherited.getAsJsonObject("surface").getAsJsonObject("uv").getAsJsonArray("scale").get(0).getAsDouble());
        assertEquals(15.0, inherited.getAsJsonObject("surface").getAsJsonObject("uv").get("rotation").getAsDouble());
        assertNotNull(scrolling);
        assertEquals(0.25, scrolling.getAsJsonArray("uv_scroll").get(0).getAsDouble());
        assertEquals(-0.5, scrolling.getAsJsonArray("uv_scroll").get(1).getAsDouble());
        assertEquals(0.0, scrolling.getAsJsonArray("uv_scroll").get(2).getAsDouble());
        assertEquals(0.25, scrolling.getAsJsonObject("surface").getAsJsonObject("uv")
                .getAsJsonArray("velocity").get(0).getAsDouble());
        assertEquals(-0.5, scrolling.getAsJsonObject("surface").getAsJsonObject("uv")
                .getAsJsonArray("velocity").get(1).getAsDouble());
    }

    @Test void legacyUvScrollDoesNotForceAnUnrequestedSurfaceMaterial() {
        String source = """
            {"vdf_version":1,"id":"test:quick_legacy_scroll","quick":{
              "materials":{"legacy":{"color":[1,1,1,1],"blend":"ADDITIVE","lighting":"FULLBRIGHT"}},
              "layers":[{"id":"trail","shape":{"kind":"BILLBOARD","width":1,"height":1},
                "material":"legacy","uv_scroll":[0.1,-0.2]}]}}
            """;
        var executable = JsonParser.parseString(VdfLoader.load(source).executableJson()).getAsJsonObject();
        var material = executable.getAsJsonArray("materials").get(1).getAsJsonObject();
        assertEquals("trail_scroll_material", material.get("id").getAsString());
        assertFalse(material.has("surface"));
        assertEquals(0.1, material.getAsJsonArray("uv_scroll").get(0).getAsDouble());
        assertEquals(-0.2, material.getAsJsonArray("uv_scroll").get(1).getAsDouble());
    }

    @Test void materialInheritanceRejectsMissingParentsAndCycles() {
        String base = """
            {"vdf_version":1,"id":"test:bad_material_recipe","quick":{
              "materials":{"a":{"extends":"b","color":[1,1,1,1]},"b":{"extends":"a","color":[1,1,1,1]}},
              "layers":[{"id":"dot","shape":{"kind":"BILLBOARD","width":1,"height":1},"material":"a"}]}}
            """;
        CoreException cycle = assertThrows(CoreException.class, () -> VdfLoader.load(base));
        assertEquals("CORE_QUICK_MATERIAL_CYCLE", cycle.code());
        String missing = base.replace("\"extends\":\"b\"", "\"extends\":\"missing\"");
        CoreException missingParent = assertThrows(CoreException.class, () -> VdfLoader.load(missing));
        assertEquals("CORE_QUICK_REFERENCE", missingParent.code());

        String nested = "{\"leaf\":1}";
        for (int i = 0; i < 20; i++) nested = "{\"child\":" + nested + "}";
        String deep = "{\"vdf_version\":1,\"id\":\"test:deep_material\",\"quick\":{" +
                "\"materials\":{\"base\":{\"color\":[1,1,1,1],\"extra\":" + nested + "}," +
                "\"child\":{\"extends\":\"base\",\"color\":[1,1,1,1],\"extra\":" + nested + "}}," +
                "\"layers\":[{\"id\":\"dot\",\"shape\":{\"kind\":\"BILLBOARD\",\"width\":1,\"height\":1},\"material\":\"child\"}]}}";
        CoreException depth = assertThrows(CoreException.class, () -> VdfLoader.load(deep));
        assertEquals("CORE_QUICK_MATERIAL_DEPTH", depth.code());
    }

    @Test void structuralParameterBindingRebuildsFromTheCompactTemplate() {
        String source = """
            {"vdf_version":1,"id":"test:quick_parameter",
             "parameters":{"beam_width":{"default":0.25,"min":0.05,"max":1,"mutability":"STRUCTURAL"},
               "beam_life":{"default":1,"min":0.1,"max":2,"mutability":"RUNTIME"}},
             "quick":{"geometries":{"beam":{"kind":"BILLBOARD","width":{"parameter":"beam_width"},"height":0.2}},
               "layers":[{"id":"beam","geometry":"beam","life":{"parameter":"beam_life"}}]}}
            """;
        var original = VdfLoader.load(source);
        var rebuilt = VdfLoader.bind(original, Map.of("beam_width", 0.6));
        var originalGeometry = (Model.BillboardGeometry) original.geometries().get("beam").spec();
        var rebuiltGeometry = (Model.BillboardGeometry) rebuilt.geometries().get("beam").spec();
        assertEquals(0.25, originalGeometry.width());
        assertEquals(0.6, rebuiltGeometry.width());
        assertTrue(rebuilt.toVdfJson().contains("\"quick\""));
    }

    @Test void compactPhasesLowerCompletionTransitionsAndPhaseDefaults() {
        String source = """
            {"vdf_version":1,"id":"test:quick_sequence","quick":{
              "defaults":{"life":1,"emit":{"count":2}},
              "phases":[
                {"id":"charge","layers":[{"id":"charge_glow","shape":{"kind":"BILLBOARD","width":0.4,"height":0.4}}]},
                {"id":"fire","defaults":{"life":0.25,"emit":{"count":8}},
                  "completion":{"kind":"COMPONENT","component":"bolt"},
                  "layers":[{"id":"bolt","shape":{"kind":"BILLBOARD","width":0.2,"height":0.2},
                    "animate":{"move":{"to":[0,0,8],"duration":0.25}}}]},
                {"id":"impact","layers":[{"id":"impact_ring","shape":{"kind":"ANNULUS","inner_radius":0.1,"outer_radius":0.8}}]},
                {"id":"fade","layers":[{"id":"smoke","shape":{"kind":"BILLBOARD","width":1,"height":1},
                  "animate":{"fade":{"duration":0.5}}}]}
              ],
              "initial_phase":"charge",
              "transitions":[
                {"id":"charge_release","from":"charge","to":"fire","trigger":{"kind":"PHASE_COMPLETE"}},
                {"id":"bolt_hit","from":"fire","to":"impact","trigger":{"kind":"SIGNAL","signal":"impact"}},
                {"id":"impact_fade","from":"impact","to":"fade","trigger":{"kind":"TIME_REACHED","seconds":0.3}}
              ]}}
            """;
        var definition = VdfLoader.load(source);
        var executable = JsonParser.parseString(definition.executableJson()).getAsJsonObject();
        var composition = executable.getAsJsonObject("composition");
        assertEquals("charge", composition.get("initial_phase").getAsString());
        assertEquals(4, composition.getAsJsonArray("phases").size());
        assertEquals(3, composition.getAsJsonArray("transitions").size());
        assertEquals(4, executable.getAsJsonArray("components").size());
        var fire = composition.getAsJsonArray("phases").get(1).getAsJsonObject();
        assertEquals("COMPONENT", fire.getAsJsonObject("completion").get("kind").getAsString());
        var bolt = executable.getAsJsonArray("components").get(1).getAsJsonObject();
        assertEquals(8, bolt.getAsJsonObject("emission").get("burst_count").getAsInt());
        assertEquals(0.25, bolt.getAsJsonObject("emission").get("element_lifetime_seconds").getAsDouble());
        assertEquals("test:quick_sequence", definition.id());
        assertEquals(3, VdfLoader.load(definition.toVdfJson()).transitions().size());
    }

    @Test void quickLayersCanUseExistingParentTransformInheritance() {
        String source = """
            {"vdf_version":1,"id":"test:quick_parenting","quick":{
              "templates":{"attached":{"parent":"anchor","inherit":["POSITION","ROTATION"],"offset_space":"PARENT"}},
              "phases":[
              {"id":"active","layers":[
                {"id":"anchor","shape":{"kind":"BILLBOARD","width":0.4,"height":0.4}},
                {"id":"child","template":"attached",
                  "shape":{"kind":"BILLBOARD","width":0.2,"height":0.2},"offset":[0.5,0,0]}
              ]}]}}
            """;
        var executable = JsonParser.parseString(VdfLoader.load(source).executableJson()).getAsJsonObject();
        var child = executable.getAsJsonArray("components").get(1).getAsJsonObject();
        assertEquals("anchor", child.get("parent").getAsString());
        assertEquals("PARENT", child.get("offset_space").getAsString());
        assertEquals(2, child.getAsJsonArray("inherit").size());
    }

    @Test void quickLayerCanRepeatAlongAPathWithStableIdsAndActivationTimes() {
        String source = """
            {"vdf_version":1,"id":"test:quick_path_pattern","quick":{
              "paths":{"flight":{"kind":"LINEAR","space":"LOCAL","start":[0,0,0],"end":[0,0,5]}},
              "templates":{"trail":{"repeat_along_path":{"interval_distance":1,"speed":2,"start_distance":0.5,"count":4}}},
              "layers":[{"id":"pulse","template":"trail","path":"flight",
                "shape":{"kind":"BILLBOARD","width":0.1,"height":0.1}}]}}
            """;
        var definition = VdfLoader.load(source);
        var phaseComponents = definition.phases().get("active").components();
        assertEquals(java.util.List.of("pulse_1", "pulse_2", "pulse_3", "pulse_4"), phaseComponents);
        assertEquals(0.25, definition.components().get("pulse_1").activationSeconds(), 1e-12);
        assertEquals(0.75, definition.components().get("pulse_2").activationSeconds(), 1e-12);
        assertEquals(1.25, definition.components().get("pulse_3").activationSeconds(), 1e-12);
        assertEquals(1.75, definition.components().get("pulse_4").activationSeconds(), 1e-12);

        var replay = VdfLoader.load(source);
        assertEquals(phaseComponents, replay.phases().get("active").components());
    }

    @Test void rejectsInvalidCompactPhaseCollectionsAndUnreachableTransitions() {
        String mixed = """
            {"vdf_version":1,"id":"test:quick_mixed_phases","quick":{"layers":[],
              "phases":[{"id":"active","layers":[]}]}}
            """;
        CoreException conflict = assertThrows(CoreException.class, () -> VdfLoader.load(mixed));
        assertEquals("CORE_QUICK_CONFLICT", conflict.code());

        String duplicate = """
            {"vdf_version":1,"id":"test:quick_duplicate_phase","quick":{"phases":[
              {"id":"active","layers":[]},{"id":"active","layers":[]}]}}
            """;
        CoreException duplicatePhase = assertThrows(CoreException.class, () -> VdfLoader.load(duplicate));
        assertEquals("CORE_QUICK_PHASE", duplicatePhase.code());

        String stranded = """
            {"vdf_version":1,"id":"test:quick_stranded_phase","quick":{"phases":[
              {"id":"start","layers":[]},{"id":"orphan","layers":[]}],
              "transitions":[]}}
            """;
        CoreException unreachable = assertThrows(CoreException.class, () -> VdfLoader.load(stranded));
        assertEquals("CORE_UNREACHABLE_PHASE", unreachable.code());

        String crossPhaseParent = """
            {"vdf_version":1,"id":"test:quick_cross_phase_parent","quick":{"phases":[
              {"id":"root_phase","layers":[{"id":"root","shape":{"kind":"BILLBOARD","width":1,"height":1}}]},
              {"id":"child_phase","layers":[{"id":"child","parent":"root",
                "shape":{"kind":"BILLBOARD","width":1,"height":1}}]}],
              "transitions":[{"id":"next","from":"root_phase","to":"child_phase","trigger":{"kind":"PHASE_COMPLETE"}}]}}
            """;
        CoreException phaseParent = assertThrows(CoreException.class, () -> VdfLoader.load(crossPhaseParent));
        assertEquals("CORE_PARENT_PHASE", phaseParent.code());
    }
}
