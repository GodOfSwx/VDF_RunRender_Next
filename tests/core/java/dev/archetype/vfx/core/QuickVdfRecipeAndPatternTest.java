package dev.archetype.vfx.core;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class QuickVdfRecipeAndPatternTest {
    private static final String RECIPE = """
        {"vdf_version":1,"id":"test:recipes","quick":{
          "recipes":{"flare":{
            "parameters":{"size":{"type":"NUMBER","default":0.2,"min":0.01,"max":2},
                          "color":{"type":"COLOR","default":[0.2,0.6,1,1]},
                          "life":{"type":"NUMBER","default":0.4,"min":0.05,"max":10}},
            "paths":{"origin":{"kind":"LINEAR","space":"WORLD","start":[0,0,0],"end":[0,0,0]}},
            "materials":{"energy":{"color":{"arg":"color"},"blend":"ADDITIVE","lighting":"FULLBRIGHT"}},
            "defaults":{"path":"origin","material":"energy","life":{"arg":"life"}},
            "layers":[{"id":"core","shape":{"kind":"SPHERE","radius":{"arg":"size"}}},
                      {"id":"halo","parent":"core","inherit":["POSITION"],
                       "shape":{"kind":"ANNULUS","plane":"XZ","inner_radius":0.3,"outer_radius":0.4}}]}},
          "layers":[{"id":"a","recipe":"flare","args":{"size":0.5}},
                    {"id":"b","recipe":"flare","args":{"color":[1,0.2,0.1,1],"life":1.5}}]}}
        """;

    @Test void recipesScopeReferencesSubstituteTypedArgumentsAndKeepAuthoring() {
        var definition = VdfLoader.load(RECIPE);
        assertEquals(4, definition.components().size());
        assertEquals("a_origin", definition.components().get("a_core").path());
        assertEquals("a_energy", definition.components().get("a_halo").material());
        assertEquals("a_core", definition.components().get("a_halo").parentComponent());
        assertEquals(1.5, definition.components().get("b_core").emission().elementLifetimeSeconds());
        assertEquals(1, definition.materials().get("b_energy").spec().color().red());
        assertEquals(definition.components().keySet(), VdfLoader.load(definition.toVdfJson()).components().keySet());
        assertTrue(definition.toVdfJson().contains("\"recipe\""));
    }

    @Test void invalidArgumentAndNamespaceConflictsFailBeforePlayback() {
        assertThrows(CoreException.class, () -> VdfLoader.load(RECIPE.replace("\"size\":0.5", "\"size\":3")));
        assertThrows(CoreException.class, () -> VdfLoader.load(RECIPE.replace("\"size\":0.5", "\"unknown\":0.5")));
        assertThrows(CoreException.class, () -> VdfLoader.load(RECIPE.replace("\"id\":\"b\"", "\"id\":\"a\"")));
        assertThrows(CoreException.class, () -> VdfLoader.load(RECIPE.replace("\"arg\":\"size\"", "\"arg\":\"absent\"")));
    }

    @Test void recipeMaterialOverridesAreIsolatedAndMergeBaseProfileAndDirectFields() {
        String source = """
            {"vdf_version":1,"id":"test:material_recipe","quick":{
              "materials":{"profile_base":{"color":[1,1,1,1],"blend":"ALPHA","lighting":"FULLBRIGHT","surface":{"uv":{"scale":[2,3]},"textures":{"mask":"test:textures/mask.png","flow":"test:textures/flow.png"}}},
                "profile":{"extends":"profile_base","color":[0.2,0.3,0.4,1]}},
              "recipes":{"beam":{"parameters":{"texture":{"type":"RESOURCE_ID","default":"test:textures/blue.png","label":"Color Map","group":"Material","role":"COLOR_TEXTURE"}},
                "paths":{"origin":{"kind":"LINEAR","space":"LOCAL","start":[0,0,0],"end":[0,0,0]}},
                "materials":{"base":{"color":[1,1,1,1],"blend":"ADDITIVE","lighting":"FULLBRIGHT","surface":{"textures":{"color":"test:textures/base.png","normal":"test:textures/normal.png"},"uv":{"scale":[1,1]}}}},
                "defaults":{"path":"origin","material":"base"},
                "layers":[{"id":"one","shape":{"kind":"SPHERE","radius":0.1}},
                          {"id":"two","shape":{"kind":"SPHERE","radius":0.2}}]}},
              "layers":[
                {"id":"a","recipe":"beam","args":{"texture":"custom:textures/a.png"},"material":{"extends":"profile","color":[1,0,0,1],"surface":{"textures":{"color":{"arg":"texture"},"normal":null}}}},
                {"id":"b","recipe":"beam","args":{"texture":"custom:textures/b.png"},"material":{"extends":"profile","color":[0,0,1,1]}}]}}
            """;
        var definition = VdfLoader.load(source);
        var first = definition.materials().get("a_m0").spec();
        var second = definition.materials().get("b_m0").spec();
        assertEquals(1, first.color().red());
        assertEquals(0, second.color().red());
        assertEquals("custom:textures/a.png", first.surface().textures().color());
        assertNull(first.texture(), "an authored V4 color map must not be shadowed by a legacy recipe texture");
        assertNull(first.surface().textures().normal());
        assertEquals("test:textures/mask.png", first.surface().textures().mask());
        assertEquals("test:textures/flow.png", first.surface().textures().flow());
        assertEquals(2, first.surface().uv().scale().x());
        assertEquals(3, first.surface().uv().scale().y());
        assertEquals("a_m0", definition.components().get("a_one").material());
        assertEquals("a_m0", definition.components().get("a_two").material());
        assertEquals("b_m0", definition.components().get("b_one").material());
        assertEquals("test:textures/base.png", second.surface().textures().color());
        assertNull(second.texture(), "a V4-only material does not synthesize a legacy texture field");
        assertEquals("test:textures/normal.png", second.surface().textures().normal());
        assertTrue(definition.toVdfJson().contains("custom:textures/a.png"));
    }

    @Test void recipeMaterialOverridesCanSelectProceduralSmokeAndClearTheLegacyTexture() {
        String source = """
            {"vdf_version":1,"id":"test:smoke_recipe","quick":{
              "materials":{"shared":{"blend":"ADDITIVE","lighting":"FULLBRIGHT","color":[1,1,1,1],"texture":"test:textures/spark.png",
                  "surface":{"emission":1.4}},
                "smoke":{"extends":"shared","blend":"ALPHA","texture":null,"surface":null,"color":[0.35,0.4,0.48,0.72],
                "smoke":{"mapping":"UV","scale":2.4,"stretch":[1,1.35,1],"flow":[0.04,0.12,0],
                  "density":0.9,"threshold":0.36,"softness":0.28,"warp":0.38,"evolution":0.7,
                  "swirl":0.16,"octaves":3,"seed":113,"edge_fade":0.12}}},
              "recipes":{"puff":{"layers":[{"id":"particles","life":1,
                "shape":{"kind":"BILLBOARD","width":0.4,"height":0.4},
                "material":{"color":[1,1,1,1],"blend":"ADDITIVE","texture":"test:textures/spark.png",
                  "surface":{"normal_strength":0.4}},
                "emit":{"count":4,"motion":{"spawn_shape":"SPHERE","dimensions":[0.2,0.2,0.2],"velocity":[0,1,0],"acceleration":[0,0,0]},
                  "particles":{"capacity":8,"particle_lifetime_seconds":1}}}]}},
              "layers":[{"id":"puff","recipe":"puff","material":{"extends":"smoke"}}]}}
            """;
        var definition = VdfLoader.load(source);
        var material = definition.materials().get("puff_m0").spec();
        assertEquals(Model.Blend.ALPHA, material.blend());
        assertNull(material.texture());
        assertNull(material.surface());
        assertNotNull(material.smoke());
        assertEquals(2.4, material.smoke().scale());
        assertEquals(0.9, material.smoke().density());
        var roundTripped = VdfLoader.load(definition.toVdfJson()).materials().get("puff_m0").spec();
        assertNull(roundTripped.texture(), "material clear operations survive Quick VDF source serialization");
        assertNull(roundTripped.surface(), "inherited surface clear survives Quick VDF source serialization");
    }

    @Test void resourceIdsAndControlDescriptorsRejectUnsafeOrMalformedValues() {
        String source = """
            {"vdf_version":1,"id":"test:resource_argument","quick":{"recipes":{"r":{
              "parameters":{"texture":{"type":"RESOURCE_ID","default":"test:textures/a.png","step":0.25,"label":"Color","group":"Material","unit":"resource id","role":"COLOR_TEXTURE"}},
              "layers":[{"id":"x","shape":{"kind":"SPHERE","radius":0.1}}]}},
              "layers":[{"id":"call","recipe":"r"}]}}
            """;
        assertDoesNotThrow(() -> VdfLoader.load(source));
        assertThrows(CoreException.class, () -> VdfLoader.load(source.replace("test:textures/a.png", "https://example.com/a.png")));
        assertThrows(CoreException.class, () -> VdfLoader.load(source.replace("test:textures/a.png", "test:textures/../secret.png")));
        assertThrows(CoreException.class, () -> VdfLoader.load(source.replace("\"step\":0.25", "\"step\":0")));
        assertThrows(CoreException.class, () -> VdfLoader.load(source.replace("\"unit\":\"resource id\"", "\"unit\":false")));
        assertThrows(CoreException.class, () -> VdfLoader.load(source.replace("COLOR_TEXTURE", "UNKNOWN_MAP")));
    }

    @Test void recipeMaterialOverrideAlsoLowersInlineBaseMaterialsWithoutLeakingTemporaryIds() {
        String source = """
            {"vdf_version":1,"id":"test:inline_recipe_material","quick":{"recipes":{"r":{
              "layers":[{"id":"layer","shape":{"kind":"SPHERE","radius":0.2},
                "material":{"color":[1,1,1,1],"blend":"ADDITIVE","lighting":"FULLBRIGHT"}}]}},
              "layers":[{"id":"call","recipe":"r","material":{"color":[0,1,0,1]}}]}}
            """;
        var definition = VdfLoader.load(source);
        assertEquals("call_m0", definition.components().get("call_layer").material());
        assertEquals(1, definition.materials().get("call_m0").spec().color().green());
        assertFalse(definition.materials().containsKey("call_layer_base"));
    }

    @Test void recipeInvocationCanEditAnimationAndParticleCurvesWithoutDuplicatingDrivers() {
        String source = """
            {"vdf_version":1,"id":"test:recipe_curves","quick":{"recipes":{"burst":{
              "layers":[{"id":"sparks","life":1,"shape":{"kind":"BILLBOARD","width":0.1,"height":0.1},
                "material":{"color":[1,1,1,1],"blend":"ADDITIVE","lighting":"FULLBRIGHT"},
                "emit":{"count":2,"motion":{"spawn_shape":"SPHERE","dimensions":[0.1,0.1,0.1],"velocity":[0,1,0],"acceleration":[0,0,0]},
                  "particles":{"capacity":8,"particle_lifetime_seconds":1,"size_over_life":[[0,1],[1,0.2]]}},
                "animate":{"fade":{"from":1,"to":0,"duration":1}}}] }},
              "layers":[{"id":"burst","recipe":"burst",
                "animate":{"material.opacity":{"keys":[[0,1],[0.5,0.4],[1,0]],"clock":"ELEMENT_AGE","ease":"SMOOTH_STEP"}},
                "emit":{"particles":{"size_over_life":{"interpolation":"LINEAR","keys":[[0,0.5],[0.5,1],[1,0]]}}}}]}}
            """;
        var definition = VdfLoader.load(source);
        var component = definition.components().get("burst_sparks");
        assertEquals(1, component.drivers().stream().filter(driver -> driver.property().equals("material.opacity")).count());
        assertEquals(3, component.drivers().stream().filter(driver -> driver.property().equals("material.opacity")).findFirst().orElseThrow().scalarKeys().size());
        assertEquals(3, component.emission().particleSimulation().sizeOverLife().keyframes().size());
        assertEquals(0.5, component.emission().particleSimulation().sizeOverLife().keyframes().get(0).value(), 1e-9);
        assertEquals(1, component.emission().particleSimulation().sizeOverLife().keyframes().get(1).value(), 1e-9);
        assertEquals(Model.Interpolation.LINEAR, component.emission().particleSimulation().sizeOverLife().interpolation());
    }

    @Test void ringRowAndGridGenerateStablePositionsAndDelayedActivation() {
        String source = """
            {"vdf_version":1,"id":"test:patterns","quick":{
              "defaults":{"life":1},"layers":[
                {"id":"ring","shape":{"kind":"SPHERE","radius":0.1},
                 "offset":[10,2,3],"pattern":{"kind":"RING","count":4,"radius":2,"plane":"XZ","delay":0.1}},
                {"id":"row","shape":{"kind":"SPHERE","radius":0.1},
                 "pattern":{"kind":"ROW","count":3,"spacing":2,"axis":"Y"}},
                {"id":"grid","shape":{"kind":"SPHERE","radius":0.1},
                 "pattern":{"kind":"GRID","rows":2,"columns":2,"spacing":[2,4],"plane":"XY"}}]}}
            """;
        var definition = VdfLoader.load(source);
        assertEquals(11, definition.components().size());
        var executable = JsonParser.parseString(definition.executableJson()).getAsJsonObject();
        var components = executable.getAsJsonArray("components");
        assertEquals("[12.0,2.0,3.0]", components.get(0).getAsJsonObject().get("offset").toString());
        assertEquals("[10.0,2.0,5.0]", components.get(1).getAsJsonObject().get("offset").toString());
        assertEquals(0.3, definition.components().get("ring_4").activationSeconds(), 1e-12);
        assertEquals("[0.0,-2.0,0.0]", components.get(4).getAsJsonObject().get("offset").toString());
        assertEquals("[-1.0,-2.0,0.0]", components.get(7).getAsJsonObject().get("offset").toString());
        assertEquals(definition.executableJson(), VdfLoader.load(source).executableJson());
        assertThrows(CoreException.class, () -> VdfLoader.load(source.replace("\"rows\":2", "\"rows\":128")));
    }

    @Test void patternInheritedFromTemplateAndInvalidParametersAreValidated() {
        String source = """
            {"vdf_version":1,"id":"test:pattern_template","quick":{
              "templates":{"ring":{"shape":{"kind":"SPHERE","radius":0.1},
                "pattern":{"kind":"RING","count":3,"radius":1,"arc_degrees":180,"plane":"XY"}}},
              "layers":[{"id":"spark","template":"ring"}]}}
            """;
        var definition = VdfLoader.load(source);
        assertEquals(3, definition.components().size());
        assertThrows(CoreException.class, () -> VdfLoader.load(source.replace("\"radius\":1", "\"radius\":0")));
        assertThrows(CoreException.class, () -> VdfLoader.load(source.replace("\"count\":3", "\"count\":1.5")));
        assertThrows(CoreException.class, () -> VdfLoader.load(source.replace("\"plane\":\"XY\"", "\"plane\":\"YX\"")));
    }
}
